package me.vangoo.mysteries.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import me.vangoo.mysteries.client.render.Deductions;
import me.vangoo.mysteries.client.render.MindDragon;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Awe: the camera of whoever the Mental Dragon roars at shakes. {@code bobHurt} is where vanilla tilts the view on a hit,
 * applied to both the world's and the hand's projection, so the shake moves the two together; Fabric has no camera hook.
 */
@Mixin(GameRenderer.class)
abstract class AweShakeMixin {

    @Inject(method = "bobHurt", at = @At("HEAD"), require = 1)
    private void mysteries_above$shake(CameraRenderState camera, PoseStack poses, CallbackInfo ci) {
        MindDragon.INSTANCE.shake(poses);
        Deductions.reel(poses);
    }
}
