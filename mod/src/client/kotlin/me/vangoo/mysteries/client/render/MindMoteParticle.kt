package me.vangoo.mysteries.client.render

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.particle.Particle
import net.minecraft.client.particle.ParticleProvider
import net.minecraft.client.particle.SingleQuadParticle
import net.minecraft.client.particle.SpriteSet
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.core.particles.ColorParticleOption
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.RandomSource
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * A thought: the spirit mote's diamond with an oily film for a rim, and it **swims**. Where a mote rises, this one
 * keeps a heading and sways along it like a fish, bobbing a little, never climbing — thoughts drift through a mind as
 * fish through water, which is what the Sea of the Mind World is full of.
 *
 * Built on the parent without velocity: vanilla's would add a random spread (trap 6), and the heading is the whole
 * point. Sent `count = 0`, the deltas are the heading; with none, it picks its own.
 */
class MindMoteParticle private constructor(
    level: ClientLevel,
    x: Double,
    y: Double,
    z: Double,
    xd: Double,
    zd: Double,
    options: ColorParticleOption,
    sprite: TextureAtlasSprite,
) : SingleQuadParticle(level, x, y, z, sprite) {

    private var heading = if (xd * xd + zd * zd > 1e-8) atan2(zd, xd) else level.random.nextDouble() * 2 * Math.PI
    private val speed = MIN_SPEED + level.random.nextDouble() * (MAX_SPEED - MIN_SPEED)
    private val phase = level.random.nextDouble() * 2 * Math.PI
    private val peakSize = BASE_SIZE * (0.8f + level.random.nextFloat() * 0.4f)

    init {
        // The pathway's colour over the film, lightly: a full tint would drown the rainbow in it.
        setColor(lighten(options.red), lighten(options.green), lighten(options.blue))
        lifetime = level.random.nextIntBetweenInclusive(MIN_LIFETIME, MAX_LIFETIME)
        gravity = 0f
        friction = 1f
        hasPhysics = false
        quadSize = peakSize
        alpha = 0f
    }

    override fun getLayer(): SingleQuadParticle.Layer = SingleQuadParticle.Layer.TRANSLUCENT

    override fun getLightCoords(partialTick: Float): Int = LightCoordsUtil.FULL_BRIGHT

    override fun tick() {
        // The tail beats: the heading sways from side to side, and the body goes where it points.
        heading += sin(age * SWAY_RATE + phase) * SWAY
        xd = cos(heading) * speed
        zd = sin(heading) * speed
        yd = sin(age * BOB_RATE + phase) * BOB
        super.tick()
        if (!isAlive) return
        val fadeIn = (age / FADE_IN).coerceAtMost(1f)
        val fadeOut = ((lifetime - age) / FADE_OUT).coerceIn(0f, 1f)
        alpha = minOf(fadeIn, fadeOut)
        quadSize = peakSize * (0.6f + 0.4f * alpha)
    }

    /** Holds the set, not a sprite: the atlas is not there yet when providers are registered (trap 5). */
    class Provider(private val sprites: SpriteSet) : ParticleProvider<ColorParticleOption> {
        override fun createParticle(
            options: ColorParticleOption,
            level: ClientLevel,
            x: Double,
            y: Double,
            z: Double,
            xd: Double,
            yd: Double,
            zd: Double,
            random: RandomSource,
        ): Particle = MindMoteParticle(level, x, y, z, xd, zd, options, sprites.get(random))
    }

    private companion object {
        const val MIN_LIFETIME = 40
        const val MAX_LIFETIME = 70
        const val BASE_SIZE = 0.08f
        const val MIN_SPEED = 0.015
        const val MAX_SPEED = 0.035
        const val SWAY = 0.12
        const val SWAY_RATE = 0.45
        const val BOB = 0.004
        const val BOB_RATE = 0.2
        const val FADE_IN = 8f
        const val FADE_OUT = 15f

        fun lighten(channel: Float): Float = 0.55f + 0.45f * channel
    }
}
