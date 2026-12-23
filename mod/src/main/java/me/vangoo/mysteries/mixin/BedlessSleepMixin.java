package me.vangoo.mysteries.mixin;

import me.vangoo.mysteries.pathways.visionary.Slumber;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * {@code LivingEntity.tick} wakes every sleeper whose sleeping spot is not a bed, the very next tick. A hypnotic sleeper
 * ({@link Slumber}) counts as having one.
 *
 * Vanilla also lays every sleeper at the height of a mattress, bed or no bed. With none, the body lies on the block itself. Both
 * sides work this out for themselves from the sleeping spot, so both need it.
 */
@Mixin(LivingEntity.class)
abstract class BedlessSleepMixin {

    @Inject(method = "checkBedExists", at = @At("HEAD"), cancellable = true, require = 1)
    private void mysteries_above$bedless(CallbackInfoReturnable<Boolean> cir) {
        if (Slumber.isBedless(((LivingEntity) (Object) this).getUUID())) cir.setReturnValue(true);
    }

    @ModifyConstant(method = "setPosToBed", constant = @Constant(doubleValue = 0.6875), require = 1)
    private double mysteries_above$onTheGround(double mattress, BlockPos pos) {
        LivingEntity self = (LivingEntity) (Object) this;
        BlockState state = self.level().getBlockState(pos);
        if (state.getBlock() instanceof BedBlock) return mattress;
        VoxelShape shape = state.getCollisionShape(self.level(), pos);
        return shape.isEmpty() ? 0 : shape.max(Direction.Axis.Y);
    }
}
