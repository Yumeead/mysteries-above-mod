package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.buffers.Std140Builder
import me.vangoo.domain.spells.Essence
import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.client.render.arts.Painter
import me.vangoo.mysteries.client.render.arts.ribbon
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.BiomeColors
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.core.BlockPos
import net.minecraft.tags.BlockTags
import net.minecraft.tags.FluidTags
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.levelgen.Heightmap
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The wind that shows a Seafarer the way (Navigation). It is not a thing before the eyes but the weather of the whole place, for
 * these eyes alone: the grass and the crowns of trees lean where one is bound and gusts run over them ([Swaying], `terrain.vsh`), what
 * the place itself sheds flies there, and a few long threads of air go by at a distance. It gets up by degrees, breathes, and
 * dies down by degrees; near the goal all of it runs together to it and goes round it.
 */
object Breeze {

    private class Mote(var at: Vec3, var way: Vec3, val sprite: TextureAtlasSprite, val tint: Int, val size: Float, var high: Double, val lasts: Int, val seed: Int) { var was = at; var age = 0; var floor = at.y - high }
    private class Wisp(var at: Vec3, val high: Double, val seed: Int, val loops: Boolean) { val trail = ArrayDeque<Vec3>().also { it.addLast(at) }; var age = 0; var floor = at.y - high }
    private class Paw(val at: Vec3) { var age = 0 }

    private var goal: Vec3? = null
    private var gust = false
    private var left = 0
    private var age = 0

    /** Which way it blows, level and of the length of one; which way it is turning to. */
    private var heading = Vec3(1.0, 0.0, 0.0)
    private var turning = heading
    private var strength = 0f
    private var was = 0f

    /** How far the gusts have run since it got up, and how far the eye has gone, along it and across. */
    private var run = 0.0
    private var ran = 0.0
    private var along = 0.0
    private var across = 0.0
    private var eye: Vec3? = null

    private val motes = ArrayList<Mote>()
    private val wisps = ArrayList<Wisp>()
    private val paws = ArrayList<Paw>()
    private var next = 0

    fun blow(to: Vec3?, ticks: Int) {
        if (to != null && strength < 0.02f) { age = 0; run = 0.0; ran = 0.0; along = 0.0; across = 0.0 }
        goal = to ?: goal
        gust = false
        left = if (to == null) 0 else ticks
    }

    /** One gust out of [from] towards [to], and it is gone. The wind that shows the way is not to be led astray by it. */
    fun gust(from: Vec3, to: Vec3) {
        if (strength > 0.02f) return
        val way = to.subtract(from).multiply(1.0, 0.0, 1.0).let { if (it.lengthSqr() < 1) return else it.normalize() }
        blow(to.add(way.scale(200.0)), GUST)
        gust = true
        heading = way
        turning = way
    }

    fun clear() {
        goal = null; left = 0; strength = 0f; was = 0f
        motes.clear(); wisps.clear(); paws.clear()
    }

    /** For the shader of the terrain: see `globals.glsl`. */
    @JvmStatic
    fun tell(told: Std140Builder, camera: Vec3): Std140Builder {
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        eye?.let { camera.subtract(it) }?.takeIf { it.lengthSqr() < 64 }?.let {
            along += it.x * heading.x + it.z * heading.z
            across += it.z * heading.x - it.x * heading.z
        }
        eye = camera
        val hard = (was + (strength - was) * partial) * if (ClientOptions.reducedMotion) 0.55f else 1f
        return told.putVec4(heading.x.toFloat(), heading.z.toFloat(), hard, (ran + (run - ran) * partial - along).toFloat())
            .putVec4(across.toFloat(), age + partial, 0f, 0f)
    }

    fun tick(level: ClientLevel, player: LocalPlayer) {
        was = strength
        ran = run
        val to = goal
        if (to != null && left > 0) {
            left--
            if (!gust && age % LOOKS == 0) Guides.toward(level, player.position(), to)?.let { turning = it; if (age == 0) heading = it }
            // Once it has got up it breathes: never still, and never for long at its full strength.
            val swell = if (age < FULL) 1.0 else 0.72 + 0.28 * sin((age - FULL) * 2 * PI / BREATH + PI / 2)
            strength += ((swell - strength) * if (gust) 0.13 else 0.07).toFloat()
        } else strength = (strength - 0.022f).coerceAtLeast(0f)
        if (strength <= 0f && motes.isEmpty() && wisps.isEmpty() && paws.isEmpty()) { goal = null; return }
        age++
        heading = heading.scale(1 - TURNS).add(turning.scale(TURNS)).let { if (it.lengthSqr() < 1e-3) turning else it.normalize() }
        run += FRONTS * (0.4 + 0.6 * strength)

        val calm = ClientOptions.reducedMotion
        if (left > 0) {
            repeat(if (calm) 1 else (strength * SHED).roundToInt()) { if (motes.size < MOTES) shed(level, player) }
            if (age % (if (calm) 24 else 6) == 0 && wisps.size < WISPS) spin(level, player)
            repeat(3) { if (paws.size < PAWS) surface(level, player.position().add(spot(level, 16.0)))?.let { if (level.getFluidState(BlockPos.containing(it.x, it.y - 0.2, it.z)).`is`(FluidTags.WATER)) paws += Paw(it) } }
        }
        motes.removeIf { !drift(level, it) }
        wisps.removeIf { !go(level, it) }
        paws.removeIf { ++it.age > PAW }
    }

    /** Somewhere round the eye, more of it on the side the wind comes from. */
    private fun spot(level: ClientLevel, wide: Double): Vec3 {
        val r = level.random
        return heading.scale(-wide + 1.5 * wide * r.nextDouble()).add(aside().scale((r.nextDouble() * 2 - 1) * wide))
    }

    private fun aside() = Vec3(-heading.z, 0.0, heading.x)

    /** The top of what stands at a place: of the ground under a roof, or the crown of a tree under the sky. */
    private fun surface(level: ClientLevel, at: Vec3): Vec3? {
        val top = level.getHeight(Heightmap.Types.MOTION_BLOCKING, floor(at.x).toInt(), floor(at.z).toInt()).toDouble()
        val y = if (top <= at.y + UNDER_ROOF) top else Guides.floor(level, at, at.y) ?: return null
        return if (y < at.y - 14) null else Vec3(at.x, y, at.z)
    }

    /** Something of the place itself is torn off it: a leaf off a crown, a petal, a blade of grass, sand, snow, spray. */
    private fun shed(level: ClientLevel, player: LocalPlayer) {
        val at = surface(level, player.position().add(spot(level, WIDE))) ?: return
        val r = level.random
        val ground = BlockPos.containing(at.x, at.y - 0.05, at.z)
        val below = level.getBlockState(ground)
        val grown = level.getBlockState(ground.above())
        fun pic(state: BlockState) = Minecraft.getInstance().modelManager.blockStateModelSet.getParticleMaterial(state).sprite()
        val (sprite, tint, texels) = when {
            level.getFluidState(ground).`is`(FluidTags.WATER) -> Triple(pic(SNOW), 0xD6ECF2, 1)
            below.`is`(BlockTags.LEAVES) -> Triple(pic(below), leafy(level, ground, below), 3)
            grown.`is`(BlockTags.FLOWERS) -> Triple(pic(grown), 0xFFFFFF, 2)
            below.`is`(Blocks.GRASS_BLOCK) -> if (r.nextInt(4) == 0) Triple(pic(LEAF), LEAFY[r.nextInt(LEAFY.size)], 3) else Triple(pic(GRASS), BiomeColors.getAverageGrassColor(level, ground) and 0xFFFFFF, 3)
            below.`is`(BlockTags.SAND) || below.`is`(BlockTags.DIRT) || below.`is`(BlockTags.SNOW) -> Triple(pic(below), 0xF0F0F0, 1)
            // Bare rock has little to give.
            r.nextInt(3) == 0 && !below.isAir -> Triple(pic(below), 0xD8D8D8, 1)
            else -> return
        }
        val high = 0.15 + 2.6 * r.nextDouble() * r.nextDouble()
        motes += Mote(at.add(0.0, 0.1, 0.0), heading.scale(0.1), sprite, tint, (texels + r.nextInt(2)) / 16f, high, 55 + r.nextInt(50), next++)
    }

    /** Pictures of leaves are grey, but for those that have a colour of their own. */
    private fun leafy(level: ClientLevel, at: BlockPos, state: BlockState): Int = when (state.block) {
        Blocks.CHERRY_LEAVES, Blocks.AZALEA_LEAVES, Blocks.FLOWERING_AZALEA_LEAVES, Blocks.PALE_OAK_LEAVES -> 0xFFFFFF
        Blocks.SPRUCE_LEAVES -> 0x619961
        Blocks.BIRCH_LEAVES -> 0x80A755
        else -> BiomeColors.getAverageFoliageColor(level, at) and 0xFFFFFF
    }

    /** Which way the air goes at [at]: with the rest of it, and when the goal is near, to the goal and round it. */
    private fun flow(at: Vec3): Vec3 {
        val to = goal?.subtract(at) ?: return heading
        val far = to.horizontalDistance()
        if (far > NEAR) return heading
        val inward = Vec3(to.x, 0.0, to.z).scale(1 / far.coerceAtLeast(0.01))
        val round = Vec3(-inward.z, 0.0, inward.x)
        val turn = ease((ROUND - far) / ROUND)
        return heading.scale(far / NEAR).add(inward.scale(1 - far / NEAR)).normalize().scale(1 - turn).add(round.scale(1.1 * turn)).add(inward.scale(0.25 * turn)).add(0.0, 0.2 * turn, 0.0)
    }

    private fun drift(level: ClientLevel, m: Mote): Boolean {
        m.was = m.at
        if (++m.age > m.lasts) return false
        val a = m.age * 0.17 + m.seed
        if ((m.age + m.seed) % 4 == 0) Guides.floor(level, m.at, m.at.y)?.let { m.floor = it }
        val blows = flow(m.at)
        // It rises as it is caught, then keeps its height over the ground, up hills and down them.
        val up = ((m.floor + m.high - m.at.y) * 0.08).coerceIn(-0.09, 0.16) + 0.035 * sin(a * 1.3) + blows.y
        val want = blows.scale((0.24 + 0.34 * strength) * (0.8 + 0.4 * ((m.seed * 37 % 100) / 100.0))).add(-blows.z * 0.07 * sin(a), up - blows.y, blows.x * 0.07 * sin(a))
        m.way = m.way.lerp(want, 0.14)
        val then = m.at.add(m.way)
        val into = BlockPos.containing(then)
        // Before a wall it goes up along it.
        if (!level.getBlockState(into).getCollisionShape(level, into).isEmpty) { m.way = Vec3(m.way.x * 0.2, 0.16, m.way.z * 0.2); m.floor += 0.3; m.at = m.at.add(0.0, 0.16, 0.0) } else m.at = then
        return true
    }

    private fun spin(level: ClientLevel, player: LocalPlayer) {
        val r = level.random
        // Never right before the eyes: to this side or to that.
        val side = (3.0 + 11 * r.nextDouble()) * if (next % 2 == 0) 1 else -1
        val at = surface(level, player.position().add(heading.scale(-9 + 13 * r.nextDouble())).add(aside().scale(side))) ?: return
        val high = 0.7 + 3.4 * r.nextDouble()
        wisps += Wisp(at.add(0.0, high, 0.0), high, next++, r.nextInt(5) < 2)
    }

    private fun go(level: ClientLevel, t: Wisp): Boolean {
        t.age++
        if (t.age > SPUN) {
            // Its tail comes up with its head.
            repeat(2) { if (t.trail.isNotEmpty()) t.trail.removeFirst() }
            return t.trail.size > 2
        }
        if (t.age % 3 == 0) Guides.floor(level, t.at, t.at.y)?.let { t.floor = it }
        // It ends where one is bound: only what is light goes round there.
        if (goal.let { it != null && it.subtract(t.at).horizontalDistance() < ROUND }) t.age = SPUN
        val blows = flow(t.at)
        val a = t.age * 0.13 + t.seed
        val curl = t.age - CURLS
        val way = if (t.loops && curl in 0 until CURL) {
            // The wind turns over once, and goes on.
            val turn = 2 * PI * curl / CURL
            blows.scale(0.55 * cos(turn) + 0.12).add(-blows.z * 0.06, 0.55 * sin(turn), blows.x * 0.06)
        } else blows.scale(0.72).add(-blows.z * 0.16 * sin(a), ((t.floor + t.high - t.at.y) * 0.12).coerceIn(-0.2, 0.35) + 0.07 * cos(a * 1.4), blows.x * 0.16 * sin(a))
        t.at = t.at.add(way)
        t.trail.addLast(t.at)
        if (t.trail.size > LONG) t.trail.removeFirst()
        return true
    }

    // ── Drawing ─────────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext, level: ClientLevel, partial: Float) {
        if (motes.isEmpty() && wisps.isEmpty() && paws.isEmpty()) return
        val camera = context.levelState().cameraRenderState.pos
        val light = Waters.lit(level, camera, camera.add(0.0, 1.0, 0.0))
        val winds = Winds(context, level, light)
        for (m in motes) {
            val t = m.age + partial
            val size = m.size * (ease(t / 7.0) * ease((m.lasts - t) / 9.0)).toFloat()
            if (size > 0.01f) winds.tumble(m.was.lerp(m.at, partial.toDouble()), m.sprite, m.tint, size, t * (0.22f + 0.02f * (m.seed % 9)) + m.seed, m.seed)
        }
        winds.submit()

        val painter = Painter(context.poseStack(), context.submitNodeCollector(), light)
        for (t in wisps) {
            val n = t.trail.size
            if (n < 3) continue
            // Between two ticks each place of it goes on towards the next: it glides, and does not step.
            val line = List(n) { i -> t.trail[i].lerp(t.trail[minOf(i + 1, n - 1)], if (i == n - 1) 0.0 else partial.toDouble()).subtract(camera).let { Vector3f(it.x.toFloat(), it.y.toFloat(), it.z.toFloat()) } }
            val there = (ease((t.age + partial) / 9.0) * (0.35 + 0.65 * strength)).toFloat()
            painter.ribbon(Essence.WIND, line, (t.age + partial) * 0.3f, 0.05f, wide = { q -> (0.06f + 0.008f * line[(q * (n - 1)).toInt()].length()) * there * smooth(q * 2.2f) * smooth((1 - q) * 7) }, worn = { q -> 0.12f + 0.5f * (1 - q) + 0.35f * (1 - there) })
        }
        painter.submit()
        if (paws.isNotEmpty()) paws(context, camera, light, partial)
    }

    /** Cat's-paws on the water: short curved lines of ruffle that run with the wind. */
    private fun paws(context: LevelRenderContext, camera: Vec3, light: Int, partial: Float) {
        val waters = Waters(paws[0].at, camera)
        val side = aside()
        for (paw in paws) {
            val t = (paw.age + partial) / PAW
            val half = 0.35 + 0.8 * t
            val mid = paw.at.add(heading.scale(2.6 * t)).add(0.0, 0.03, 0.0)
            waters.froth(9, { k -> val x = k / 4.0 - 1; mid.add(side.scale(x * half)).add(heading.scale(0.3 * (1 - x * x))) }, { heading.scale(-0.14) }) { k -> 1.9 * sin(PI * t) * ease(1 - abs(k / 4.0 - 1)) }
        }
        waters.submit(context.poseStack(), context.submitNodeCollector(), camera, light)
    }

    private val SNOW: BlockState = Blocks.SNOW_BLOCK.defaultBlockState()
    private val LEAF: BlockState = Blocks.OAK_LEAVES.defaultBlockState()
    private val GRASS: BlockState = Blocks.SHORT_GRASS.defaultBlockState()
    private val LEAFY = intArrayOf(0x7FA648, 0x9DB552, 0xB9A651, 0x6C9440)

    /** Ticks between two looks for the way, how much of a turn is taken in one, how long it blows its hardest and how long a breath is. */
    private const val LOOKS = 15
    private const val TURNS = 0.06
    private const val FULL = 90
    private const val BREATH = 170.0
    /** Blocks a tick that a gust runs over the field. */
    private const val FRONTS = 0.42
    private const val SHED = 5.4
    private const val MOTES = 280
    private const val WIDE = 20.0
    private const val UNDER_ROOF = 9.0
    private const val WISPS = 10
    private const val LONG = 22
    private const val SPUN = 58
    private const val CURLS = 20
    private const val CURL = 13
    private const val PAW = 26
    private const val GUST = 34
    private const val PAWS = 22
    private const val NEAR = 26.0
    private const val ROUND = 5.0
}
