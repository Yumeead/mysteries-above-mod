package me.vangoo.mysteries.mixin.client;

import me.vangoo.mysteries.client.render.Aloft;
import me.vangoo.mysteries.client.render.MindBody;
import me.vangoo.mysteries.client.render.Tricks;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A body the local Visionary reads stands as it feels ({@link MindBody}), and one that slipped flails ({@link Tricks}); its armour is a humanoid model too and follows. */
@Mixin(HumanoidModel.class)
abstract class MindBodyHumanoidMixin {

    @Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/HumanoidRenderState;)V", at = @At("RETURN"), require = 1)
    private void mysteries_above$pose(HumanoidRenderState state, CallbackInfo ci) {
        Aloft.pose((HumanoidModel<?>) (Object) this, state);
        MindBody.pose((HumanoidModel<?>) (Object) this, state);
        Tricks.flail((HumanoidModel<?>) (Object) this, state);
    }
}
