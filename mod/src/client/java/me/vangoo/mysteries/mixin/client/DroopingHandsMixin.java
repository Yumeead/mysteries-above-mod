package me.vangoo.mysteries.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import me.vangoo.mysteries.client.render.Deductions;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** One's own hands, numb from a blow of a Student's, sink with whatever they hold; Fabric has no hook for the hand itself. */
@Mixin(ItemInHandRenderer.class)
abstract class DroopingHandsMixin {

    @Inject(method = "submitHandsWithItems", at = @At("HEAD"), require = 1)
    private void mysteries_above$sink(float partial, PoseStack poses, SubmitNodeCollector collector, LocalPlayer player, int light, CallbackInfo ci) {
        poses.pushPose();
        Deductions.droop(poses);
    }

    @Inject(method = "submitHandsWithItems", at = @At("RETURN"), require = 1)
    private void mysteries_above$back(float partial, PoseStack poses, SubmitNodeCollector collector, LocalPlayer player, int light, CallbackInfo ci) {
        poses.popPose();
    }
}
