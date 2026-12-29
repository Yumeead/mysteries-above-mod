package me.vangoo.mysteries.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import me.vangoo.mysteries.client.render.Aloft;
import me.vangoo.mysteries.client.render.Billows;
import me.vangoo.mysteries.client.render.Currents;
import me.vangoo.mysteries.client.render.Deductions;
import me.vangoo.mysteries.client.render.Mirrors;
import me.vangoo.mysteries.client.render.Gales;
import me.vangoo.mysteries.client.render.Rages;
import me.vangoo.mysteries.client.render.Thunders;
import me.vangoo.mysteries.client.render.Unwinding;
import me.vangoo.mysteries.client.render.arts.Shots;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** One's own hands, numb from a blow of a Student's, sink with whatever they hold; Fabric has no hook for the hand itself. */
@Mixin(ItemInHandRenderer.class)
abstract class DroopingHandsMixin {

    @Inject(method = "submitHandsWithItems", at = @At("HEAD"), cancellable = true, require = 1)
    private void mysteries_above$sink(float partial, PoseStack poses, SubmitNodeCollector collector, LocalPlayer player, int light, CallbackInfo ci) {
        // Both of them are at work on a power, and hold nothing else.
        if (Currents.hands(partial, poses, collector, player, light) || Mirrors.hands(partial, poses, collector, player, light)) {
            ci.cancel();
            return;
        }
        Unwinding.hand(partial, poses, collector, player, light);
        poses.pushPose();
        Deductions.droop(poses);
        Aloft.thrust(poses);
        Shots.thrust(poses);
        Rages.shake(poses);
        Billows.thrust(poses);
        Thunders.raise(poses);
    }

    /** That hand is winding a thread or has a mirror in it; what it held is out of the way meanwhile. An empty one reaches out in flight. */
    @Inject(method = "submitArmWithItem", at = @At("HEAD"), cancellable = true, require = 1)
    private void mysteries_above$winds(AbstractClientPlayer player, float partial, float pitch, InteractionHand hand, float swing, ItemStack item, float height, PoseStack poses, SubmitNodeCollector collector, int light, CallbackInfo ci) {
        if (hand == InteractionHand.OFF_HAND && (Unwinding.busy(player.getId()) || Mirrors.busy(player.getId()))) ci.cancel();
        if (hand == InteractionHand.MAIN_HAND && item.isEmpty() && Aloft.reach(player, partial, swing, height, poses, collector, light)) ci.cancel();
    }

    /** The pose of the thing in the hand is known only here, and what winds about its grip has to move with it. */
    @Inject(method = "submitArmWithItem", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V"), require = 1)
    private void mysteries_above$grip(AbstractClientPlayer player, float partial, float pitch, InteractionHand hand, float swing, ItemStack item, float height, PoseStack poses, SubmitNodeCollector collector, int light, CallbackInfo ci) {
        if (hand != InteractionHand.MAIN_HAND) return;
        Rages.grip(poses, collector, light, player, item);
        Gales.grip(poses, collector, light, player, item);
        Thunders.grip(poses, collector, light, player, item);
    }

    @Inject(method = "submitHandsWithItems", at = @At("RETURN"), require = 1)
    private void mysteries_above$back(float partial, PoseStack poses, SubmitNodeCollector collector, LocalPlayer player, int light, CallbackInfo ci) {
        poses.popPose();
    }
}
