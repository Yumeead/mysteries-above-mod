package me.vangoo.mysteries.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import me.vangoo.mysteries.client.render.Echoes;
import me.vangoo.mysteries.client.render.Songs;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Vanilla draws a body invisible to all but the viewer in white at 15 % (0x26FFFFFF). While an echo is being
 * submitted, that constant becomes the echo's own tint and alpha ({@link Echoes}). The colour is read at submit time,
 * so the flag set round {@code dispatcher.submit} is enough. A Traveller behind glass carries a tint of their own in
 * the state ({@link me.vangoo.mysteries.client.render.Steps}).
 */
@Mixin(LivingEntityRenderer.class)
abstract class EchoTintMixin {

    /** Whoever hears a discord sees one and the same shadow in place of everybody ({@link Songs}). */
    @Inject(method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At("HEAD"), cancellable = true, require = 1)
    private void mysteries_above$shadow(LivingEntityRenderState state, PoseStack poses, SubmitNodeCollector collector, CameraRenderState camera, CallbackInfo ci) {
        if (Songs.shadow(state, poses, collector)) ci.cancel();
    }

    @ModifyConstant(method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        constant = @Constant(intValue = 0x26FFFFFF), require = 1)
    private int mysteries_above$echoTint(int original, LivingEntityRenderState state, PoseStack poses, SubmitNodeCollector collector, CameraRenderState camera) {
        return Echoes.tint(original, state);
    }
}
