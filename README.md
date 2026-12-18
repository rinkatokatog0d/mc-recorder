# MC-Recorder

Lightweight in-game video recorder mod for **Minecraft 26.1.2 (Fabric / Java 25)** powered by FFmpeg.

## Features
- **3-Slot `GpuBuffer` Ring + Direct Off-Heap `ByteBuffer` Pool:** Reuses 3 Blaze3D readback buffers and copies directly into pooled off-heap `ByteBuffer`s (`ByteBuffer.allocateDirect`)—zero per-frame heap allocations and zero GC stalls.
- **Direct NIO Channel Encoding:** Pipes frames straight into FFmpeg via `WritableByteChannel` on a lowered-priority background thread (`NORM_PRIORITY - 1`) with `-thread_queue_size 64`.
- **Low-Latency x264 & GPU Encoding:** Uses `-tune zerolatency` + `rc-lookahead=0:sync-lookahead=0:bframes=0:ref=1` on `libx264`, plus `h264_nvenc` (NVIDIA), `h264_vaapi` (Linux AMD/Intel via `/dev/dri/renderD128` + `hwupload`), and `libx265`.
- **In-Game Settings GUI (`F8`):** Change FPS, CRF quality, codec, preset, **Scale (`100%` / `75%` / `50%`)**, container format, FFmpeg path, and HUD overlay.
- **Zero-Allocation HUD Status Pill:** Cached timer/frame text rendering.
- **Client Commands:** `/mcrecorder start`, `/mcrecorder stop`, `/mcrecorder pause`, `/mcrecorder status`, `/mcrecorder folder`.

## Default Controls
| Key | Action |
| --- | --- |
| `F9` | Start / Stop Recording |
| `F10` | Pause / Resume Recording |
| `F8` | Open MC-Recorder Settings |
