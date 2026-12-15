# MC-Recorder

Lightweight in-game video recorder mod for **Minecraft 26.1.2 (Fabric / Java 25)** powered by FFmpeg.

## Features
- **3-Slot `GpuBuffer` Ring Capture:** Reuses 3 Blaze3D readback buffers and bulk `ByteBuffer` copies with pooled `byte[]` frames—zero per-frame heap allocations.
- **Async FFmpeg Pipeline:** 1 MB buffered pipe, `-tune zerolatency`, configurable encoder thread cap (`encoderThreads`), and `vflip` offloaded to FFmpeg.
- **Hardware & Software Codecs:** `libx264`, `h264_nvenc` (NVIDIA), `h264_vaapi` (Linux AMD/Intel with `/dev/dri/renderD128` + `hwupload`), and `libx265`.
- **In-Game Settings GUI (`F8`):** Change FPS, CRF quality, codec, preset, **Scale (`100%` / `75%` / `50%`)**, container format, FFmpeg path, and HUD overlay.
- **HUD Status Pill:** Cached text rendering for minimal per-frame overhead.
- **Client Commands:** `/mcrecorder start`, `/mcrecorder stop`, `/mcrecorder pause`, `/mcrecorder status`, `/mcrecorder folder`.

## Default Controls
| Key | Action |
| --- | --- |
| `F9` | Start / Stop Recording |
| `F10` | Pause / Resume Recording |
| `F8` | Open MC-Recorder Settings |
