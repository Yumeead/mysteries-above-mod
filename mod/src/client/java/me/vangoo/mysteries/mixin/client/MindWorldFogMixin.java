package me.vangoo.mysteries.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import me.vangoo.mysteries.world.MindWorld;
import me.vangoo.mysteries.world.SpiritWorld;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Night vision stretches the fog's colour until its strongest channel is full, which turns the Mind World's night into a
 * bright blue wall. Every Visionary from Sequence 7 on carries that effect, so there the fog keeps its own colour.
 */
@Mixin(FogRenderer.class)
abstract class MindWorldFogMixin {

    @ModifyExpressionValue(
        method = "computeFogColor",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;hasEffect(Lnet/minecraft/core/Holder;)Z", ordinal = 0)
    )
    private boolean mysteries_above$keepNight(boolean sees, @Local(argsOnly = true) ClientLevel level) {
        return sees && level.dimension() != MindWorld.INSTANCE.getLEVEL() && level.dimension() != SpiritWorld.INSTANCE.getLEVEL();
    }
}
