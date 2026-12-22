package me.vangoo.mysteries.mixin;

import me.vangoo.mysteries.pathways.visionary.Slumber;
import net.minecraft.world.attribute.BedRule;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A player in a hypnotic sleep ({@link Slumber}): not woken by day by the bed rule, and never counted among those who
 * sleep the night away.
 */
@Mixin(Player.class)
abstract class BedlessPlayerSleepMixin {

    @Redirect(
            method = "tick",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/attribute/BedRule;canSleep(Lnet/minecraft/world/level/Level;)Z"),
            require = 1
    )
    private boolean mysteries_above$bedRule(BedRule rule, Level level) {
        return Slumber.isBedless(((Player) (Object) this).getUUID()) || rule.canSleep(level);
    }

    @Inject(method = "isSleepingLongEnough", at = @At("HEAD"), cancellable = true, require = 1)
    private void mysteries_above$notTheNight(CallbackInfoReturnable<Boolean> cir) {
        if (Slumber.isBedless(((Player) (Object) this).getUUID())) cir.setReturnValue(false);
    }
}
