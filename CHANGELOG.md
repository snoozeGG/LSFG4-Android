# Changelog

## v0.1.3-dev12

**Better**
- Lower delay with LSFG 4: 19 ms in the app's counter at 30 fps, down from 25 ms in an earlier recording of the same game. It was also lower than 3.1 (28 ms) and 3.1 Fast (23 ms). Tested in Xenoblade Chronicles X: Definitive Edition via Peanuts Native on a Galaxy S25.
- Fewer skipped game frames when the phone is busy.

**New**
- *Cleaner motion (LSFG 4)*, on by default. Generated frames are shown only briefly, so their flaws are visible for less time: 29% of screen time while moving, down from 47%. You can turn it off in the in-game menu.
- *GPU priority* now asks the phone to run the app's work first. Some phones refuse, and the Galaxy S25 seems to be one of them.
- New comparison of LSFG 4, 3.1 and 3.1 Fast in the README.

**Still there**
- LSFG 4 can double on-screen labels and sometimes break up a character during fast turns.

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
