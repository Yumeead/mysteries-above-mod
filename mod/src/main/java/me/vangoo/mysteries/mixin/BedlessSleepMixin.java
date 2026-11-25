package me.vangoo.mysteries.mixin;

import me.vangoo.mysteries.pathways.visionary.Slumber;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * {@code LivingEntity.tick} wakes every sleeper whose sleeping spot is not a bed, the very next tick. A hypnotic sleeper
 * ({@link Slumber}) counts as having one.
 */
@Mixin(LivingEntity.class)
abstract class BedlessSleepMixin {

    @Inject(method = "checkBedExists", at = @At("HEAD"), cancellable = true, require = 1)
    private void mysteries_above$bedless(CallbackInfoReturnable<Boolean> cir) {
        if (Slumber.isBedless(((LivingEntity) (Object) this).getUUID())) cir.setReturnValue(true);
    }
}
