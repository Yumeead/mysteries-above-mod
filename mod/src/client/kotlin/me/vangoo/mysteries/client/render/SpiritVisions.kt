package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.PrimitiveTopology
import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.DepthStencilState
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.platform.CompareOp
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.entity.SpiritDweller
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.SpiritMarkPayload
import me.vangoo.mysteries.net.payload.SpiritVillagePayload
import me.vangoo.mysteries.world.SpiritWorld
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance
import net.minecraft.sounds.SoundSource
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What there is to see in the Spirit World besides its colours ([SpiritSea]) and its dwellers ([SpiritBodies]), and what
 * there is to hear (Door plan, §4.1–4.2):
 *
 * - the **projections** of real villages: the outline of their houses in light, roofs solid, walls dissolving downwards;
 * - far steady **lights** over lodestones, and a Traveller's **thread** back to where they came in;
 * - the seven lights drawing themselves up as one stops ([stillness]);
 * - the sea's own swell, which dies down as something begins to look back, and as the sea lets go of one ([ebb]).
 *
 * Stillness is this client's alone; the rest comes once from the server and is kept until one leaves.
 */
object SpiritVisions {

    /**
     * Light of its own colour that nothing hides itself behind and no fog swallows: a village half a mile off is to be seen
     * from here. Vanilla's lightning both fades with fog and writes depth.
     */
    private val PIPELINE: RenderPipeline = RenderPipeline.builder()
        .withLocation(modId("pipeline/spirit_glow"))
        .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
        .withVertexShader("core/position_color")
        .withFragmentShader("core/position_color")
        .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
        .withPrimitiveTopology(PrimitiveTopology.QUADS)
        .withCull(false)
        .withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        .withColorTargetState(ColorTargetState(BlendFunction.LIGHTNING))
        .build()
        // Vanilla's lightning would do for a pack, but it writes depth, and the pack's painted sky then leaves black holes.
        .let { ShaderPacks.assign(it, "BASIC") }

    val GLOW: RenderType = RenderType.create("mysteries_above_spirit_glow", RenderSetup.builder(PIPELINE).createRenderSetup())

    // ── what is kept ────────────────────────────────────────────────────────

    /** [quads]: four corners of x, y, z off the middle and a colour, then the way the quad faces: 0 up, 1–4 the sides. */
    private class Village(val at: Vec3, val quads: IntArray) { var age = 0 }

    private class Mark(val at: Vec3, val kind: SpiritMarkPayload.Kind) { var age = 0 }

    private val villages = ArrayList<Village>()
    private val marks = ArrayList<Mark>()
    private var world: ClientLevel? = null
    private var swell: Swell? = null

    /** 0 on the move, 1 once one has hung still a while. */
    private var still = 0f
    private var stillWas = 0f
    private var last = Vec3.ZERO

    fun stillness(partial: Float): Float = stillWas + (still - stillWas) * partial

    fun accept(payload: SpiritVillagePayload) {
        val at = Vec3.atLowerCornerOf(payload.at)
        if (villages.none { it.at == at }) villages += Village(at, outline(payload.houses))
    }

    /** The sea is letting go of one: 0 it holds, 1 its last light is out. */
    private var ebbing = false
    private var ebb = 0f
    private var ebbWas = 0f

    fun ebb(partial: Float): Float = ebbWas + (ebb - ebbWas) * partial

    fun accept(payload: SpiritMarkPayload) {
        if (payload.kind == SpiritMarkPayload.Kind.EBB || payload.kind == SpiritMarkPayload.Kind.FLOW) {
            ebbing = payload.kind == SpiritMarkPayload.Kind.EBB
            return
        }
        if (marks.none { it.at == payload.at && it.kind == payload.kind }) marks += Mark(payload.at, payload.kind)
    }

    fun clear() {
        villages.clear()
        marks.clear()
        still = 0f
        ebbing = false
        ebb = 0f
        ebbWas = 0f
        world = null
        swell = null
    }

    fun tick() {
        val mc = Minecraft.getInstance()
        val level = mc.level
        val player = mc.player
        if (level == null || player == null || level.dimension() != SpiritWorld.LEVEL) {
            if (world != null) clear()
            return
        }
        if (mc.isPaused) return
        world = level
        val moved = player.position().distanceTo(last)
        last = player.position()
        stillWas = still
        still = (still + if (moved < STILL_SPEED) 1f / STILL_TICKS else -3f / STILL_TICKS).coerceIn(0f, 1f)
        for (village in villages) village.age++
        for (mark in marks) mark.age++
        ebbWas = ebb
        ebb = (ebb + if (ebbing) 1f / SpiritMarkPayload.EBB_TICKS else -3f / SpiritMarkPayload.EBB_TICKS).coerceIn(0f, 1f)
        if (swell == null || swell!!.isStopped) swell = Swell(player).also(mc.soundManager::play)
    }

    // ── drawing ─────────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        if (world == null || mc.level !== world) return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        val time = DreamLayer.seconds() * if (ClientOptions.reducedMotion) 0f else 1f

        val near = villages.sortedBy { it.at.distanceToSqr(camera) }.take(MOST_VILLAGES)
        if (near.isNotEmpty() || marks.isNotEmpty()) collector.submitCustomGeometry(poses, GLOW) { pose, buffer ->
            for (village in near) village(pose, buffer, camera, village, village.age + partial, time)
            for (mark in marks) when (mark.kind) {
                SpiritMarkPayload.Kind.LODESTONE -> star(pose, buffer, camera, mark, mark.age + partial, time)
                SpiritMarkPayload.Kind.ENTRY -> thread(pose, buffer, camera, player.getPosition(partial), mark, mark.age + partial, time)
                else -> {}
            }
        }
    }

    /**
     * Under a shader pack nothing is seen past the sheet its sky is painted on ([SpiritSea.submit]). So each point is
     * brought in along its own line of sight, the further the more, and never as far as the sheet: on the screen it stays
     * where it was. Answers the share of the way.
     */
    private fun nearer(distance: Double): Double {
        if (!ShaderPacks.inUse) return 1.0
        val limit = Minecraft.getInstance().options.effectiveRenderDistance * 16 * 0.4
        return limit / (limit + distance)
    }

    // ── villages ────────────────────────────────────────────────────────────

    /** The skin of the houses: roofs, and walls where a neighbour stands lower, runs of the same height in one piece. */
    private fun outline(houses: List<SpiritVillagePayload.House>): IntArray {
        val out = ArrayList<Int>()
        for (house in houses) {
            val (w, d) = house.width to house.depth
            fun high(x: Int, z: Int) = if (x in 0 until w && z in 0 until d) house.high[x * d + z].toInt() else Int.MIN_VALUE
            fun low(x: Int, z: Int) = house.low[x * d + z].toInt()
            fun there(x: Int, z: Int) = x in 0 until w && z in 0 until d && high(x, z) > low(x, z)
            fun tint(x: Int, z: Int) = house.tint[x * d + z].toInt().let { (it shr 11 and 0x1F shl 19) or (it shr 5 and 0x3F shl 10) or (it and 0x1F shl 3) }
            fun quad(face: Int, rgb: Int, vararg p: Int) { p.forEach(out::add); out += rgb; out += face }

            for (x in 0 until w) {
                var z = 0
                while (z < d) {
                    if (!there(x, z)) { z++; continue }
                    var end = z + 1
                    while (end < d && there(x, end) && high(x, end) == high(x, z) && tint(x, end) == tint(x, z)) end++
                    val (px, pz) = house.x + x to house.z + z
                    val (y, qz) = high(x, z) to house.z + end
                    quad(0, tint(x, z), px, y, pz, px + 1, y, pz, px + 1, y, qz, px, y, qz)
                    z = end
                }
            }
            // Walls: along each edge between columns, the taller one shows down to its neighbour's top.
            fun walls(along: Int, across: Int, face: Int, cell: (Int, Int) -> Pair<Int, Int>, dx: Int, dz: Int, put: (Int, Int, Int, Int, Int, Int) -> Unit) {
                for (a in 0 until across) {
                    var b = 0
                    fun span(b: Int): Triple<Int, Int, Int>? {
                        val (x, z) = cell(a, b)
                        if (!there(x, z)) return null
                        val foot = if (there(x + dx, z + dz)) max(low(x, z), high(x + dx, z + dz)) else low(x, z)
                        return if (foot < high(x, z)) Triple(foot, high(x, z), tint(x, z)) else null
                    }
                    while (b < along) {
                        val here = span(b)
                        if (here == null) { b++; continue }
                        var end = b + 1
                        while (end < along && span(end) == here) end++
                        put(a, b, end, here.first, here.second, here.third)
                        b = end
                    }
                }
            }
            val (hx, hz) = house.x to house.z
            walls(d, w, 1, { a, b -> a to b }, 1, 0) { a, b, e, l, h, c -> quad(1, c, hx + a + 1, h, hz + b, hx + a + 1, h, hz + e, hx + a + 1, l, hz + e, hx + a + 1, l, hz + b) }
            walls(d, w, 2, { a, b -> a to b }, -1, 0) { a, b, e, l, h, c -> quad(2, c, hx + a, h, hz + b, hx + a, h, hz + e, hx + a, l, hz + e, hx + a, l, hz + b) }
            walls(w, d, 3, { a, b -> b to a }, 0, 1) { a, b, e, l, h, c -> quad(3, c, hx + b, h, hz + a + 1, hx + e, h, hz + a + 1, hx + e, l, hz + a + 1, hx + b, l, hz + a + 1) }
            walls(w, d, 4, { a, b -> b to a }, 0, -1) { a, b, e, l, h, c -> quad(4, c, hx + b, h, hz + a, hx + e, h, hz + a, hx + e, l, hz + a, hx + b, l, hz + a) }
        }
        return out.toIntArray()
    }

    private fun village(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, v: Village, age: Float, time: Float) {
        val sway = Vec3(0.0, 0.6 * sin(time * 0.35 + v.at.x), 0.0)
        val to = v.at.add(sway).subtract(camera)
        val far = to.length()
        // It comes up out of the colours, and is a ghost of itself far away.
        val shown = fade(age / 60f) * (0.35f + 0.65f * exp(-far / 260).toFloat()) * VILLAGE_ALPHA * (1 - 0.85f * ebb)
        val q = v.quads
        for (i in q.indices step QUAD) {
            val face = q[i + 13]
            val (x, y, z) = Triple(to.x + q[i], to.y + q[i + 1], to.z + q[i + 2])
            // Only what faces one: a wall seen from behind would be the inside of a house.
            val turned = when (face) { 0 -> y < 0; 1 -> x < 0; 2 -> x > 0; 3 -> z < 0; else -> z > 0 }
            if (!turned) continue
            val rgb = pale(q[i + 12], if (face == 0) 0.40f else 0.55f)
            // Light runs over it slowly, as over anything here.
            val flow = 0.82f + 0.18f * sin(time * 0.5f + (q[i] + v.at.x.toFloat()) * 0.09f + q[i + 2] * 0.06f)
            for (c in 0 until 4) {
                val h = q[i + c * 3 + 1]
                // Walls dissolve downwards; a roof is whole, and brighter than its walls.
                val a = shown * flow * if (face == 0) (if (h <= 1) 0.35f else 1f) else 0.18f + 0.55f * fade((h + 1) / 9f)
                val (px, py, pz) = Triple(to.x + q[i + c * 3], to.y + h, to.z + q[i + c * 3 + 2])
                val near = nearer(sqrt(px * px + py * py + pz * pz))
                buffer.addVertex(pose, (px * near).toFloat(), (py * near).toFloat(), (pz * near).toFloat()).setColor(argb(a, rgb))
            }
        }
    }

    // ── what one steers by ──────────────────────────────────────────────────

    /** A lodestone's light: a small hard star that is as large from afar as from near, on a thin upright ray. */
    private fun star(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, m: Mark, age: Float, time: Float) {
        val to = m.at.subtract(camera)
        val far = to.length()
        val near = nearer(far)
        val shown = fade(age / 60f) * fade(((far - 3) / 8).toFloat())
        val at = to.scale(near)
        val size = max(0.5, far * 0.010) * near
        val right = to.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        val up = right.cross(to.normalize())
        val pulse = 0.9f + 0.1f * sin(time * 0.8f + m.at.x.toFloat())
        fun sheet(w: Double, h: Double, core: Float, rim: Float, rgb: Int) {
            // Four quarters, bright in the middle and gone at the points.
            for ((a, b) in listOf(right.scale(w) to up.scale(h), up.scale(h) to right.scale(-w), right.scale(-w) to up.scale(-h), up.scale(-h) to right.scale(w))) {
                put(pose, buffer, at, argb(shown * core * pulse, rgb))
                put(pose, buffer, at.add(a), argb(shown * rim, rgb))
                put(pose, buffer, at.add(a.add(b).scale(0.28)), argb(shown * (core * 0.35f + rim) * pulse, rgb))
                put(pose, buffer, at.add(b), argb(shown * rim, rgb))
            }
        }
        sheet(size, size, 1f, 0f, 0xFFFFFF)
        sheet(size * 3.2, size * 3.2, 0.42f, 0f, LODESTONE_LIGHT)
        sheet(size * 0.35, size * 22, 0.75f, 0f, LODESTONE_LIGHT)
    }

    /** The thread back to the door one came in by: thin as a hair, it hangs and stirs, and light runs along it homewards. */
    private fun thread(pose: PoseStack.Pose, buffer: VertexConsumer, camera: Vec3, body: Vec3, m: Mark, age: Float, time: Float) {
        val from = body.add(0.0, 0.9, 0.0)
        val span = m.at.subtract(from)
        val far = span.length()
        val shown = fade(age / 60f) * fade(((far - 6) / 10).toFloat())
        if (shown <= 0f) return
        val way = span.normalize()
        val side = way.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        fun point(s: Double): Vec3 {
            val loose = sin(PI * s / far).coerceAtLeast(0.0) * min(1.0, s / 12)
            return from.add(way.scale(s)).add(side.scale(loose * 1.6 * sin(s * 0.11 - time * 0.4))).add(0.0, loose * (-2.2 + 0.9 * sin(s * 0.07 + time * 0.3)), 0.0)
        }
        var s = 1.2
        var was: Vec3? = null
        var wasEdge = Vec3.ZERO
        var wasColour = 0
        while (true) {
            val raw = point(min(s, far)).subtract(camera)
            val distance = raw.length()
            val at = raw.scale(nearer(distance))
            val edge = raw.cross(way).let { if (it.lengthSqr() < 1e-6) side else it.normalize() }.scale(max(0.012, distance * 0.0011) * nearer(distance))
            val bead = exp(-abs(((s * 0.05 - time * 0.45) % 1.0 + 1.0) % 1.0 - 0.5) * 14).toFloat()
            val colour = argb(shown * (0.30f + 0.70f * bead) * fade((s / 4).toFloat()), THREAD_LIGHT)
            was?.let {
                put(pose, buffer, it.add(wasEdge), wasColour)
                put(pose, buffer, it.subtract(wasEdge), wasColour)
                put(pose, buffer, at.subtract(edge), colour)
                put(pose, buffer, at.add(edge), colour)
            }
            if (s >= far) return
            was = at
            wasEdge = edge
            wasColour = colour
            s += max(0.5, min(distance * 0.05, 12.0))
        }
    }

    // ── sound ───────────────────────────────────────────────────────────────

    private class Swell(private val player: LocalPlayer) : AbstractTickableSoundInstance(ModSounds.SPIRIT_SEA, SoundSource.AMBIENT, net.minecraft.client.resources.sounds.SoundInstance.createUnseededRandom()) {
        init {
            looping = true
            delay = 0
            relative = true
            volume = 0.01f
        }

        override fun tick() {
            val level = Minecraft.getInstance().level
            if (level?.dimension() != SpiritWorld.LEVEL || player.isRemoved) return stop()
            val noticed = level.entitiesForRendering().maxOf { if (it is SpiritDweller && it.watcher === player) it.interest else 0f }
            volume += (SWELL * (1 - 0.94f * noticed) * (1 - ebb) - volume) * 0.08f
        }
    }

    // ── small things ────────────────────────────────────────────────────────

    private fun put(pose: PoseStack.Pose, buffer: VertexConsumer, at: Vec3, colour: Int) {
        buffer.addVertex(pose, at.x.toFloat(), at.y.toFloat(), at.z.toFloat()).setColor(colour)
    }

    private fun argb(alpha: Float, rgb: Int): Int = (alpha.coerceIn(0f, 1f) * 255).toInt() shl 24 or rgb

    /** [rgb] washed towards the sea's own pale blue by [share]. */
    private fun pale(rgb: Int, share: Float): Int {
        fun part(shift: Int) = ((rgb shr shift and 0xFF) * (1 - share) + (WASH shr shift and 0xFF) * share).toInt() shl shift
        return part(16) or part(8) or part(0)
    }

    private fun fade(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    private const val QUAD = 14
    private const val MOST_VILLAGES = 4
    private const val VILLAGE_ALPHA = 0.55f
    private const val WASH = 0x9FC4FF
    private const val LODESTONE_LIGHT = 0x8FD8FF
    private const val THREAD_LIGHT = 0xD6C2FF

    private const val STILL_SPEED = 0.03
    private const val STILL_TICKS = 50
    private const val SWELL = 0.8f
}
