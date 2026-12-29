<div align="center">

<img src="docs/logo.svg" width="112" alt="Shell Cam logo">

# Shell Cam

**The Android camera that tells you where to point.**

Tap the pearl, follow the frame, take the best photo in the scene.<br>
Open source, free, fully offline.

### [⬇ Download the APK](https://github.com/matthias-peterlini/Shell-Cam/releases/latest)

[Italiano](README.md)

</div>

| Follow the frame | Locked | Pick a look | Finish it |
| :---: | :---: | :---: | :---: |
| <img src="docs/mira.jpg" width="200" alt="The coach shows the frame to reach"> | <img src="docs/aggancio.jpg" width="200" alt="Framing reached, zoom applied"> | <img src="docs/stili.jpg" width="200" alt="Black and white look, live"> | <img src="docs/modifica.jpg" width="200" alt="Photo with instant frame and date"> |

- 🎯 **Coach** – up to 3 framings per scene, each with the reason behind it
- 💬 **Says what it sees** – "Cup of coffee at the café" – and stays silent when unsure
- 🔭 **Precise zoom** up to 10×, aimed in two steps, focused on the subject
- 👆 **Touch your subject** and the coach composes around it, whatever it is (long press only focuses)
- 🧠 **Optional extra model** ([U²-Net](https://huggingface.co/wasi-master/u2netp-tflite)) for any kind of subject: download it with the browser from
  Settings, then install the file. The app checks it before using it
- 🎨 **AI grading** – recognises the kind of picture (portrait, food, sunset, night…) and grades light, contrast and colour to suit it
- 🎞️ **10 looks** with adjustable strength, live in the viewfinder
- 🖼️ **Frames and date stamp**; the original is always kept untouched
- ⏱️ **Series** of 2 to 20 photos, 1–10 seconds apart
- 📐 Grid, level, flash, zoom, front camera, volume keys as shutter
- 🔒 No account, ads or analytics – the app does not even have Internet permission

Requires Android 8.0+. The interface is in English and Italian. Most phones need the `arm64-v8a` APK.
Shell Cam is young and still needs testing on many phones:
[reports are welcome](https://github.com/matthias-peterlini/Shell-Cam/issues).

## Build

JDK 17+ and Android SDK 36.

```sh
./gradlew :app:assembleDebug
./gradlew :core:test :app:testDebugUnitTest
```

[Apache 2.0](LICENSE) © 2026 Matthias Peterlini. Bundled models by Google MediaPipe (Apache 2.0) and Microsoft TinyCLIP (MIT). Coffee photo by Rachel
Michetti (CC0), rocket photo by SpaceX (CC0). Inspired by the idea of [Pearl Camera](https://pearl.camera/) for iPhone; independent and not affiliated.
