package me.vangoo.mysteries.client.render.arts

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.domain.spells.Bend
import me.vangoo.domain.spells.Draft
import me.vangoo.domain.spells.Essence
import me.vangoo.domain.spells.Form
import me.vangoo.domain.spells.Joint
import me.vangoo.domain.spells.Link
import me.vangoo.mysteries.client.render.Casts
import me.vangoo.mysteries.client.render.Mesh
import me.vangoo.mysteries.client.render.Plaster
import me.vangoo.mysteries.client.render.Rents
import me.vangoo.mysteries.client.render.blend
import me.vangoo.mysteries.client.render.smooth
import me.vangoo.mysteries.pathways.whitetower.arts.Essences
import me.vangoo.mysteries.pathways.whitetower.arts.Work
import net.minecraft.client.Minecraft
import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.resources.Identifier
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The theatre on the open book (Mystic Arts design §2): a plaster wizard and three plaster foes on a tray of moss, playing
 * over and over whatever stands on the stand. It is a world of blocks, [SCALE] of the real one, and [Painter] paints in it
 * what it paints in a fight. A play is written once, when something new is put on ([Play]), and then only read.
 */
internal class Stage {

    private class Doll(val state: LivingEntityRenderState, val x: Float, val z: Float, val wide: Float, val tall: Float)

    /** A link at work: from [start], out of [from]; [again]: it is the weaker echo of itself, [first]: it leaves the wizard's hand. */
    private class Act(val link: Link, val start: Float, val from: Vector3f, val first: Boolean, val again: Boolean = false)

    /** What came to a doll, and when. */
    private class Hit(val essence: Essence, val at: Float, val from: Vector3f)

    /** Everything that is going to happen, worked out beforehand. */
    private inner class Play(val draft: Draft) {
        val spell = draft.spell
        val acts = ArrayList<Act>()
        val hits = List(3) { ArrayList<Hit>() }
        /** Jumps and flights home: from, to, when, how long. */
        val leaps = ArrayList<Leap>()
        var knee: Pair<Vector3f, Float>? = null
        /** The one in front is a friend, and in a bad way. */
        val friend = spell?.links?.any { Work.kind(it.carries) } == true
        /** Somebody walks up to the wizard: to strike him, to be touched, to tread on something. */
        val comes = spell?.first?.form.let { it == Form.ARMOUR || it == Form.TOUCH || it == Form.SEAL || it == Form.WALL }
        val end: Float
        val loop: Int get() = (end + 14).toInt()

        init {
            val first = spell?.first
            var last = CAST.toFloat()
            if (first != null) {
                val touch = perform(first, last, Vector3f(PALM), true, false)
                last = touch.second
                if (first.bend == Bend.ECHO) last = perform(first, CAST + ECHO, Vector3f(PALM), true, true).second
                val second = spell!!.second
                if (second != null) {
                    val opens = touch.second + if (spell.joint == Joint.STRUCK) 3f else 26f
                    val place = if (first.form == Form.ARMOUR) Vector3f(WIZARD, 0f, 0f) else touch.first
                    knee = place to opens
                    last = perform(second, opens + 5, place, false, false).second
                    if (second.bend == Bend.ECHO) last = perform(second, opens + 5 + ECHO, place, false, true).second
                }
            }
            end = maxOf(last + 54, 86f)
        }

        fun met(who: Int, e: Essence, at: Float, from: Vector3f) { hits[who] += Hit(e, at, Vector3f(from)) }

        /** Puts [link] on and says where and when it first touches somebody. */
        private fun perform(link: Link, start: Float, from: Vector3f, first: Boolean, again: Boolean): Pair<Vector3f, Float> {
            val e = link.carries
            acts += Act(link, start, from, first, again)
            val touch: Pair<Vector3f, Float> = when (link.form) {
                Form.RAY -> {
                    val row = if (first) listOf(0, 1) else listOf(1, 2)
                    for ((i, who) in (if (link.bend == Bend.SPLIT) listOf(0, 1, 2) else row).withIndex()) met(who, e, start + 6 + i * 2, from)
                    spot(row[0], start + 6) to start + 6
                }
                Form.BALL -> {
                    val lands = if (first) LANDS else from
                    val at = start + if (first) FLIGHT else 0f
                    for (i in 0..2) met(i, e, at + 1 + i * 1.5f, lands)
                    Vector3f(lands) to at
                }
                Form.WALL -> {
                    val at = start + if (first) 26 else 8
                    met(0, e, at, Vector3f(WALL, 0f, 0f))
                    if (!first) { met(1, e, at + 3, from); met(2, e, at + 5, from) }
                    (if (first) Vector3f(WALL + 0.6f, 0f, 0f) else from) to at
                }
                Form.ARMOUR -> {
                    val at = if (first) start + 28 else start + 20
                    if (!Work.kind(e)) met(0, e, at + 2, Vector3f(WIZARD, 0f, 0f))
                    Vector3f(WIZARD, 0f, 0f) to at
                }
                Form.SEAL -> {
                    val at = start + if (first) 28 else 22
                    for (i in 0..2) if (i == 0 || !first) met(i, e, at + 1 + i, from)
                    (if (first) Vector3f(SEAL, 0f, 0.1f) else from) to at
                }
                Form.TOUCH -> {
                    val at = start + if (first) 26 else 1
                    met(0, e, at, if (first) Vector3f(WIZARD, 0f, 0f) else from)
                    if (link.bend == Bend.SPLIT) { met(1, e, at + 2, from); met(2, e, at + 3, from) }
                    spot(0, at) to at
                }
            }
            val (place, at) = touch
            if (link.bend == Bend.LEAP) for ((i, who) in listOf(1, 2).withIndex()) {
                val a = spot(if (i == 0) 0 else 1, at + i * 6)
                leaps += Leap(a, spot(who, at + 6 + i * 6), at + 1 + i * 6, 5f, e)
                if (hits[who].none { it.essence == e && it.at <= at + 8 + i * 6 }) met(who, e, at + 6 + i * 6, a)
            }
            if (link.bend == Bend.RETURN) leaps += Leap(Vector3f(place), Vector3f(WIZARD, 0f, 0f), at + 8, 11f, e)
            return touch
        }

        /** Where doll [who] walks at [t], before anything has come to it. */
        fun spot(who: Int, t: Float): Vector3f {
            val doll = foes.getOrNull(who) ?: return Vector3f()
            val near = when (spell?.first?.form) { Form.ARMOUR, Form.TOUCH -> WIZARD + 1.15f; Form.SEAL -> SEAL; Form.WALL -> WALL + 0.75f; else -> null }
            if (who == 0 && comes && near != null) {
                val since = if (friend) 0f else 4f
                return Vector3f(doll.x + (near - doll.x) * ((t - since) / (CAST + 24 - since)).coerceIn(0f, 1f), 0f, doll.z)
            }
            // A friend in need stays where they lie.
            return Vector3f(doll.x + 0.5f - (if (friend && who == 0) 20f else t.coerceAtMost(70f)) * 0.013f, 0f, doll.z)
        }
    }

    private class Leap(val from: Vector3f, val to: Vector3f, val at: Float, val ticks: Float, val essence: Essence)

    private var wizard: Doll? = null
    private var ally: Doll? = null
    private var foes: List<Doll> = emptyList()
    private var play: Play? = null
    private var shown: Draft? = null
    private var tint = Painter.NONE
    var age = 0
        private set

    /** What is played from now on; anything new starts the show over. */
    fun show(draft: Draft, tint: Int) {
        this.tint = tint
        if (draft == shown) return
        shown = draft
        play = null
        age = minOf(age, RISE - 6)
    }

    fun tick() {
        if (++age >= (play?.loop ?: 100)) age = 0
    }

    private fun gather() {
        if (wizard != null) return
        val level = Minecraft.getInstance().level ?: return
        fun doll(body: LivingEntity, x: Float, z: Float): Doll {
            val state = Rents.figure(body, Vec3.ZERO, null) as LivingEntityRenderState
            state.shadowPieces.clear()
            return Doll(state, x, z, body.bbWidth, body.bbHeight)
        }
        fun mob(type: EntityType<out LivingEntity>) = type.create(level, EntitySpawnReason.COMMAND) as LivingEntity
        wizard = doll(Mannequin.create(EntityTypes.MANNEQUIN, level)!!, WIZARD, 0f)
        ally = doll(Mannequin.create(EntityTypes.MANNEQUIN, level)!!, 1.5f, 0.1f)
        foes = listOf(doll(mob(EntityTypes.ZOMBIE), 1.5f, 0.1f), doll(mob(EntityTypes.SKELETON), 3.1f, -0.35f), doll(mob(EntityTypes.PILLAGER), 2.3f, 1.15f))
    }

    /** At the pose's origin lies the middle of the tray; +z looks at whoever stands before the book. [there] 0 → 1: out of the dust. */
    fun draw(poses: PoseStack, collector: SubmitNodeCollector, view: CameraRenderState, light: Int, partial: Float, there: Float) {
        gather()
        val wizard = wizard ?: return
        val play = play ?: Play(shown ?: Draft()).also { play = it }
        val now = age + partial
        poses.pushPose()
        // The tray unfolds out of the book like a page, before anybody stands on it.
        poses.scale(SCALE * there.coerceAtLeast(0.02f), SCALE, SCALE)
        tray(poses, collector, light, now, play)
        val risen = there * smooth(now / RISE) * (1 - smooth((now - play.end) / (play.loop - play.end)))
        hero(poses, collector, view, light, now, wizard, play, risen)

        val plain = Painter(poses, collector, light, tint)
        val part = play.draft.first
        if (play.spell == null) {
            // Half a spell: a bare frame throws dust, a bare essence lies in the palm.
            val e = part.link?.carries ?: part.essence
            if (e != null && risen > 0.9f) plain.essence(e, Vector3f(PALM), 0.55f, now, 1f)
            if (e == null && part.form != null) act(plain, poses, collector, Act(Link(part.form!!, Essence.FIRE), CAST.toFloat(), PALM, true), now, light, null)
        } else {
            val since = now - CAST
            if (since > -12 && since < 0) plain.ball(play.spell.first.carries, Vector3f(PALM).add(if (part.form == Form.BALL) -0.5f else 0f, 0.1f, 0f), Vector3f(), now, 0.62f * smooth((since + 12) / 8) * (1 - 0.4f * smooth((since + 4) / 4)))
            for (act in play.acts) {
                val painter = Painter(poses, collector, light, tint, MOSSY.sprite(), act.link.bend == Bend.QUIET)
                act(painter, poses, collector, act, now, light, act.link.carries)
                painter.submit()
            }
            for (leap in play.leaps) {
                val t = (now - leap.at) / leap.ticks
                if (t !in 0f..1f) continue
                plain.ball(leap.essence, Vector3f(leap.from).lerp(leap.to, t).add(0f, 0.9f + 0.8f * sin(t * PI.toFloat()), 0f), Vector3f(leap.to).sub(leap.from), now, 0.65f)
            }
            play.knee?.let { (at, opens) ->
                val t = now - opens
                val size = 0.75f * Painter.spring(t / 3f) * (1 - smooth((t - 8) / 6f))
                if (t in 0f..14f && size > 0.02f) place(poses, at.x, at.y + 0.9f, at.z) {
                    poses.mulPose(Axis.YP.rotationDegrees(t * 9))
                    poses.scale(size, size, size)
                    Details.knee(poses, collector, play.spell.joint!!, LightCoordsUtil.max(light, WARM), smooth(t / 5f), 1f, if (t < 6) 0.6f * (1 - t / 6) else 0f)
                }
            }
        }

        for (i in foes.indices) foe(poses, collector, view, light, now, play, i, risen, plain)
        plain.submit()
        poses.popPose()
    }

    /** One link at work at [now]. [e] `null`: there is nothing in the frame yet but dust. */
    private fun act(painter: Painter, poses: PoseStack, collector: SubmitNodeCollector, act: Act, now: Float, light: Int, e: Essence?) {
        val since = now - act.start
        if (since < 0) return
        val (link, from) = act.link to act.from
        val weak = if (act.again) 0.7f else 1f
        val split = link.bend == Bend.SPLIT
        when (link.form) {
            Form.RAY -> for (z in if (split) listOf(-1.3f, -0.1f, 1.3f) else listOf(-0.1f)) {
                if (act.first) painter.ray(e, PALM, Vector3f(4.1f, 1.15f, z), since, RAY) else {
                    val at = Vector3f(from).add(0f, 0.45f, 0f)
                    painter.ray(e, at, Vector3f((at.x + 0.6f + 3 * smooth(since / RAY)).coerceAtMost(4.3f), 0.45f, at.z + z * 0.5f), since, RAY)
                }
            }
            Form.BALL -> {
                val flies = if (act.first) FLIGHT else 0f
                for (z in if (split && act.first) listOf(-1.1f, 0f, 1.1f) else listOf(0f)) {
                    val lands = if (act.first) Vector3f(LANDS).add(0f, 0f, z) else Vector3f(from).add(0f, 0.02f, 0f)
                    if (since < flies) {
                        val k = since / FLIGHT
                        fun where(t: Float): Vector3f = (t / FLIGHT).coerceIn(0f, 1f).let { q -> Vector3f(PALM).lerp(Vector3f(lands).add(0f, 0.3f, 0f), q).add(0f, 1.1f * 4 * q * (1 - q) * 0.6f, 0f) }
                        painter.ball(e, where(since), Vector3f(1f, 0.6f - 1.4f * k, 0f), since, if (split) 0.7f else weak) { ago -> where(since - ago) }
                    }
                    painter.burst(e, lands, (if (split) 1.2f else 1.9f) * weak, since - flies, 34f)
                    if (e != null && e in STAYING && since > flies + 4) painter.stay(e, lands, Vector3f(), 1.5f, since - flies - 4, 1 - smooth((since - flies - 40) / 8f))
                }
            }
            Form.WALL -> {
                val feet = if (act.first) (-1..1).map { Vector3f(WALL, 0f, it * 1f) } else (0 until 8).map { val a = it * 0.785f; Vector3f(from.x + cos(a) * 1.35f, 0f, (from.z + sin(a) * 1.35f).coerceIn(-1.4f, 1.5f)) }
                val tall = if (split || !act.first) 1 else 2
                val stands = 44f
                val look = e?.let { Essences.wall(it, GROUND) }
                if (look != null) for (foot in feet) for (row in 0 until tall) place(poses, foot.x - 0.5f, row.toFloat(), foot.z - 0.5f) {
                    ConjuredRenderer.block(poses, collector, look, light, minOf(Painter.spring((since - row * 3) / 7f), 1 - smooth((since - stands) / 6f)))
                }
                painter.wall(e, feet, tall, since, stands)
            }
            Form.ARMOUR -> {
                val struck = if (act.first) 28f else 20f
                place(poses, if (act.first) WIZARD else from.x, 0f, if (act.first) 0f else from.z) {
                    // It is painted where the pose stands, so it goes out with its own brush.
                    val own = Painter(poses, collector, light, tint, MOSSY.sprite(), link.bend == Bend.QUIET)
                    own.armour(e, 0.6f, 1.8f, since, 1 - smooth((since - struck - 16) / 8f), smooth((8 - abs(since - struck - 4)) / 8f))
                    own.burst(e, Vector3f(), 0.8f, since - struck, 14f)
                    own.submit()
                }
            }
            Form.SEAL -> {
                val trod = if (act.first) 28f else 22f
                val at = if (act.first) Vector3f(SEAL, 0.01f, 0.1f) else Vector3f(from).add(0f, 0.01f, 0f)
                for (z in if (split) listOf(-1f, 0f, 1f) else listOf(0f)) {
                    painter.seal(e, Vector3f(at).add(0f, 0f, z), since, if (z == 0f) 1 - smooth((since - trod) / 4f) else 1 - smooth((since - 50) / 8f))
                }
                painter.burst(e, at, 1.7f, since - trod, 34f)
            }
            Form.TOUCH -> {
                val blow = if (act.first) 26f else 1f
                if (act.first) painter.hand(e, Vector3f(PALM), since, 1 - smooth((since - blow) / 3f), 1.6f)
                painter.burst(e, if (act.first) Vector3f(WIZARD + 1.15f, 0.02f, 0.1f) else Vector3f(from).add(0f, 0.02f, 0f), 1.2f, since - blow, 26f)
            }
        }
    }

    /** Draws the arm back, throws it out, and holds it there for as long as a ray lasts. */
    private fun hero(poses: PoseStack, collector: SubmitNodeCollector, view: CameraRenderState, light: Int, now: Float, wizard: Doll, play: Play, risen: Float) {
        val state = wizard.state
        val since = now - CAST
        val form = play.draft.first.form
        state.lightCoords = light
        state.ageInTicks = now
        state.bodyRot = -90f
        state.yRot = 0f
        state.xRot = 0f
        val swing = when (form) { Form.BALL -> since; Form.TOUCH -> since - 23; Form.WALL, Form.SEAL -> since; else -> -1f }
        if (state is ArmedEntityRenderState) {
            val aiming = form == Form.RAY && since in -6f..RAY || form == Form.TOUCH && since in 0f..22f
            state.rightArmPose = if (aiming) HumanoidModel.ArmPose.CROSSBOW_HOLD else if (form != Form.RAY && form != null && since in -9f..0f) HumanoidModel.ArmPose.THROW_TRIDENT else HumanoidModel.ArmPose.EMPTY
            state.attackTime = if (swing in 0f..7f) swing / 7f else 0f
        }
        place(poses, wizard.x, 0f, wizard.z) {
            Casts.put(poses, collector, view, state, Casts.Look(grown = risen, tall = 1.9f))
            poses.translate(0f, 1.8f, 0f)
            poses.mulPose(Axis.YP.rotationDegrees(180f))
            Details.hat(poses, collector, light, smooth((risen - 0.75f) * 4))
        }
    }

    /** A doll walks in, and then does what whoever has met such a thing does. */
    private fun foe(poses: PoseStack, collector: SubmitNodeCollector, view: CameraRenderState, light: Int, now: Float, play: Play, i: Int, risen: Float, painter: Painter) {
        val friend = play.friend && i == 0
        val doll = if (friend) ally ?: return else foes[i]
        // Of all that has come to it the last thing counts, but it stands where the first one stopped it.
        val stops = play.hits[i].minByOrNull { it.at }
        val hit = play.hits[i].filter { it.at <= now }.maxByOrNull { it.at }
        val at = play.spot(i, minOf(now, stops?.at ?: Float.MAX_VALUE))
        var (x, z) = at.x to at.z
        var hop = 0f
        val s = doll.state
        val walks = stops == null || now < stops.at
        s.lightCoords = light
        s.ageInTicks = now
        s.xRot = 0f
        s.bodyRot = 90f
        s.yRot = 0f
        s.walkAnimationPos = minOf(now, stops?.at ?: now) * 0.45f + i
        s.walkAnimationSpeed = if (walks && !friend) 0.55f else 0f
        s.deathTime = 0f
        if (s is ArmedEntityRenderState) s.attackTime = if (i == 0 && play.spell?.first?.form == Form.ARMOUR && now - CAST in 25f..32f) (now - CAST - 25) / 7f else 0f
        var tint = 0xFFFFFF
        var grown = risen
        // Hurt already, a friend lies there and does not get up by themselves.
        if (friend) s.deathTime = 11f
        if (hit != null) {
            val t = now - hit.at
            fun colour(to: Int, over: Float) { tint = blend(0xFFFFFF, to, smooth(t / over)) }
            fun drops(after: Float) { s.deathTime = (t - after).coerceIn(0f, 20f) }
            fun crumbles(after: Float) { grown *= 1 - smooth((t - after) / 8f) }
            val away = if (x >= hit.from.x) 1f else -1f
            when (hit.essence) {
                Essence.FIRE, Essence.WHIRL, Essence.EMBER -> {
                    // On fire they leap about before they drop.
                    val panic = 1 - smooth((t - 18) / 5)
                    x += 0.35f * sin(t * 0.35f + i) * panic + 0.35f * smooth(t / 5)
                    s.bodyRot = 90f + 70 * sin(t * 0.5f + i * 2) * panic
                    s.walkAnimationPos = t * 1.6f
                    s.walkAnimationSpeed = panic
                    if (t < 18) hop = abs(sin(t * 0.5f)) * 0.22f
                    if (hit.essence == Essence.WHIRL) { hop = 1.4f * sin((t / 30).coerceAtMost(1f) * PI.toFloat()); s.bodyRot = t * 40 }
                    drops(22f); colour(0x7A5F50, 24f); crumbles(42f)
                }
                Essence.FROST, Essence.BLIZZARD -> { s.ageInTicks = hit.at; s.walkAnimationSpeed = 0.55f; colour(0xB9C6CA, 12f); crumbles(40f) }
                Essence.CRYSTAL -> { s.ageInTicks = hit.at; s.walkAnimationSpeed = 0.55f; colour(0xD9C8F2, 10f); crumbles(44f) }
                Essence.WIND -> { val k = smooth(t / 12); x += away * 1.3f * k; hop = 1.1f * sin((t / 16).coerceAtMost(1f) * PI.toFloat()); s.xRot = -30 * k; drops(5f); crumbles(44f) }
                Essence.LIGHT -> { s.xRot = -50 * smooth(t / 3); s.yRot = 40 * sin(t * 0.5f) * (1 - smooth(t / 26)); colour(0xFFF3C8, 6f); x += away * 0.4f * smooth(t / 20); crumbles(28f) }
                Essence.STONE -> { x += away * 0.7f * smooth(t / 5); hop = 0.3f * sin((t / 6).coerceAtMost(1f) * PI.toFloat()); s.bodyRot += 25 * smooth(t / 4); drops(4f); crumbles(44f) }
                Essence.LIGHTNING, Essence.STORM -> { val jerk = 1 - smooth((t - 12) / 6); x += 0.07f * jerk * if ((t * 1.3f).toInt() % 2 == 0) 1 else -1; s.yRot = 30 * jerk * sin(t * 3); s.walkAnimationPos = t * 4; s.walkAnimationSpeed = jerk; drops(15f); colour(0x8C8A90, 18f); crumbles(44f) }
                Essence.LIFE, Essence.DAWN -> if (friend) { s.deathTime = 11f * (1 - smooth((t - 4) / 14)); if (t > 20) hop = 0.18f * abs(sin((t - 20) * 0.35f)) * (1 - smooth((t - 38) / 6)); s.bodyRot = 90f } else { s.walkAnimationSpeed = 0f; s.yRot = 25 * sin(t * 0.12f) }
                Essence.SMOULDER -> { s.xRot = 40 * smooth(t / 16); colour(0x6A625C, 26f); drops(26f); crumbles(44f) }
                Essence.THIRST -> { s.xRot = 45 * smooth(t / 14); s.walkAnimationPos = t * 0.12f; s.walkAnimationSpeed = 0.4f; x -= 0.2f * smooth(t / 30); colour(0xD8BE8E, 20f); drops(30f); crumbles(46f) }
                Essence.PULL -> { x += (hit.from.x - x) * 0.75f * smooth(t / 9); z += (hit.from.z - z) * 0.75f * smooth(t / 9); hop = 0.35f * sin((t / 9).coerceAtMost(1f) * PI.toFloat()); s.xRot = 35 * smooth(t / 4); crumbles(44f) }
                Essence.DARK -> { s.bodyRot = 90 + 120 * sin(t * 0.09f + i); s.yRot = 45 * sin(t * 0.3f); s.walkAnimationPos = t * 0.5f; s.walkAnimationSpeed = 0.5f; x += 0.4f * sin(t * 0.09f + i); colour(0x6E6880, 10f) }
                Essence.LIFT -> { hop = 1.5f * smooth(t / 12) * (1 - smooth((t - 30) / 4)); s.bodyRot = 90 + t * 3; s.walkAnimationPos = t; s.walkAnimationSpeed = 0.35f; s.xRot = 25 * sin(t * 0.2f); if (t > 34) drops(33f); crumbles(48f) }
                Essence.HUSH -> { s.ageInTicks = hit.at; s.xRot = 18 * smooth(t / 6); s.yRot = 14 * sin(t * 0.35f); colour(0xA8AEB6, 10f) }
                Essence.WITHER -> { s.xRot = 38 * smooth(t / 10); colour(0x5E4A40, 24f); drops(20f); crumbles(40f) }
                Essence.STEAM -> { s.bodyRot = 90 + 90 * sin(t * 0.12f + i); s.walkAnimationPos = t * 0.6f; s.walkAnimationSpeed = 0.6f; x += 0.3f * sin(t * 0.14f) }
                Essence.ROOTS -> { s.walkAnimationPos = hit.at * 0.45f; s.xRot = 10 * sin(t * 0.7f) * (1 - smooth((t - 26) / 8)); s.yRot = 20 * sin(t * 0.5f) * (1 - smooth((t - 26) / 8)); hop = -0.18f * smooth(t / 8); crumbles(44f) }
            }
        }
        place(poses, x, hop, z) { Casts.put(poses, collector, view, s, Casts.Look(grown = grown, tall = doll.tall, tint = tint)) }
        if (risen > 0.5f && grown > 0.3f && s.deathTime < 6f) for (one in play.hits[i]) if (one.at <= now) painter.body(one.essence, Vector3f(x, hop, z), doll.wide, doll.tall, now - one.at, if (one.essence == Essence.FROST) 38f else 24f)
    }

    private inline fun place(poses: PoseStack, x: Float, y: Float, z: Float, draw: () -> Unit) {
        poses.pushPose()
        poses.translate(x, y, z)
        draw()
        poses.popPose()
    }

    /** Moss on a plaster tray with a brass lip, a puddle in front that the cold skins over, a broken column behind. */
    private fun tray(poses: PoseStack, collector: SubmitNodeCollector, light: Int, now: Float, play: Play) {
        fun put(mesh: Mesh, skin: Identifier, tint: Int = 0xFFFFFF) = mesh.submit(poses, collector, RenderTypes.entityCutout(skin), light, tint)
        put(MOSS, Identifier.withDefaultNamespace("textures/block/moss_block.png"))
        put(TRAY, Plaster.PLAIN)
        put(LIP, Plaster.BRASS)
        val cold = play.spell?.links?.any { it.carries == Essence.FROST || it.carries == Essence.BLIZZARD } == true
        val dry = play.spell?.links?.any { it.carries == Essence.THIRST } == true
        val done = smooth((now - CAST - 8) / 8) * (1 - smooth((now - play.end) / 8))
        put(WATER, Plaster.FROST, blend(0x3E6FA8, if (dry) 0x8A6E48 else 0xF2F6F5, if (cold || dry) done else 0f))
    }

    companion object {
        const val SCALE = 0.165f
        private const val W = 4.6f
        private const val D = 1.9f
        private const val RISE = 14
        private const val CAST = 24
        private const val ECHO = 20f
        private const val FLIGHT = 11f
        private const val RAY = 26f
        private const val WIZARD = -3f
        private const val WALL = 0.1f
        private const val SEAL = -0.4f
        private val PALM = Vector3f(WIZARD + 0.75f, 1.35f, 0f)
        private val LANDS = Vector3f(1.9f, 0.02f, 0.2f)
        private val WARM = LightCoordsUtil.pack(10, 0)
        private val GROUND = Blocks.MOSS_BLOCK.defaultBlockState()
        private val MOSSY = Blocks.COBBLESTONE.defaultBlockState()
        /** These leave something hanging in the air when a ball of them bursts. */
        private val STAYING = setOf(Essence.STEAM, Essence.WHIRL, Essence.BLIZZARD, Essence.STORM, Essence.DAWN, Essence.DARK, Essence.PULL)

        private fun net.minecraft.world.level.block.state.BlockState.sprite() = Minecraft.getInstance().modelManager.blockStateModelSet.get(this).particleMaterial().sprite()

        private val MOSS = Mesh().apply { for (x in -5..4) for (z in -2..1) box(x * 0.92f, -0.12f, z * 0.95f, (x + 1) * 0.92f, 0f, (z + 1) * 0.95f, 16f, grain = 15.9f) }
        private val TRAY = Mesh().box(-W, -0.55f, -D, W, -0.12f, D, 64f, grain = 6f)
            .box(-4.1f, 0f, -1.6f, -3.5f, 1.1f, -1.0f, 64f).box(-4.2f, 0f, -1.7f, -3.4f, 0.18f, -0.9f, 64f).box(-4f, 1.1f, -1.5f, -3.6f, 1.35f, -1.25f, 64f)
        private val LIP = Mesh().box(-W - 0.15f, -0.4f, D, W + 0.15f, 0.06f, D + 0.18f, 16f, grain = 6f).box(-W - 0.15f, -0.4f, -D - 0.18f, W + 0.15f, 0.06f, -D, 16f, grain = 6f)
            .box(-W - 0.18f, -0.4f, -D, -W, 0.06f, D, 16f, grain = 6f).box(W, -0.4f, -D, W + 0.18f, 0.06f, D, 16f, grain = 6f)
        private val WATER = Mesh().box(-1.4f, -0.02f, 0.75f, 0.2f, 0.012f, 1.35f, 16f).box(-1.15f, -0.02f, 0.55f, -0.1f, 0.012f, 1.55f, 16f)
    }
}
