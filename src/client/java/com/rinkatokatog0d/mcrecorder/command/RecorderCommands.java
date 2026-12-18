package com.rinkatokatog0d.mcrecorder.command;

import com.mojang.brigadier.CommandDispatcher;
import com.rinkatokatog0d.mcrecorder.McRecorderClient;
import com.rinkatokatog0d.mcrecorder.capture.VideoRecorder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class RecorderCommands {
    private RecorderCommands() {
    }

    public static void register(
        CommandDispatcher<FabricClientCommandSource> dispatcher,
        CommandBuildContext registryAccess
    ) {
        dispatcher.register(ClientCommands.literal("mcrecorder")
            .then(ClientCommands.literal("start").executes(ctx -> {
                Minecraft client = Minecraft.getInstance();
                if (McRecorderClient.getVideoRecorder().isActive()) {
                    ctx.getSource().sendFeedback(Component.literal("§e[MC-Recorder]§r Already recording."));
                    return 0;
                }
                McRecorderClient.toggleRecording(client);
                return 1;
            }))
            .then(ClientCommands.literal("stop").executes(ctx -> {
                Minecraft client = Minecraft.getInstance();
                if (!McRecorderClient.getVideoRecorder().isActive()) {
                    ctx.getSource().sendFeedback(Component.literal("§e[MC-Recorder]§r Not currently recording."));
                    return 0;
                }
                McRecorderClient.toggleRecording(client);
                return 1;
            }))
            .then(ClientCommands.literal("pause").executes(ctx -> {
                McRecorderClient.togglePause(Minecraft.getInstance());
                return 1;
            }))
            .then(ClientCommands.literal("replay")
                .then(ClientCommands.literal("start").executes(ctx -> {
                    McRecorderClient.toggleReplay(Minecraft.getInstance());
                    return 1;
                }))
                .then(ClientCommands.literal("stop").executes(ctx -> {
                    Minecraft client = Minecraft.getInstance();
                    if (!McRecorderClient.getVideoRecorder().isReplayMode()) {
                        ctx.getSource().sendFeedback(Component.literal("§e[MC-Recorder]§r Replay buffer is not active."));
                        return 0;
                    }
                    McRecorderClient.toggleReplay(client);
                    return 1;
                }))
                .then(ClientCommands.literal("save").executes(ctx -> {
                    McRecorderClient.saveReplayClip(Minecraft.getInstance());
                    return 1;
                }))
            )
            .then(ClientCommands.literal("status").executes(ctx -> {
                VideoRecorder rec = McRecorderClient.getVideoRecorder();
                if (!rec.isActive()) {
                    ctx.getSource().sendFeedback(Component.literal("§7[MC-Recorder]§r Idle."));
                } else {
                    ctx.getSource().sendFeedback(Component.literal(
                        "§a[MC-Recorder]§r Mode: §f" + rec.getMode()
                            + "§r | State: §f" + rec.getState()
                            + "§r | Codec: §f" + rec.getActiveCodec()
                            + "§r | Elapsed: §f" + rec.getElapsedSeconds() + "s"
                            + "§r | Encoded: §f" + rec.getEncodedFrames()
                            + "§r | Dropped: §f" + rec.getDroppedFrames()
                    ));
                }
                return 1;
            }))
            .then(ClientCommands.literal("folder").executes(ctx -> {
                Path dir = McRecorderClient.getConfig().resolveOutputDirectory();
                try {
                    Files.createDirectories(dir);
                    Util.getPlatform().openPath(dir);
                    ctx.getSource().sendFeedback(Component.literal("§a[MC-Recorder]§r Opened " + dir));
                    return 1;
                } catch (IOException e) {
                    ctx.getSource().sendFeedback(Component.literal("§c[MC-Recorder]§r Failed to open folder: " + e.getMessage()));
                    return 0;
                }
            }))
        );
    }
}
