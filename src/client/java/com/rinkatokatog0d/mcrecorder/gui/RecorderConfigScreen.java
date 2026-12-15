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

    private final Screen parent;
    private final RecorderConfig config;

    private EditBox ffmpegPathField;
    private EditBox outputFolderField;
    private boolean ffmpegAvailable;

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
        int y = 34;
        int rowStep = 24;

        this.addRenderableWidget(CycleButton.<Integer>builder(v -> Component.literal(v + " FPS"), FPS_OPTIONS.contains(config.targetFps) ? config.targetFps : 60)
            .withValues(FPS_OPTIONS)
            .create(leftCol, y, 150, 20, Component.literal("Framerate"), (btn, val) -> config.targetFps = val));

        this.addRenderableWidget(CycleButton.<Integer>builder(v -> Component.literal("CRF " + v), CRF_OPTIONS.contains(config.crf) ? config.crf : 20)
            .withValues(CRF_OPTIONS)
            .create(rightCol, y, 150, 20, Component.literal("Quality"), (btn, val) -> config.crf = val));

        y += rowStep;

        this.addRenderableWidget(CycleButton.<String>builder(Component::literal, CODEC_OPTIONS.contains(config.codec) ? config.codec : "libx264")
            .withValues(CODEC_OPTIONS)
            .create(leftCol, y, 150, 20, Component.literal("Codec"), (btn, val) -> config.codec = val));

        this.addRenderableWidget(CycleButton.<String>builder(Component::literal, PRESET_OPTIONS.contains(config.preset) ? config.preset : "ultrafast")
            .withValues(PRESET_OPTIONS)
            .create(rightCol, y, 150, 20, Component.literal("Preset"), (btn, val) -> config.preset = val));

        y += rowStep;

        this.addRenderableWidget(CycleButton.<Integer>builder(v -> Component.literal(v + "%"), SCALE_OPTIONS.contains(config.captureScalePercent) ? config.captureScalePercent : 100)
            .withValues(SCALE_OPTIONS)
            .create(leftCol, y, 150, 20, Component.literal("Scale"), (btn, val) -> config.captureScalePercent = val));

        this.addRenderableWidget(CycleButton.<String>builder(s -> Component.literal(s.toUpperCase()), CONTAINER_OPTIONS.contains(config.container) ? config.container : "mp4")
            .withValues(CONTAINER_OPTIONS)
            .create(rightCol, y, 150, 20, Component.literal("Format"), (btn, val) -> config.container = val));

        y += rowStep;

        this.addRenderableWidget(CycleButton.onOffBuilder(config.showHudOverlay)
            .create(leftCol, y, 310, 20, Component.literal("HUD Overlay"), (btn, val) -> config.showHudOverlay = val));

        y += rowStep + 14;

        this.ffmpegPathField = new EditBox(this.font, leftCol, y, 310, 20, Component.literal("FFmpeg Path"));
        this.ffmpegPathField.setMaxLength(256);
        this.ffmpegPathField.setValue(config.ffmpegPath);
        this.addRenderableWidget(this.ffmpegPathField);

        y += rowStep + 14;

        this.outputFolderField = new EditBox(this.font, leftCol, y, 310, 20, Component.literal("Output Folder"));
        this.outputFolderField.setMaxLength(256);
        this.outputFolderField.setValue(config.outputFolder);
        this.addRenderableWidget(this.outputFolderField);

        y += rowStep + 8;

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
        ).bounds(centerX - 100, this.height - 28, 200, 20).build());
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

        graphics.centeredText(this.font, this.title, centerX, 12, 0xFFFFFFFF);

        String ffmpegStatus = ffmpegAvailable ? "§aFFmpeg detected" : "§cFFmpeg not found in PATH";
        graphics.text(this.font, "FFmpeg Executable (" + ffmpegStatus + "§r):", leftCol, 132, 0xFFD0D0D8, false);
        graphics.text(this.font, "Recordings Output Folder:", leftCol, 170, 0xFFD0D0D8, false);
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }
}
