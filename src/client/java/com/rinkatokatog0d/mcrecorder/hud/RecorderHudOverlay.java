package com.rinkatokatog0d.mcrecorder.hud;

import com.rinkatokatog0d.mcrecorder.McRecorderClient;
import com.rinkatokatog0d.mcrecorder.capture.VideoRecorder;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Util;

public final class RecorderHudOverlay {
    private static long lastSecond = -1L;
    private static long lastFrames = -1L;
    private static long lastDropped = -1L;
    private static boolean lastPaused = false;
    private static boolean lastReplay = false;
    private static boolean lastShowDropped = true;
    private static String cachedText = "";
    private static int cachedTextWidth = 0;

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
        long frames = recorder.getEncodedFrames();
        long dropped = recorder.getDroppedFrames();
        boolean paused = recorder.getState() == VideoRecorder.State.PAUSED;
        boolean replay = recorder.isReplayMode();
        boolean showDropped = config.showDroppedFrames;

        if (elapsed != lastSecond || frames != lastFrames || dropped != lastDropped
            || paused != lastPaused || replay != lastReplay || showDropped != lastShowDropped) {
            lastSecond = elapsed;
            lastFrames = frames;
            lastDropped = dropped;
            lastPaused = paused;
            lastReplay = replay;
            lastShowDropped = showDropped;

            long hours = elapsed / 3600;
            long minutes = (elapsed % 3600) / 60;
            long seconds = elapsed % 60;
            String label = paused ? "PAUSED" : (replay ? "RPL" : "REC");
            if (showDropped) {
                cachedText = String.format("%s  %02d:%02d:%02d  (%df | %dd)",
                    label, hours, minutes, seconds, frames, dropped);
            } else {
                cachedText = String.format("%s  %02d:%02d:%02d  (%df)",
                    label, hours, minutes, seconds, frames);
            }
            cachedTextWidth = client.font.width(cachedText);
        }

        boolean blinkOn = ((Util.getMillis() / 550L) % 2L) == 0L;

        int x = 10;
        int y = 10;
        int padX = 8;
        int dotSpace = 12;
        int boxWidth = padX * 2 + dotSpace + cachedTextWidth;
        int boxHeight = 18;

        graphics.fill(x, y, x + boxWidth, y + boxHeight, 0xCC0D0D14);
        int accent = paused ? 0xFFF5A623 : (replay ? 0xFF38BDF8 : 0xFFFF3B5C);
        graphics.fill(x, y, x + boxWidth, y + 1, accent);

        if (paused || blinkOn) {
            int dotX = x + padX;
            int dotY = y + 6;
            graphics.fill(dotX, dotY, dotX + 6, dotY + 6, accent);
        }

        int textColor = (showDropped && dropped > 0) ? 0xFFFFD580 : 0xFFF2F2F7;
        graphics.text(client.font, cachedText, x + padX + dotSpace, y + 5, textColor, false);
    }
}
