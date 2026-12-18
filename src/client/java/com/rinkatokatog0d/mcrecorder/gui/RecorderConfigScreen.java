package com.rinkatokatog0d.mcrecorder.gui;

import com.rinkatokatog0d.mcrecorder.McRecorderClient;
import com.rinkatokatog0d.mcrecorder.config.RecorderConfig;
import com.rinkatokatog0d.mcrecorder.util.FfmpegLocator;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class RecorderConfigScreen extends Screen {
    private static final List<Integer> FPS_OPTIONS = List.of(30, 60, 90, 120);
    private static final List<String> CODEC_OPTIONS = List.of("libx264", "h264_nvenc", "h264_vaapi", "libx265");
    private static final List<String> PRESET_OPTIONS = List.of("ultrafast", "superfast", "veryfast", "fast", "medium");
    private static final List<Integer> CRF_OPTIONS = List.of(14, 16, 18, 20, 23, 26);
    private static final List<Integer> SCALE_OPTIONS = List.of(100, 75, 50);
    private static final List<String> CONTAINER_OPTIONS = List.of("mp4", "mkv");
    private static final List<Integer> THREAD_OPTIONS = List.of(0, 1, 2, 4, 6, 8);
    private static final List<Integer> QUEUE_OPTIONS = List.of(4, 8, 12, 16, 24, 32);
    private static final List<Integer> REPLAY_OPTIONS = List.of(0, 15, 30, 60);

    private final Screen parent;
    private final RecorderConfig config;

    private EditBox ffmpegPathField;
    private EditBox outputFolderField;
    private boolean ffmpegAvailable;
    private int ffmpegLabelY;
    private int folderLabelY;

    public RecorderConfigScreen(Screen parent) {
        super(Component.translatable("screen.mc-recorder.settings.title"));
        this.parent = parent;
        this.config = McRecorderClient.getConfig();
    }

    @Override
    protected void init() {
        this.ffmpegAvailable = FfmpegLocator.resolveExecutable(config.ffmpegPath) != null;

        int centerX = this.width / 2;
        int leftCol = centerX - 155;
        int rightCol = centerX + 5;
        int y = 24;
        int rowStep = 22;

        // Row 1: FPS & Quality
        this.addRenderableWidget(CycleButton.<Integer>builder(v -> Component.literal(v + " FPS"), FPS_OPTIONS.contains(config.targetFps) ? config.targetFps : 60)
            .withValues(FPS_OPTIONS)
            .create(leftCol, y, 150, 20, Component.literal("Framerate"), (btn, val) -> config.targetFps = val));

        this.addRenderableWidget(CycleButton.<Integer>builder(v -> Component.literal("CRF " + v), CRF_OPTIONS.contains(config.crf) ? config.crf : 20)
            .withValues(CRF_OPTIONS)
            .create(rightCol, y, 150, 20, Component.literal("Quality"), (btn, val) -> config.crf = val));
        y += rowStep;

        // Row 2: Codec & Preset
        this.addRenderableWidget(CycleButton.<String>builder(Component::literal, CODEC_OPTIONS.contains(config.codec) ? config.codec : "libx264")
            .withValues(CODEC_OPTIONS)
            .create(leftCol, y, 150, 20, Component.literal("Codec"), (btn, val) -> config.codec = val));

        this.addRenderableWidget(CycleButton.<String>builder(Component::literal, PRESET_OPTIONS.contains(config.preset) ? config.preset : "ultrafast")
            .withValues(PRESET_OPTIONS)
            .create(rightCol, y, 150, 20, Component.literal("Preset"), (btn, val) -> config.preset = val));
        y += rowStep;

        // Row 3: Scale & Format
        this.addRenderableWidget(CycleButton.<Integer>builder(v -> Component.literal(v + "%"), SCALE_OPTIONS.contains(config.captureScalePercent) ? config.captureScalePercent : 100)
            .withValues(SCALE_OPTIONS)
            .create(leftCol, y, 150, 20, Component.literal("Scale"), (btn, val) -> config.captureScalePercent = val));

        this.addRenderableWidget(CycleButton.<String>builder(s -> Component.literal(s.toUpperCase()), CONTAINER_OPTIONS.contains(config.container) ? config.container : "mp4")
            .withValues(CONTAINER_OPTIONS)
            .create(rightCol, y, 150, 20, Component.literal("Format"), (btn, val) -> config.container = val));
        y += rowStep;

        // Row 4: Encoder Threads & Max Queue
        this.addRenderableWidget(CycleButton.<Integer>builder(v -> Component.literal(v == 0 ? "Auto" : String.valueOf(v)), THREAD_OPTIONS.contains(config.encoderThreads) ? config.encoderThreads : 2)
            .withValues(THREAD_OPTIONS)
            .create(leftCol, y, 150, 20, Component.literal("Threads"), (btn, val) -> config.encoderThreads = val));

        this.addRenderableWidget(CycleButton.<Integer>builder(v -> Component.literal(v + " frames"), QUEUE_OPTIONS.contains(config.maxQueuedFrames) ? config.maxQueuedFrames : 12)
            .withValues(QUEUE_OPTIONS)
            .create(rightCol, y, 150, 20, Component.literal("Queue"), (btn, val) -> config.maxQueuedFrames = val));
        y += rowStep;

        // Row 5: Audio toggles
        this.addRenderableWidget(CycleButton.onOffBuilder(config.recordAudio)
            .create(leftCol, y, 150, 20, Component.literal("Game Audio"), (btn, val) -> config.recordAudio = val));

        this.addRenderableWidget(CycleButton.onOffBuilder(config.recordMic)
            .create(rightCol, y, 150, 20, Component.literal("Mic Audio"), (btn, val) -> config.recordMic = val));
        y += rowStep;

        // Row 6: HUD & Dropped frame counter
        this.addRenderableWidget(CycleButton.onOffBuilder(config.showHudOverlay)
            .create(leftCol, y, 150, 20, Component.literal("HUD Overlay"), (btn, val) -> config.showHudOverlay = val));

        this.addRenderableWidget(CycleButton.onOffBuilder(config.showDroppedFrames)
            .create(rightCol, y, 150, 20, Component.literal("Dropped HUD"), (btn, val) -> config.showDroppedFrames = val));
        y += rowStep;

        // Row 7: Replay buffer length & Replay control
        this.addRenderableWidget(CycleButton.<Integer>builder(v -> Component.literal(v == 0 ? "OFF" : v + "s"), REPLAY_OPTIONS.contains(config.replayBufferSeconds) ? config.replayBufferSeconds : 30)
            .withValues(REPLAY_OPTIONS)
            .create(leftCol, y, 150, 20, Component.literal("Replay"), (btn, val) -> config.replayBufferSeconds = val));

        boolean replayActive = McRecorderClient.getVideoRecorder().isReplayMode();
        this.addRenderableWidget(Button.builder(
            Component.literal(replayActive ? "Save Clip (F7)" : "Start Replay"),
            btn -> {
                applyTextFields();
                config.save();
                if (McRecorderClient.getVideoRecorder().isReplayMode()) {
                    McRecorderClient.saveReplayClip(this.minecraft);
                } else {
                    McRecorderClient.toggleReplay(this.minecraft);
                }
                this.onClose();
            }
        ).bounds(rightCol, y, 150, 20).build());
        y += rowStep + 12;

        // FFmpeg Path
        this.ffmpegLabelY = y - 10;
        this.ffmpegPathField = new EditBox(this.font, leftCol, y, 310, 18, Component.literal("FFmpeg Path"));
        this.ffmpegPathField.setMaxLength(256);
        this.ffmpegPathField.setValue(config.ffmpegPath);
        this.addRenderableWidget(this.ffmpegPathField);
        y += rowStep + 10;

        // Output Folder
        this.folderLabelY = y - 10;
        this.outputFolderField = new EditBox(this.font, leftCol, y, 310, 18, Component.literal("Output Folder"));
        this.outputFolderField.setMaxLength(256);
        this.outputFolderField.setValue(config.outputFolder);
        this.addRenderableWidget(this.outputFolderField);
        y += rowStep + 2;

        boolean active = McRecorderClient.getVideoRecorder().isActive();
        this.addRenderableWidget(Button.builder(
            Component.literal(active ? "Stop Recording" : "Start Recording"),
            btn -> {
                applyTextFields();
                config.save();
                McRecorderClient.toggleRecording(this.minecraft);
                this.onClose();
            }
        ).bounds(leftCol, y, 150, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("Open Recordings Folder"),
            btn -> {
                applyTextFields();
                Path dir = config.resolveOutputDirectory();
                try {
                    Files.createDirectories(dir);
                    Util.getPlatform().openPath(dir);
                } catch (IOException e) {
                    McRecorderClient.LOGGER.error("Failed to open recordings folder", e);
                }
            }
        ).bounds(rightCol, y, 150, 20).build());

        this.addRenderableWidget(Button.builder(
            Component.literal("Save & Close"),
            btn -> {
                applyTextFields();
                config.save();
                this.onClose();
            }
        ).bounds(centerX - 100, this.height - 24, 200, 20).build());
    }

    private void applyTextFields() {
        if (this.ffmpegPathField != null) {
            config.ffmpegPath = this.ffmpegPathField.getValue().trim();
        }
        if (this.outputFolderField != null) {
            config.outputFolder = this.outputFolderField.getValue().trim();
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        int centerX = this.width / 2;
        int leftCol = centerX - 155;

        graphics.centeredText(this.font, this.title, centerX, 8, 0xFFFFFFFF);

        String ffmpegStatus = ffmpegAvailable ? "§aFFmpeg detected" : "§cFFmpeg not found in PATH";
        graphics.text(this.font, "FFmpeg Executable (" + ffmpegStatus + "§r):", leftCol, ffmpegLabelY, 0xFFD0D0D8, false);
        graphics.text(this.font, "Recordings Output Folder:", leftCol, folderLabelY, 0xFFD0D0D8, false);
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }
}
