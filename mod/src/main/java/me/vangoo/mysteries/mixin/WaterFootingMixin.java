package me.vangoo.mysteries.mixin;

import me.vangoo.mysteries.pathways.tyrant.WindFooting;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Water that bears a runner. Vanilla has such a thing for the strider (`LivingEntity.canStandOnFluid`), but the floor it gives
 * lies half a block down, where a man is already swimming; there is neither an attribute for it nor an event.
 */
@Mixin(LiquidBlock.class)
public abstract class WaterFootingMixin {

    @Inject(method = "getCollisionShape", at = @At("HEAD"), cancellable = true, require = 1)
    private void mysteries$carriedByWind(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context, CallbackInfoReturnable<VoxelShape> cir) {
        VoxelShape surface = WindFooting.surface(state, pos, context);
        if (surface != null) cir.setReturnValue(surface);
    }
}
