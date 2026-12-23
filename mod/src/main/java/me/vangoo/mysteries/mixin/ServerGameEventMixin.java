package me.vangoo.mysteries.mixin;

import me.vangoo.mysteries.event.GameEventBridge;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Loud things in the world: a blast, a bolt of lightning, a horn. And an enderman or a shulker passing through space.
 *
 * Vanilla announces them all through one method, for sculk. Its own listeners are bound to a block or an entity standing
 * near, and a Trickmaster would have to carry one about; the Fabric API has no event for any of them.
 */
@Mixin(ServerLevel.class)
public abstract class ServerGameEventMixin {

    @Inject(
            method = "gameEvent(Lnet/minecraft/core/Holder;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/level/gameevent/GameEvent$Context;)V",
            at = @At("HEAD"),
            require = 1
    )
    private void mysteries$onGameEvent(Holder<GameEvent> event, Vec3 at, GameEvent.Context context, CallbackInfo ci) {
        GameEventBridge.onGameEvent((ServerLevel) (Object) this, event, at, context.sourceEntity());
    }
}
