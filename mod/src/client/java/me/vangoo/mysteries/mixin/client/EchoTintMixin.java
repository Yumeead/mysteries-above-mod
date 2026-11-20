package me.vangoo.mysteries.mixin.client;

import me.vangoo.mysteries.client.render.Echoes;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Vanilla draws a body invisible to all but the viewer in white at 15 % (0x26FFFFFF). While an echo is being
 * submitted, that constant becomes the echo's own tint and alpha ({@link Echoes}). The colour is read at submit time,
 * so the flag set round {@code dispatcher.submit} is enough.
 */
@Mixin(LivingEntityRenderer.class)
abstract class EchoTintMixin {

    @ModifyConstant(method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        constant = @Constant(intValue = 0x26FFFFFF), require = 1)
    private int mysteries_above$echoTint(int original) {
        return Echoes.tint(original);
    }
}
