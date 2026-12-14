package com.rinkatokatog0d.mcrecorder.capture;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.rinkatokatog0d.mcrecorder.McRecorderClient;
import com.rinkatokatog0d.mcrecorder.config.RecorderConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import java.util.concurrent.atomic.AtomicBoolean;

public final class FramebufferCapturer {
    private final VideoRecorder recorder;
    private final RecorderConfig config;
    private final AtomicBoolean captureInFlight = new AtomicBoolean(false);

    private long nextCaptureNanos;

    public FramebufferCapturer(VideoRecorder recorder, RecorderConfig config) {
        this.recorder = recorder;
        this.config = config;
    }

    public void resetPacing() {
        this.nextCaptureNanos = System.nanoTime();
        this.captureInFlight.set(false);
    }

    public void captureIfDue(Minecraft client) {
        if (!recorder.isRecording() || client == null) {
            return;
        }

        long now = System.nanoTime();
        long frameIntervalNanos = 1_000_000_000L / Math.max(1, config.targetFps);
        if (now < nextCaptureNanos) {
            return;
        }

        if (!captureInFlight.compareAndSet(false, true)) {
            return;
        }

        nextCaptureNanos = Math.max(now, nextCaptureNanos + frameIntervalNanos);

        RenderTarget target = client.getMainRenderTarget();
        if (target == null) {
            captureInFlight.set(false);
            return;
        }

        int width = target.width;
        int height = target.height;

        if (width != recorder.getCaptureWidth() || height != recorder.getCaptureHeight()) {
            captureInFlight.set(false);
            String saved = recorder.stop();
            McRecorderClient.notifyPlayer(client,
                "§e[MC-Recorder]§r Window resized — stopped and saved recording: §f" + saved);
            return;
        }

        Screenshot.takeScreenshot(target, image -> {
            try (NativeImage nativeImage = image) {
                if (!recorder.isRecording()) {
                    return;
                }
                int w = nativeImage.getWidth();
                int h = nativeImage.getHeight();
                if (w != recorder.getCaptureWidth() || h != recorder.getCaptureHeight()) {
                    return;
                }
                byte[] rgba = new byte[w * h * 4];
                int idx = 0;
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int argb = nativeImage.getPixel(x, y);
                        rgba[idx++] = (byte) ((argb >> 16) & 0xFF);
                        rgba[idx++] = (byte) ((argb >> 8) & 0xFF);
                        rgba[idx++] = (byte) (argb & 0xFF);
                        rgba[idx++] = (byte) ((argb >>> 24) & 0xFF);
                    }
                }
                recorder.offerFrame(rgba);
            } finally {
                captureInFlight.set(false);
            }
        });
    }
}
