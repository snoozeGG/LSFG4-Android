// Decides which display refresh each frame belongs to, and measures when frames really appeared.
// No Android or Vulkan in here, so it can be tested on a computer.
#pragma once

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>

namespace lsfg_android {

// Learns the display's refresh moments from reported on-screen times. Each frame then gets the
// refresh that keeps the spacing its picture had in the game, with a delay just long enough for
// nearly all frames to be ready.
class FrameClock {
public:
    void reset() { *this = FrameClock{}; }

    // A frame posted at `postNs` appeared at `actualNs`; `showNs` is what showAt() gave it, or 0.
    void onShown(int64_t postNs, int64_t actualNs, int64_t showNs, int64_t periodNs) {
        if (periodNs <= 0 || actualNs <= postNs) return;
        if (period_ == 0 || std::llabs(period_ - periodNs) > periodNs / 50) {
            reset();
            period_ = periodNs;
            ref_ = actualNs;
        }
        const double off = static_cast<double>(actualNs - ref_) / static_cast<double>(period_);
        const double rest = off - std::round(off);
        // The display isn't at the rate we were told while these stay large.
        misfit_ += (std::abs(rest) - misfit_) * 0.05;
        // Move the reference along: it follows small differences in the real rate.
        ref_ += static_cast<int64_t>(std::llround(off)) * period_ + static_cast<int64_t>(rest * 0.1 * period_);
        // How long the display needs at least; a rare quicker one shouldn't stick forever.
        const double lead = static_cast<double>(actualNs - postNs);
        if (lead_ == 0 || lead < lead_) lead_ = lead;
        ++seen_;
        // Neighbouring refreshes that come out two apart: the display runs slower than we think.
        if (showNs != 0 && lastShown_ != 0 && showNs - lastShown_ < period_ * 3 / 2)
            slow_ += ((actualNs - lastActual_ > period_ * 3 / 2 ? 1.0 : 0.0) - slow_) * 0.05;
        lastShown_ = showNs;
        lastActual_ = actualNs;
        if (slow_ > 0.6) { slow_ = 0; pause_ = 600; delay_ = 0; }
        if (pause_ > 0) --pause_;
        if (showNs != 0 && postNs > changedNs_) judge(actualNs > showNs + period_ / 2);
    }

    // For phones that don't report on-screen times: the display's own refresh signal says that a
    // frame posted `leadNs` before `presentNs` appears then. Nothing holds frames back in this
    // case, so they have to be posted in the right gap between two cutoffs; see postAt().
    void onTick(int64_t presentNs, int64_t leadNs, int64_t periodNs) {
        if (periodNs <= 0 || leadNs <= 0) return;
        if (!ticks_ || std::llabs(period_ - periodNs) > periodNs / 50) {
            reset();
            ticks_ = true;
            period_ = periodNs;
            ref_ = presentNs;
        }
        const double off = static_cast<double>(presentNs - ref_) / static_cast<double>(period_);
        const double rest = off - std::round(off);
        misfit_ += (std::abs(rest) - misfit_) * 0.05;
        ref_ += static_cast<int64_t>(std::llround(off)) * period_ + static_cast<int64_t>(rest * 0.1 * period_);
        lead_ = static_cast<double>(leadNs);
        ++seen_;
    }
    bool ticks() const { return ticks_; }

    // The earliest moment to post a frame that should appear at `showNs`.
    int64_t postAt(int64_t showNs) const {
        // Early in the gap leaves the most room for being late, but not so early that the frame
        // slips in before the cutoff ahead of it.
        const double early = ticks_ ? 0.75 : 1.0;
        return showNs - static_cast<int64_t>(lead_ + early * static_cast<double>(period_));
    }

    // Without reports: when a frame posted at `postNs` should appear.
    int64_t expectShown(int64_t postNs) {
        const double p = static_cast<double>(period_);
        int64_t slot = static_cast<int64_t>(std::ceil((static_cast<double>(postNs - ref_) + lead_) / p));
        const int64_t last = std::llround(static_cast<double>(expected_ - ref_) / p);
        if (expected_ != 0 && slot <= last) slot = last + 1;
        expected_ = ref_ + slot * period_;
        return expected_;
    }

    // A real frame captured at `captureNs`; `delayNs` is how long after its own moment the first
    // picture of this group is ready to post.
    void onFrame(int64_t captureNs, int64_t delayNs) {
        if (period_ == 0) return;
        const double angle = 2 * M_PI * static_cast<double>(captureNs - ref_) / static_cast<double>(period_);
        cos_ += (std::cos(angle) - cos_) * 0.05;
        sin_ += (std::sin(angle) - sin_) * 0.05;
        const double x = static_cast<double>(delayNs);
        ++frames_;
        if (frames_ == 1) { typical_ = x; return; }
        // The delay that nine in ten frames stay under. Steps are larger while it settles, or
        // when the work became clearly longer or shorter.
        far_ = std::abs(x - typical_) > static_cast<double>(period_) ? far_ + 1 : 0;
        if (far_ >= 6) { typical_ = x; far_ = 0; delay_ = 0; trying_ = false; judged_ = late_ = 0; }
        const double step = (frames_ < 60 ? 0.12 : 0.05) * static_cast<double>(period_);
        typical_ += x > typical_ ? step * 0.9 : -step * 0.1;
    }

    // False while still learning, or when the display doesn't keep the rate we know.
    bool ready() const { return seen_ >= 30 && frames_ >= 30 && misfit_ < 0.15 && pause_ == 0; }

    // When a picture that belongs to `contentNs` should appear. 0 means leave it out: only for
    // generated frames, when their refresh is taken or already lost.
    int64_t showAt(int64_t contentNs, int64_t nowNs, bool real) {
        now_ = nowNs;
        const double p = static_cast<double>(period_);
        const double phase = std::atan2(sin_, cos_) / (2 * M_PI) * p;
        // Refreshes between a picture's own moment and its place on the screen. This is a first
        // guess on the safe side; judge() then finds the shortest one that works.
        // With the refresh signal, posting waits for the gap, which can cost part of a refresh.
        if (delay_ == 0) delay_ = std::max(1.0, std::ceil((typical_ + lead_ + phase) / p));
        int64_t slot = std::llround((static_cast<double>(contentNs - ref_) - phase) / p + delay_);
        // One picture per refresh, but don't let a slip become a lasting delay.
        const int64_t last = std::llround(static_cast<double>(lastShow_ - ref_) / p);
        if (!real && lastShow_ != 0 && slot <= last && last - slot < 8) return 0;
        if (lastShow_ != 0 && slot <= last && last - slot < 2) slot = last + 1;
        if (!real && behind(ref_ + slot * period_)) return 0;
        lastShow_ = ref_ + slot * period_;
        return lastShow_;
    }

    // A posted frame takes a refresh of its own. Call after posting; `showNs` may be 0.
    void onPosted(int64_t postNs, int64_t showNs) {
        const int64_t soonest = std::max(postNs + static_cast<int64_t>(lead_), showNs - period_ / 2);
        queuedTo_ = std::max(queuedTo_ + period_, soonest);
        if (ticks_ && showNs != 0 && postNs > changedNs_)
            judge(postNs + static_cast<int64_t>(lead_) > showNs);
    }
    // Frames are piling up in front of the display, which delays everything after them for as
    // long as output and display run equally fast. Leaving out a generated frame ends that.
    bool behind(int64_t showNs) const { return queuedTo_ + period_ > showNs + period_ * 3 / 2; }

    // The same without planned moments: a frame posted now would wait almost two refreshes for
    // its turn, because earlier ones still have to be shown.
    bool piledUp(int64_t nowNs) const {
        return ticks_ && expected_ != 0 &&
            static_cast<double>(expected_ + period_ - nowNs) > lead_ + 1.8 * static_cast<double>(period_);
    }

    double leadNs() const { return lead_; }
    int64_t periodNs() const { return period_; }

private:
    // Shortens the delay by one refresh now and then, and takes it back if frames come late.
    // Each failed try makes the next one wait twice as long.
    void judge(bool late) {
        ++judged_;
        late_ += late;
        if (trying_) {
            if (late_ >= 4) { change(+1); trying_ = false; patience_ = std::min(patience_ * 2, 20000); }
            else if (judged_ >= 60) { trying_ = false; judged_ = late_ = 0; }
        } else if (judged_ >= 60 && late_ * 8 > judged_) {
            change(+1);
        } else if (judged_ >= patience_) {
            if (delay_ > 1) { change(-1); trying_ = true; }
            else judged_ = late_ = 0;
        } else if (judged_ % 60 == 0) {
            late_ = 0;
        }
    }
    void change(int by) {
        delay_ += by;
        changedNs_ = now_;
        judged_ = late_ = 0;
    }

    int64_t period_ = 0, ref_ = 0, lastShow_ = 0, now_ = 0, changedNs_ = 0;
    int64_t lastShown_ = 0, lastActual_ = 0, queuedTo_ = 0;
    double slow_ = 0;
    int pause_ = 0;
    int judged_ = 0, late_ = 0, patience_ = 120;
    bool trying_ = false, ticks_ = false;
    int64_t expected_ = 0;
    double misfit_ = 0, lead_ = 0, typical_ = 0, delay_ = 0, cos_ = 0, sin_ = 0;
    int seen_ = 0, frames_ = 0, far_ = 0;
};

// What the viewer got, from reported on-screen times.
class ScreenTiming {
public:
    void reset() { *this = ScreenTiming{}; }
    // After a gap or a switch the previous frame says nothing about this one.
    void restart() { lastActual_ = 0; }

    void add(int64_t contentNs, int64_t captureNs, bool real, int64_t actualNs, int64_t periodNs) {
        if (lastActual_ != 0 && actualNs > lastActual_) {
            const int64_t shown = actualNs - lastActual_;
            const int64_t meant = contentNs - lastContent_;
            // Longer means that the picture stood still, not that a frame was late.
            if (meant > 0 && meant < 100'000'000) {
                ++frames_;
                if (std::llabs(shown - meant) > periodNs * 3 / 4) ++uneven_;
                ++waits_[std::min<int64_t>(shown / 500'000, waits_.size() - 1)];
            }
        }
        lastActual_ = actualNs;
        lastContent_ = contentNs;
        if (real) { delaySum_ += static_cast<double>(actualNs - captureNs); ++reals_; }
    }

    int64_t frames() const { return frames_; }
    double unevenPercent() const { return frames_ ? 100.0 * uneven_ / frames_ : 0; }
    double delayMs() const { return reals_ ? delaySum_ / reals_ / 1e6 : 0; }
    // 99 of 100 waits between two frames are at most this long.
    double longWaitMs() const {
        int64_t left = frames_ - frames_ * 99 / 100;
        for (size_t i = waits_.size(); i-- > 0;) {
            left -= waits_[i];
            if (left <= 0 && frames_ > 0) return static_cast<double>(i + 1) * 0.5;
        }
        return 0;
    }

private:
    int64_t lastActual_ = 0, lastContent_ = 0, frames_ = 0, uneven_ = 0, reals_ = 0;
    double delaySum_ = 0;
    std::array<int64_t, 400> waits_{};
};

} // namespace lsfg_android
