package com.rinkatokatog0d.mcrecorder.mixin;

import com.rinkatokatog0d.mcrecorder.McRecorderClient;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "render", at = @At("TAIL"))
    private void mcRecorder$onRenderEnd(DeltaTracker deltaTracker, boolean renderLevel, CallbackInfo ci) {
        var capturer = McRecorderClient.getFramebufferCapturer();
        if (capturer != null) {
            capturer.captureIfDue(this.minecraft);
        }
    }
}
