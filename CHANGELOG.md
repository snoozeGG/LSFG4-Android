# Changelog

## v0.1.6-dev15

**New**
- **New in-game bar:** a short bar with Mode, Frame rate, Detail and Model. Tap Frame rate or Detail to open its slider, and tap the game to close the bar.
- **Fixed or Adaptive in one tap**, right beside the power switch.
- **Pick your model directly:** LSFG 4, 3.1 or 3.1 Fast.
- **Menu style:** choose the new Bar or the original side menu (Classic) under Settings > Overlay and touch.
- **Keep 120 Hz (test):** stops the screen from dropping to 60 Hz when you play with a controller. Needs Shizuku or Root capture, is off by default, and uses more battery.
- **Setup guide** for new users.

**Better**
- All options are in four tabs: General, Picture, Timing and Display.
- Options that need Shizuku show a **Needs Shizuku** tag until it's running, so you can't turn them on by mistake.

**Fixed**
- Moving an on-screen stick no longer counts as new game frames. It made the real fps too high and motion less smooth.
- A preset no longer stays marked after you change its settings.

**Known issues**
- If the camera is completely still, moving an on-screen stick can still make the real fps too high.
- Short slowdowns when a heavy game already fills the GPU. Setting Detail to 0.25 can help.
- Without a controller, touch mode still adds ghosting unless you turn on No ghosting in touch mode.
- Fast camera turns can still blur or break up characters, more so at low frame rates.
- Only tested on a Galaxy S25. Please report problems in the Issues tab.

## v0.1.5-dev14

**New**
- **No ghosting in touch mode:** play with touch and a fully solid picture. Needs Shizuku or root, with any capture mode, and is off by default. It lifts an Android safety limit while you play and puts it back afterwards, so end the session before you type passwords or pay.
- **Find my settings:** tap it in the in-game menu and keep moving. The app tries different settings and suggests what your phone can handle in that game.
- **Fix doubled HUD text (test, LSFG 4):** keeps still, bright text and lines from doubling while the camera moves. Off by default. It doesn't catch dark, very large or moving text, and has mainly been tested in two games.
- **Steadier frame timing:** can reduce small stutters at 30 fps with 2×. Off by default. It turns itself off when the screen has no refreshes to spare.
- **Low fps notice:** one short message when the game itself runs too slowly for frame generation to help.
- **Last session:** the Play tab shows how your last session went.
- **Easier bug reports:** Help can fill in a report with your phone, settings and last session. You check it before you send it.

**Better**
- More even motion when the screen runs at 60 Hz. Some phones drop to 60 Hz when you play with a controller, and the app now follows the real rate.
- Changing settings no longer freezes the picture for long. In one test the picture stood still for 13 seconds. Now a restart takes about a second and you see the game while you wait. Many changes apply right away.
- The app no longer makes more frames than your screen can show. For example, a 30 fps game on a 60 Hz screen gets 2×, even if you pick 4×.
- A shorter in-game menu, with the presets on one line and the current one marked.
- The detailed FPS counter shows the screen's refresh rate, and its "needs ms" no longer counts time spent waiting for the screen.

**Fixed**
- GPU priority now says so when your phone doesn't allow it. The Galaxy S25 doesn't.

**Known issues**
- Short slowdowns when a heavy game already fills the GPU. Setting Motion detail to 0.25 can help.
- Without a controller, touch mode still adds ghosting unless you turn on No ghosting in touch mode.
- Fast camera turns can still blur or break up characters, more so at low frame rates.
- Only tested on a Galaxy S25. Please report problems in the Issues tab.

## v0.1.4-dev13

*First released as v0.1.3-dev13, which is the version this app shows.*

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

## v0.1.2-dev11

**Fixed**
- Shizuku capture now works on newer Android versions. It relied on an Android function that was removed in Android 14, so the app received no frames and showed 0.0 fps. Tested on a Galaxy S25.
- Fixed a squashed second picture and a wrong "real" fps with Shizuku capture after the screen turned.
- Root capture has the same fixes, but hasn't been tested.

**New**
- If Shizuku or root capture gets no frames for about 6 seconds, the app now tells you why.
- Comparison of LSFG 4, 3.1 Fast and 3.1, with screenshots and numbers, in the README.

## v0.1.1-dev9

First public build.

- LSFG 4, next to LSFG 3.1 and 3.1 Fast
- Play, Settings and Help tabs, a landscape layout and a shorter in-game menu
- Full-quality overlay when a controller is connected
- New icon
