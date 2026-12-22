/* SPDX-License-Identifier: GPL-3.0-or-later */
// The idea: average the frames over time. Text and icons of a HUD stay sharp in that average,
// a moving background blurs away. What is left standing out, and hardly varies, is the HUD.
//
// Loops are written so the compiler can turn them into SIMD; this runs for every real frame.

#include "text_finder.hpp"

#include <algorithm>
#include <cstdlib>
#include <cstring>

namespace LSFG_4_0 {

namespace {

constexpr int kBlock = 8;
constexpr float kSceneMoves = .45F; // share of the scene that has to move before anything is done
constexpr float kAroundMoves = .2F; // and share of the surroundings of a piece of text
constexpr float kBare = .75F; // text is taken out only where at least this much right beside it moves
constexpr float kMostCovered = .09F; // more than this is not a HUD, so leave the frame alone

// Smallest or largest value of the 2*r+1 pixels around each one.
template <bool Max, typename T>
void extreme_x(const T *in, T *out, int w, int h, int r) {
    for (int y = 0; y < h; ++y, in += w, out += w) {
        std::memcpy(out, in, static_cast<size_t>(w) * sizeof(T));
        for (int k = 1; k <= r; ++k) {
            for (int x = 0; x < w - k; ++x) out[x] = Max ? std::max(out[x], in[x + k]) : std::min(out[x], in[x + k]);
            for (int x = k; x < w; ++x) out[x] = Max ? std::max(out[x], in[x - k]) : std::min(out[x], in[x - k]);
        }
    }
}
template <bool Max, typename T>
void extreme_y(const T *in, T *out, int w, int h, int r) {
    for (int y = 0; y < h; ++y) {
        T *o = out + static_cast<ptrdiff_t>(y) * w;
        const int first = std::max(0, y - r), last = std::min(h - 1, y + r);
        std::memcpy(o, in + static_cast<ptrdiff_t>(first) * w, static_cast<size_t>(w) * sizeof(T));
        for (int k = first + 1; k <= last; ++k) {
            const T *i = in + static_cast<ptrdiff_t>(k) * w;
            for (int x = 0; x < w; ++x) o[x] = Max ? std::max(o[x], i[x]) : std::min(o[x], i[x]);
        }
    }
}

// Along each row: join runs less than `gap` apart, then drop runs shorter than `length`.
void runs(uint8_t *row, int w, int gap, int length) {
    int start = -1, end = -1; // current run, end exclusive
    const auto finish = [&] {
        if (start < 0) return;
        std::memset(row + start, end - start >= length ? 1 : 0, static_cast<size_t>(end - start));
    };
    for (int x = 0; x < w; ++x) {
        if (row[x] == 0) {
            // Most of a row is empty: skip it eight pixels at a time.
            uint64_t eight = 0;
            while (x + 8 < w && (std::memcpy(&eight, row + x, 8), eight == 0)) x += 8;
            if (row[x] == 0) continue;
        }
        if (start >= 0 && x - end < gap) { end = x + 1; continue; }
        finish();
        start = x;
        end = x + 1;
    }
    finish();
}

void transpose(const uint8_t *in, uint8_t *out, int w, int h) {
    constexpr int B = 16;
    for (int y = 0; y < h; y += B)
        for (int x = 0; x < w; x += B)
            for (int j = y; j < std::min(y + B, h); ++j)
                for (int i = x; i < std::min(x + B, w); ++i)
                    out[static_cast<ptrdiff_t>(i) * h + j] = in[static_cast<ptrdiff_t>(j) * w + i];
}

// Grows a mask by r pixels in every direction.
void grow_far(const uint8_t *in, uint8_t *out, int w, int h, int r) {
    std::vector<uint8_t> left(static_cast<size_t>(w));
    for (int y = 0; y < h; ++y) {
        const uint8_t *i = in + static_cast<ptrdiff_t>(y) * w;
        uint8_t *o = out + static_cast<ptrdiff_t>(y) * w;
        std::memset(o, 0, static_cast<size_t>(w));
        int until = 0; // everything before this is already written
        for (int x = 0; x < w; ++x) {
            if (i[x] == 0) continue;
            const int from = std::max(until, x - r), to = std::min(w, x + r + 1);
            if (to > from) std::memset(o + from, 1, static_cast<size_t>(to - from));
            until = to;
        }
    }
    const auto sweep = [&](int first, int last, int step) {
        std::fill(left.begin(), left.end(), uint8_t{0});
        for (int y = first; y != last; y += step) {
            uint8_t *o = out + static_cast<ptrdiff_t>(y) * w;
            uint8_t *l = left.data();
            for (int x = 0; x < w; ++x) {
                // Bit 0 marks original pixels; bit 1 what the sweeps add.
                const uint8_t next = (o[x] & 1) ? static_cast<uint8_t>(r) : static_cast<uint8_t>(l[x] - (l[x] > 0));
                o[x] = static_cast<uint8_t>(o[x] | (l[x] > 0 ? 2 : 0));
                l[x] = next;
            }
        }
    };
    sweep(0, h, 1);
    sweep(h - 1, -1, -1);
}

} // namespace

TextFinder::TextFinder(int width, int height)
        : w_(width), h_(height), bw_((width + kBlock - 1) / kBlock), bh_((height + kBlock - 1) / kBlock) {
    const size_t n = static_cast<size_t>(w_) * static_cast<size_t>(h_);
    for (auto *v : {&prev_, &still_, &stay_, &on_, &solid_, &line_, &out_, &m8_, &tmp_, &tmp2_, &top_, &count_, &near_})
        v->assign(n, 0);
    for (auto *v : {&mean_, &dev_, &sum_, &wtmp_, &wtop_, &diff_}) v->assign(n, 0);
    blockMove_.assign(static_cast<size_t>(bw_) * static_cast<size_t>(bh_), 0.F);
    blockBare_.assign(blockMove_.size(), -1.F);
    blockOk_.assign(blockMove_.size(), 0);
    blockText_.assign(blockMove_.size(), 0);
}

void TextFinder::box(const Bytes &in, int size, Bytes &out) {
    // Locals, because the compiler has to assume that writing bytes changes the members.
    const int r = size / 2, w = w_, h = h_;
    Bytes column(static_cast<size_t>(w), 0);
    uint8_t *__restrict c = column.data();
    const auto add = [&](int y, int sign) {
        if (y < 0 || y >= h) return;
        const uint8_t *__restrict a = in.data() + static_cast<ptrdiff_t>(y) * w;
        if (sign > 0) for (int x = 0; x < w; ++x) c[x] = static_cast<uint8_t>(c[x] + a[x]);
        else for (int x = 0; x < w; ++x) c[x] = static_cast<uint8_t>(c[x] - a[x]);
    };
    for (int y = 0; y < r; ++y) add(y, 1);
    for (int y = 0; y < h; ++y) {
        add(y + r, 1);
        add(y - r - 1, -1);
        uint8_t *__restrict o = out.data() + static_cast<ptrdiff_t>(y) * w;
        std::memcpy(o, c, static_cast<size_t>(w));
        for (int k = 1; k <= r; ++k) {
            for (int x = 0; x < w - k; ++x) o[x] = static_cast<uint8_t>(o[x] + c[x + k]);
            for (int x = k; x < w; ++x) o[x] = static_cast<uint8_t>(o[x] + c[x - k]);
        }
    }
}

// How much of the scene moves. Flat areas can't show movement, so they don't count.
void TextFinder::motion(const uint8_t *g) {
    std::vector<float> now(blockMove_.size());
    int textured = 0;
    float moved = 0;
    for (int by = 0; by < bh_; ++by) {
        for (int bx = 0; bx < bw_; ++bx) {
            const int x0 = std::min(bx * kBlock, std::max(0, w_ - kBlock)), y0 = std::min(by * kBlock, std::max(0, h_ - kBlock));
            int sum = 0, changed = 0, spread = 0;
            for (int y = y0; y < y0 + kBlock; ++y) {
                const uint8_t *a = g + static_cast<ptrdiff_t>(y) * w_ + x0;
                const uint8_t *b = prev_.data() + static_cast<ptrdiff_t>(y) * w_ + x0;
                for (int x = 0; x < kBlock; ++x) {
                    sum += a[x];
                    changed += std::abs(a[x] - b[x]) > 4;
                }
            }
            const int average = (sum + 32) / 64;
            for (int y = y0; y < y0 + kBlock; ++y) {
                const uint8_t *a = g + static_cast<ptrdiff_t>(y) * w_ + x0;
                for (int x = 0; x < kBlock; ++x) spread += std::abs(a[x] - average);
            }
            const float part = static_cast<float>(changed) / 64.F;
            now[static_cast<size_t>(by * bw_ + bx)] = part;
            if (spread > 160) { // 2.5 per pixel
                ++textured;
                moved += part;
            }
        }
    }
    const float share = textured * 50 > bw_ * bh_ ? moved / static_cast<float>(textured) : 0.F;
    moving_ += (share - moving_) * .25F;
    active_ = moving_ > (active_ ? kSceneMoves * .7F : kSceneMoves);

    // The surroundings of each block, 9x9 blocks, smoothed over time.
    std::vector<float> sums(static_cast<size_t>(bw_ + 1) * static_cast<size_t>(bh_ + 1), 0.F);
    const auto at = [&](int x, int y) -> float & { return sums[static_cast<size_t>(y * (bw_ + 1) + x)]; };
    for (int y = 0; y < bh_; ++y)
        for (int x = 0; x < bw_; ++x)
            at(x + 1, y + 1) = now[static_cast<size_t>(y * bw_ + x)] + at(x, y + 1) + at(x + 1, y) - at(x, y);
    for (int y = 0; y < bh_; ++y) {
        for (int x = 0; x < bw_; ++x) {
            const int l = std::max(0, x - 4), r = std::min(bw_, x + 5), t = std::max(0, y - 4), b = std::min(bh_, y + 5);
            const float around = (at(r, b) - at(l, b) - at(r, t) + at(l, t)) / static_cast<float>((r - l) * (b - t));
            auto &m = blockMove_[static_cast<size_t>(y * bw_ + x)];
            m += (around - m) * .15F;
            blockOk_[static_cast<size_t>(y * bw_ + x)] = m > kAroundMoves;
        }
    }
}

// A line is kept whole or not at all, and only when it runs along text that was found: beams
// and floor boards of the scene look the same to a camera that moves along them.
void TextFinder::keep_lines_beside_text(const Bytes &weak, const Bytes &strong, int w, int h, Bytes &out) {
    struct Run { int y, x0, x1, parent, total, beside; bool strong; };
    std::vector<Run> all;
    const auto root = [&](int i) {
        while (all[static_cast<size_t>(i)].parent != i) i = all[static_cast<size_t>(i)].parent;
        return i;
    };
    size_t above = 0, aboveEnd = 0;
    for (int y = 0; y < h; ++y) {
        const uint8_t *row = &weak[static_cast<size_t>(y) * static_cast<size_t>(w)];
        const uint8_t *hard = &strong[static_cast<size_t>(y) * static_cast<size_t>(w)];
        const uint8_t *text = &near_[static_cast<size_t>(y) * static_cast<size_t>(w)];
        const size_t first = all.size();
        for (int x = 0; x < w;) {
            const auto *p = static_cast<const uint8_t *>(std::memchr(row + x, 1, static_cast<size_t>(w - x)));
            if (p == nullptr) break;
            const int x0 = static_cast<int>(p - row);
            int x1 = x0, beside = 0;
            bool s = false;
            while (x1 < w && row[x1] != 0) {
                beside += text[x1] != 0;
                s |= hard[x1] != 0;
                ++x1;
            }
            const int id = static_cast<int>(all.size());
            all.push_back({y, x0, x1, id, x1 - x0, beside, s});
            for (size_t a = above; a < aboveEnd; ++a)
                if (all[a].x0 <= x1 && all[a].x1 >= x0) {
                    const int ra = root(static_cast<int>(a)), rb = root(id);
                    if (ra != rb) {
                        auto &to = all[static_cast<size_t>(ra)];
                        const auto &from = all[static_cast<size_t>(rb)];
                        to.total += from.total;
                        to.beside += from.beside;
                        to.strong |= from.strong;
                        all[static_cast<size_t>(rb)].parent = ra;
                    }
                }
            x = x1;
        }
        above = first;
        aboveEnd = all.size();
    }
    std::fill(out.begin(), out.end(), uint8_t{0});
    for (size_t i = 0; i < all.size(); ++i) {
        const auto &whole = all[static_cast<size_t>(root(static_cast<int>(i)))];
        if (whole.strong && whole.beside * 2 >= whole.total)
            std::memset(&out[static_cast<size_t>(all[i].y) * static_cast<size_t>(w) + static_cast<size_t>(all[i].x0)], 1,
                        static_cast<size_t>(all[i].x1 - all[i].x0));
    }
}

// Averaged over 11 pixels along its length, even a faint line stands out from what is beside it.
void TextFinder::lines(const uint8_t *g, bool vertical) {
    const ptrdiff_t n = static_cast<ptrdiff_t>(w_) * h_;
    const ptrdiff_t step = vertical ? w_ : 1;
    const ptrdiff_t edge = 5 * step;
    // Sums of 11 of the mean, and how far this frame is from it, both in 1/16 steps.
    uint16_t *__restrict sum = sum_.data(), *__restrict diff = diff_.data(), *t = wtmp_.data();
    const uint16_t *mean = mean_.data();
    std::fill(sum_.begin(), sum_.end(), uint16_t{0});
    std::fill(diff_.begin(), diff_.end(), uint16_t{0});
    for (ptrdiff_t i = edge; i < n - edge; ++i) {
        uint16_t a = 0, b = 0; // at most 11 * 4080 = 44880, so 16 bits are enough
        for (int k = -5; k <= 5; ++k) {
            a = static_cast<uint16_t>(a + (mean[i + k * step] >> 4));
            b = static_cast<uint16_t>(b + g[i + k * step]);
        }
        b = static_cast<uint16_t>(b * 16);
        sum[i] = a;
        diff[i] = static_cast<uint16_t>(static_cast<uint16_t>(std::max(a, b) - std::min(a, b)) >> 4);
    }
    if (vertical) {
        extreme_x<false>(sum, t, w_, h_, 3);
        extreme_x<true>(t, wtop_.data(), w_, h_, 3);
    } else {
        extreme_y<false>(sum, t, w_, h_, 3);
        extreme_y<true>(t, wtop_.data(), w_, h_, 3);
    }
    const uint16_t *top = wtop_.data();
    uint8_t *__restrict weak = tmp_.data(), *__restrict strong = tmp2_.data();
    std::fill(tmp_.begin(), tmp_.end(), uint8_t{0});
    std::fill(tmp2_.begin(), tmp2_.end(), uint8_t{0});
    for (ptrdiff_t i = edge; i < n - edge; ++i) {
        uint16_t d = 0;
        for (int k = -5; k <= 5; ++k) d = static_cast<uint16_t>(d + diff[i + k * step]);
        const auto q = static_cast<uint16_t>(sum[i] - top[i]);
        // q is 176 per brightness step; d * 16 / 11 is the average difference in the same unit.
        weak[i] = static_cast<uint8_t>((q > 440) & (q * 22U > d * 16U));
        strong[i] = static_cast<uint8_t>((q > 704) & (q * 55U > d * 64U));
    }
    int w = w_, h = h_;
    if (vertical) {
        transpose(weak, count_.data(), w_, h_);
        tmp_.swap(count_);
        transpose(strong, count_.data(), w_, h_);
        tmp2_.swap(count_);
        transpose(near_.data(), count_.data(), w_, h_);
        near_.swap(count_);
        std::swap(w, h);
    }
    for (int y = 0; y < h; ++y) {
        runs(&tmp_[static_cast<size_t>(y) * static_cast<size_t>(w)], w, 21, 31);
        runs(&tmp2_[static_cast<size_t>(y) * static_cast<size_t>(w)], w, 21, 61);
    }
    keep_lines_beside_text(tmp_, tmp2_, w, h, count_);
    if (vertical) {
        transpose(count_.data(), tmp_.data(), w, h);
        count_.swap(tmp_);
    }
    for (ptrdiff_t i = 0; i < n; ++i) line_[static_cast<size_t>(i)] |= count_[static_cast<size_t>(i)];
}

// Text on a box that stands still needs no help: LSFG 4 sees from the text and its surroundings
// together that nothing moves there. Without the text the box looks like empty scene, and what is
// behind it leaks in. So words that belong together are taken out or left alone as one.
void TextFinder::leave_boxed_text() {
    grow_far(solid_.data(), near_.data(), w_, h_, 4);
    std::vector<int> beside(blockMove_.size(), 0), moving(blockMove_.size(), 0);
    std::fill(blockText_.begin(), blockText_.end(), uint8_t{0});
    for (int y = 0; y < h_; ++y) {
        const size_t row = static_cast<size_t>(y) * static_cast<size_t>(w_);
        const size_t blocks = static_cast<size_t>(y / kBlock) * static_cast<size_t>(bw_);
        for (int x = 0; x < w_; ++x) {
            if (near_[row + static_cast<size_t>(x)] == 0) continue;
            const size_t b = blocks + static_cast<size_t>(x / kBlock);
            if (solid_[row + static_cast<size_t>(x)] != 0) { blockText_[b] = 1; continue; }
            ++beside[b];
            moving[b] += dev_[row + static_cast<size_t>(x)] > 6 * 256;
        }
    }
    // Groups of blocks with text, at most one empty block apart.
    std::vector<uint8_t> done(blockMove_.size(), 0);
    std::vector<int> group;
    for (int start = 0; start < bw_ * bh_; ++start) {
        if (blockText_[static_cast<size_t>(start)] == 0 || done[static_cast<size_t>(start)] != 0) continue;
        group.assign(1, start);
        done[static_cast<size_t>(start)] = 1;
        int all = 0, move = 0, known = 0;
        float before = 0;
        for (size_t i = 0; i < group.size(); ++i) {
            const int bx = group[i] % bw_, by = group[i] / bw_;
            all += beside[static_cast<size_t>(group[i])];
            move += moving[static_cast<size_t>(group[i])];
            if (blockBare_[static_cast<size_t>(group[i])] >= 0) {
                before += blockBare_[static_cast<size_t>(group[i])];
                ++known;
            }
            for (int y = std::max(0, by - 2); y <= std::min(bh_ - 1, by + 2); ++y)
                for (int x = std::max(0, bx - 2); x <= std::min(bw_ - 1, bx + 2); ++x) {
                    const int b = y * bw_ + x;
                    if (blockText_[static_cast<size_t>(b)] == 0 || done[static_cast<size_t>(b)] != 0) continue;
                    done[static_cast<size_t>(b)] = 1;
                    group.push_back(b);
                }
        }
        float bare = all > 0 ? static_cast<float>(move) / static_cast<float>(all) : 0.F;
        if (known > 0) bare = before / static_cast<float>(known) + (bare - before / static_cast<float>(known)) * .2F;
        for (int b : group) {
            blockBare_[static_cast<size_t>(b)] = bare;
            blockText_[static_cast<size_t>(b)] = bare >= kBare ? 2 : 1;
        }
    }
    for (int y = 0; y < h_; ++y) {
        const size_t row = static_cast<size_t>(y) * static_cast<size_t>(w_);
        const uint8_t *t = &blockText_[static_cast<size_t>(y / kBlock) * static_cast<size_t>(bw_)];
        for (int x = 0; x < w_; ++x)
            if (t[x / kBlock] != 2) solid_[row + static_cast<size_t>(x)] = out_[row + static_cast<size_t>(x)] = 0;
    }
}

const std::vector<uint8_t> &TextFinder::step(const uint8_t *g) {
    const size_t n = static_cast<size_t>(w_) * static_cast<size_t>(h_);
    const auto nothing = [&]() -> const Bytes & {
        if (found_) std::fill(out_.begin(), out_.end(), uint8_t{0});
        found_ = false;
        linesOld_ = true;
        covered_ = 0;
        return out_;
    };
    if (n_ == 0) {
        for (size_t i = 0; i < n; ++i) mean_[i] = static_cast<uint16_t>(g[i] << 8);
        std::fill(dev_.begin(), dev_.end(), uint16_t{40 << 8});
        std::memcpy(prev_.data(), g, n);
        n_ = 1;
        return nothing();
    }
    n_ = std::min(n_ + 1, 1000);
    motion(g);
    std::memcpy(prev_.data(), g, n);

    uint8_t *away = count_.data(); // how far this frame is from the average so far
    {
        const int rate = n_ < 8 ? 256 / n_ : 32;
        uint16_t *mean = mean_.data(), *dev = dev_.data();
        uint8_t *m8 = m8_.data();
        for (size_t i = 0; i < n; ++i) {
            const int d = (g[i] << 8) - mean[i], e = d < 0 ? -d : d;
            dev[i] = static_cast<uint16_t>(dev[i] + (((e - dev[i]) * rate) >> 8));
            mean[i] = static_cast<uint16_t>(mean[i] + ((d * rate) >> 8));
            away[i] = static_cast<uint8_t>(e >> 8);
            m8[i] = static_cast<uint8_t>(mean[i] >> 8);
        }
    }
    // Brighter than everything around it, 9x9.
    extreme_x<false>(m8_.data(), tmp_.data(), w_, h_, 4);
    extreme_y<false>(tmp_.data(), tmp2_.data(), w_, h_, 4);
    extreme_x<true>(tmp2_.data(), tmp_.data(), w_, h_, 4);
    extreme_y<true>(tmp_.data(), top_.data(), w_, h_, 4);
    {
        uint8_t *still = still_.data(), *stay = stay_.data();
        const uint8_t *m8 = m8_.data(), *top = top_.data();
        const uint16_t *dev = dev_.data();
        for (size_t i = 0; i < n; ++i) {
            const int out = m8[i] - top[i], noise = dev[i] >> 4; // noise in 1/16 steps
            const int close = (away[i] < 24) | (away[i] * 5 < out * 4);
            still[i] = static_cast<uint8_t>((out > 12) & (out * 80 > noise * 6) & close);  // out > noise * 1.2
            stay[i] = static_cast<uint8_t>((out > 7) & (out * 400 > noise * 18) & close);  // out > noise * .72
        }
    }
    // New text needs company nearby and movement around it; what was found stays while it holds.
    box(still_, 13, count_);
    Bytes open(static_cast<size_t>(w_));
    for (int y = 0; y < h_; ++y) {
        const size_t row = static_cast<size_t>(y) * static_cast<size_t>(w_);
        const uint8_t *ok = &blockOk_[static_cast<size_t>(y / kBlock) * static_cast<size_t>(bw_)];
        for (int x = 0; x < w_; ++x) open[static_cast<size_t>(x)] = ok[x / kBlock];
        uint8_t *__restrict on = &on_[row];
        const uint8_t *stay = &stay_[row], *still = &still_[row], *count = &count_[row], *o = open.data();
        for (int x = 0, w = w_; x < w; ++x)
            on[x] = static_cast<uint8_t>((on[x] & stay[x]) | (still[x] & (count[x] > 32) & o[x]));
    }
    if (n_ < 8 || !active_) {
        for (size_t i = 0; i < n; ++i) on_[i] &= stay_[i];
        return nothing();
    }
    box(on_, 13, tmp_);
    box(on_, 5, tmp2_);
    size_t marked = 0;
    for (size_t i = 0; i < n; ++i) {
        const uint8_t s = tmp2_[i] > 5;
        solid_[i] = s;
        out_[i] = static_cast<uint8_t>(s & (tmp_[i] > 21));
        marked += out_[i];
    }
    found_ = true; // out_ has something in it now, so nothing() has to clear it
    if (marked == 0 || static_cast<float>(marked) > kMostCovered * static_cast<float>(n)) return nothing();

    leave_boxed_text();
    marked = 0;
    for (size_t i = 0; i < n; ++i) marked += out_[i];
    if (marked == 0) return nothing();

    // Lines don't come and go quickly, and finding them is half the work: every other frame will do.
    linesOld_ = !linesOld_;
    if (!linesOld_) {
        std::fill(line_.begin(), line_.end(), uint8_t{0});
        grow_far(solid_.data(), near_.data(), w_, h_, 15);
        lines(g, false);
        lines(g, true);
        for (int y = 0; y < h_; ++y)
            for (int x = 0; x < w_; ++x)
                line_[static_cast<size_t>(y * w_ + x)] &= blockOk_[static_cast<size_t>((y / kBlock) * bw_ + x / kBlock)];
    }
    for (size_t i = 0; i < n; ++i) tmp2_[i] = static_cast<uint8_t>(out_[i] | (line_[i] << 1));
    // Grow both by a pixel. The two bits have to be grown apart, so OR instead of a maximum.
    const auto orAt = [&](const Bytes &in, Bytes &out, size_t by) {
        std::memcpy(out.data(), in.data(), n);
        for (size_t i = by; i < n; ++i) out[i] |= in[i - by];
        for (size_t i = 0; i < n - by; ++i) out[i] |= in[i + by];
    };
    orAt(tmp2_, tmp_, 1);
    orAt(tmp_, out_, static_cast<size_t>(w_));
    covered_ = static_cast<float>(marked) / static_cast<float>(n);
    return out_;
}

} // namespace LSFG_4_0
