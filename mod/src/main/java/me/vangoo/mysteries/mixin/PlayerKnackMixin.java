package me.vangoo.mysteries.mixin;

import me.vangoo.mysteries.pathways.whitetower.Insight;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A Reader who has learnt how a block gives way digs it with the bare hand, as with the tool it wants.
 *
 * On both sides, since the client digs ahead of the server. There is no hook for it: the attribute of digging speed knows
 * nothing of which block it is, and what drops at all is asked here and nowhere else.
 */
@Mixin(Player.class)
public abstract class PlayerKnackMixin {

    @Inject(method = "getDestroySpeed", at = @At("RETURN"), cancellable = true, require = 1)
    private void mysteries$speed(BlockState state, CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(Insight.speed((Player) (Object) this, state, cir.getReturnValueF()));
    }

    @Inject(method = "hasCorrectToolForDrops", at = @At("RETURN"), cancellable = true, require = 1)
    private void mysteries$takes(BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() && Insight.takes((Player) (Object) this, state)) cir.setReturnValue(true);
    }
}
