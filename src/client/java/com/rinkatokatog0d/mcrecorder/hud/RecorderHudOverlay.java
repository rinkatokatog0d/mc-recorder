package com.rinkatokatog0d.mcrecorder.hud;

import com.rinkatokatog0d.mcrecorder.McRecorderClient;
import com.rinkatokatog0d.mcrecorder.capture.VideoRecorder;
import net.minecraft.util.Util;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

public final class RecorderHudOverlay {
    private RecorderHudOverlay() {
    }

    public static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        var config = McRecorderClient.getConfig();
        var recorder = McRecorderClient.getVideoRecorder();
        if (config == null || !config.showHudOverlay || recorder == null || !recorder.isActive()) {
            return;
        }

        Minecraft client = Minecraft.getInstance();
        if (client.options.hideGui) {
            return;
        }

        long elapsed = recorder.getElapsedSeconds();
        long hours = elapsed / 3600;
        long minutes = (elapsed % 3600) / 60;
        long seconds = elapsed % 60;
        String timer = String.format("%02d:%02d:%02d", hours, minutes, seconds);

        boolean paused = recorder.getState() == VideoRecorder.State.PAUSED;
        boolean blinkOn = ((Util.getMillis() / 550L) % 2L) == 0L;

        String statusLabel = paused ? "PAUSED" : "REC";
        String text = statusLabel + "  " + timer + "  (" + recorder.getEncodedFrames() + "f)";

        int x = 10;
        int y = 10;
        int padX = 8;
        int dotSpace = 12;
        int textWidth = client.font.width(text);
        int boxWidth = padX * 2 + dotSpace + textWidth;
        int boxHeight = 18;

        // Translucent obsidian pill background
        graphics.fill(x, y, x + boxWidth, y + boxHeight, 0xCC0D0D14);
        int accent = paused ? 0xFFF5A623 : 0xFFFF3B5C;
        graphics.fill(x, y, x + boxWidth, y + 1, accent);

        if (paused || blinkOn) {
            int dotX = x + padX;
            int dotY = y + 6;
            graphics.fill(dotX, dotY, dotX + 6, dotY + 6, accent);
        }

        graphics.text(client.font, text, x + padX + dotSpace, y + 5, 0xFFF2F2F7, false);
    }
}
