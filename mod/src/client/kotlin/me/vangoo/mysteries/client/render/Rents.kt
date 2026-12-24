package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.net.payload.WorldEffectPayload.Scars
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Where space was opened, for the Astrologer's Spiritual Vision (`pathways/door/Passages.kt`): a rent in the air that has
 * closed badly. Its edges glow in the colour of whose power it was; the dark between places still shows through it.
 *
 * It heals with age: from a gaping rent it narrows to a hairline, loses its pixels one after another and flickers. Motes are
 * drawn into it where somebody left, and come out of it where they arrived. Beside it stands the likeness of who it was,
 * seen only from near.
 */
object Rents {

    private class Rent(val scar: Scars.Scar) {
        var age = scar.age
        /** Ticks since it was first seen: even an old scar opens to the eye gradually. */
        var shown = 0
        var look: EntityRenderState? = null
        var asked = false
        val way = Vec3(cos(scar.yaw.toDouble()), 0.0, sin(scar.yaw.toDouble()))
        val across = Vec3(-way.z, 0.0, way.x)
        /** The rent's middle line and half its width, pixel row by pixel row: its own, so no two are alike. */
        val bend = IntArray(ROWS)
        val half = FloatArray(ROWS)

        init {
            val seed = scar.at.hashCode()
            var x = 0
            for (row in 0 until ROWS) {
                val roll = Doors.roll(seed + row, 5)
                if (roll < 0.28f) x-- else if (roll > 0.72f) x++
                x = x.coerceIn(-3, 3)
                bend[row] = x
                half[row] = (sin((row + 0.5f) / ROWS * PI).toFloat() * 3.4f + Doors.roll(seed + row, 9) * 1.2f - 0.4f).coerceAtLeast(0.5f)
            }
        }
    }

    private val rents = ArrayList<Rent>()
    private var closing = -1

    fun accept(payload: Scars) {
        // None is the end of the sight, not of the scars: they go out together.
        if (payload.scars.isEmpty()) {
            closing = 0
            return
        }
        if (closing >= 0) clear()
        payload.scars.forEach { rents += Rent(it) }
    }

    fun tick() {
        if (rents.isEmpty()) return
        rents.removeAll { it.shown++; ++it.age > Scars.LIFE_TICKS }
        if (closing >= 0 && ++closing > CLOSE_TICKS) clear()
    }

    fun clear() {
        rents.clear()
        closing = -1
    }

    fun submit(context: LevelRenderContext) {
        if (rents.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val camera = context.levelState().cameraRenderState.pos
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val fade = if (closing < 0) 1f else 1 - (closing + partial) / CLOSE_TICKS
        val out = Panes(camera)
        for (rent in rents) {
            val far = rent.scar.at.distanceTo(camera)
            if (far > SEEN) continue
            val old = (rent.age + partial) / Scars.LIFE_TICKS
            // One's own way through ends where one stands: from inside, a scar is only a curtain before the eyes.
            val open = smooth(span(rent.shown + partial, 0f, OPEN_TICKS)) * fade * span(Math.hypot(rent.scar.at.x - camera.x, rent.scar.at.z - camera.z).toFloat(), 0.9f, 2.4f) *
                (1 - Doors.openAt(rent.scar.at))
            rent(out, rent, old, open * (1 - span(far.toFloat(), (SEEN - 10).toFloat(), SEEN.toFloat())), camera, partial)
            likeness(context, level, camera, rent, (0.42f - 0.24f * old) * open * (1 - span(far.toFloat(), 9f, 17f)))
        }
        out.submit(context)
    }

    private fun rent(out: Panes, rent: Rent, old: Float, seen: Float, camera: Vec3, partial: Float) {
        val scar = rent.scar
        val time = rent.shown + partial
        // Fresh, it gapes and burns; then for most of its life it is a thin thing that stirs now and then.
        val fresh = 1 - smooth(span(old, 0f, 0.35f))
        val wide = 0.22f + 0.78f * fresh
        val stir = 0.75f + 0.25f * sin(time * 0.07f + scar.yaw * 5)
        val glow = (0.34f + 0.66f * fresh) * (if (fresh > 0.1f) 1f else stir) * seen
        val lit = blend(scar.color, 0xFFFFFF, 0.35f * fresh)
        val up = Vec3(0.0, 1.0, 0.0)
        // Seen along its own plane a flat thing would vanish: it is a pixel thick.
        val edgeOn = abs(camera.subtract(scar.at).multiply(1.0, 0.0, 1.0).normalize().dot(rent.across)).toFloat()
        val seed = scar.at.hashCode()
        for (row in 0 until ROWS) {
            // It comes open from the middle.
            if (abs(row - ROWS / 2) > ROWS / 2 * span(seen * 1.4f, 0f, 1f) + 1) continue
            val reach = (rent.half[row] * wide)
            val columns = kotlin.math.round(reach).toInt()
            val middle = scar.at.add(0.0, LIFT + (row + 0.5) * PIXEL, 0.0)
            for (c in -columns..columns) {
                val roll = Doors.roll(seed + row * 31 + c, 17)
                if (roll < old * 0.62f) continue
                val edge = abs(c) == columns
                val at = middle.add(rent.across.scale((rent.bend[row] + c) * PIXEL))
                val star = !edge && roll > 0.9f
                val argb = when {
                    edge -> argbOf(blend(lit, scar.color, roll), glow * (0.7f + 0.3f * roll))
                    star -> argbOf(0xE8FCFF, glow * (0.6f + 0.4f * sin(time * 0.12f + roll * 90)))
                    else -> argbOf(0x05070F, 0.85f * seen * (0.4f + 0.6f * fresh))
                }
                out.cell(at, rent.across, up, PIXEL, argb)
                if (edge && edgeOn > 0.75f) out.cell(at, rent.way, up, PIXEL, argbOf(lit, glow * span(edgeOn, 0.75f, 0.95f)))
            }
            // A breath of its colour off the edge, while it is fresh.
            if (fresh > 0f) for (side in intArrayOf(-1, 1)) {
                out.cell(middle.add(rent.across.scale((rent.bend[row] + side * (columns + 1)) * PIXEL)), rent.across, up, PIXEL, argbOf(scar.color, 0.28f * glow * fresh))
            }
        }
        motes(out, rent, time, fresh, seen, camera)
    }

    /** Dust still drawn after whoever left, or still coming out after whoever came. */
    private fun motes(out: Panes, rent: Rent, time: Float, fresh: Float, seen: Float, camera: Vec3) {
        val count = 2 + (fresh * 9).toInt()
        val middle = rent.scar.at.add(0.0, LIFT + ROWS * PIXEL / 2, 0.0)
        val facing = Facing(middle, camera)
        for (n in 0 until count) {
            val clock = time / MOTE_LIFE + n * 0.381f
            val t = clock.mod(1f)
            val roll = Doors.roll(n + clock.toInt() * 13, 41)
            val other = Doors.roll(n + clock.toInt() * 13, 43)
            val out_ = if (rent.scar.arrival) t else 1 - t
            val from = rent.way.scale((if (rent.scar.arrival) 1 else -1) * 0.9 * out_)
                .add(rent.across.scale((roll - 0.5) * 1.1 * out_)).add(0.0, (other - 0.5) * (0.6 + 1.1 * out_), 0.0)
            out.cell(middle.add(from), facing.right, facing.up, 0.035, argbOf(rent.scar.color, sin(t * PI).toFloat() * seen * (0.35f + 0.5f * fresh)))
        }
    }

    /** Who passed: a faint likeness mid-stride, stepping in where they left and out where they came. */
    private fun likeness(context: LevelRenderContext, level: ClientLevel, camera: Vec3, rent: Rent, alpha: Float) {
        if (alpha <= 0.02f) return
        if (!rent.asked) {
            rent.asked = true
            rent.look = look(level, rent.scar)
        }
        val state = rent.look ?: return
        val at = rent.scar.at.add(rent.way.scale(if (rent.scar.arrival) 0.55 else -0.55))
        Echoes.tinted(alpha, blend(rent.scar.color, 0xFFFFFF, 0.45f)) { Lashes.double(context, state, at, camera) }
    }

    private fun look(level: ClientLevel, scar: Scars.Scar): EntityRenderState? {
        val body: Entity = if (scar.face != null) Mannequin.create(EntityTypes.MANNEQUIN, level) ?: return null
        else BuiltInRegistries.ENTITY_TYPE.byId(scar.body).create(level, EntitySpawnReason.LOAD) ?: return null
        val state = figure(body, scar.at, scar.face)
        (state as? LivingEntityRenderState)?.let {
            it.bodyRot = Math.toDegrees(scar.yaw.toDouble()).toFloat() - 90f
            it.yRot = 0f
            it.xRot = 0f
            it.walkAnimationPos = 2.4f
            it.walkAnimationSpeed = 0.9f
        }
        return state
    }

    /** How [body], made for its looks alone, looks at [at], with the skin of [face]. */
    internal fun figure(body: Entity, at: Vec3, face: ResolvableProfile?): EntityRenderState {
        // It is in no world and has no number; asked for one it throws, and a head's items are chosen by it.
        body.id = -1
        body.setPos(at)
        body.setOldPosAndRot()
        val state = Minecraft.getInstance().entityRenderDispatcher.extractEntity(body, 1f)
        if (state is AvatarRenderState) face?.let { state.skin = PuppetSkins.of(it.partialProfile()) }
        return state
    }

    private const val ROWS = 28
    private const val LIFT = 0.18
    private const val SEEN = 50.0
    private const val OPEN_TICKS = 16f
    private const val CLOSE_TICKS = 16
    private const val MOTE_LIFE = 46f
}
