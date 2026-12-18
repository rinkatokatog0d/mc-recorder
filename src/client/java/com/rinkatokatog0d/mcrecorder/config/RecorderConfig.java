package com.rinkatokatog0d.mcrecorder.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.rinkatokatog0d.mcrecorder.McRecorderClient;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

public final class RecorderConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance()
        .getConfigDir()
        .resolve("mc-recorder.json");

    public int targetFps = 60;
    public int crf = 20;
    public int captureScalePercent = 100;
    public int encoderThreads = 2;
    public int maxQueuedFrames = 12;
    public String codec = "libx264";
    public String preset = "ultrafast";
    public String container = "mp4";
    public String ffmpegPath = "ffmpeg";
    public String outputFolder = "recordings";

    // HUD options
    public boolean showHudOverlay = true;
    public boolean showDroppedFrames = true;

    // Audio options (PulseAudio/PipeWire on Linux, dshow on Windows)
    public boolean recordAudio = false;
    public boolean recordMic = false;
    public String audioDevice = "default";
    public String micDevice = "default";

    // Instant replay buffer (rolling MPEG-TS segments on disk)
    public int replayBufferSeconds = 30;

    public static RecorderConfig load() {
        if (Files.exists(CONFIG_PATH)) {
            try (Reader reader = Files.newBufferedReader(CONFIG_PATH)) {
                RecorderConfig loaded = GSON.fromJson(reader, RecorderConfig.class);
                if (loaded != null) {
                    loaded.validate();
                    return loaded;
                }
            } catch (Exception e) {
                McRecorderClient.LOGGER.warn("Failed to read mc-recorder.json, using defaults", e);
            }
        }
        RecorderConfig defaults = new RecorderConfig();
        defaults.save();
        return defaults;
    }

    public void save() {
        validate();
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            try (Writer writer = Files.newBufferedWriter(CONFIG_PATH)) {
                GSON.toJson(this, writer);
            }
        } catch (IOException e) {
            McRecorderClient.LOGGER.error("Failed to save mc-recorder.json", e);
        }
    }

    public void validate() {
        if (targetFps < 15) targetFps = 15;
        if (targetFps > 240) targetFps = 240;
        if (crf < 10) crf = 10;
        if (crf > 35) crf = 35;
        if (captureScalePercent != 100 && captureScalePercent != 75 && captureScalePercent != 50) {
            captureScalePercent = 100;
        }
        if (encoderThreads < 0) encoderThreads = 0;
        if (encoderThreads > 16) encoderThreads = 16;
        if (maxQueuedFrames < 2) maxQueuedFrames = 2;
        if (maxQueuedFrames > 60) maxQueuedFrames = 60;
        if (replayBufferSeconds < 0) replayBufferSeconds = 0;
        if (replayBufferSeconds > 120) replayBufferSeconds = 120;
        if (codec == null || codec.isBlank()) codec = "libx264";
        if (preset == null || preset.isBlank()) preset = "ultrafast";
        if (container == null || container.isBlank()) container = "mp4";
        if (ffmpegPath == null || ffmpegPath.isBlank()) ffmpegPath = "ffmpeg";
        if (outputFolder == null || outputFolder.isBlank()) outputFolder = "recordings";
        if (audioDevice == null || audioDevice.isBlank()) audioDevice = "default";
        if (micDevice == null || micDevice.isBlank()) micDevice = "default";
    }

    public Path resolveOutputDirectory() {
        Path configured = Path.of(outputFolder);
        if (configured.isAbsolute()) {
            return configured;
        }
        return FabricLoader.getInstance().getGameDir().resolve(configured);
    }
}
