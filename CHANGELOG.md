# Changelog

## dev11

**Fixed**
- Shizuku capture now works on newer Android versions. It relied on an Android function that was removed in Android 14, so the app received no frames and showed 0.0 fps. Tested on a Galaxy S25.
- Fixed a squashed second picture and a wrong "real" fps with Shizuku capture after the screen turned.
- Root capture has the same fixes, but hasn't been tested.

**New**
- If Shizuku or root capture gets no frames for about 6 seconds, the app now tells you why.
- Comparison of LSFG 4, 3.1 Fast and 3.1, with screenshots and numbers, in the README.

## dev9

First public build.

- LSFG 4, next to LSFG 3.1 and 3.1 Fast
- Play, Settings and Help tabs, a landscape layout and a shorter in-game menu
- Full-quality overlay when a controller is connected
- New icon
