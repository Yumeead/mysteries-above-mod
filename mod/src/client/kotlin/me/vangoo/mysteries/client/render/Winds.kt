package me.vangoo.mysteries.client.render

import me.vangoo.domain.spells.Essence
import me.vangoo.mysteries.client.render.arts.Painter
import me.vangoo.mysteries.client.render.arts.chance
import me.vangoo.mysteries.client.render.arts.ribbon
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.BiomeColors
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.TextureAtlas
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.core.BlockPos
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * The Tyrant's wind. Air is not seen: what is seen is the world bent through it ([Refraction.Kind.BLADE]) and what it has torn
 * off the place it went over ([litter]), with a few thin streaks to tell which way it runs.
 */
internal class Winds(private val context: LevelRenderContext, private val level: ClientLevel, private val light: Int) {

    private val camera = context.levelState().cameraRenderState.pos
    private class Blade(val at: Vec3, val across: Vec3, val up: Vec3, val strength: Float, val phase: Float)
    private val blades = ArrayList<Blade>()
    private val scraps = Mesh()

    private fun v(p: Vec3) = Vector3f((p.x - camera.x).toFloat(), (p.y - camera.y).toFloat(), (p.z - camera.z).toFloat())

    /** A sickle of air flying [way], its edge lying along [across]; [half] of it, in blocks, to either side. */
    fun blade(at: Vec3, way: Vec3, across: Vec3, half: Double, age: Float, strength: Float) {
        // Seen along its flat it would be a line: the less of its breadth is in sight, the more it leans up to show it.
        val view = at.subtract(camera).normalize()
        val seen = kotlin.math.abs(across.cross(way).normalize().dot(view))
        val up = across.cross(view).normalize().let { if (it.y < 0) it.scale(-1.0) else it }
        val lean = way.scale(0.15 + seen).add(up.scale(0.75 * (1 - seen))).let { it.subtract(across.scale(it.dot(across))) }.normalize()
        blades += Blade(at, across.scale(half), lean.scale(half), strength, age * 0.05f)
    }

    /** Streaks of wind along [path] (a place for every share 0 → 1 of what is seen of it now), going round one another. */
    fun streaks(path: (Double) -> Vec3, count: Int, open: Double, wide: Float, age: Float, there: Float = 1f, seed: Int = 0) {
        if (there <= 0.02f) return
        val painter = Painter(context.poseStack(), context.submitNodeCollector(), light)
        for (k in 0 until count) {
            // Each its own piece of the way, its own bend: strands that keep step make a rope of it.
            val (from, to) = if (count == 1) 0.0 to 1.0 else 0.5 * chance(k, seed, 1) to 0.72 + 0.28 * chance(k, seed, 2)
            val points = List(15) { j ->
                val q = from + (to - from) * j / 14.0
                val way = path((q + 0.03).coerceAtMost(1.0)).subtract(path((q - 0.03).coerceAtLeast(0.0))).normalize()
                val side = way.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
                val a = k * 2.4 + q * (1.1 + 1.3 * chance(k, 3, 3)) - age * 0.12
                val r = open * (0.35 + 0.9 * chance(k, 4, 4)) * (1.25 - 0.8 * q) + 0.05 * sin(q * 13 - age * 0.6 + k)
                v(path(q).add(side.scale(cos(a) * r)).add(side.cross(way).scale(sin(a) * r)))
            }
            painter.ribbon(Essence.WIND, points, age * 0.5f, 0.05f, wide = { q -> wide * there * smooth(q * 4) * smooth((1 - q) * 6) }, worn = { q -> 0.3f + 0.6f * (1 - q) + 0.4f * (1 - there) })
        }
        painter.submit()
    }

    /**
     * What the wind has torn off the ground under [path]: [many] scraps of the very blocks there. The front passes [speed]
     * blocks a tick over [long] blocks; each scrap goes up as it comes by, is drawn along, tumbles and falls.
     */
    fun litter(path: (Double) -> Vec3, way: Vec3, long: Double, speed: Double, many: Int, age: Float, lift: Double = 1.4, drag: Double = 2.2, seed: Int = 0) {
        val side = way.cross(Vec3(0.0, 1.0, 0.0)).normalize()
        for (i in 0 until many) {
            val s = long * chance(i, seed, 1)
            val t = age - s / speed - 1.5 * chance(i, seed, 2)
            val span = 16 + 14 * chance(i, seed, 3)
            if (t < 0 || t > span) continue
            val q = t / span
            val foot = path(s / long)
            val under = BlockPos.containing(foot.x, foot.y, foot.z).let { p -> (0..3).map { p.below(it) }.firstOrNull { !level.getBlockState(it).isAir && level.getBlockState(it).isSolidRender } } ?: continue
            val (sprite, tint) = scrap(under, i)
            val along = drag * (1 - (1 - q) * (1 - q)) * (0.5 + 0.8 * chance(i, seed, 4))
            val out = (chance(i, seed, 5) - 0.5) * (0.5 + 1.5 * q)
            val high = lift * (0.3 + chance(i, seed, 6)) * (3.6 * q * (1 - q)) + 0.03
            val at = Vec3(foot.x, under.y + 1.0, foot.z).add(way.scale(along)).add(side.scale(out)).add(0.0, high, 0.0)
            tumble(at, sprite, tint, ((if (tint == EARTH) 2 else 4) + (3 * chance(i, seed, 7)).toInt()) / 16f, (age * (0.25f + 0.35f * chance(i, seed, 8)) + i * 2f), i)
        }
    }

    private fun scrap(at: BlockPos, i: Int): Pair<TextureAtlasSprite, Int> {
        val models = Minecraft.getInstance().modelManager.blockStateModelSet
        val state = level.getBlockState(at)
        if (state.`is`(Blocks.GRASS_BLOCK) && i % 7 != 0) return models.get(Blocks.SHORT_GRASS.defaultBlockState()).particleMaterial().sprite() to blend(BiomeColors.getAverageGrassColor(level, at) and 0xFFFFFF, 0xFFFFFF, 0.25f)
        return models.get(state).particleMaterial().sprite() to EARTH
    }

    /** One scrap: a square of the block's own pixels, turning over as it goes. */
    private fun tumble(at: Vec3, sprite: TextureAtlasSprite, tint: Int, size: Float, turn: Float, i: Int) {
        val a = Vector3f(cos(turn), 0.4f * sin(turn * 0.7f), sin(turn)).normalize(size / 2)
        val b = Vector3f(-sin(turn * 0.6f), cos(turn * 0.8f), 0.5f).cross(a).normalize(size / 2)
        // Right at the eye a blade of grass is a tree.
        if (at.distanceTo(camera) < 1.4) return
        val p = v(at)
        val n = (size * 16).toInt().coerceAtLeast(1)
        // Grass is only in the lower part of its picture.
        val (x, y) = floor(chance(i, 3, 3) * (12 - n)).toInt() + 2 to floor(7 + chance(i, 4, 4) * (9 - n)).toInt()
        fun u(k: Int) = sprite.u0 + (sprite.u1 - sprite.u0) * k / 16f
        fun w(k: Int) = sprite.v0 + (sprite.v1 - sprite.v0) * k / 16f
        // Whichever side is towards the eye is the one that is lit.
        if (Vector3f(a).cross(b).dot(p) > 0) a.negate()
        scraps.quad(Vector3f(p).sub(a).sub(b), Vector3f(p).add(a).sub(b), Vector3f(p).add(a).add(b), Vector3f(p).sub(a).add(b), floatArrayOf(u(x), w(y + n), u(x + n), w(y + n), u(x + n), w(y), u(x), w(y)), tint, Vector3f(0f, 1f, 0f))
    }

    val bending: Boolean get() = blades.isNotEmpty()

    fun submit() {
        scraps.submit(context.poseStack(), context.submitNodeCollector(), RenderTypes.entityCutout(TextureAtlas.LOCATION_BLOCKS), light)
        if (blades.isEmpty()) return
        val drawn = blades.toList()
        if (ShaderPacks.inUse) {
            // The bending cannot be shown there: what is left is the light its edge catches.
            context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.lightning()) { pose, buffer ->
                for (b in drawn) for (row in 0..2) {
                    fun p(a: Double) = b.at.add(b.across.scale(sin(a) * (1 - 0.05 * row))).add(b.up.scale(cos(a) * (1 - 0.13 * row) - 0.55))
                    for (k in 0 until 18) { val a = -1.25 + 2.5 * k / 18; pixelLine(pose, buffer, camera, p(a), p(a + 2.5 / 18), argbOf(PALE, b.strength * (0.55f - 0.2f * row) * cos(a * 1.2).toFloat().coerceAtLeast(0f)), PIXEL * (1.4 - 0.3 * row)) }
                }
            }
            return
        }
        if (!Refraction.ready) return
        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), Refraction.TYPE) { pose, buffer ->
            for (b in drawn) Refraction.blade(pose, buffer, camera, b.at, b.across, b.up, b.strength, PALE, b.phase)
        }
    }

    private companion object { const val PALE = 0xDDF1F2; const val EARTH = 0xC4C4C4 }
}
