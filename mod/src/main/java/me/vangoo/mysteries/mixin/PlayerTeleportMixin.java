package me.vangoo.mysteries.mixin;

import me.vangoo.mysteries.event.GameEventBridge;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

/**
 * A player carried from one place to another at once: a power, a pearl, a chorus fruit, a command.
 *
 * Every one of them ends in this method, and nowhere else do they meet: the vanilla {@code TELEPORT} game event is not
 * sent for a pearl or for the mod's own powers, and the Fabric API has an event only for a change of world.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class PlayerTeleportMixin {

    @Shadow
    public ServerPlayer player;

    @Inject(
            method = "teleport(Lnet/minecraft/world/entity/PositionMoveRotation;Ljava/util/Set;)V",
            at = @At("HEAD"),
            require = 1
    )
    private void mysteries$onTeleport(PositionMoveRotation destination, Set<Relative> relatives, CallbackInfo ci) {
        GameEventBridge.onTeleport(this.player, destination, relatives);
    }
}
