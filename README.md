<div align="center">

<img src="docs/logo.svg" width="112" alt="Shell Cam logo">

# Shell Cam

**The Android camera that tells you where to point.**

Tap the pearl, follow the frame, take the best photo in the scene.<br>
Open source, free, fully offline.

[![Release](https://img.shields.io/github/v/release/matthias-peterlini/Shell-Cam?color=F3C9B5&label=release)](https://github.com/matthias-peterlini/Shell-Cam/releases/latest)
[![Build](https://github.com/matthias-peterlini/Shell-Cam/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/matthias-peterlini/Shell-Cam/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)
![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)

### [⬇ Download the APK](https://github.com/matthias-peterlini/Shell-Cam/releases/latest)

</div>

| Follow the frame | Locked! | Pick a look | Finish it |
| :---: | :---: | :---: | :---: |
| <img src="docs/aim.jpg" width="200" alt="The coach shows the frame to reach and which way to move"> | <img src="docs/locked.jpg" width="200" alt="Framing reached, zoom applied"> | <img src="docs/looks.jpg" width="200" alt="AI grading, live in the viewfinder"> | <img src="docs/edit.jpg" width="200" alt="Photo with instant frame and date"> |

<div align="center">

**AI grading: before and after**

<img src="docs/grading.jpg" width="720" alt="Two photos before and after AI grading">

</div>

## How to use it

1. **Tap the pearl.** Shell Cam looks at the scene and picks the best framing.
2. **Bring the dot into the circle.** The frame sticks to the scene while you move the phone.
3. **Shoot.** Once you are aligned, the phone vibrates and glides in by itself. It can take the photo too, if you like.
4. **Enjoy.** It backs out, opens the photo and you watch the grade being painted on.

Want to decide yourself? **Tap the subject** in the viewfinder: the coach composes around it, whatever it is.
Not convinced? *Another idea* suggests a different framing. Press and hold to focus only.

## Features

- 🎯 **Coach** – up to 3 ideas per scene: classic, close-up or a subject with room to breathe, each with the reason behind it
- 🔭 **Precise zoom** – for distant subjects it takes you closer in two steps, up to 10×, and focuses on the subject
- 💬 **Says what it sees** – "Cup of coffee at the café", "Goat in the forest". When unsure, it stays silent
- 👆 **Tap the subject** – a flower, a statue, a teaspoon: you choose what to compose around
- 🧠 **Extra model** – optional, to recognise any subject better
- 🎨 **AI grading** – the app does the colour grading: it recognises the kind of photo (portrait, food, sunset, night…) and adjusts
  light, contrast and colour, going easy on skin tones
- 🎞️ **10 looks** – adjustable strength, live before you shoot
- 🖼️ **Frames and date** – white, dark, instant
- ♻️ **Untouched original** – change look and frame whenever you want
- ⏱️ **Series** – 2 to 20 photos, one every 1–10 seconds
- 📐 **Grid and level**, flash, zoom, front camera, volume keys as shutter
- 🔒 **Real privacy** – no account, ads or analytics. The app does not even have permission to use the Internet

The interface is in English, and in Italian on phones set to Italian.

## Install

Download the right file from the [release page](https://github.com/matthias-peterlini/Shell-Cam/releases/latest),
open it on your phone and allow installation from that source.

| File | For |
| --- | --- |
| `arm64-v8a` | Almost all recent phones |
| `armeabi-v7a` | Older 32-bit phones |
| `universal` | If you don't know which to pick (larger) |

> [!NOTE]
> Shell Cam is young: the engine and the interface have automated tests, but the app still needs trying on many different phones.
> If something is wrong, [open an issue](https://github.com/matthias-peterlini/Shell-Cam/issues) and mention your phone model.

## Extra model

Out of the box the app recognises faces, people, animals and the most common objects. For everything else you can install a model
that finds the main subject of any scene:

1. In **Settings**, under the extra subject model, tap *Download*: your browser fetches the file, because Shell Cam does not use the Internet.
2. Back in the app, tap *Install from file* and pick the file. Shell Cam tests it and turns it on only if it works.

| Model | Size | When |
| --- | --- | --- |
| [U²-Net small](https://huggingface.co/wasi-master/u2netp-tflite) | 4.6 MB | Recommended |
| [U²-Net full](https://huggingface.co/litert-community/U-2-Net) | 88 MB | More accurate but slower, for powerful phones |

Other `.tflite` *salient object detection* models work too: one `float32` RGB image in (ImageNet normalisation, 64 to 1024 pixels
per side) and a subject map of the same size out.

## How it works

```mermaid
flowchart LR
    A[Camera frame] --> B[Faces, people,<br>animals, food, objects]
    A --> C[Map of what<br>catches the eye]
    B --> D[Hundreds of<br>scored framings]
    C --> D
    D --> E[Frame locked<br>to the scene]
    E --> F[Zoom and shoot]
```

- **Detection** – BlazeFace and EfficientDet-Lite0 run on the phone through MediaPipe. A classic saliency map covers the scenes
  the models don't know. When you tap the subject, MagicTouch finds its outline.
- **Composition** – every framing gets a score: rule of thirds, headroom, subject size, cut-off subjects, distractions at the
  edges, excessive zoom.
- **Description** – TinyCLIP compares the picture with about 290 subjects and 60 places from a hand-written list. To add words, edit
  [`tools/subjects.tsv`](tools/subjects.tsv) or [`tools/scenes.tsv`](tools/scenes.tsv) and run
  [`tools/build_describer.py`](tools/build_describer.py) again.
- **AI grading** – the same model picks one of 9 kinds of photo ([`tools/moods.tsv`](tools/moods.tsv)); exposure, contrast and
  colour cast are measured on each photo. The result is a tailor-made 3D colour table, previewed live in the viewfinder.
- **Aiming** – every frame is compared with the one analysed at the start, so the target does not drift.

## Build

You need JDK 17 or later and Android SDK 36.

```sh
git clone https://github.com/matthias-peterlini/Shell-Cam.git
cd Shell-Cam
./gradlew :app:assembleDebug                      # APK in app/build/outputs/apk/debug
./gradlew :core:test :app:testDebugUnitTest       # tests
```

| Module | Contents |
| --- | --- |
| [`core`](core) | Engine in pure Kotlin, no Android: composition, tracking, looks, grading |
| [`app`](app) | Android app: CameraX, MediaPipe, Jetpack Compose |

To sign the release, create `keystore.properties` with `storeFile`, `alias` and `password`: Git already ignores it.

To publish a version, raise `versionCode` and `versionName`, write its notes in [`docs/releases`](docs/releases) and start the
[Release workflow](.github/workflows/release.yml): it tests, builds, signs and publishes.

## Next steps

- [ ] Coach with the phone held horizontally too
- [ ] A trained aesthetic model instead of rules alone
- [ ] A steady frame even when the phone turns a lot

Ideas and pull requests are welcome.

## License and credits

[Apache 2.0](LICENSE) © 2026 Matthias Peterlini. The models in `app/src/main/assets` are by Google MediaPipe (Apache 2.0).
Descriptions and AI grading use Microsoft's [TinyCLIP](https://huggingface.co/wkcn/TinyCLIP-ViT-8M-16-Text-3M-YFCC15M) (MIT).
U²-Net, a separate download, is by Xuebin Qin and others (Apache 2.0). Coffee photo by Rachel Michetti (CC0), rocket photo by SpaceX (CC0).

Inspired by the idea of [Pearl Camera](https://pearl.camera/) for iPhone. An independent project, not affiliated, sharing no code or
artwork.
