/* SPDX-License-Identifier: GPL-3.0-or-later */
// Finds on-screen text and thin lines that stand still while the scene behind them moves.
// Works on half-size brightness, on the CPU, one real frame after another.

#pragma once

#include <cstdint>
#include <vector>

namespace LSFG_4_0 {

class TextFinder {
public:
    static constexpr uint8_t kText = 1, kLine = 2;
    TextFinder(int width, int height);
    // luma: width*height bytes. Returns width*height bytes of kText | kLine, already grown by
    // one pixel. All zero while the scene is mostly still, which is when there is nothing to fix.
    const std::vector<uint8_t> &step(const uint8_t *luma);
    [[nodiscard]] bool found() const { return found_; }
    [[nodiscard]] float moving() const { return moving_; }    // 0..1, smoothed
    [[nodiscard]] float covered() const { return covered_; }  // part of the screen marked

private:
    using Bytes = std::vector<uint8_t>;
    using Words = std::vector<uint16_t>;
    void motion(const uint8_t *g);
    void lines(const uint8_t *g, bool vertical);
    void keep_lines_beside_text(const Bytes &weak, const Bytes &strong, int w, int h, Bytes &out);
    void leave_boxed_text();
    void box(const Bytes &in, int size, Bytes &out); // counts set pixels, up to 15x15

    int w_, h_, bw_, bh_;
    int n_ = 0;
    bool active_ = false, found_ = false, linesOld_ = true;
    float moving_ = 0, covered_ = 0;
    Words mean_, dev_;                    // 8.8 fixed point
    Bytes prev_, still_, stay_, on_, solid_, line_, out_;
    Bytes m8_, tmp_, tmp2_, top_, count_, near_;
    Words sum_, wtmp_, wtop_, diff_;
    std::vector<float> blockMove_;
    std::vector<float> blockBare_;    // how much of the space around the text in a block moves
    std::vector<uint8_t> blockOk_, blockText_;
};

} // namespace LSFG_4_0
