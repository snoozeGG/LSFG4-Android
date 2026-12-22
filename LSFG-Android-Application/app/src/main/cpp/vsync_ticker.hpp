// Listens to the display's refresh signal on a thread of its own.
#pragma once

#include <cstdint>

namespace lsfg_android {

struct VsyncTick {
    int64_t presentNs = 0;  // a moment at which the display shows a new picture
    int64_t leadNs = 0;     // how long before that a frame must have been posted
    int64_t periodNs = 0;
    bool exact = false;     // from Android 13's frame timelines; otherwise worked out
};

void startVsyncTicker();
void stopVsyncTicker();
// The newest signal; false when there is none from the last 100 ms.
bool latestVsyncTick(VsyncTick &out);

} // namespace lsfg_android
