package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.core.BlockPos
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * The Trickmaster's black curtain (Door, Seq. 8): a sheet of cloth, one packet, every point of it a function of its age.
 *
 * It pours out of the fist along an arc, hangs from nothing in deep pleats and waves, bellies out round whoever walks
 * through it, and at the end lets go of the air a pleat at a time, folds up on the ground and melts. Struck, it splits
 * from top to hem at the blow and the two halves drop apart.
 */
internal object Cloth {

    private class Sheet(val at: Vec3, val facing: Vec3, val entity: Int, val ticks: Int) {
        var age = 0
        /** Where along the cloth it was struck, and when; it falls from then on. */
        var tear: Double? = null
        var fallAt = ticks
        val side = Vec3(-facing.z, 0.0, facing.x)
        /** The fist it came out of, as last seen: the hand may be gone before the cloth is out. */
        var fist: Vec3 = at.add(0.0, 1.2, 0.0)
        var bodies: List<Pair<Vec3, Double>> = emptyList()
    }

    private val sheets = mutableListOf<Sheet>()

    fun accept(payload: Trick) {
        if (payload.kind == Trick.Kind.CURTAIN) {
            sheets += Sheet(payload.at, payload.to, payload.entity, payload.ticks)
            return
        }
        val sheet = sheets.firstOrNull { it.at.distanceToSqr(payload.at) < 0.01 && it.tear == null } ?: return
        sheet.tear = (payload.to.subtract(sheet.at).dot(sheet.side) / (2 * Trick.CLOTH_HALF) + 0.5).coerceIn(0.1, 0.9)
        sheet.fallAt = minOf(sheet.age, sheet.fallAt)
    }

    fun tick() {
        sheets.removeAll { ++it.age >= it.fallAt + LIE_TICKS + Trick.CLOTH_FALL }
    }

    fun clear() = sheets.clear()

    fun submit(context: LevelRenderContext) {
        if (sheets.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        for (sheet in sheets) {
            val t = sheet.age + partial
            if (t < Trick.CLOTH_OPEN) level.getEntity(sheet.entity)?.let { sheet.fist = Whips.grip(it, partial) }
            sheet.bodies = level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(sheet.at.add(0.0, 1.5, 0.0), 7.0, 4.0, 7.0)).mapNotNull { body ->
                val off = body.getPosition(partial).subtract(sheet.at)
                val before = off.dot(sheet.facing)
                // Not its velocity: a client never learns another player's.
                val going = body.position().subtract(body.xo, body.yo, body.zo).dot(sheet.facing)
                if (abs(before) > PUSH_REACH) return@mapNotNull null
                Vec3(off.dot(sheet.side), off.y + body.bbHeight, before) to (if (abs(going) > 0.01) going else before)
            }
            val melt = ((t - sheet.fallAt - Trick.CLOTH_FALL) / LIE_TICKS).coerceIn(0f, 1f)
            val light = LightCoordsUtil.getLightCoords(level, BlockPos.containing(sheet.at.add(0.0, 1.0, 0.0)))
            val grid = Grid(sheet, t, camera)
            context.submitNodeCollector().submitCustomGeometry(context.poseStack(), if (melt > 0f) RenderTypes.entityTranslucent(CLOTH) else RenderTypes.entityCutout(CLOTH)) { pose, buffer ->
                grid.draw(pose, buffer, light, 1f - melt)
            }
        }
    }

    private class Grid(val sheet: Sheet, val t: Float, camera: Vec3) {

        /** A torn cloth is two: each half has a column of points of its own along the tear. */
        private val halves = if (sheet.tear == null) listOf(0) else listOf(-1, 1)
        private val points = halves.map { half ->
            Array(COLS + 1) { i -> Array(ROWS + 1) { j -> point(i / COLS.toDouble(), j / ROWS.toDouble(), half).subtract(camera) } }
        }

        /** Which half the cell belongs to: the tear runs down in steps, not along a ruler. */
        private fun half(i: Int, j: Int): Int {
            val tear = sheet.tear ?: return 0
            val jag = (j * 0.618 % 1.0 - 0.5) * 0.09 + sin(j * 0.9) * 0.02
            return if ((i + 0.5) / COLS < tear + jag) -1 else 1
        }

        private fun point(u: Double, v: Double, half: Int): Vec3 {
            val pleat = pleats(u)
            // Gathered at the top, looser towards the hem.
            val wave = pleat * (0.20 + 0.17 * v) + sin(u * 6.0 + t * 0.16 + v * 1.8) * 0.16 * v + sin(v * 7.0 - t * 0.3) * 0.04 * v
            val hooks = 0.10 * abs(sin(u * PI * HOOKS))
            var x = (u - 0.5) * 2 * Trick.CLOTH_HALF + sin(u * 2 * PI * PLEATS) * 0.05
            var y = Trick.CLOTH_TALL * (1 - v) - hooks * (1 - v) + 0.05 * pleat * v
            var z = wave
            for ((body, going) in sheet.bodies) {
                val aside = (x - body.x) / 0.75
                val above = ((y - body.y - 0.2) / 0.5).coerceAtLeast(0.0)
                val push = exp(-(aside * aside).let { it * it } - above * above)
                val to = body.z + if (going >= 0) 0.6 else -0.6
                if ((going >= 0 && to > z) || (going < 0 && to < z)) z += (to - z) * push
            }
            val hang = world(x, y, z)
            if (t < Trick.CLOTH_OPEN) {
                // The far corner leaves the fist last: the cloth pours out of it along an arc.
                val from = Vec3(u - 0.5, v * 0.6, 0.0).length()
                val k = smooth(t / Trick.CLOTH_OPEN * 1.7 - from * 0.8)
                return sheet.fist.lerp(hang, k).add(0.0, sin(k * PI) * 0.7, 0.0).add(sheet.facing.scale(sin(from * 14 - t * 1.1) * 0.22 * (1 - k) * k * 4))
            }
            val fall = t - sheet.fallAt
            if (fall <= 0) return hang
            // It lets go of the air one hook after another.
            val late = (fall - 2.4 * (1 + sin(u * 7.0 + 0.6)) * (1 - v * 0.4)).coerceAtLeast(0.0)
            if (half != 0) {
                val open = smooth(fall / 7.0) * (0.35 + 0.65 * v)
                x += half * open * 0.75
                z += half * open * 0.35
            }
            y -= 0.034 * late * late
            val floor = 0.03 + 0.09 * (1 + sin(u * 19.0 + v * 11.0)) * (1 - ((t - sheet.fallAt - Trick.CLOTH_FALL) / LIE_TICKS).coerceIn(0f, 1f))
            val laid = ((floor - y) / Trick.CLOTH_TALL).coerceIn(0.0, 1.0)
            return world(x * (1 - 0.12 * laid), max(y, floor), z + laid * (0.9 - v) * 1.5)
        }

        private fun world(x: Double, y: Double, z: Double): Vec3 = sheet.at.add(sheet.side.scale(x)).add(sheet.facing.scale(z)).add(0.0, y, 0.0)

        fun draw(pose: PoseStack.Pose, buffer: VertexConsumer, light: Int, alpha: Float) {
            for ((n, half) in halves.withIndex()) {
                val grid = points[n]
                for (i in 0 until COLS) for (j in 0 until ROWS) {
                    if (half(i, j) != half) continue
                    for ((a, b) in QUAD) {
                        val p = grid[i + a][j + b]
                        val normal = normal(grid, i + a, j + b)
                        // Own shading along the folds: the game lights a black cloth evenly, and it reads as a hole.
                        val lean = normal.dot(sheet.side) * (if (normal.dot(sheet.facing) < 0) -1 else 1)
                        val shade = (0.86 + 0.80 * lean + 0.2 * normal.y).coerceIn(0.42, 1.2)
                        val c = (212 * shade).toInt().coerceAtMost(255)
                        buffer.addVertex(pose, p.x.toFloat(), p.y.toFloat(), p.z.toFloat())
                            .setColor((alpha * 255).toInt() shl 24 or (c shl 16) or (c shl 8) or c)
                            .setUv((i + a) / COLS.toFloat(), (j + b) / ROWS.toFloat())
                            .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
                            .setNormal(pose, normal.x.toFloat(), normal.y.toFloat(), normal.z.toFloat())
                    }
                }
            }
        }

        private fun normal(grid: Array<Array<Vec3>>, i: Int, j: Int): Vec3 {
            val across = grid[minOf(i + 1, COLS)][j].subtract(grid[max(i - 1, 0)][j])
            val down = grid[i][minOf(j + 1, ROWS)].subtract(grid[i][max(j - 1, 0)])
            val n = across.cross(down)
            return if (n.lengthSqr() < 1e-9) sheet.facing else n.normalize()
        }
    }

    /** Pleats of a hung cloth: rounded towards the eye, narrow at the back; no two of a width. */
    private fun pleats(u: Double): Double {
        val s = sin((u + 0.035 * sin(u * 11.0)) * 2 * PI * PLEATS)
        return if (s >= 0) s else -s * s * 1.1 - 0.1 * s
    }

    private fun smooth(t: Double): Double = t.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

    private val CLOTH = modId("textures/effect/trick_cloth.png")
    private val QUAD = listOf(0 to 0, 0 to 1, 1 to 1, 1 to 0)
    private const val COLS = 60
    private const val ROWS = 18
    private const val PLEATS = 7
    private const val HOOKS = 7
    /** How near a body must be to belly the cloth out. */
    private const val PUSH_REACH = 0.9
    /** How long the fallen cloth lies before it is gone: it melts all that while. */
    private const val LIE_TICKS = 16
}
