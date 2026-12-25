package me.vangoo.mysteries.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import me.vangoo.mysteries.client.render.Deductions;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Where every model takes its pose before it is drawn. A humanoid mixin will not do for a struck body: a zombie lifts its
 * arms after {@code HumanoidModel.setupAnim} has returned, and an illager or a cow is no humanoid at all.
 */
@Mixin(ModelFeatureRenderer.class)
abstract class BentPartsMixin {

    @WrapOperation(method = "prepareModel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/model/Model;setupAnim(Ljava/lang/Object;)V"), require = 1)
    private void mysteries_above$bend(Model<?> model, Object state, Operation<Void> original) {
        original.call(model, state);
        Deductions.bend(model, state);
    }
}
