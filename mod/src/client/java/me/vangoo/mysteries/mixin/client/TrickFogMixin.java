package me.vangoo.mysteries.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import me.vangoo.mysteries.client.render.TrickFog;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The fog of the game itself closes in while the eye is inside a Trickmaster's fog. Under a shader pack nobody asks it: {@link TrickFog}. */
@Mixin(FogRenderer.class)
abstract class TrickFogMixin {

    @ModifyReturnValue(method = "setupFog", at = @At("RETURN"))
    private FogData mysteries_above$inTheFog(FogData fog, @Local(argsOnly = true) Camera camera) {
        TrickFog.closeIn(fog, camera.position());
        return fog;
    }
}
