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
    private static final int RING_SIZE = 3;

    private final VideoRecorder recorder;
    private final RecorderConfig config;
    private final GpuBuffer[] readbackRing = new GpuBuffer[RING_SIZE];
    private final AtomicBoolean[] slotInFlight = new AtomicBoolean[RING_SIZE];

    private int ringIndex = 0;
    private int ringBufferSize = 0;
    private long nextCaptureNanos;

    public FramebufferCapturer(VideoRecorder recorder, RecorderConfig config) {
        this.recorder = recorder;
        this.config = config;
        for (int i = 0; i < RING_SIZE; i++) {
            this.slotInFlight[i] = new AtomicBoolean(false);
        }
    }

    public void resetPacing() {
        this.nextCaptureNanos = System.nanoTime();
        this.ringIndex = 0;
        for (AtomicBoolean flag : slotInFlight) {
            flag.set(false);
        }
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

        int slot = ringIndex;
        if (!slotInFlight[slot].compareAndSet(false, true)) {
            return;
        }
        ringIndex = (slot + 1) % RING_SIZE;
        nextCaptureNanos = Math.max(now, nextCaptureNanos + frameIntervalNanos);

        RenderTarget target = client.getMainRenderTarget();
        if (target == null) {
            slotInFlight[slot].set(false);
            return;
        }

        int width = target.width;
        int height = target.height;

        if (width != recorder.getCaptureWidth() || height != recorder.getCaptureHeight()) {
            slotInFlight[slot].set(false);
            release();
            String saved = recorder.stop();
            McRecorderClient.notifyPlayer(client,
                "§e[MC-Recorder]§r Window resized — stopped and saved recording: §f" + saved);
            return;
        }

        GpuTexture colorTexture = target.getColorTexture();
        if (colorTexture == null) {
            slotInFlight[slot].set(false);
            return;
        }

        int requiredBytes = width * height * 4;
        ensureRingBuffers(requiredBytes);

        GpuBuffer buf = readbackRing[slot];
        CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.copyTextureToBuffer(colorTexture, buf, 0, () -> {
            try {
                if (!recorder.isRecording() || buf.isClosed()) {
                    return;
                }
                ByteBuffer frameBuffer = recorder.borrowFrameBuffer(requiredBytes);
                if (frameBuffer == null) {
                    return;
                }
                try (GpuBuffer.MappedView view = RenderSystem.getDevice()
                    .createCommandEncoder()
                    .mapBuffer(buf, true, false)) {
                    ByteBuffer data = view.data();
                    data.position(0).limit(requiredBytes);
                    // Direct-to-direct native memcpy (zero heap allocation)
                    frameBuffer.put(data);
                }
                recorder.offerFrame(frameBuffer);
            } finally {
                slotInFlight[slot].set(false);
            }
        }, 0);
    }

    private void ensureRingBuffers(int requiredBytes) {
        if (ringBufferSize == requiredBytes && readbackRing[0] != null && !readbackRing[0].isClosed()) {
            return;
        }
        release();
        var device = RenderSystem.getDevice();
        for (int i = 0; i < RING_SIZE; i++) {
            final int slotNum = i;
            readbackRing[i] = device.createBuffer(
                () -> "MC-Recorder Readback #" + slotNum,
                GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST,
                requiredBytes
            );
        }
        ringBufferSize = requiredBytes;
    }

    public void release() {
        for (int i = 0; i < RING_SIZE; i++) {
            if (readbackRing[i] != null) {
                if (!readbackRing[i].isClosed()) {
                    readbackRing[i].close();
                }
                readbackRing[i] = null;
            }
            slotInFlight[i].set(false);
        }
        ringBufferSize = 0;
    }
}
