package me.vangoo.mysteries.mixin.client;

import me.vangoo.mysteries.client.render.Aloft;
import me.vangoo.mysteries.client.render.Billows;
import me.vangoo.mysteries.client.render.Gales;
import me.vangoo.mysteries.client.render.Currents;
import me.vangoo.mysteries.client.render.Films;
import me.vangoo.mysteries.client.render.Mirrors;
import me.vangoo.mysteries.client.render.arts.Shots;
import me.vangoo.mysteries.client.render.Deductions;
import me.vangoo.mysteries.client.render.Drenched;
import me.vangoo.mysteries.client.render.MindBody;
import me.vangoo.mysteries.client.render.Steps;
import me.vangoo.mysteries.client.render.Rages;
import me.vangoo.mysteries.client.render.Songs;
import me.vangoo.mysteries.client.render.SoulLight;
import me.vangoo.mysteries.client.render.Thunders;
import me.vangoo.mysteries.client.render.Tides;
import me.vangoo.mysteries.client.render.Tricks;
import me.vangoo.mysteries.client.render.Weapons;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** What the local Visionary reads off a body rides on its render state, so all that is drawn from it agrees ({@link MindBody}). */
@Mixin(LivingEntityRenderer.class)
abstract class MindBodyStateMixin {

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;F)V",
        at = @At("RETURN"), require = 1)
    private void mysteries_above$readBody(LivingEntity entity, LivingEntityRenderState state, float partial, CallbackInfo ci) {
        MindBody.extract(entity, state, partial);
        Aloft.extract(entity, state, partial);
        Tricks.extract(entity, state, partial);
        Steps.extract(entity, state, partial);
        Deductions.extract(entity, state, partial);
        Currents.extract(entity, state, partial);
        Mirrors.extract(entity, state, partial);
        Shots.extract(entity, state, partial);
        Weapons.extract(entity, state, partial);
        Drenched.extract(entity, state);
        SoulLight.extract(entity, state);
        Tides.extract(entity, state, partial);
        Rages.extract(entity, state, partial);
        Billows.extract(entity, state, partial);
        Gales.extract(entity, state, partial);
        Films.extract(entity, state, partial);
        Songs.extract(entity, state, partial);
        Thunders.extract(entity, state, partial);
    }

    /** The shadow of one who lies is where the feet are: on bare ground it is a grey disc beside the body. */
    @Inject(method = "getShadowRadius(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;)F", at = @At("HEAD"), cancellable = true, require = 1)
    private void mysteries_above$noShadowLying(LivingEntityRenderState state, CallbackInfoReturnable<Float> cir) {
        if (state.hasPose(Pose.SLEEPING)) cir.setReturnValue(0f);
    }
}
