package me.vangoo.mysteries.mixin;

import me.vangoo.mysteries.pathways.tyrant.WindHearing;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Every sound the server plays, at its place, on a body or as an event of the world. The Fabric API has no event for a sound. */
@Mixin(ServerLevel.class)
public abstract class ServerSoundMixin {

    @Inject(method = "playSeededSound(Lnet/minecraft/world/entity/Entity;DDDLnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V", at = @At("HEAD"), require = 1)
    private void mysteries$onSound(Entity except, double x, double y, double z, Holder<SoundEvent> sound, SoundSource source, float volume, float pitch, long seed, CallbackInfo ci) {
        WindHearing.onSound((ServerLevel) (Object) this, except, new Vec3(x, y, z), sound, source, volume, pitch, seed);
    }

    @Inject(method = "playSeededSound(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V", at = @At("HEAD"), require = 1)
    private void mysteries$onBodySound(Entity except, Entity body, Holder<SoundEvent> sound, SoundSource source, float volume, float pitch, long seed, CallbackInfo ci) {
        WindHearing.onSound((ServerLevel) (Object) this, body, body.position(), sound, source, volume, pitch, seed);
    }

    @Inject(method = "levelEvent(Lnet/minecraft/world/entity/Entity;ILnet/minecraft/core/BlockPos;I)V", at = @At("HEAD"), require = 1)
    private void mysteries$onLevelEvent(Entity except, int type, BlockPos pos, int data, CallbackInfo ci) {
        WindHearing.onLevelEvent((ServerLevel) (Object) this, except, type, pos, data);
    }
}
