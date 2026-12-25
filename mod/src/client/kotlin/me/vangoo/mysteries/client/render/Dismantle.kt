package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import com.mojang.math.Axis
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.payload.TowerPayload.Puzzle
import net.minecraft.client.Minecraft
import net.minecraft.client.model.Model
import net.minecraft.client.model.geom.builders.UVPair
import net.minecraft.client.renderer.OrderedSubmitNodeCollector
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.SubmitNodeStorage
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart
import net.minecraft.client.renderer.feature.ModelFeatureRenderer
import net.minecraft.client.renderer.item.ItemStackRenderState
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.client.resources.model.geometry.BakedQuad
import net.minecraft.core.Direction
import net.minecraft.resources.Identifier
import net.minecraft.util.ARGB
import net.minecraft.util.RandomSource
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.sin

/**
 * A thing taken apart along one line, like a drawing of a mechanism (White Tower plan §3.4): four to eight solid pieces that
 * go out one after another from the ends inwards, hang in an even row and sit back in the opposite order. Where two pieces
 * met, the cut is plaster.
 *
 * A flat item and the sign of a power are cut along their own pixels, where the shape changes: hilt, guard, blade. Anything
 * with a body, a block or a chest, is cut into slabs, whatever draws it.
 */
internal object Dismantle {

    class Piece(val skins: Map<Identifier, Mesh>, val middle: Vector3f)

    /** [pieces] in order along [axis]; the whole is a block across, its middle at nought. [lean] degrees turn the row upright. */
    class Parted(val pieces: List<Piece>, val axis: Vector3f, val lean: Float, private val joints: List<Joint> = emptyList()) {
        private val made = HashMap<Int, Mesh>()

        /** Brass where the pieces meet, [wide] 0 → 1: a hair in a master's work, a whole pixel in a beginner's. */
        fun seams(wide: Float): Mesh = made.getOrPut((wide.coerceIn(0f, 1f) * 4 + 0.5f).toInt()) {
            val half = (0.08f + 0.055f * (wide.coerceIn(0f, 1f) * 4 + 0.5f).toInt()) / SIDE
            val z = 0.07f + half * 0.8f
            Mesh().apply {
                for (it in joints) {
                    if (it.upright) box(it.x - half, it.y - half, -z, it.x + half, it.y + 1f / SIDE + half, z, 16f)
                    else box(it.x - half, it.y - half, -z, it.x + 1f / SIDE + half, it.y + half, z, 16f)
                }
            }
        }
    }

    /** One pixel's edge between two pieces, from its lower left end. */
    class Joint(val x: Float, val y: Float, val upright: Boolean)

    private val items = HashMap<Any, Parted?>()
    private val blocks = HashMap<BlockState, Parted?>()
    private val signs = HashMap<String, Parted>()

    fun item(stack: ItemStack): Parted? = items.getOrPut(ItemStack.hashItemAndComponents(stack)) { open(stack) }
    fun block(state: BlockState): Parted? = blocks.getOrPut(state) { open(state) }
    fun sign(power: String): Parted = signs.getOrPut(power) { open(PowerSign.of(power), power) }

    // ── Drawing ─────────────────────────────────────────────────────────────

    /**
     * The whole thing at the pose's origin at [age] of [hang] ticks on show. [near] is the piece looked at, drawn towards
     * the viewer, who stands along +z. [upon] is called for every piece with the poses at its middle, upright.
     */
    fun draw(
        poses: PoseStack, collector: OrderedSubmitNodeCollector, thing: Parted, light: Int, age: Float, hang: Float,
        near: (Int) -> Float = { 0f }, upon: ((Int) -> Unit)? = null,
    ) {
        val n = thing.pieces.size
        val white = if (age < PALE) smooth(age / PALE) * 0.55f else 0.55f * (1 - smooth((age - PALE - 4) / 10f)) + 0.35f * smooth((age - hang + 2) / 4f) * (1 - smooth((age - hang - 6) / 8f))
        val opened = smooth((age - PALE) / 14f) * (1 - smooth((age - hang) / 12f))
        poses.pushPose()
        poses.mulPose(Axis.ZP.rotationDegrees(thing.lean * opened))
        for ((i, piece) in thing.pieces.withIndex()) {
            val turn = minOf(i, n - 1 - i)
            val out = back((age - PALE - turn * STAGGER) / 7f)
            // The last to leave is the first home.
            val home = smooth((age - hang - ((n - 1) / 2 - turn) * STAGGER) / 6f)
            val apart = out * (1 - home)
            val off = (i - (n - 1) / 2f) * GAP * apart
            poses.pushPose()
            poses.translate(thing.axis.x * off, thing.axis.y * off, thing.axis.z * off + 0.22f * near(i) * apart)
            val m = piece.middle
            poses.translate(m.x, m.y, m.z)
            poses.mulPose(Axis.of(thing.axis).rotationDegrees(sin(age * 0.07f + i * 1.3f) * 14f * apart))
            val grown = 1 + 0.18f * near(i) * apart
            poses.scale(grown, grown, grown)
            poses.translate(-m.x, -m.y, -m.z)
            for ((skin, mesh) in piece.skins) mesh.submit(poses, collector, RenderTypes.entityCutout(skin), light, white = white)
            if (upon != null) {
                poses.translate(m.x, m.y, m.z)
                poses.mulPose(Axis.ZP.rotationDegrees(-thing.lean * opened))
                upon(i)
            }
            poses.popPose()
        }
        poses.popPose()
    }

    /** The thing in one piece, washed out by [white]; [brass] 0 → 1 has risen over it from below, pixel by pixel. */
    fun whole(
        poses: PoseStack, collector: OrderedSubmitNodeCollector, thing: Parted, light: Int, white: Float, brass: Float = 0f,
        tint: Int = 0xFFFFFF, alpha: Float = 1f, matter: (Identifier) -> RenderType = RenderTypes::entityCutout,
    ) {
        val line = brass * 1.3f - 0.65f
        // A ragged edge: every column of pixels is a little ahead of the next or behind it.
        val covered = { p: Vector3f -> p.y + (((p.x * 16).toInt() * 5 + (p.z * 16).toInt() * 3) and 3) * 0.045f - 0.07f < line }
        for (piece in thing.pieces) for ((skin, mesh) in piece.skins) {
            if (brass < 1f) mesh.submit(poses, collector, matter(skin), light, tint, alpha, white, if (brass <= 0f) null else ({ !covered(it) }))
            if (brass > 0f) mesh.submit(poses, collector, matter(Plaster.BRASS), light, tint, alpha, only = if (brass >= 1f) null else covered)
        }
    }

    /** The pieces thrown about: [set] of each, 0 → 1, is how far it has been turned into its place. */
    fun jumbled(poses: PoseStack, collector: OrderedSubmitNodeCollector, thing: Parted, light: Int, age: Float, set: (Int) -> Float) {
        for ((i, piece) in thing.pieces.withIndex()) {
            val k = smooth(set(i))
            val r = RandomSource.create(i * 7919L + 17)
            val loose = 1 - k
            poses.pushPose()
            val m = piece.middle
            val at = Vector3f((r.nextFloat() - 0.5f) * 1.5f, (r.nextFloat() - 0.5f) * 1.1f, (r.nextFloat() - 0.3f) * 0.3f)
            at.y += sin(age * 0.08f + i * 2f) * 0.03f
            poses.translate(m.x + (at.x - m.x) * loose, m.y + (at.y - m.y) * loose, m.z + (at.z - m.z) * loose)
            poses.mulPose(Axis.ZP.rotationDegrees((90f + 90 * r.nextInt(3)) * loose))
            poses.mulPose(Axis.YP.rotationDegrees((r.nextFloat() * 50 - 25) * loose))
            poses.translate(-m.x, -m.y, -m.z)
            val clack = if (k > 0f && k < 1f) 0.7f * k else 0f
            for ((skin, mesh) in piece.skins) mesh.submit(poses, collector, RenderTypes.entityCutout(skin), light, white = maxOf(clack, 0.45f * loose))
            poses.popPose()
        }
    }

    /** Every piece where [place] puts it: the poses stand at the whole's middle, and are to be brought to where the piece's own middle goes. */
    fun pieces(poses: PoseStack, collector: OrderedSubmitNodeCollector, thing: Parted, light: Int, white: (Int) -> Float, place: (Int, Vector3f) -> Unit) {
        for ((i, piece) in thing.pieces.withIndex()) {
            poses.pushPose()
            place(i, piece.middle)
            poses.translate(-piece.middle.x, -piece.middle.y, -piece.middle.z)
            for ((skin, mesh) in piece.skins) mesh.submit(poses, collector, RenderTypes.entityCutout(skin), light, white = white(i))
            poses.popPose()
        }
    }

    // ── Cutting along pixels ────────────────────────────────────────────────

    private fun open(sign: PowerSign, power: String): Parted {
        val argb = IntArray(SIDE * SIDE)
        for (cell in sign.cells) argb[cell.y * SIDE + cell.x] = ARGB.opaque(cell.rgb)
        val count = Puzzle.pieces(power).coerceAtMost(sign.cells.size)
        val piece = IntArray(SIDE * SIDE) { -1 }
        /** Halved across its longer side again and again, along a toothed line: solid pieces that could only go together one way. */
        fun split(cells: List<PowerSign.Cell>, into: Int): List<List<PowerSign.Cell>> {
            if (into == 1) return listOf(cells)
            val across = cells.maxOf { it.x } - cells.minOf { it.x } >= cells.maxOf { it.y } - cells.minOf { it.y }
            val sorted = cells.sortedBy { if (across) it.x * 32 + it.y / 2 % 2 * 48 + it.y else it.y * 32 + it.x / 2 % 2 * 48 + it.x }
            val cut = (cells.size * (into / 2) / into).coerceIn(into / 2, cells.size - (into - into / 2))
            return split(sorted.take(cut), into / 2) + split(sorted.drop(cut), into - into / 2)
        }
        split(sign.cells, count).sortedBy { part -> part.sumOf { it.x }.toFloat() / part.size }
            .forEachIndexed { n, part -> for (cell in part) piece[cell.y * SIDE + cell.x] = n }
        val px = 1f / SIDE
        val joints = piece.indices.filter { piece[it] >= 0 }.flatMap { i ->
            val (x, y) = i % SIDE to i / SIDE
            fun met(x: Int, y: Int) = x < SIDE && y < SIDE && piece[y * SIDE + x].let { it >= 0 && it != piece[i] }
            listOfNotNull(
                Joint((x + 1) * px - 0.5f, 0.5f - (y + 1) * px, true).takeIf { met(x + 1, y) },
                Joint(x * px - 0.5f, 0.5f - (y + 1) * px, false).takeIf { met(x, y + 1) },
            )
        }
        return Parted(carve(argb, piece, count, "sign/$power", 0.14f), Vector3f(1f, 0f, 0f), 0f, joints)
    }

    private fun flat(argb: IntArray, name: String): Parted {
        val solid = argb.indices.filter { ARGB.alpha(argb[it]) > 25 }
        val mx = solid.sumOf { it % SIDE }.toFloat() / solid.size
        val my = solid.sumOf { SIDE - 1 - it / SIDE }.toFloat() / solid.size
        var (xx, yy, xy) = Triple(0f, 0f, 0f)
        for (i in solid) { val x = i % SIDE - mx; val y = SIDE - 1 - i / SIDE - my; xx += x * x; yy += y * y; xy += x * y }
        val slant = xy / kotlin.math.sqrt(xx * yy).coerceAtLeast(1f)
        // Which way it is long: up to the right as tools lie, up to the left, or straight.
        val (ax, ay) = if (slant > 0.4f) 1 to 1 else if (slant < -0.4f) -1 to 1 else if (xx > yy * 1.3f) 1 to 0 else 0 to 1
        val at = { i: Int -> (i % SIDE) * ax + (SIDE - 1 - i / SIDE) * ay }
        val low = solid.minOf(at)
        val high = solid.maxOf(at)
        val wide = IntArray(high - low + 1)
        for (i in solid) wide[at(i) - low]++
        val cuts = cuts(wide)
        val piece = IntArray(SIDE * SIDE) { -1 }
        for (i in solid) piece[i] = cuts.count { at(i) - low >= it }
        val axis = Vector3f(ax.toFloat(), ay.toFloat(), 0f).normalize()
        return Parted(carve(argb, piece, cuts.size + 1, name, 1f / 16), axis, if (ax != 0 && ay != 0) 45f * ax else 0f)
    }

    /** Where to cut: at the sharpest changes of width, never closer than three pixels, and through any stretch left too long. */
    private fun cuts(wide: IntArray): List<Int> {
        val found = ArrayList<Int>()
        fun free(at: Int) = at >= LEAST && wide.size - at >= LEAST && found.none { abs(it - at) < LEAST }
        val steps = (2 until wide.size - 1).sortedByDescending { abs(wide[it] + wide[it + 1] - wide[it - 1] - wide[it - 2]) }
        for (at in steps) if (found.size < 4 && free(at) && abs(wide[at] + wide[at + 1] - wide[at - 1] - wide[at - 2]) >= 2) found += at
        while (found.size < 3) {
            val ends = (found + 0 + wide.size).sorted()
            val (a, b) = ends.zipWithNext().maxBy { it.second - it.first }
            if (b - a < LEAST * 2) break
            found += (a + b) / 2
        }
        return found.sorted()
    }

    private fun carve(argb: IntArray, piece: IntArray, count: Int, name: String, thick: Float): List<Piece> {
        val skin = modId("parted/$name")
        val image = NativeImage(SIDE, SIDE, true)
        for (i in argb.indices) image.setPixel(i % SIDE, i / SIDE, if (piece[i] < 0) 0 else ARGB.opaque(argb[i]))
        Minecraft.getInstance().textureManager.register(skin, DynamicTexture({ skin.toString() }, image))
        val px = 1f / SIDE
        val z = thick / 2
        return (0 until count).mapNotNull { n ->
            val own = piece.indices.filter { piece[it] == n }
            if (own.isEmpty()) return@mapNotNull null
            val (face, cut) = Mesh() to Mesh()
            for (i in own) {
                val x = (i % SIDE) * px - 0.5f
                val y = 0.5f - (i / SIDE + 1) * px
                val (u, v) = (i % SIDE + 0.5f) * px to (i / SIDE + 0.5f) * px
                val uv = floatArrayOf(u, v, u, v, u, v, u, v)
                fun p(dx: Int, dy: Int, dz: Float) = Vector3f(x + dx * px, y + dy * px, dz)
                face.quad(p(0, 0, z), p(1, 0, z), p(1, 1, z), p(0, 1, z), uv)
                face.quad(p(1, 0, -z), p(0, 0, -z), p(0, 1, -z), p(1, 1, -z), uv)
                fun side(dx: Int, dy: Int, a: Vector3f, b: Vector3f, c: Vector3f, d: Vector3f) {
                    val (ox, oy) = i % SIDE + dx to i / SIDE - dy
                    val other = if (ox in 0 until SIDE && oy in 0 until SIDE) piece[oy * SIDE + ox] else -1
                    if (other == n) return
                    if (other < 0) face.quad(a, b, c, d, uv, 0xC8C8C8) else cut.quad(a, b, c, d, floatArrayOf(u, v, u, v, u, v, u, v))
                }
                side(1, 0, p(1, 0, z), p(1, 0, -z), p(1, 1, -z), p(1, 1, z))
                side(-1, 0, p(0, 0, -z), p(0, 0, z), p(0, 1, z), p(0, 1, -z))
                side(0, 1, p(0, 1, z), p(1, 1, z), p(1, 1, -z), p(0, 1, -z))
                side(0, -1, p(0, 0, -z), p(1, 0, -z), p(1, 0, z), p(0, 0, z))
            }
            val middle = Vector3f(own.sumOf { it % SIDE }.toFloat() / own.size * px + px / 2 - 0.5f, 0.5f - own.sumOf { it / SIDE }.toFloat() / own.size * px - px / 2, 0f)
            Piece(mapOf(skin to face, Plaster.PLAIN to cut).filterValues { !it.isEmpty }, middle)
        }
    }

    // ── Cutting a body into slabs ───────────────────────────────────────────

    private class Side(val p: List<Vector3f>, val uv: List<Pair<Float, Float>>, val skin: Identifier, val rgb: Int)

    private fun open(state: BlockState): Parted? {
        val parts = ArrayList<BlockStateModelPart>()
        Minecraft.getInstance().modelManager.blockStateModelSet.get(state).collectParts(RandomSource.create(0), parts)
        val sides = parts.flatMap { part -> (Direction.entries + null).flatMap { part.getQuads(it) } }.map { side(it, GRASS) { p -> p.sub(0.5f, 0.5f, 0.5f) } }
        return slabs(sides, state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs().map { it.move(-0.5, -0.5, -0.5) })
    }

    private fun side(quad: BakedQuad, tint: Int, place: (Vector3f) -> Vector3f): Side {
        val info = quad.materialInfo()
        return Side((0..3).map { place(Vector3f(quad.position(it))) }, (0..3).map { UVPair.unpackU(quad.packedUV(it)) to UVPair.unpackV(quad.packedUV(it)) }, info.sprite().atlasLocation(), if (info.isTinted) tint else 0xFFFFFF)
    }

    private fun open(stack: ItemStack): Parted? {
        val mc = Minecraft.getInstance()
        val state = ItemStackRenderState()
        mc.itemModelResolver.updateForTopItem(state, stack, ItemDisplayContext.NONE, mc.level, null, 0)
        val caught = Catcher()
        state.submit(PoseStack(), caught, 0, 0, 0)
        val z = caught.sides.flatMap { side -> side.p.map { it.z } }
        if (caught.sides.isEmpty()) return null
        val name = "item/" + ItemStack.hashItemAndComponents(stack).toUInt()
        if (z.max() - z.min() < 0.13f && caught.sprites.isNotEmpty()) {
            val argb = IntArray(SIDE * SIDE)
            for ((sprite, tint) in caught.sprites) {
                val image = mc.resourceManager.getResource(sprite.contents().name().withPath { "textures/$it.png" }).orElse(null)?.open()?.use(NativeImage::read) ?: continue
                image.use {
                    // A finer texture than the world's is read at the world's own grain.
                    for (i in argb.indices) it.getPixel(i % SIDE * it.width / SIDE, i / SIDE * it.width / SIDE).let { p -> if (ARGB.alpha(p) > 25) argb[i] = ARGB.multiply(ARGB.opaque(p), ARGB.opaque(tint)) }
                }
            }
            return if (argb.any { it != 0 }) flat(argb, name) else null
        }
        val all = caught.sides.flatMap { it.p }
        val box = AABB(all.minOf { it.x }.toDouble(), all.minOf { it.y }.toDouble(), all.minOf { it.z }.toDouble(), all.maxOf { it.x }.toDouble(), all.maxOf { it.y }.toDouble(), all.maxOf { it.z }.toDouble())
        val size = maxOf(box.xsize, box.ysize, box.zsize).toFloat()
        val mid = box.center
        val fit = { p: Vector3f -> Vector3f((p.x - mid.x.toFloat()) / size, (p.y - mid.y.toFloat()) / size, (p.z - mid.z.toFloat()) / size) }
        val hull = AABB(box.minX - mid.x, box.minY - mid.y, box.minZ - mid.z, box.maxX - mid.x, box.maxY - mid.y, box.maxZ - mid.z).let { AABB(it.minX / size, it.minY / size, it.minZ / size, it.maxX / size, it.maxY / size, it.maxZ / size) }
            // A latch or a handle sticks out of the body; the cut is as wide as the body.
            .let { it.deflate(minOf(0.05, it.xsize / 4), 0.0, minOf(0.05, it.zsize / 4)) }
        return slabs(caught.sides.map { Side(it.p.map(fit), it.uv, it.skin, it.rgb) }, listOf(hull))
    }

    /** [solid] is what the thing is made of, for the faces of the cuts. */
    private fun slabs(sides: List<Side>, solid: List<AABB>): Parted? {
        if (sides.isEmpty()) return null
        val low = sides.minOf { s -> s.p.minOf { it.y } }
        val high = sides.maxOf { s -> s.p.maxOf { it.y } }
        val count = if (high - low < 0.4f) 3 else 4
        val pieces = (0 until count).mapNotNull { n ->
            val y0 = low + (high - low) * n / count
            val y1 = low + (high - low) * (n + 1) / count
            val skins = HashMap<Identifier, Mesh>()
            for (side in sides) {
                val cut = clip(clip(side.p.zip(side.uv), y0, up = true), y1, up = false)
                if (cut.size < 3) continue
                val normal = Vector3f(side.p[1]).sub(side.p[0]).cross(Vector3f(side.p[2]).sub(side.p[0])).normalize()
                for (k in 1 until cut.size - 1 step 2) {
                    val four = listOf(cut[0], cut[k], cut[k + 1], cut[minOf(k + 2, cut.size - 1)])
                    skins.getOrPut(side.skin, ::Mesh).quad(four[0].first, four[1].first, four[2].first, four[3].first, FloatArray(8) { four[it / 2].second.run { if (it % 2 == 0) first else second } }, side.rgb, normal)
                }
            }
            for (y in listOfNotNull(y0.takeIf { n > 0 }, y1.takeIf { n < count - 1 })) for (box in solid) {
                if (y <= box.minY || y >= box.maxY) continue
                val (x0, x1) = box.minX.toFloat() to box.maxX.toFloat()
                val (z0, z1) = box.minZ.toFloat() to box.maxZ.toFloat()
                val uv = listOf(x0 to z0, x1 to z0, x1 to z1, x0 to z1).flatMap { listOf((it.first + 0.5f) / 4, (it.second + 0.5f) / 4) }.toFloatArray()
                skins.getOrPut(Plaster.PLAIN, ::Mesh).quad(Vector3f(x0, y, z0), Vector3f(x1, y, z0), Vector3f(x1, y, z1), Vector3f(x0, y, z1), uv, n = Vector3f(0f, if (y == y1) 1f else -1f, 0f))
            }
            if (skins.isEmpty()) null else Piece(skins, Vector3f(0f, (y0 + y1) / 2, 0f))
        }
        return Parted(pieces, Vector3f(0f, 1f, 0f), 0f)
    }

    private fun clip(shape: List<Pair<Vector3f, Pair<Float, Float>>>, y: Float, up: Boolean): List<Pair<Vector3f, Pair<Float, Float>>> {
        val out = ArrayList<Pair<Vector3f, Pair<Float, Float>>>()
        fun inside(p: Vector3f) = if (up) p.y >= y - 1e-5f else p.y <= y + 1e-5f
        for (i in shape.indices) {
            val a = shape[i]
            val b = shape[(i + 1) % shape.size]
            if (inside(a.first)) out += a
            if (inside(a.first) != inside(b.first)) {
                val t = (y - a.first.y) / (b.first.y - a.first.y)
                out += Vector3f(a.first).lerp(b.first, t) to ((a.second.first + (b.second.first - a.second.first) * t) to (a.second.second + (b.second.second - a.second.second) * t))
            }
        }
        return out
    }

    /** Whatever an item draws itself with, caught as plain sides. */
    private class Catcher private constructor(rest: SubmitNodeStorage) : SubmitNodeCollector by rest {
        constructor() : this(SubmitNodeStorage())

        val sides = ArrayList<Side>()
        val sprites = LinkedHashMap<TextureAtlasSprite, Int>()

        override fun order(order: Int): OrderedSubmitNodeCollector = this

        override fun submitItem(poses: PoseStack, context: ItemDisplayContext, light: Int, overlay: Int, outline: Int, tints: IntArray, quads: List<BakedQuad>, foil: ItemStackRenderState.FoilType) {
            for (quad in quads) {
                val tint = if (quad.materialInfo().isTinted) tints.getOrElse(quad.materialInfo().tintIndex()) { -1 } and 0xFFFFFF else 0xFFFFFF
                sprites[quad.materialInfo().sprite()] = tint
                sides += side(quad, tint) { poses.last().pose().transformPosition(it) }
            }
        }

        override fun <S : Any> submitModel(
            model: Model<in S>, state: S, poses: PoseStack, type: RenderType, light: Int, overlay: Int, tint: Int,
            sprite: TextureAtlasSprite?, outline: Int, crumbling: ModelFeatureRenderer.CrumblingOverlay?,
        ) {
            val skin = sprite?.atlasLocation() ?: type.state.textures["Sampler0"]?.location() ?: return
            @Suppress("UNCHECKED_CAST")
            (model as Model<S>).setupAnim(state)
            val taken = ArrayList<Pair<Vector3f, Pair<Float, Float>>>()
            model.renderToBuffer(poses, Taker { x, y, z, u, v -> taken += Vector3f(x, y, z) to (if (sprite == null) u to v else sprite.getU(u) to sprite.getV(v)) }, 0, 0, -1)
            for (four in taken.chunked(4)) if (four.size == 4) sides += Side(four.map { it.first }, four.map { it.second }, skin, tint and 0xFFFFFF)
        }
    }

    private class Taker(private val take: (Float, Float, Float, Float, Float) -> Unit) : VertexConsumer {
        override fun addVertex(x: Float, y: Float, z: Float, color: Int, u: Float, v: Float, overlay: Int, light: Int, nx: Float, ny: Float, nz: Float) = take(x, y, z, u, v)
        override fun addVertex(x: Float, y: Float, z: Float): VertexConsumer = this
        override fun setColor(r: Int, g: Int, b: Int, a: Int): VertexConsumer = this
        override fun setColor(argb: Int): VertexConsumer = this
        override fun setUv(u: Float, v: Float): VertexConsumer = this
        override fun setUv1(u: Int, v: Int): VertexConsumer = this
        override fun setUv2(u: Int, v: Int): VertexConsumer = this
        override fun setNormal(x: Float, y: Float, z: Float): VertexConsumer = this
        override fun setLineWidth(width: Float): VertexConsumer = this
    }

    /** 0 → 1, a little past it and back: a piece that has weight. */
    internal fun back(t: Float): Float {
        val x = t.coerceIn(0f, 1f) - 1
        return 1 + 2.4f * x * x * x + 1.4f * x * x
    }

    private const val SIDE = 16
    private const val LEAST = 3
    private const val PALE = 10f
    private const val STAGGER = 3f
    private const val GAP = 0.24f
    private const val GRASS = 0x7CBD6B
}
