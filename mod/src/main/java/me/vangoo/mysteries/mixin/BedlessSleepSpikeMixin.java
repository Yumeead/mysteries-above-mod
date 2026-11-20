package me.vangoo.mysteries.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import me.vangoo.mysteries.spike.BedlessSleep;

/**
 * Spike 0(e): {@code LivingEntity.tick} wakes every sleeper whose sleeping spot is not a bed, the very next tick. A body
 * in {@link BedlessSleep#bodies} counts as having one. Throwaway.
 */
@Mixin(LivingEntity.class)
abstract class BedlessSleepSpikeMixin {

    @Inject(method = "checkBedExists", at = @At("HEAD"), cancellable = true, require = 1)
    private void mysteries_above$bedless(CallbackInfoReturnable<Boolean> cir) {
        if (BedlessSleep.bodies.contains(((LivingEntity) (Object) this).getUUID())) cir.setReturnValue(true);
    }
}
