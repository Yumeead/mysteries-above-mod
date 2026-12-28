package me.vangoo.mysteries.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import me.vangoo.mysteries.client.render.Deductions;
import me.vangoo.mysteries.client.render.Mirrors;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Where a body's hands are given what they hold. The arms are bent only when the model is drawn, which is later, so the pose is
 * taken here as well: whatever is in a hand goes where the hand goes. The brass mirror is in one of them.
 */
@Mixin(ItemInHandLayer.class)
abstract class HeldMirrorMixin<S extends ArmedEntityRenderState, M extends EntityModel<S>> extends RenderLayer<S, M> {

    private HeldMirrorMixin(RenderLayerParent<S, M> parent) {
        super(parent);
    }

    @Inject(method = "submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/client/renderer/entity/state/ArmedEntityRenderState;FF)V", at = @At("HEAD"), require = 1)
    private void mysteries_above$mirror(PoseStack poses, SubmitNodeCollector collector, int light, S state, float yaw, float pitch, CallbackInfo ci) {
        M model = getParentModel();
        Deductions.bend(model, state);
        Mirrors.inHand(poses, collector, light, state, model);
        // Whoever stands in the glass may have the same model, and has left it in a pose of their own.
        model.setupAnim(state);
        Deductions.bend(model, state);
    }

    @Inject(method = "submitArmWithItem", at = @At("HEAD"), cancellable = true, require = 1)
    private void mysteries_above$full(S state, ItemStackRenderState item, ItemStack stack, HumanoidArm arm, PoseStack poses, SubmitNodeCollector collector, int light, CallbackInfo ci) {
        if (Mirrors.fills(state, arm)) ci.cancel();
    }
}
