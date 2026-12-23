package me.vangoo.mysteries.mixin;

import me.vangoo.mysteries.world.SpiritWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Nothing grows, falls or flows in the Spirit World. The island of the way out is a likeness of the real terrain, taken
 * back block by block; one tuft of grass that spread would nudge the pond beside it, and its water would run into the void
 * where nobody looks for it again.
 *
 * There is no event for a block's tick, and the game rule for random ticks is one for all worlds.
 */
@Mixin(ServerLevel.class)
public abstract class SpiritStillnessMixin {

    @Inject(method = "tickChunk", at = @At("HEAD"), cancellable = true)
    private void mysteries$nothingGrows(LevelChunk chunk, int speed, CallbackInfo ci) {
        if (mysteries$still()) ci.cancel();
    }

    @Inject(method = "tickFluid", at = @At("HEAD"), cancellable = true)
    private void mysteries$nothingFlows(BlockPos at, Fluid fluid, CallbackInfo ci) {
        if (mysteries$still()) ci.cancel();
    }

    @Inject(method = "tickBlock", at = @At("HEAD"), cancellable = true)
    private void mysteries$nothingFalls(BlockPos at, Block block, CallbackInfo ci) {
        if (mysteries$still()) ci.cancel();
    }

    private boolean mysteries$still() {
        return ((ServerLevel) (Object) this).dimension() == SpiritWorld.INSTANCE.getLEVEL();
    }
}
