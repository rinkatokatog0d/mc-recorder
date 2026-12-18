package com.rinkatokatog0d.mcrecorder;

import com.mojang.blaze3d.platform.InputConstants;
import com.rinkatokatog0d.mcrecorder.capture.FramebufferCapturer;
import com.rinkatokatog0d.mcrecorder.capture.VideoRecorder;
import com.rinkatokatog0d.mcrecorder.command.RecorderCommands;
import com.rinkatokatog0d.mcrecorder.config.RecorderConfig;
import com.rinkatokatog0d.mcrecorder.gui.RecorderConfigScreen;
import com.rinkatokatog0d.mcrecorder.hud.RecorderHudOverlay;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class McRecorderClient implements ClientModInitializer {
    public static final String MOD_ID = "mc-recorder";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final KeyMapping.Category KEY_CATEGORY = KeyMapping.Category.register(id("main"));

    private static RecorderConfig config;
    private static VideoRecorder videoRecorder;
    private static FramebufferCapturer framebufferCapturer;

    private static KeyMapping toggleRecordKey;
    private static KeyMapping pauseRecordKey;
    private static KeyMapping saveReplayKey;
    private static KeyMapping openSettingsKey;

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    @Override
    public void onInitializeClient() {
        config = RecorderConfig.load();
        videoRecorder = new VideoRecorder(config);
        framebufferCapturer = new FramebufferCapturer(videoRecorder, config);

        toggleRecordKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.mc-recorder.toggle",
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_F9,
            KEY_CATEGORY
        ));

        pauseRecordKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.mc-recorder.pause",
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_F10,
            KEY_CATEGORY
        ));

        saveReplayKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.mc-recorder.replay_save",
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_F7,
            KEY_CATEGORY
        ));

        openSettingsKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.mc-recorder.settings",
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_F8,
            KEY_CATEGORY
        ));

        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
        HudElementRegistry.attachElementAfter(
            VanillaHudElements.HOTBAR,
            id("status_overlay"),
            RecorderHudOverlay::render
        );
        ClientCommandRegistrationCallback.EVENT.register(RecorderCommands::register);
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (videoRecorder != null && videoRecorder.isActive()) {
                videoRecorder.stop();
            }
            if (framebufferCapturer != null) {
                framebufferCapturer.release();
            }
        });

        LOGGER.info("MC-Recorder v1.1.0 initialized for Minecraft 26.1.2 (FFmpeg target: {})", config.ffmpegPath);
    }

    private void onClientTick(Minecraft client) {
        while (toggleRecordKey.consumeClick()) {
            toggleRecording(client);
        }

        while (pauseRecordKey.consumeClick()) {
            togglePause(client);
        }

        while (saveReplayKey.consumeClick()) {
            if (videoRecorder.isReplayMode()) {
                saveReplayClip(client);
            } else if (!videoRecorder.isActive()) {
                toggleReplay(client);
            } else {
                notifyPlayer(client, "§e[MC-Recorder]§r Stop normal recording before using Instant Replay.");
            }
        }

        while (openSettingsKey.consumeClick()) {
            if (client.screen == null) {
                client.setScreen(new RecorderConfigScreen(null));
            }
        }
    }

    public static void toggleRecording(Minecraft client) {
        if (videoRecorder.isActive()) {
            boolean wasReplay = videoRecorder.isReplayMode();
            String savedPath = videoRecorder.stop();
            if (wasReplay) {
                notifyPlayer(client, "§e[MC-Recorder]§r Replay buffer stopped.");
            } else {
                notifyPlayer(client, "§a[MC-Recorder]§r Saved recording: §f" + savedPath);
            }
        } else {
            var target = client.getMainRenderTarget();
            String error = videoRecorder.start(target.width, target.height);
            if (error != null) {
                notifyPlayer(client, "§c[MC-Recorder]§r " + error);
            } else {
                framebufferCapturer.resetPacing();
                notifyPlayer(client, "§c● [MC-Recorder]§r Recording started ("
                    + target.width + "x" + target.height + " @ " + config.targetFps + " FPS, "
                    + videoRecorder.getActiveCodec() + ")");
            }
        }
    }

    public static void toggleReplay(Minecraft client) {
        if (videoRecorder.isReplayMode()) {
            videoRecorder.stop();
            notifyPlayer(client, "§e[MC-Recorder]§r Replay buffer stopped.");
            return;
        }
        if (videoRecorder.isActive()) {
            notifyPlayer(client, "§e[MC-Recorder]§r Stop normal recording first.");
            return;
        }
        var target = client.getMainRenderTarget();
        String error = videoRecorder.startReplay(target.width, target.height);
        if (error != null) {
            notifyPlayer(client, "§c[MC-Recorder]§r " + error);
        } else {
            framebufferCapturer.resetPacing();
            notifyPlayer(client, "§b● [MC-Recorder]§r Replay buffer active (last "
                + config.replayBufferSeconds + "s). Press §fF7§r to save a clip.");
        }
    }

    public static void saveReplayClip(Minecraft client) {
        if (!videoRecorder.isReplayMode()) {
            notifyPlayer(client, "§e[MC-Recorder]§r Replay buffer is not running. Press §fF7§r or use §f/mcrecorder replay start§r.");
            return;
        }
        notifyPlayer(client, "§b[MC-Recorder]§r Saving instant replay clip...");
        videoRecorder.saveReplayClip(path -> {
            if ("BUSY".equals(path)) {
                notifyPlayer(client, "§e[MC-Recorder]§r Already saving a replay clip, please wait.");
            } else if (path != null) {
                notifyPlayer(client, "§a[MC-Recorder]§r Saved replay clip: §f" + path);
            } else {
                notifyPlayer(client, "§c[MC-Recorder]§r Failed to save replay clip (wait a few seconds for segments).");
            }
        });
    }

    public static void togglePause(Minecraft client) {
        if (!videoRecorder.isActive()) {
            notifyPlayer(client, "§e[MC-Recorder]§r No active recording to pause.");
            return;
        }
        boolean paused = videoRecorder.togglePause();
        notifyPlayer(client, paused
            ? "§e[MC-Recorder]§r Recording paused."
            : "§a[MC-Recorder]§r Recording resumed.");
    }

    public static void notifyPlayer(Minecraft client, String message) {
        if (client != null && client.player != null) {
            client.execute(() -> client.player.sendSystemMessage(Component.literal(message)));
        } else {
            LOGGER.info(message.replaceAll("§.", ""));
        }
    }

    public static RecorderConfig getConfig() {
        return config;
    }

    public static VideoRecorder getVideoRecorder() {
        return videoRecorder;
    }

    public static FramebufferCapturer getFramebufferCapturer() {
        return framebufferCapturer;
    }
}
