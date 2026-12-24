<img src="docs/icon.png" width="96" alt="App icon: a robot chicken">

# LSFG 4 Android

Frame generation for Android games, using the LSFG 4 model from **your own copy** of Lossless Scaling.

**This is a fork of [LSFG-Android by FrankBarretta](https://github.com/FrankBarretta/LSFG-Android).** The original app supports LSFG 3.1. This fork adds LSFG 4 and a simpler interface. It is unofficial, and not affiliated with THS or Lossless Scaling.

> [!WARNING]
> This is an early build. Expect bugs, and please report them in the [Issues tab](../../issues).

![The Play tab, the in-game bar with its Frame rate slider open, and all options in v0.1.6-dev15](docs/screens.png)

*v0.1.6-dev15: the Play tab, the in-game bar, and all its options.*

## This won't fix a slow game

**The app doesn't make your game run faster.** It adds generated frames between the real ones, so motion looks smoother. The game itself still runs at the same speed or a little slower, because the app uses the GPU too.

**If your game only reaches 15 or 20 fps, this app can't fix that.** The counter may show 30 or 40, but the controls will still feel like 15 or 20, and the generated frames will have more artifacts because there is more movement between real frames.

Get the game to a steady 30 fps or more first, by lowering its graphics settings or resolution. Then use this app to make it look smoother.

## Privacy

**Your screen never leaves your phone.** To make extra frames, the app has to see the game's picture. It does that on the phone itself and doesn't send it anywhere. From v0.1.4-dev13 on, the app doesn't have Android's internet permission, so Android blocks it from going online. You can check this in the app's permission list.

In Standard capture mode, Android shows its own pop-up about sharing or recording the screen. Every app that captures the screen gets that message; it doesn't mean your screen is sent to anyone.

## Features

- LSFG 4, 3.1 and 3.1 Fast, with a fixed multiplier
- Adaptive mode (LSFG 4): pick a target fps and the app makes as many frames as it needs
- Quality, Balanced and Battery presets, and settings remembered for each game
- *Find my settings*: tests a few settings while you play and suggests what your phone can handle
- *No ghosting in touch mode*, with Shizuku or root
- *Fix doubled HUD text* (LSFG 4), an early test that is off by default
- A small in-game bar for the mode, frame rate, detail and model: tap the floating icon to open it, or hold the icon to pause. The original side menu is still there under Settings > Overlay and touch
- *Keep 120 Hz* (test), with Shizuku or Root capture: stops the screen from dropping to 60 Hz while you play with a controller
- With a controller and Shizuku or root capture, hold L3 + R3 to open the menu and hide the icon

## What you need

- **Lossless Scaling on Steam, updated to version 3.3 or newer.** The app needs its `Lossless.dll`.
- An Android 10 or newer phone with a 64-bit ARM processor and Vulkan 1.2. So far, LSFG 4 has only been tested on a Galaxy S25.
- A game controller, strongly recommended. See [Known issues](#known-issues).

## How the models compare

### Xenoblade Chronicles X: Definitive Edition, 30 fps (v0.1.3-dev12)

Three recordings of about 30 seconds in Xenoblade Chronicles X: Definitive Edition, running via Peanuts Native on a Galaxy S25, with the same place and settings: game capped at 30 fps, 2×, Motion detail Medium (0.50), Shizuku capture, v0.1.3-dev12.

| Average | LSFG 4 | 3.1 | 3.1 Fast |
|---|---|---|---|
| Real / total fps | 30 / 60 | 30 / 60 | 30 / 60 |
| **Latency shown by the app** | **19 ms** | 28 ms | 23 ms |
| GPU time needed per real frame (about 33 ms available) | 15 ms | 21 ms | 14 ms |
| Generated frames' share of screen time while moving | 29% | 53% | 52% |
| Turning frames with a character clearly broken | 1–2 of 20 | about 4 of 20 | 8–9 of 20 |

![Fast camera turn, a bad moment from each model, real frame next to generated frame: LSFG 4 fades the hair and upper body into the rock, 3.1 splits the hair and loses a face, 3.1 Fast splits the hair into a V shape](docs/model-comparison-dev12.png)

These are **bad moments picked from every model**, not typical frames. When LSFG 4 fails it tends to fade or blur things, while the 3.1 models tend to split them in two.

**How to read this:** it's one game on one phone, and other games and phones will differ. Fps, latency and GPU time come from the app's own counter. Its latency covers the app's own processing, not the total time from button press to screen. LSFG 4's share of screen time is low because of *Cleaner motion*, which is on by default and shows its generated frames only briefly. The last row was judged by eye, from 20 evenly spaced frames taken during camera turns.

### Monster Hunter Rise, 40 fps (dev11)

Three recordings of about 30 seconds in Monster Hunter Rise, also on a Galaxy S25, with the same place and settings: game capped at 40 fps, 2×, flow scale 0.50, Shizuku capture, with the **older dev11 build**, before the delay and Cleaner motion changes.

| Average | LSFG 4 | 3.1 Fast | 3.1 |
|---|---|---|---|
| Game's real fps | 39 | 39 | 39 |
| **Total fps** | **63** | **66** | **43** |
| GPU time needed per real frame (about 25 ms available) | 24 ms | 21 ms | 40 ms |
| Latency shown by the app | 42 ms | 40 ms | 61 ms |
| Seconds marked TOO SLOW | 10 of 30 | 8 of 31 | 28 of 30 |
| Turning frames with the character or weapon visibly broken | 0 of 20 | 8 of 20 | 6 of 20 |

![The same view during a fast camera turn: LSFG 4 keeps the character solid, 3.1 Fast smears her weapon, 3.1 breaks up her upper body](docs/compare-2.jpg)

<details>
<summary>Two more comparisons</summary>

![Second view: LSFG 4, 3.1 Fast and 3.1](docs/compare-1.jpg)

![Third view: LSFG 4, 3.1 Fast and 3.1](docs/compare-3.jpg)

</details>

**How to read this:** the game ran at a higher cap here, so don't compare these numbers with the ones above. The fps, GPU time and latency come from the app's own counter, read once per second. The last row was judged by eye, from 20 evenly spaced frames taken during camera turns in each recording. The turns were similar but not identical: LSFG 4 had the slowest turn in the two extra comparisons and the fastest in the one shown first. Regular 3.1 couldn't keep up and skipped real frames, which makes its artifacts worse.

## Why `Lossless.dll` isn't included

There is no `Lossless.dll` here, new or old, and there won't be:

- **It isn't ours to share.** It belongs to the developer of Lossless Scaling and is part of a paid app.
- **An old one wouldn't work for LSFG 4.** The LSFG 4 model first appeared in version 3.3. Older files only contain earlier models.

Please don't ask for the file or post it in Issues. The app reads your copy on your phone and can't upload it, because it has no internet permission.

## Install

1. On your PC, update Lossless Scaling in Steam. Right-click it, then choose **Manage > Browse local files**.
2. Copy `Lossless.dll` to your phone.
3. Install the APK from [Releases](../../releases) and open it.
4. Tap **Add Lossless.dll** and pick the file. Wait until it says the extraction succeeded.
5. Choose your game, connect your controller and press **Start**. When Android asks, share only the game.

For a first try, use LSFG 4, 2× and Medium motion detail, with the game capped at 30 fps. Tap the chicken during a game to change settings or end the session.

## Known issues

- **Ghosting without a controller.** Android only lets taps through an overlay that is partly see-through, so *Touch mode* makes it 80% solid. The live game shows through the rest, and moving things look doubled. Connecting a controller turns Touch mode off, which removes this ghosting. Taps on the game don't work while it's off. With Shizuku or root you can turn on *No ghosting in touch mode* instead, which keeps touch and removes the ghosting. It lifts an Android safety limit during the session, so end the session before you type passwords or pay.
- **Artifacts in fast motion.** Quick camera turns can still blur or break up characters and double on-screen labels, more so at low frame rates. *Fix doubled HUD text* can help with still, bright text.
- **It can be too heavy for the GPU.** If total fps drops below real fps, set Motion detail to 0.25, use 2×, or switch to 3.1 Fast. Heavy games can still cause short slowdowns.
- **Added delay.** The app works on a screen capture, so controls feel slower than without it.
- **Shizuku and banking apps.** Shizuku is optional. It needs Developer options and USB debugging, and some banking and e-wallet apps refuse to open while those are on. If yours does, use Standard capture, or turn Developer options off before you open the bank app. That can stop Shizuku, so you may have to start it again.
- **Fps counter with on-screen controls.** If the camera is completely still, moving an on-screen stick can make the real fps read too high.
- **Few phones tested.** If a phone can't run LSFG 4, the app falls back to LSFG 3.1 and tells you.

## Updates

See [CHANGELOG.md](CHANGELOG.md) for what changed in each build.

## Report a bug

Open an [issue](../../issues/new/choose) with your phone model, the game, your settings and a screenshot with the FPS counter on. **Help > Share the log** in the app creates a log you can attach.

## Build it yourself

You need JDK 17, the Android SDK, NDK 27.0.12077973 and CMake 3.22.1.

```sh
git clone --recurse-submodules <this repository>
cd LSFG-Android-Application
./gradlew :app:assembleDebug -Parm64Only
```

| Folder | Contents |
|---|---|
| [`LSFG-Android-Application`](LSFG-Android-Application/) | The app |
| [`lsfg-vk-android`](lsfg-vk-android/) | The frame generation engine |

The READMEs in those folders come from the original project and may describe older behavior.

## Credits

- [FrankBarretta](https://github.com/FrankBarretta): LSFG-Android, which this fork is built on
- [PancakeTAS and contributors](https://github.com/PancakeTAS/lsfg-vk): lsfg-vk, the original engine
- [Eugenio Segala and contributors](https://github.com/eugeniosegala/MAKO): MAKO, the source of the LSFG 4 compute graph and half-precision conversion
- [DXVK](https://github.com/doitsujin/dxvk), [SPIRV-Tools](https://github.com/KhronosGroup/SPIRV-Tools), [volk](https://github.com/zeux/volk), [pe-parse](https://github.com/trailofbits/pe-parse) and [Shizuku](https://github.com/RikkaApps/Shizuku)
- THS: Lossless Scaling and the LSFG models

Developed and tested by snoozeGG on a Galaxy S25, with most of the code written using Claude, an AI assistant.

## License

The app is under [GPL-3.0](LSFG-Android-Application/LICENSE), the engine is under [MIT](lsfg-vk-android/LICENSE.md), and the top-level files keep the original [MIT license](LICENSE). None of these cover Lossless Scaling.
