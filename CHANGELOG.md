# Changelog

## v0.1.3-dev13

**New**
- **Adaptive mode (LSFG 4):** pick a target fps, from 30 up to your screen's refresh rate, and the app makes as many frames as it needs to get there. With 3.1, the fixed multiplier is used.
- **Presets:** Quality, Balanced and Battery buttons in the in-game menu.
- **Per-game settings:** the app can remember your frame generation settings for each game. Turn it on under More options.
- **Quick pause:** hold the floating icon to pause or resume frame generation.
- **Floating icon options:** change its opacity and size. It also fades when you're not touching it, which you can turn off.
- **Hide the icon with a controller:** hold L3 + R3 (press both sticks in) to open the menu instead. Needs Shizuku or root capture.
- **FPS counter options:** Simple or Detailed, in any corner of the screen.
- **Quick settings tile:** open the app or end a session from the swipe-down panel.
- **Backup:** export and import your settings. Lossless.dll is never included.

**Privacy**
- Removed the internet permission. The app never used it, and now Android blocks it from going online.

**Fixed**
- The sliders in the in-game menu now show their bar, not just the dot.
- The floating icon now sticks to all four edges of the screen, not just left and right.
- Opening a section in the in-game menu now closes the others.
- The Drawer handle option only shows when you use the drawer style, and it now applies right away.
- The capture mode buttons no longer cut off their text. MediaProjection is now called Standard.

**Known issues**
- Touch mode still adds ghosting. A controller is strongly recommended.
- LSFG 4 can double on-screen labels and sometimes break up a character during fast turns, more so at low frame rates.
- Many of these features are new and have had little testing on phones. Please report problems in the Issues tab.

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
