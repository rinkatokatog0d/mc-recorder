package com.rinkatokatog0d.mcrecorder.capture;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.rinkatokatog0d.mcrecorder.McRecorderClient;
import com.rinkatokatog0d.mcrecorder.config.RecorderConfig;
import net.minecraft.client.Minecraft;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

public final class FramebufferCapturer {
    private final VideoRecorder recorder;
    private final RecorderConfig config;
    private final AtomicBoolean captureInFlight = new AtomicBoolean(false);

    private GpuBuffer readbackBuffer;
    private int readbackBufferSize;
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
            release();
            String saved = recorder.stop();
            McRecorderClient.notifyPlayer(client,
                "§e[MC-Recorder]§r Window resized — stopped and saved recording: §f" + saved);
            return;
        }

        GpuTexture colorTexture = target.getColorTexture();
        if (colorTexture == null) {
            captureInFlight.set(false);
            return;
        }

        int requiredBytes = width * height * 4;
        ensureBuffer(requiredBytes);

        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        GpuBuffer buf = this.readbackBuffer;
        encoder.copyTextureToBuffer(colorTexture, buf, 0, () -> {
            try {
                if (!recorder.isRecording() || buf.isClosed()) {
                    return;
                }
                byte[] frameBytes = recorder.borrowFrameBuffer(requiredBytes);
                if (frameBytes == null) {
                    return;
                }
                try (GpuBuffer.MappedView view = RenderSystem.getDevice()
                    .createCommandEncoder()
                    .mapBuffer(buf, true, false)) {
                    ByteBuffer data = view.data();
                    data.position(0);
                    data.get(frameBytes, 0, requiredBytes);
                }
                recorder.offerFrame(frameBytes);
            } finally {
                captureInFlight.set(false);
            }
        }, 0);
    }

    private void ensureBuffer(int requiredBytes) {
        if (readbackBuffer == null || readbackBuffer.isClosed() || readbackBufferSize != requiredBytes) {
            release();
            readbackBuffer = RenderSystem.getDevice().createBuffer(
                () -> "MC-Recorder Readback",
                GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST,
                requiredBytes
            );
            readbackBufferSize = requiredBytes;
        }
    }

    public void release() {
        if (readbackBuffer != null) {
            if (!readbackBuffer.isClosed()) {
                readbackBuffer.close();
            }
            readbackBuffer = null;
            readbackBufferSize = 0;
        }
    }
}
