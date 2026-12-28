package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.blaze3d.vertex.VertexConsumer
import me.vangoo.mysteries.modId
import net.minecraft.client.Minecraft
import net.minecraft.client.model.Model
import net.minecraft.client.renderer.OrderedSubmitNodeCollector
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.feature.ModelFeatureRenderer
import net.minecraft.client.renderer.item.ItemStackRenderState
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.client.resources.model.geometry.BakedQuad
import net.minecraft.client.model.geom.builders.UVPair
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.util.Mth
import net.minecraft.util.ARGB
import net.minecraft.util.FormattedCharSequence
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.phys.Vec3
import org.joml.Quaternionf
import org.joml.Vector3f

/**
 * A body in plaster (White Tower plan §3.4): whoever it is, drawn by their own renderer in their own pose, with armour and
 * whatever they hold, and every surface of it turned to the same matt ivory.
 *
 * No renderer is touched. A body submits itself to a collector; here it is handed one that keeps the shapes and swaps the
 * matter, so a modded creature comes out in plaster as well as a player does.
 */
object Casts {

    /**
     * How a cast looks this frame. [grown] 0 → 1 raises it from the feet up, chip by chip, and takes it down the same way;
     * [known] lets its own colours through the plaster, and [loot] those of what it holds; [tall] is how far up it goes, in
     * its own blocks. [pinch] pulls the surface out at one point, as cloth is pulled.
     * With a [patch] there is plaster on one place of the body and nowhere else.
     */
    class Look(
        val grown: Float = 1f, val known: Float = 0f, val tall: Float = 2f, val tint: Int = 0xFFFFFF, val pinch: Pinch? = null,
        val plaster: Boolean = true, val loot: Boolean = false, val patch: Patch? = null,
    ) {
        /** Its feet, and the way from them to its crown: a cast may lie as well as stand. */
        internal var foot = Vector3f()
        internal var tallness = Vector3f(0f, 1f, 0f)
        internal var pull: Pinch? = null
        internal var spot: Patch? = null
    }

    /** What lies within [radius] of [at], in the body's own blocks, its feet at nought. */
    class Patch(val at: Vector3f, val radius: Float)

    /** The surface within [radius] of [at] is drawn out by [by]; all in the body's own blocks, its feet at nought. */
    class Pinch(val at: Vector3f, val by: Vector3f, val radius: Float)

    /** [state] with its feet at [at] in the world. */
    fun draw(poses: PoseStack, collector: SubmitNodeCollector, view: CameraRenderState, state: EntityRenderState, at: Vec3, look: Look) {
        poses.pushPose()
        poses.translate(at.x - view.pos.x, at.y - view.pos.y, at.z - view.pos.z)
        put(poses, collector, view, state, look)
        poses.popPose()
    }

    /** [state] with its feet where [poses] stand, in whatever scale they are: a doll on a stage is the same cast as a man. */
    fun put(poses: PoseStack, collector: SubmitNodeCollector, view: CameraRenderState, state: EntityRenderState, look: Look) {
        if (look.grown <= 0f) return
        still(state)
        val space = poses.last().pose()
        look.foot = space.transformPosition(0f, 0f, 0f, Vector3f())
        look.tallness = space.transformDirection(0f, look.tall, 0f, Vector3f())
        look.pull = look.pinch?.let { Pinch(space.transformPosition(it.at, Vector3f()), space.transformDirection(it.by, Vector3f()), it.radius * space.transformDirection(0f, 1f, 0f, Vector3f()).length()) }
        look.spot = look.patch?.let { Patch(space.transformPosition(it.at, Vector3f()), it.radius * space.transformDirection(0f, 1f, 0f, Vector3f()).length()) }
        // Its own place is not where it is drawn, and a flame or a shadow must not look for it there.
        Minecraft.getInstance().entityRenderDispatcher.submit(state, view, 0.0, 0.0, 0.0, poses, Plasterer(collector, look))
    }

    /** Nothing about it is alive: no name, no flame, no blush of a wound. */
    private fun still(state: EntityRenderState) {
        state.nameTag = null
        state.scoreText = null
        state.leashStates = null
        state.outlineColor = EntityRenderState.NO_OUTLINE
        if (state is LivingEntityRenderState) {
            state.hasRedOverlay = false
            state.isInvisible = false
        }
    }

    private class Plasterer(private val inner: SubmitNodeCollector, private val look: Look) : SubmitNodeCollector, OrderedSubmitNodeCollector by Matter(inner, inner.order(1), look) {
        override fun order(order: Int): OrderedSubmitNodeCollector = Matter(inner.order(order), inner.order(order + 1), look)
    }

    private class Matter(private val inner: OrderedSubmitNodeCollector, private val over: OrderedSubmitNodeCollector, private val look: Look) : OrderedSubmitNodeCollector by inner {

        override fun <S : Any> submitModel(
            model: Model<in S>, state: S, poses: PoseStack, type: RenderType, light: Int, overlay: Int, tint: Int,
            sprite: TextureAtlasSprite?, outline: Int, crumbling: ModelFeatureRenderer.CrumblingOverlay?,
        ) {
            // A trim or a glint is a shine on what is already there.
            val texture = textureOf(type)
            if (sprite != null || texture == null || "glint" in type.toString()) return
            fun pass(to: OrderedSubmitNodeCollector, of: Identifier, share: Float, tone: Int) {
                if (share <= 0f) return
                to.submitCustomGeometry(poses, RenderTypes.entityCutoutDissolve(of, SHARDS)) { pose, buffer ->
                    @Suppress("UNCHECKED_CAST")
                    (model as Model<S>).setupAnim(state)
                    Deductions.bend(model, state)
                    val stack = PoseStack()
                    stack.last().set(pose)
                    model.renderToBuffer(stack, look.spot?.let { Patching(buffer, it) } ?: Rising(buffer, look, share), light, OverlayTexture.NO_OVERLAY, tone)
                }
            }
            if (look.plaster) pass(inner, Plaster.of(texture), 1f, ARGB.opaque(look.tint))
            // The colour comes over the plaster in the same chips it was raised from.
            pass(over, texture, if (look.plaster) look.known else 1f, tint)
        }

        override fun submitItem(poses: PoseStack, context: ItemDisplayContext, light: Int, overlay: Int, outline: Int, tints: IntArray, quads: List<BakedQuad>, foil: ItemStackRenderState.FoilType) {
            if (!look.plaster || look.loot) return inner.submitItem(poses, context, light, overlay, outline, tints, quads, foil)
            for ((sprite, faces) in quads.groupBy { it.materialInfo().sprite() }) {
                val plaster = Plaster.of(sprite.contents().name().withPath { "textures/$it.png" })
                inner.submitCustomGeometry(poses, RenderTypes.entityCutoutDissolve(plaster, SHARDS)) { pose, buffer ->
                    val out = look.spot?.let { Patching(buffer, it) } ?: Rising(buffer, look, 1f)
                    for (quad in faces) for (k in 0..3) {
                        val p = pose.pose().transformPosition(Vector3f(quad.position(k)))
                        val n = pose.transformNormal(quad.direction().unitVec3f, Vector3f())
                        val uv = quad.packedUV(k)
                        out.addVertex(p.x, p.y, p.z, ARGB.opaque(look.tint), (UVPair.unpackU(uv) - sprite.u0) / (sprite.u1 - sprite.u0), (UVPair.unpackV(uv) - sprite.v0) / (sprite.v1 - sprite.v0), OverlayTexture.NO_OVERLAY, light, n.x, n.y, n.z)
                    }
                }
            }
        }

        override fun submitNameTag(poses: PoseStack, at: Vec3?, offset: Int, name: Component, seeThrough: Boolean, light: Int, camera: CameraRenderState) = Unit
        override fun submitText(poses: PoseStack, x: Float, y: Float, text: FormattedCharSequence, shadow: Boolean, mode: net.minecraft.client.gui.Font.DisplayMode, light: Int, color: Int, background: Int, outline: Int) = Unit
        override fun submitFlame(poses: PoseStack, state: EntityRenderState, turn: Quaternionf) { if (look.grown >= 1f) inner.submitFlame(poses, state, turn) }
        override fun submitShadow(poses: PoseStack, radius: Float, pieces: List<EntityRenderState.ShadowPiece>) { if (look.grown > 0.5f && look.spot == null) inner.submitShadow(poses, radius, pieces) }
    }

    /** Vertices on their way to the buffer: what is not raised yet is given to the mask, what is pinched is drawn out. */
    private class Rising(private val inner: VertexConsumer, private val look: Look, private val share: Float) : VertexConsumer by inner {
        override fun addVertex(x: Float, y: Float, z: Float, color: Int, u: Float, v: Float, overlay: Int, light: Int, nx: Float, ny: Float, nz: Float) {
            val way = look.tallness
            val up = (((x - look.foot.x) * way.x + (y - look.foot.y) * way.y + (z - look.foot.z) * way.z) / way.lengthSquared()).coerceIn(0f, 1f)
            val raised = (look.grown * (1 + EDGE) - up) / EDGE
            // A finished cast must have no hole in it: the mask never asks for the last sliver of alpha.
            val alpha = (minOf(raised, share).coerceIn(0f, 1f) * 255).toInt()
            var (px, py, pz) = Triple(x, y, z)
            look.pull?.let { pinch ->
                val d = pinch.at.distance(x, y, z) / pinch.radius
                if (d < 1f) {
                    val k = (1 - d * d).let { it * it }
                    px += pinch.by.x * k; py += pinch.by.y * k; pz += pinch.by.z * k
                }
            }
            inner.addVertex(px, py, pz, ARGB.color(alpha, color), u, v, overlay, light, nx, ny, nz)
        }
    }

    /** A patch of plaster: every face is cut small, or the few corners of a body would smear it from the hand over to the chest. */
    private class Patching(private val inner: VertexConsumer, private val patch: Patch) : VertexConsumer by inner {
        private val corners = Array(4) { FloatArray(5) }
        private var held = 0

        override fun addVertex(x: Float, y: Float, z: Float, color: Int, u: Float, v: Float, overlay: Int, light: Int, nx: Float, ny: Float, nz: Float) {
            corners[held].let { it[0] = x; it[1] = y; it[2] = z; it[3] = u; it[4] = v }
            if (++held < 4) return
            held = 0
            val points = Array((CUTS + 1) * (CUTS + 1)) { n ->
                val (a, b) = n % (CUTS + 1) / CUTS.toFloat() to n / (CUTS + 1) / CUTS.toFloat()
                FloatArray(6).also { p ->
                    for (i in 0..4) p[i] = Mth.lerp(b, Mth.lerp(a, corners[0][i], corners[1][i]), Mth.lerp(a, corners[3][i], corners[2][i]))
                    p[5] = ((1 - patch.at.distance(p[0], p[1], p[2]) / patch.radius) * 2.2f).coerceIn(0f, 1f)
                }
            }
            for (row in 0 until CUTS) for (column in 0 until CUTS) {
                val at = row * (CUTS + 1) + column
                val face = intArrayOf(at, at + 1, at + CUTS + 2, at + CUTS + 1)
                if (face.all { points[it][5] <= 0f }) continue
                // Off the skin along its own normal: a body merely scaled up sinks into itself wherever a limb swings back.
                for (n in face) points[n].let { inner.addVertex(it[0] + nx * LIFT, it[1] + ny * LIFT, it[2] + nz * LIFT, ARGB.color((it[5] * 255).toInt(), color), it[3], it[4], overlay, light, nx, ny, nz) }
            }
        }

        private companion object {
            const val CUTS = 6
            const val LIFT = 0.012f
        }
    }

    private fun textureOf(type: RenderType): Identifier? = type.state.textures["Sampler0"]?.location()

    internal val SHARDS: Identifier = modId("textures/effect/tower/shards.png")
    private const val EDGE = 0.45f
}

/** Any texture with its colour taken for plaster: the holes stay where they were, light and dark leave a faint relief. */
object Plaster {
    val PLAIN: Identifier = modId("textures/effect/tower/plaster.png")
    val BRASS: Identifier = modId("textures/effect/tower/brass.png")
    val GRAIN: Identifier = modId("textures/effect/tower/grain.png")
    val FROST: Identifier = modId("textures/effect/tower/frost.png")

    private val made = HashMap<Identifier, Identifier>()
    private var ground: IntArray? = null

    fun of(texture: Identifier): Identifier = made.getOrPut(texture) { make(texture) ?: PLAIN }

    private fun read(texture: Identifier): NativeImage? =
        Minecraft.getInstance().resourceManager.getResource(texture).orElse(null)?.open()?.use(NativeImage::read)

    private fun make(texture: Identifier): Identifier? {
        val ground = ground ?: read(PLAIN)?.use { it.pixels }?.also { ground = it } ?: return null
        val image = read(texture) ?: return null
        // A person's skin is their face, and a cast has none; anything else may keep the shape of its scales and rivets.
        val relief = if ("entity/player" in texture.path) 0.06f else 0.22f
        val pixels = image.pixels
        val solid = pixels.filter { ARGB.alpha(it) > 25 }
        val mean = if (solid.isEmpty()) 128f else solid.sumOf(::light).toFloat() / solid.size
        for (y in 0 until image.height) for (x in 0 until image.width) {
            val p = pixels[y * image.width + x]
            if (ARGB.alpha(p) <= 25) { image.setPixel(x, y, 0); continue }
            val g = ground[y % SIDE * SIDE + x % SIDE]
            val lift = ((light(p) - mean) * relief).toInt()
            fun channel(c: Int) = (c + lift).coerceIn(0, 255)
            image.setPixel(x, y, ARGB.color(255, channel(ARGB.red(g)), channel(ARGB.green(g)), channel(ARGB.blue(g))))
        }
        val id = modId("plaster/${texture.namespace}/${texture.path}")
        Minecraft.getInstance().textureManager.register(id, DynamicTexture({ id.toString() }, image))
        return id
    }

    private fun light(p: Int): Int = (ARGB.red(p) * 30 + ARGB.green(p) * 59 + ARGB.blue(p) * 11) / 100

    private const val SIDE = 64
}
