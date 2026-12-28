package me.vangoo.mysteries.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.vangoo.mysteries.client.render.Deductions;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A struck body's pose, for what hangs on the model while it is submitted: the thing in a hand goes down with the hand ({@link BentPartsMixin}). */
@Mixin(LivingEntityRenderer.class)
abstract class BentModelMixin {

    @WrapOperation(method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/EntityModel;setupAnim(Ljava/lang/Object;)V"), require = 1)
    private void mysteries_above$bend(EntityModel<?> model, Object state, Operation<Void> original) {
        original.call(model, state);
        Deductions.bend(model, state);
    }
}
