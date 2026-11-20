package me.vangoo.mysteries.mixin.client;

import me.vangoo.mysteries.client.render.Zoom;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The spyglass's own hook. {@code Camera.tickFov} eases towards whatever this returns (and clamps it to 0.1–1.5), so
 * a zoom set in {@link Zoom} narrows smoothly with no easing of ours. Fabric has no FOV event on 26.2.
 */
@Mixin(AbstractClientPlayer.class)
abstract class ZoomFovMixin {

    @Inject(method = "getFieldOfViewModifier", at = @At("RETURN"), cancellable = true, require = 1)
    private void mysteries_above$zoom(boolean firstPerson, float effectScale, CallbackInfoReturnable<Float> cir) {
        float zoom = Zoom.getFactor();
        if (zoom > 1f) cir.setReturnValue(cir.getReturnValue() / zoom);
    }
}
