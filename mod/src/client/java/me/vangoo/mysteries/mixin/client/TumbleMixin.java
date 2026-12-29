package me.vangoo.mysteries.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import me.vangoo.mysteries.client.render.Aloft;
import me.vangoo.mysteries.client.render.Deductions;
import me.vangoo.mysteries.client.render.Tricks;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.Pose;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A body whose feet a Trickmaster took lies down on its back, whatever its model: turned whole, after vanilla has turned it. */
@Mixin(LivingEntityRenderer.class)
abstract class TumbleMixin {

    /** A sleeper with no bed lies on the very ground, and is turned about the middle of its back: half of it would be under. */
    @Inject(method = "setupRotations(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;FF)V",
        at = @At("HEAD"), require = 1)
    private void mysteries_above$lieOnTheGround(LivingEntityRenderState state, PoseStack poses, float bodyRot, float scale, CallbackInfo ci) {
        if (state.hasPose(Pose.SLEEPING) && state.bedOrientation == null) poses.translate(0f, 0.14f, 0f);
    }

    @Inject(method = "setupRotations(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;FF)V",
        at = @At("RETURN"), require = 1)
    private void mysteries_above$tumble(LivingEntityRenderState state, PoseStack poses, float bodyRot, float scale, CallbackInfo ci) {
        Aloft.tumble(state, poses);
        Tricks.tumble(state, poses);
        Deductions.sag(state, poses);
    }
}
