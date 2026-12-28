package me.vangoo.mysteries.client.render

import net.minecraft.client.Camera
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.particle.SingleQuadParticle
import net.minecraft.client.renderer.state.level.QuadParticleRenderState
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.data.AtlasIds
import net.minecraft.resources.Identifier
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.phys.Vec3

/**
 * The flame of a candle in a rite: **vanilla's own**, the picture `small_flame` is drawn with, only in the colour of its candle
 * and as large as the rite wants it. Nothing is laid over it: while a rite holds the candle, vanilla's chance flames stay away
 * (`CandleFlameMixin`), and this one burns in their place without going out between them.
 *
 * The colours are the four of `particle/flame` swapped for four others, as vanilla made its soul fire: `atlases/particles.json`,
 * palettes from `tools/whitetower/flames.py`.
 */
class CandleFlame(level: ClientLevel, private val foot: Vec3, colour: Int, private val size: (Float) -> Float) :
    SingleQuadParticle(level, foot.x, foot.y, foot.z, sprite(colour)) {

    init { hasPhysics = false }

    /** It burns until the rite takes it away. */
    override fun tick() { age++ }

    override fun getLayer(): Layer = Layer.OPAQUE

    override fun getLightCoords(partial: Float): Int = LightCoordsUtil.FULL_BRIGHT

    override fun getQuadSize(partial: Float): Float = SIZE * size(partial)

    /** It grows up from the wick, not out of its own middle. */
    override fun extract(state: QuadParticleRenderState, camera: Camera, partial: Float) {
        val half = getQuadSize(partial)
        if (half < LEAST || LastSights.isShown) return
        y = foot.y + half
        yo = y
        super.extract(state, camera, partial)
    }

    /** A spark off the wick that waits: the same flame, small, that rises and burns down. */
    class Spark(level: ClientLevel, foot: Vec3, colour: Int) : SingleQuadParticle(level, foot.x, foot.y + SIZE, foot.z, sprite(colour)) {
        init {
            hasPhysics = false
            friction = 1f
            lifetime = 16
            xd = (random.nextDouble() - 0.5) * 0.008
            yd = 0.03
            zd = (random.nextDouble() - 0.5) * 0.008
        }

        override fun getLayer(): Layer = Layer.OPAQUE

        override fun getLightCoords(partial: Float): Int = LightCoordsUtil.FULL_BRIGHT

        override fun getQuadSize(partial: Float): Float = SIZE * 0.55f * (1 - (age + partial) / lifetime).coerceIn(0f, 1f)
    }

    companion object {
        /** Half the side of a flame of size 1: the middle of what vanilla rolls for a candle. */
        const val SIZE = 0.08f
        private const val LEAST = 0.006f

        /** What an undyed candle burns with is vanilla's flame as it is. */
        const val PLAIN = 0xFFC45A

        fun name(colour: Int): String = "%06x".format(colour and 0xFFFFFF)

        private fun sprite(colour: Int): TextureAtlasSprite = Minecraft.getInstance().atlasManager.getAtlasOrThrow(AtlasIds.PARTICLES)
            .getSprite(Identifier.withDefaultNamespace(if (colour and 0xFFFFFF == PLAIN) "flame" else "particle/flame_${name(colour)}"))
    }
}
