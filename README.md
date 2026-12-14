# MC-Recorder

Lightweight in-game video recorder mod for **Minecraft 26.1.2 (Fabric / Java 25)** powered by FFmpeg.

## Features
- **Blaze3D Framebuffer Capture:** Captures rendered frames via Minecraft 26.1's `Screenshot.takeScreenshot` Blaze3D pipeline after `GameRenderer#render` with FPS pacing.
- **Async FFmpeg Encoding Pipeline:** Pipes raw RGBA frames on a dedicated background thread with a bounded queue so recording doesn't stall gameplay.
- **Hardware & Software Codecs:** Supports `libx264`, `h264_nvenc` (NVIDIA), `h264_vaapi` (Linux AMD/Intel), and `libx265` in `.mp4` (with `+faststart`) or `.mkv`.
- **In-Game Settings GUI (`F8`):** Change FPS, CRF quality, codec, preset, container format, FFmpeg path, and HUD overlay without restarting.
- **HUD Status Pill:** Minimal pulsing `REC` / `PAUSED` badge registered via `HudElementRegistry`.
- **Client Commands:** `/mcrecorder start`, `/mcrecorder stop`, `/mcrecorder pause`, `/mcrecorder status`, `/mcrecorder folder`.
- **GitHub Actions CI:** Automatically compiles with JDK 25 and uploads the mod JAR on every push and creates GitHub Releases on `v*` tags.

## Requirements
- **Minecraft:** 26.1.2
- **Mod Loader:** Fabric Loader `>=0.20.1` + Fabric API (`0.155.5+26.1.2`)
- **Java:** JDK 25
- **FFmpeg:** Installed in `PATH` (or configured via `F8` -> FFmpeg Executable)
  - Linux (Mint/Ubuntu): `sudo apt install ffmpeg`
  - Windows: `winget install Gyan.FFmpeg`

## Default Controls
| Key | Action |
| --- | --- |
| `F9` | Start / Stop Recording |
| `F10` | Pause / Resume Recording |
| `F8` | Open MC-Recorder Settings |

## Building Locally
```bash
chmod +x ./gradlew
./gradlew build
```
The compiled mod JAR will be in `build/libs/mc-recorder-1.0.0.jar`.

## Pushing to GitHub
```bash
./push-to-github.sh
```
Or manually:
```bash
git init -b main
git add .
git commit -m "Initial commit: MC-Recorder Fabric 26.1.2 (Java 25) mod"
git remote add origin https://github.com/rinkatokatog0d/mc-recorder.git
git push -u origin main
```
