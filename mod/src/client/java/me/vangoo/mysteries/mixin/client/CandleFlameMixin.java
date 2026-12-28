package me.vangoo.mysteries.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import me.vangoo.mysteries.client.render.Rites;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractCandleBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A candle in a rite has one flame, and the rite keeps it ({@link me.vangoo.mysteries.client.render.CandleFlame}).
 *
 * <p>Vanilla lights a new orange flame over a burning candle now and then, by chance; over the rite's own it would be a second
 * fire in another colour, and its black smoke hides a flame this small. The block has no property for it and Fabric no hook.
 * The crackle stays.
 */
@Mixin(AbstractCandleBlock.class)
abstract class CandleFlameMixin {

    @WrapWithCondition(method = "addParticlesAndSound", require = 2,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"))
    private static boolean mysteries_above$oneFlame(Level level, ParticleOptions what, double x, double y, double z, double dx, double dy, double dz) {
        return !Rites.burns(x, y, z);
    }
}
