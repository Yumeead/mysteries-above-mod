package me.vangoo.mysteries.client.render

import com.mojang.math.Axis
import me.vangoo.domain.rituals.RiteDomain
import me.vangoo.mysteries.item.Charms
import me.vangoo.mysteries.net.payload.RitePayload
import me.vangoo.mysteries.net.payload.RitePayload.Mirror
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.entity.state.HumanoidRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** What rites leave before the eyes besides themselves: the mirror's faces, a soul come from afar, a charm that opens. */
internal object RiteSights {

    private class Glass(val told: Mirror, val bodies: List<LivingEntity?>) { var age = 0 }

    private class Soul(var told: RitePayload.Guest, val body: Mannequin) {
        var was = told
        var age = 0
        var silent = 0
        var leaving = -1
    }

    private class Broken(val told: RitePayload.Charm) { var age = 0 }

    private val mirrors = ArrayList<Glass>()
    private val souls = LinkedHashMap<Int, Soul>()
    private val charms = ArrayList<Broken>()

    fun accept(payload: Mirror) {
        val level = Minecraft.getInstance().level ?: return
        mirrors += Glass(payload, payload.faces.map { face ->
            val body = if (face.type == EntityTypes.PLAYER) Mannequin.create(EntityTypes.MANNEQUIN, level) else face.type.create(level, EntitySpawnReason.COMMAND) as? LivingEntity
            body?.also { for ((slot, thing) in me.vangoo.mysteries.pathways.whitetower.Scenes.SLOTS.zip(face.things)) it.setItemSlot(slot, thing) }
        })
    }

    fun accept(payload: RitePayload.Guest) {
        val level = Minecraft.getInstance().level ?: return
        val soul = souls[payload.id]
        if (soul == null) {
            if (payload.there) Mannequin.create(EntityTypes.MANNEQUIN, level)?.let { souls[payload.id] = Soul(payload, it) }
            return
        }
        if (!payload.there) { if (soul.leaving < 0) soul.leaving = 0; return }
        soul.was = soul.told
        soul.told = payload
        soul.silent = 0
    }

    fun accept(payload: RitePayload.Charm) { charms += Broken(payload) }

    fun tick() {
        mirrors.removeAll { ++it.age > Mirror.ticks(it.told.faces.size) }
        souls.values.removeAll { soul ->
            soul.age++
            if (++soul.silent > 20 && soul.leaving < 0) soul.leaving = 0
            if (soul.leaving >= 0) soul.leaving++
            soul.leaving > LEAVE
        }
        charms.removeAll { ++it.age > RitePayload.Charm.BREAK + OPENS }
    }

    fun clear() {
        mirrors.clear()
        souls.clear()
        charms.clear()
    }

    fun submit(context: LevelRenderContext) {
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        mirrors.forEach { mirror(context, it, partial) }
        souls.values.forEach { soul(context, it, partial) }
        charms.forEach { charm(context, it, partial) }
    }

    private fun light(at: Vec3): Int = Minecraft.getInstance().level?.let { LightCoordsUtil.getLightCoords(it, BlockPos.containing(at)) } ?: LightCoordsUtil.FULL_BRIGHT

    // ── The mirror ──────────────────────────────────────────────────────────

    private val frame = Mesh().apply {
        val (w, h, b, d) = listOf(W / 2, H / 2, 1.5f / 16, 1f / 16)
        fun bar(x0: Float, y0: Float, x1: Float, y1: Float, deep: Float = d) = box(x0, y0, -deep, x1, y1, deep, 16f)
        bar(-w - b, -h - b, w + b, -h); bar(-w - b, h, w + b, h + b); bar(-w - b, -h, -w, h); bar(w, -h, w + b, h)
        for (x in listOf(-1, 1)) for (y in listOf(-1, 1)) bar(x * (w + b / 2) - b, y * (h + b / 2) - b, x * (w + b / 2) + b, y * (h + b / 2) + b, d * 1.5f)
        bar(-b * 1.6f, h + b, b * 1.6f, h + b * 2); bar(-b * 0.7f, h + b * 2, b * 0.7f, h + b * 3)
        bar(-b * 1.6f, -h - b * 2, b * 1.6f, -h - b)
    }
    private val glass = Mesh().apply { box(-W / 2, -H / 2, -0.04f, W / 2, H / 2, -0.03f, 64f, rgb = 0x3C4650) }

    private fun mirror(context: LevelRenderContext, shown: Glass, partial: Float) {
        val time = shown.age + partial
        val total = Mirror.ticks(shown.told.faces.size).toFloat()
        // It comes up edge on and turns its face to whoever asked, and goes the same way.
        val here = smooth(time / Mirror.OPEN) * smooth((total - time) / Mirror.OPEN)
        if (here <= 0.01f) return
        val at = shown.told.at.add(0.0, 0.35 + 1.25 * here, 0.0)
        val view = context.levelState().cameraRenderState
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        val light = light(at)
        poses.pushPose()
        poses.translate(at.x - view.pos.x, at.y - view.pos.y, at.z - view.pos.z)
        poses.mulPose(Axis.YP.rotation(PI.toFloat() / 2 - shown.told.yaw + (1 - here) * 3.2f))
        poses.scale(here, here, here)
        frame.submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), light)
        glass.submit(poses, collector, RenderTypes.entityCutout(Plaster.FROST), LightCoordsUtil.FULL_BRIGHT)
        for ((i, face) in shown.told.faces.withIndex()) {
            val t = time - Mirror.OPEN - i * Mirror.EACH
            if (t !in 0f..(Mirror.EACH + 8f)) continue
            val body = shown.bodies[i] ?: continue
            val state = Rents.figure(body, at, face.profile.orElse(null).takeIf { !face.hidden }) as? LivingEntityRenderState ?: continue
            state.lightCoords = LightCoordsUtil.FULL_BRIGHT
            state.bodyRot = 0f
            state.yRot = 14f * sin(t * 0.09f)
            state.xRot = 0f
            // Up out of the depth of the glass and back into it, one through another.
            val near = smooth(t / 9f) * (1 - smooth((t - Mirror.EACH) / 8f))
            val tall = maxOf(body.bbHeight, body.bbWidth * H / W)
            val fit = H * 0.88f / tall
            poses.pushPose()
            poses.translate(0f, -H * 0.44f - (1 - near) * 0.12f, 0f)
            poses.scale(fit, fit, fit * 0.05f)
            // Whoever hides from divination is only a shape that will not gather.
            Casts.put(poses, collector, view, state, Casts.Look(grown = if (face.hidden) near * 0.45f else near, known = if (face.hidden) 0f else smooth((t - 7) / 9f), tall = tall, tint = if (face.hidden) 0x8A90A0 else 0xFFFFFF))
            poses.popPose()
        }
        poses.popPose()
    }

    // ── A soul from afar ────────────────────────────────────────────────────

    private fun soul(context: LevelRenderContext, soul: Soul, partial: Float) {
        val (was, now) = soul.was to soul.told
        val k = ((soul.silent + partial) / RitePayload.Frame.EVERY).coerceIn(0f, 1f)
        for ((slot, thing) in EquipmentSlot.entries.filter { it.type != EquipmentSlot.Type.ANIMAL_ARMOR && it != EquipmentSlot.SADDLE }.zip(now.things)) soul.body.setItemSlot(slot, thing)
        val grown = smooth((soul.age + partial) / 20f) * if (soul.leaving < 0) 1f else 1 - smooth((soul.leaving + partial) / LEAVE)
        val at = now.at.add(0.0, 0.06 + 0.05 * sin((soul.age + partial) * 0.07), 0.0)
        val state = Rents.figure(soul.body, at, now.profile) as? LivingEntityRenderState ?: return
        state.bodyRot = Mth.rotLerp(k, was.body, now.body)
        state.yRot = Mth.wrapDegrees(Mth.rotLerp(k, was.head, now.head) - state.bodyRot)
        state.xRot = Mth.lerp(k, was.pitch, now.pitch)
        if (state is HumanoidRenderState) state.isCrouching = now.crouched
        if (now.crouched) state.pose = Pose.CROUCHING
        state.lightCoords = if (ShaderPacks.inUse) LightCoordsUtil.FULL_BRIGHT else maxOf(light(at.add(0.0, 0.5, 0.0)), LightCoordsUtil.pack(9, 0))
        // Half of itself: the colour is there, but as under plaster.
        Casts.draw(context.poseStack(), context.submitNodeCollector(), context.levelState().cameraRenderState, state, at, Casts.Look(grown = grown, known = 0.35f, tall = 1.9f, tint = 0xD8E2F4))
    }

    // ── A charm ─────────────────────────────────────────────────────────────

    private fun charm(context: LevelRenderContext, shown: Broken, partial: Float) {
        val time = shown.age + partial
        val told = shown.told
        val mc = Minecraft.getInstance()
        val colour = Charms.colour(told.domain)
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        val holder = mc.level?.getEntity(told.entity)
        val mine = holder === mc.cameraEntity && mc.options.cameraType.isFirstPerson
        val look = told.way
        val side = look.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 0.01) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        val hand = told.at.add(side.scale(if (mine) 0.24 else 0.38)).subtract(0.0, if (mine) 0.12 else 0.35, 0.0)
        val r = RandomSource.create(told.entity * 31L + told.at.hashCode())
        val mesh = Mesh()
        // The slip of silver goes to pieces; what was in it shows between them.
        val opened = (time - RitePayload.Charm.BREAK) / OPENS
        val open = time / (RitePayload.Charm.BREAK + 10f)
        for (k in 0 until 26) {
            val way = Vector3f(r.nextFloat() - 0.5f, r.nextFloat() - 0.3f, r.nextFloat() - 0.5f).normalize()
            val far = smooth(open) * (0.12f + r.nextFloat() * 0.3f)
            val size = (1 + r.nextInt(2)) / 110f * (1 - (open - 0.6f).coerceIn(0f, 0.4f) * 2.5f)
            if (size <= 0f) continue
            mesh.speck(way.x * far, way.y * far - open * open * 0.2f, way.z * far, size, if (k % 2 == 0) colour else if (k % 3 == 0) 0x8E97A6 else 0xC4CCD8, glow = true)
        }
        poses.pushPose()
        poses.translate(hand.x - camera.x, hand.y - camera.y, hand.z - camera.z)
        mesh.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Rites.WHITE), LightCoordsUtil.FULL_BRIGHT)
        // It cracks first and only then lets its halves go.
        val left = 1 - ((open - 0.55f) / 0.45f).coerceIn(0f, 1f)
        if (left > 0f) Dismantle.item(Charms.of(told.domain))?.let {
            poses.mulPose(context.levelState().cameraRenderState.orientation)
            val size = (if (mine) 0.26f else 0.34f) * left
            poses.scale(size, size, size)
            Dismantle.jumbled(poses, context.submitNodeCollector(), it, LightCoordsUtil.FULL_BRIGHT, time) { 1 - ((open - 0.2f) / 0.6f).coerceIn(0f, 1f) }
        }
        poses.popPose()
        if (opened !in 0f..1f) return

        val burst = Mesh()
        val from = if (mine) 1.1f else 0.2f
        val rise = side.cross(look)
        fun out(forward: Float, aside: Float, up: Float) = look.scale(forward.toDouble()).add(side.scale(aside.toDouble())).add(rise.scale(up.toDouble())).toVector3f()
        when (told.domain) {
            // Rays, thick at the root and gone in half a second.
            RiteDomain.SUN -> for (k in 0 until 26) {
                val (a, spread, long) = Triple(r.nextFloat() * 6.283f, 0.25f + r.nextFloat() * 1.1f, 1.6f + r.nextFloat() * 3f)
                val reach = from + long * smooth(opened * 3f)
                val tail = from + long * smooth(opened * 1.6f - 0.35f)
                if (reach - tail < 0.05f) continue
                fun p(f: Float) = out(f, cos(a) * spread * f * 0.6f, sin(a) * spread * f * 0.6f)
                burst.spike(p(tail), p(reach), 0.06f * (1 - opened), if (k % 3 == 0) 0xFFFFFF else colour)
            }
            // Streaks of wind, screwing forwards.
            RiteDomain.STORM -> for (k in 0 until 80) {
                val (a, start, wide) = Triple(r.nextFloat() * 6.283f, r.nextFloat() * 0.45f, 0.25f + r.nextFloat() * 0.8f)
                val t = ((opened - start) / 0.5f)
                if (t !in 0f..1f) continue
                fun p(f: Float): Vector3f { val turn = a + f * 0.55f; val w = wide * (0.5f + f * 0.26f); return out(from + f, cos(turn) * w, sin(turn) * w) }
                val f = t * 9.5f
                for (s in 0 until 5) burst.spike(p(f + s * 0.16f), p(f + s * 0.16f + 0.2f), 0.075f * sin(t * 3.14f) * (0.4f + s * 0.15f), if (k % 4 == 0) 0xFFFFFF else if (k % 4 == 1) 0x5E8FB8 else 0xA8D4F4, shoulder = 0.95f)
            }
            // Dark flakes that sink over whoever stands ahead, as heavy as lids.
            RiteDomain.NIGHT -> for (k in 0 until 130) {
                val (f, a, up) = Triple(1.4f + r.nextFloat() * 6f, (r.nextFloat() - 0.5f) * 1.5f, r.nextFloat())
                val t = (opened * 1.5f - f * 0.07f)
                if (t !in 0f..1f) continue
                val p = out(f, a * f * 0.6f, 0f)
                burst.speck(p.x + 0.12f * sin(t * 6 + k), 0.9f + up * 0.9f - t * 2.1f, p.z, (0.05f + 0.05f * r.nextFloat()) * sin(t * 3.14f), if (k % 5 == 0) 0xB79CF0 else if (k % 2 == 0) 0x2A1C4C else 0x4A3480, glow = true)
            }
            else -> Unit
        }
        // One's own seeing goes out from the eyes over everything near.
        if (told.domain == RiteDomain.KNOWLEDGE) {
            val radius = 1.5f + 20f * smooth(opened)
            Rites.film(context, told.at.subtract(0.0, 1.4, 0.0), radius, colour, (time * 0.7f).toInt(), 0f) { _, up -> (1 - opened) * 0.5f * (1 - up * 0.7f) * smooth((radius - 1.5f) / 3f) }
        }
        if (burst.isEmpty) return
        poses.pushPose()
        poses.translate(told.at.x - camera.x, told.at.y - camera.y, told.at.z - camera.z)
        burst.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Rites.WHITE), LightCoordsUtil.FULL_BRIGHT)
        poses.popPose()
    }

    private const val W = 1.0f
    private const val H = 1.55f
    private const val LEAVE = 22
    private const val OPENS = 30
}
