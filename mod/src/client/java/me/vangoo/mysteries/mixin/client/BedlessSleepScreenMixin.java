package me.vangoo.mysteries.mixin.client;

import net.minecraft.client.gui.Gui;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.block.BedBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * A sleeper with no bed under them is in a hypnotic sleep (`pathways/visionary/Slumber`), not resting: the "Leave Bed"
 * button would let them wake at will. The client tells by the spot itself, so nothing is synced.
 */
@Mixin(Gui.class)
abstract class BedlessSleepScreenMixin {

    @Redirect(
            method = "tick",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;isSleeping()Z", ordinal = 0),
            require = 1
    )
    private boolean mysteries_above$inBed(LocalPlayer player) {
        return player.isSleeping() && player.getSleepingPos()
                .map(pos -> player.level().getBlockState(pos).getBlock() instanceof BedBlock)
                .orElse(false);
    }
}
