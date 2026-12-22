package me.vangoo.mysteries.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import me.vangoo.mysteries.client.render.DoorSpike;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Phase 0 spike of the Door plan: the fog of the game itself closes in while the eye is inside a fog of the Trickmaster's. */
@Mixin(FogRenderer.class)
abstract class DoorSpikeFogMixin {

    @ModifyReturnValue(method = "setupFog", at = @At("RETURN"))
    private FogData mysteries_above$inTheFog(FogData fog, @Local(argsOnly = true) Camera camera) {
        DoorSpike.closeIn(fog, camera.position());
        return fog;
    }
}
