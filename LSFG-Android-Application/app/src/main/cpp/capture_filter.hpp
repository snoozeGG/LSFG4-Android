#pragma once

#include <algorithm>
#include <array>
#include <cstdint>
#include <cstdlib>

namespace lsfg_android {

// Tells the game's own new frames apart from captures in which only something drawn over the game
// moved, such as an on-screen stick under the thumb. Those are redrawn at the screen's rate, so
// they arrive between the game's frames with the same game picture. Taking them for new frames
// makes the fps counter too high and gives LSFG the same picture twice, which stops the motion.
//
// A small change alone proves nothing: it can be a small character. So the filter learns places.
// A place counts as drawn over the game once it has changed on its own, in between, while the
// whole picture kept moving at a steady rate. Only changes limited to such places are left out,
// and only while the game itself keeps delivering frames. Until then every change counts.
class CaptureFilter {
public:
    static constexpr int kGrid = 24;
    static constexpr int kCells = kGrid * kGrid;
    using Samples = std::array<uint8_t, kCells>;

    CaptureFilter(int tolerance = 0) : tolerance_(tolerance) {}

    void reset() { *this = CaptureFilter(tolerance_); }

    /** Whether this capture holds a new frame of the game. */
    bool isNew(const Samples &now, int64_t ts) {
        if (!valid_) {
            valid_ = true;
            last_ = now;
            lastGameTs_ = ts;
            return true;
        }
        Cells changed{};
        int count = 0, outside = 0;
        for (int i = 0; i < kCells; ++i) {
            if (std::abs(static_cast<int>(now[i]) - static_cast<int>(last_[i])) <= tolerance_) continue;
            changed[i] = true;
            ++count;
            if (!overlaid(i, ts)) ++outside;
        }
        if (count == 0) return false;

        const bool big = count >= kBig;
        const int64_t sinceBig = ts - lastBigTs_;
        if (big) {
            learn(sinceBig, ts);
            lastBigTs_ = ts;
        } else if (count <= kSmall && interval_ > 0 && sinceBig * 10 < interval_ * 7) {
            // Too early for the game's next frame. Proof only once that one comes on time.
            for (int i = 0; i < kCells; ++i) between_[i] = between_[i] || changed[i];
            anyBetween_ = true;
        }

        if (outside == 0 && interval_ > 0) {
            const int64_t since = ts - lastGameTs_;
            if (since >= 0 && since * 2 < interval_ * 3 && since < kStill) return false;
        }
        if (outside > 0) lastGameTs_ = ts;
        last_ = now;
        return true;
    }

private:
    using Cells = std::array<bool, kCells>;
    static constexpr int kBig = kCells * 8 / 100;
    static constexpr int kSmall = kCells * 6 / 100;
    static constexpr int kProofs = 2;
    static constexpr int64_t kStill = 100'000'000;
    static constexpr int64_t kForget = 5'000'000'000;

    /** Within one step of a place that has been proven, as things under a thumb move around. */
    bool overlaid(int i, int64_t ts) const {
        const int x = i % kGrid, y = i / kGrid;
        for (int yy = std::max(0, y - 1); yy <= std::min(kGrid - 1, y + 1); ++yy)
            for (int xx = std::max(0, x - 1); xx <= std::min(kGrid - 1, x + 1); ++xx) {
                const int k = yy * kGrid + xx;
                if (proofs_[k] >= kProofs && ts - provenAt_[k] < kForget) return true;
            }
        return false;
    }

    void learn(int64_t gap, int64_t ts) {
        if (lastBigTs_ > 0 && gap > 0 && gap < 250'000'000) {
            if (anyBetween_ && gap * 10 < interval_ * 14) {
                for (int i = 0; i < kCells; ++i) {
                    if (!between_[i]) continue;
                    if (ts - provenAt_[i] >= kForget) proofs_[i] = 0;
                    if (proofs_[i] < kProofs) ++proofs_[i];
                    provenAt_[i] = ts;
                }
            }
            gaps_[gapCount_++ % gaps_.size()] = gap;
            if (gapCount_ >= gaps_.size()) {
                auto sorted = gaps_;
                std::nth_element(sorted.begin(), sorted.begin() + sorted.size() / 2, sorted.end());
                interval_ = sorted[sorted.size() / 2];
            }
        }
        between_.fill(false);
        anyBetween_ = false;
    }

    int tolerance_;
    bool valid_ = false;
    Samples last_{};
    int64_t lastGameTs_ = 0;
    int64_t lastBigTs_ = 0;
    int64_t interval_ = 0;
    std::array<int64_t, 9> gaps_{};
    size_t gapCount_ = 0;
    Cells between_{};
    bool anyBetween_ = false;
    std::array<uint8_t, kCells> proofs_{};
    std::array<int64_t, kCells> provenAt_{};
};

} // namespace lsfg_android
