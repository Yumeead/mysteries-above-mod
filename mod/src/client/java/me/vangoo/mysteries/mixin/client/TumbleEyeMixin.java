package me.vangoo.mysteries.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import me.vangoo.mysteries.client.render.Deductions;
import me.vangoo.mysteries.client.render.Tricks;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** One's own eyes go down with one's back; the camera eases there by itself, as it does when one crouches. */
@Mixin(Camera.class)
abstract class TumbleEyeMixin {

    @ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getEyeHeight()F"), require = 1)
    private float mysteries_above$lieDown(float height) {
        return Deductions.kneel(Tricks.lying(height));
    }
}
