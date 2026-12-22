package me.vangoo.mysteries.mixin.client;

import me.vangoo.mysteries.client.render.MindBody;
import net.minecraft.client.model.npc.VillagerModel;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The villager's half of {@link MindBodyHumanoidMixin}. */
@Mixin(VillagerModel.class)
abstract class MindBodyVillagerMixin {

    @Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/VillagerRenderState;)V", at = @At("RETURN"), require = 1)
    private void mysteries_above$pose(VillagerRenderState state, CallbackInfo ci) {
        MindBody.pose((VillagerModel) (Object) this, state);
    }
}
