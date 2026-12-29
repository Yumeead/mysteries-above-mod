package me.vangoo.mysteries.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import me.vangoo.mysteries.client.render.FishScales;
import me.vangoo.mysteries.client.render.Gales;
import me.vangoo.mysteries.client.render.Rages;
import me.vangoo.mysteries.client.render.Thunders;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The bare arm before one's own eyes is drawn apart from the body and knows none of its layers: the Sailor's scales and the water of a raging fist come up on it too, and the wind of the blades goes round it. */
@Mixin(AvatarRenderer.class)
public abstract class ScaledHandMixin {

    @Inject(method = "renderHand", at = @At("RETURN"), require = 1)
    private void mysteries_above$scales(PoseStack pose, SubmitNodeCollector collector, int light, Identifier skin, ModelPart arm, boolean sleeve, CallbackInfo ci) {
        FishScales.hand(pose, collector, light, arm);
        Rages.hand(pose, collector, light, arm);
        Thunders.hand(pose, collector, light, arm);
        Gales.hand(pose, collector, light, arm);
    }
}
