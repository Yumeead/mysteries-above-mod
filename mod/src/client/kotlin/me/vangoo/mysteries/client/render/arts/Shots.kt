package me.vangoo.mysteries.client.render.arts

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.domain.spells.Bend
import me.vangoo.domain.spells.Detail
import me.vangoo.domain.spells.Essence
import me.vangoo.domain.spells.Form
import me.vangoo.domain.spells.Joint
import me.vangoo.domain.spells.Limits
import me.vangoo.domain.spells.Link
import me.vangoo.domain.spells.Sign
import me.vangoo.domain.spells.Spell
import me.vangoo.mysteries.client.render.Imitations
import me.vangoo.mysteries.client.render.Mesh
import me.vangoo.mysteries.client.render.Plaster
import me.vangoo.mysteries.client.render.Refraction
import me.vangoo.mysteries.client.render.ShaderPacks
import me.vangoo.mysteries.client.render.Whips
import me.vangoo.mysteries.client.render.blend
import me.vangoo.mysteries.client.render.smooth
import me.vangoo.mysteries.net.payload.ArtPayload
import me.vangoo.mysteries.net.payload.ArtPayload.Stage
import me.vangoo.mysteries.pathways.whitetower.arts.Motion
import me.vangoo.mysteries.pathways.whitetower.arts.Work
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.minecraft.client.model.Model
import net.minecraft.client.renderer.OrderedSubmitNodeCollector
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.TextureAtlasSprite
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.cos
import kotlin.math.sin

/**
 * Composed spells in a fight (Mystic Arts design §10). The mechanism goes together in the palm out of its own details, its core
 * catches, and from there on only the essence is seen. The server says what set out, what it met and what stays; where a thing is
 * at this moment is worked out here, out of the same [Motion] the server looks for its targets with.
 */
internal object Shots {

    private class Shot(val told: ArtPayload, val spell: Spell, val body: Int = -1) {
        var age = 0
        /** When it was told to be over; it goes out from there. */
        var ended = -1
        /** Ticks since the armour was last struck. */
        var stirred = 100
        val link: Link get() = spell.links.getOrElse(told.link) { spell.first }
        val essence: Essence get() = Essence.entries.getOrElse(told.essence) { link.carries }
        /** Where the caster has looked, the last tick first: a swung ray trails behind the hand. */
        val looks = ArrayDeque<Vec3>()
        /** Those who have a place of their own and not a body's. */
        var ground: TextureAtlasSprite? = null
    }

    private val shots = ArrayList<Shot>()

    /** Whether any of them bends the air this frame. */
    val bending: Boolean get() = shots.any(::bends)

    /** Whether any of them is light: its shafts need the depth of the ground. */
    val shining: Boolean get() = shots.any { it.essence == Essence.LIGHT || it.essence == Essence.DAWN }

    private fun bends(shot: Shot) = shot.essence == Essence.WIND || shot.essence == Essence.WHIRL || shot.essence == Essence.PULL || shot.link.bend == Bend.QUIET

    fun accept(payload: ArtPayload) {
        val spell = Spell.of(payload.spell) ?: return
        val level = Minecraft.getInstance().level ?: return
        fun same(it: Shot) = it.told.caster == payload.caster && it.told.work == payload.work && it.told.link == payload.link && it.told.part == payload.part
        fun add(body: Int = -1) { shots += Shot(payload, spell, body).also { it.ground = ground(level, payload.at) } }
        when (payload.stage) {
            Stage.LOOSE, Stage.BREAK, Stage.ASSEMBLE -> shots.removeAll { it.told.caster == payload.caster && it.told.stage == Stage.ASSEMBLE }
            else -> {}
        }
        when (payload.stage) {
            Stage.LOOSE -> { shots.removeAll { same(it) && it.told.stage == Stage.LOOSE }; add(); shed(level, payload) }
            Stage.STAY -> { shots.removeAll { same(it) && it.told.stage == Stage.STAY }; add() }
            Stage.GONE -> for (it in shots) if (same(it) && it.ended < 0 && (it.told.stage == Stage.LOOSE || it.told.stage == Stage.STAY)) it.ended = it.age
            Stage.MEET -> {
                // The ball is where it burst, wherever this client had got it to.
                if (payload.size > 0f && payload.part < 50) {
                    shots.removeAll { same(it) && it.told.stage == Stage.LOOSE && it.link.form == Form.BALL }
                    for (it in shots) if (same(it) && it.told.stage == Stage.LOOSE && it.link.form == Form.ARMOUR) it.stirred = 0
                }
                if (payload.size > 0f) add()
                for (body in payload.met) { shots.removeAll { it.body == body && it.told.essence == payload.essence }; add(body) }
            }
            else -> add()
        }
    }

    fun tick() {
        val level = Minecraft.getInstance().level
        for (shot in shots) {
            shot.stirred++
            if (shot.told.stage != Stage.LOOSE || shot.link.form != Form.RAY || !follows(shot)) continue
            level?.getEntity(shot.told.caster)?.let { shot.looks.addFirst(it.getViewVector(1f)) }
            if (shot.looks.size > 9) shot.looks.removeLast()
        }
        shots.removeAll { shot -> ++shot.age > life(shot) || shot.ended >= 0 && shot.age - shot.ended > FADE }
    }

    private fun life(shot: Shot): Int = when {
        shot.body >= 0 -> HELD + 10
        else -> when (shot.told.stage) {
            Stage.ASSEMBLE -> shot.told.ticks + 6
            Stage.BREAK -> 18
            Stage.LOOSE -> shot.told.ticks + 20
            Stage.MEET -> shot.told.ticks + 34
            Stage.KNEE -> 14
            Stage.STAY -> shot.told.ticks + FADE
            Stage.BACK, Stage.GONE -> shot.told.ticks + 2
        }
    }

    fun clear() = shots.clear()

    /** What the place is made of: stone flies in lumps of it. */
    private fun ground(level: ClientLevel, at: Vec3): TextureAtlasSprite? {
        val pos = BlockPos.containing(at.add(0.0, 0.2, 0.0))
        val state = (0..4).map { level.getBlockState(pos.below(it)) }.firstOrNull { !it.isAir && it.fluidState.isEmpty && it.isSolidRender } ?: return null
        return Minecraft.getInstance().modelManager.blockStateModelSet.get(state).particleMaterial().sprite()
    }

    /** A pinch of white dust falls off whoever has cast it. */
    private fun shed(level: ClientLevel, payload: ArtPayload) {
        val caster = level.getEntity(payload.caster) ?: return
        if (payload.link > 0) return
        val r = level.getRandom()
        repeat(9) { level.addParticle(ParticleTypes.WHITE_ASH, caster.getRandomX(0.7), caster.getY(0.3 + 0.6 * r.nextDouble()), caster.getRandomZ(0.7), 0.0, -0.02, 0.0) }
    }

    fun submit(context: LevelRenderContext) {
        if (shots.isEmpty()) return
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        val bent = ArrayList<Bent>()
        for (shot in shots) {
            val age = shot.age + partial
            val caster = level.getEntity(shot.told.caster)
            val body = (if (shot.body >= 0) shot.body else shot.told.met.firstOrNull())?.let(level::getEntity)
            val origin = origin(shot, caster, body, partial, age) ?: continue
            poses.pushPose()
            poses.translate(origin.x - camera.x, origin.y - camera.y, origin.z - camera.z)
            val light = LightCoordsUtil.getLightCoords(level, BlockPos.containing(origin.add(0.0, 0.3, 0.0)))
            val painter = Painter(poses, collector, light, shot.told.tint, shot.ground, shot.link.bend == Bend.QUIET)
            draw(level, painter, poses, collector, shot, caster, body, origin, light, age, partial, bent)
            painter.submit()
            poses.popPose()
        }
        if (bent.isNotEmpty() && Refraction.ready && !ShaderPacks.inUse) collector.submitCustomGeometry(poses, Refraction.TYPE) { pose, buffer ->
            for (b in bent) Refraction.disc(pose, buffer, camera, b.at, b.wide, b.kind, b.how, 0xFFFFFF, b.front)
        }
    }

    private class Bent(val at: Vec3, val wide: Double, val kind: Refraction.Kind, val how: Float, val front: Float = 1f)

    private fun origin(shot: Shot, caster: Entity?, body: Entity?, partial: Float, age: Float): Vec3? {
        if (shot.body >= 0) return body?.getPosition(partial)
        return when (shot.told.stage) {
            Stage.ASSEMBLE, Stage.BREAK -> caster?.let { palm(it, partial) }
            Stage.LOOSE -> when (shot.link.form) {
                Form.RAY -> if (follows(shot)) caster?.let { hand(it, partial) } else shot.told.at
                Form.ARMOUR -> body?.getPosition(partial)
                Form.TOUCH -> body?.let { hand(it, partial) }
                else -> shot.told.at
            }
            Stage.KNEE -> body?.getPosition(partial)?.add(0.0, body.bbHeight * 0.6, 0.0) ?: shot.told.at.add(0.0, 0.35, 0.0)
            // The whirl alone walks on; a cloud hangs where it hides.
            Stage.STAY -> if (shot.essence == Essence.WHIRL) shot.told.at.add(shot.told.way.multiply(1.0, 0.0, 1.0).scale(0.13 * age)) else shot.told.at
            else -> shot.told.at
        }
    }

    /** Where it is put together. One's own hand would hide it from one's own eyes, so for them it hangs above the fingers. */
    private fun palm(caster: Entity, partial: Float): Vec3 {
        if (!Whips.firstPerson(caster)) return hand(caster, partial)
        val look = caster.getViewVector(partial)
        val up = caster.getUpVector(partial)
        return caster.getEyePosition(partial).add(look.scale(0.85)).add(look.cross(up).scale(0.36)).add(up.scale(-0.14))
    }

    // ── The hand that casts ─────────────────────────────────────────────────

    /** What the arm is at: [up]: raised before the chest, [out]: how far it is thrust forward (a little less than nothing: drawn back), [high]: where to, 1 over the head, -1 at the ground. */
    private class Gesture(val up: Float, val out: Float, val high: Float)

    /** An arm that casts moves the way the spell does: it gathers, is drawn back, is flung out, and stays out as long as a ray pours from it. */
    private fun gesture(caster: Int, partial: Float): Gesture? {
        val shot = shots.lastOrNull { it.told.caster == caster && it.body < 0 && it.told.link == 0 && (it.told.stage == Stage.ASSEMBLE || it.told.stage == Stage.LOOSE && it.told.path.isEmpty().or(it.link.form == Form.WALL)) } ?: return null
        val age = shot.age + partial
        if (shot.told.stage == Stage.ASSEMBLE) {
            val t = (age / shot.told.ticks.coerceAtLeast(1)).coerceIn(0f, 1f)
            return Gesture(smooth(t / 0.6f), -0.35f * smooth((t - 0.6f) / 0.4f), 0f)
        }
        val stays = if (shot.link.form == Form.RAY) shot.told.ticks.toFloat().let { if (shot.ended >= 0) minOf(it, shot.ended.toFloat()) else it } else 5f
        val left = 1 - smooth((age - stays) / 9f)
        if (left <= 0f) return null
        // Thrown out past where it will stay, and back to it; a ray shakes the arm it leaves.
        val kick = Painter.spring((age + 1) / 4f) + 0.03f * sin(age * 1.9f) * if (shot.link.form == Form.RAY) 1f else 0f
        val high = when (shot.link.form) { Form.WALL -> 0.8f; Form.SEAL -> -0.9f; Form.ARMOUR -> 0.3f; else -> 0f }
        return Gesture(left, left * kick, high)
    }

    private val CASTS = RenderStateDataKey.create<Gesture> { "mysteries_above:casts" }

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) = state.setData(CASTS, gesture(entity.id, partial))

    /** After the model has taken its own pose. */
    internal fun bend(model: Model<*>, state: Any?) {
        val how = (state as? LivingEntityRenderState)?.getData(CASTS) ?: return
        val root = model.root()
        if (!root.hasChild("right_arm")) return
        val arm = root.getChild("right_arm")
        val out = how.out.coerceIn(-0.4f, 1.2f)
        arm.xRot = Mth.lerp(how.up, arm.xRot, -1.0f - 0.55f * out - 0.9f * how.high * out.coerceAtLeast(0f) + state.xRot * Mth.DEG_TO_RAD * 0.8f)
        arm.yRot = Mth.lerp(how.up, arm.yRot, -0.35f + 0.3f * out)
        arm.zRot = Mth.lerp(how.up, arm.zRot, 0f)
    }

    /** One's own hand, before one's own eyes. */
    @JvmStatic
    fun thrust(poses: PoseStack) {
        val mc = Minecraft.getInstance()
        val how = gesture(mc.player?.id ?: return, mc.deltaTracker.getGameTimeDeltaPartialTick(false)) ?: return
        poses.translate(-0.05f * how.up, 0.07f * how.up + 0.12f * how.high * how.out, -0.26f * how.out)
        poses.mulPose(Axis.XP.rotationDegrees(9 * how.up - 13 * how.out + 14 * how.high * how.out))
    }

    /** Where that hand is: beside the hip when it does nothing, at arm's length before the shoulder when it casts. */
    private fun hand(caster: Entity, partial: Float): Vec3 {
        val rest = Whips.grip(caster, partial)
        if (Whips.firstPerson(caster)) return rest
        val how = gesture(caster.id, partial) ?: return rest
        if (caster is LivingEntity && Imitations.handless(caster)) return Imitations.before(caster, partial, 0.0)
        val look = caster.getViewVector(partial)
        val aside = look.cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3.ZERO else it.normalize() }
        val tall = caster.bbHeight / 1.8
        val held = caster.getEyePosition(partial).add(look.scale((0.5 + 0.16 * how.out) * tall)).add(aside.scale(0.24 * tall)).add(0.0, (-0.34 + 0.3 * how.high * how.out) * tall, 0.0)
        return rest.lerp(held, how.up.toDouble())
    }

    private fun follows(shot: Shot) = shot.told.link == 0 && shot.told.path.isEmpty()

    private fun draw(
        level: ClientLevel, painter: Painter, poses: PoseStack, collector: OrderedSubmitNodeCollector, shot: Shot, caster: Entity?, body: Entity?, origin: Vec3, light: Int, age: Float, partial: Float, bent: ArrayList<Bent>,
    ) {
        val (told, e) = shot.told to shot.essence
        val left = if (shot.ended < 0) 1f else 1 - smooth((age - shot.ended) / FADE)
        val airy = bends(shot)
        if (shot.body >= 0) return painter.body(e, Vector3f(), body!!.bbWidth, body.bbHeight, age, HELD.toFloat())
        when (told.stage) {
            Stage.ASSEMBLE -> assemble(painter, poses, collector, shot, caster, light, age)
            Stage.BREAK -> scatter(painter, poses, collector, shot, caster, light, age)
            Stage.MEET -> {
                painter.burst(e, Vector3f(), told.size, age, told.ticks.toFloat())
                if (airy && age < 14) bent += Bent(origin.add(0.0, 0.5, 0.0), told.size * 1.6, Refraction.Kind.WAVE, 1 - age / 14, smooth(age / 12))
            }
            Stage.KNEE -> {
                val joint = shot.spell.joint ?: return
                val size = 0.5f * Painter.spring(age / 3f) * (1 - smooth((age - 7) / 6f))
                poses.pushPose()
                poses.mulPose(Axis.YP.rotationDegrees(age * 9))
                if (size > 0.02f) { poses.scale(size, size, size); Details.knee(poses, collector, joint, LightCoordsUtil.max(light, WARM), smooth(age / 5f), 1f, if (age < 6) 0.6f * (1 - age / 6) else 0f) }
                poses.popPose()
                if (age > 2) painter.essence(e, Vector3f(0f, 0.12f, 0f), 0.5f * smooth((age - 2) / 4) * (1 - smooth((age - 9) / 4)), age, 1f)
            }
            Stage.BACK -> {
                val t = (age / told.ticks.coerceAtLeast(1)).coerceIn(0f, 1f)
                val home = told.way == Vec3.ZERO
                val over = if (home) body?.boundingBox?.center?.subtract(origin) ?: return else told.way
                // Home it comes low and straight; to the next one it jumps.
                fun where(k: Float): Vec3 = k.coerceIn(0f, 1f).let { over.scale(it.toDouble()).add(0.0, if (home) 0.0 else 1.1 * sin(it * 3.14159), 0.0) }
                val at = where(t)
                painter.ball(e, local(at), local(over), age, if (home) 1f else 0.6f) { ago -> local(where(t - ago / told.ticks.coerceAtLeast(1))) }
                if (airy) bent += Bent(origin.add(at), 0.9, Refraction.Kind.LENS, 0.8f)
            }
            Stage.STAY -> {
                painter.stay(e, Vector3f(), local(told.way), told.size, age, left * (1 - smooth((age - told.ticks) / FADE)))
                if (airy || e == Essence.STEAM || e == Essence.EMBER) bent += Bent(origin.add(0.0, 1.2, 0.0), told.size * 1.1, Refraction.Kind.HAZE, 0.6f * left)
            }
            Stage.LOOSE -> when (shot.link.form) {
                Form.RAY -> for ((from, to) in rays(level, shot, caster, origin, age, partial)) {
                    painter.ray(e, from, to, age, if (shot.ended >= 0) minOf(shot.ended, told.ticks).toFloat() else told.ticks.toFloat(), bow(shot, caster, Vector3f(to).sub(from), partial))
                    flare(painter, e, from, Vector3f(to).sub(from), age)
                    if (airy && age < told.ticks) for (k in 1..9) bent += Bent(origin.add(vec(from).lerp(vec(to), k / 9.0 * smooth(age / 6f))), 0.35 + 0.08 * k, Refraction.Kind.HAZE, 0.7f)
                }
                Form.BALL -> {
                    val here = Motion.ball(Vec3.ZERO, told.way, age.toDouble())
                    val next = Motion.ball(Vec3.ZERO, told.way, age + 0.5).subtract(here)
                    // Out of the palm, not out of the eye; one turned back comes from where it was.
                    val palm = caster?.takeIf { told.at.closerThan(it.eyePosition, 1.6) }?.let { hand(it, partial).subtract(told.at) } ?: Vec3.ZERO
                    fun where(t: Float): Vec3 = t.coerceAtLeast(0f).let { Motion.ball(Vec3.ZERO, told.way, it.toDouble()).add(palm.scale((1 - smooth(it / 5f)).toDouble())) }
                    val at = where(age)
                    painter.ball(e, local(at), local(next), age, if (shot.link.bend == Bend.SPLIT) 0.7f else 1f) { ago -> local(where(age - ago)) }
                    if (palm != Vec3.ZERO) flare(painter, e, local(palm), local(told.way), age)
                    if (airy) bent += Bent(origin.add(at), 0.8, Refraction.Kind.LENS, 0.9f)
                }
                Form.WALL -> {
                    painter.wall(e, told.path.map { local(it.subtract(origin)) }, told.size.toInt(), age, if (shot.ended >= 0) shot.ended.toFloat() else told.ticks.toFloat())
                    if (airy) for (foot in told.path) bent += Bent(foot.add(0.0, told.size / 2.0, 0.0), 1.0, Refraction.Kind.HAZE, 0.7f * left * smooth(age / 10f))
                }
                Form.ARMOUR -> body?.let {
                    // One's own is seen from inside: nothing of it before the eyes.
                    painter.armour(e, it.bbWidth, it.bbHeight * if (Whips.firstPerson(it)) 0.62f else 1f, age, left * (1 - smooth((age - told.ticks) / 10f)), smooth((8 - shot.stirred - partial) / 8f))
                    if (airy) bent += Bent(origin.add(0.0, it.bbHeight / 2.0, 0.0), it.bbWidth * 1.1, Refraction.Kind.HAZE, if (Whips.firstPerson(it)) 0f else 0.5f * left)
                }
                Form.SEAL -> painter.seal(e, Vector3f(), age, left * (1 - smooth((age - told.ticks) / 10f)))
                Form.TOUCH -> painter.hand(e, Vector3f(), age, left * (1 - smooth((age - told.ticks) / 10f)))
            }
            Stage.GONE -> {}
        }
    }

    /** The lines a ray goes in this frame, in the pose's own space. */
    private fun rays(level: ClientLevel, shot: Shot, caster: Entity?, origin: Vec3, age: Float, partial: Float): List<Pair<Vector3f, Vector3f>> {
        val told = shot.told
        val water = shot.essence.let { it == Essence.FROST || it == Essence.THIRST || it == Essence.LIGHTNING || it == Essence.BLIZZARD }
        if (follows(shot)) {
            val eye = caster?.getEyePosition(partial) ?: return emptyList()
            return Motion.rays(level, eye, caster.getViewVector(partial), shot.link.bend, caster, water = water)
                .map { reach -> (if (reach.from == eye) Vector3f() else local(reach.from.subtract(origin))) to local(reach.to.subtract(origin)) }
        }
        val t = (age / told.ticks).coerceIn(0f, 1f).toDouble()
        val look = if (told.path.isEmpty()) told.way else Motion.along(told.path, t).subtract(told.at).normalize()
        val reach = if (told.path.isEmpty()) (Work.CRAWL * t).coerceAtLeast(0.4) else Limits.RAY_REACH
        return Motion.rays(level, told.at, look, shot.link.bend, null, reach, water).map { local(it.from.subtract(origin)) to local(it.to.subtract(origin)) }
    }

    // ── In the palm ─────────────────────────────────────────────────────────

    /** The brass of it: rings and the knee. The frames themselves are not seen in a hand, for by then they are what they do. */
    private fun pieces(spell: Spell): List<Detail> = listOfNotNull(spell.first.bend, spell.joint, spell.second?.bend)

    /** Which way a swung ray was sent so many ticks ago. */
    private fun bow(shot: Shot, caster: Entity?, way: Vector3f, partial: Float): ((Float) -> Vector3f)? {
        if (caster == null || shot.looks.isEmpty() || !follows(shot)) return null
        val now = caster.getViewVector(partial)
        val straight = Vector3f(way).normalize()
        return { ago ->
            val back = ago + 1 - partial
            val k = back.toInt()
            val (a, b) = (if (k == 0) now else shot.looks.getOrElse(k - 1) { shot.looks.last() }) to shot.looks.getOrElse(k) { shot.looks.last() }
            val then = if (k == 0) now.lerp(shot.looks.first(), (ago / partial.coerceAtLeast(0.01f)).coerceIn(0f, 1f).toDouble()) else a.lerp(b, (back - k).toDouble())
            Vector3f(straight).add((then.x - now.x).toFloat(), (then.y - now.y).toFloat(), (then.z - now.z).toFloat()).normalize()
        }
    }

    /** What bursts from the palm as it is let go. */
    private fun flare(painter: Painter, e: Essence, at: Vector3f, way: Vector3f, age: Float) {
        val left = 1 - age / 7f
        if (left > 0f && way.lengthSquared() > 1e-6f) painter.splash(e, at, Vector3f(way).normalize().negate(), 0.5f * left * smooth((age + 1) / 2), age * 1.6f)
    }

    /**
     * It is drawn together out of the air round the arm: strands wind in, a clew of them swells in the palm, the brass closes
     * about it, and just before it goes it is clenched. What has a shape of its own to take is seen taking it.
     */
    private fun assemble(painter: Painter, poses: PoseStack, collector: OrderedSubmitNodeCollector, shot: Shot, caster: Entity?, light: Int, age: Float) {
        val ticks = shot.told.ticks.toFloat().coerceAtLeast(1f)
        val t = age / ticks
        val lit = LightCoordsUtil.max(light, WARM)
        val (e, form) = shot.spell.first.carries to shot.spell.first.form
        val own = caster != null && Whips.firstPerson(caster)
        val size = if (own) 0.62f else 1f
        val gone = 1 - smooth((age - ticks) / 3f)
        // Clenched at the last.
        val fist = 1 - 0.45f * smooth((t - 0.72f) / 0.28f)
        poses.pushPose()
        poses.mulPose(Axis.YP.rotationDegrees(180 - (caster?.getViewYRot(1f) ?: 0f)))
        poses.mulPose(Axis.XP.rotationDegrees(-(caster?.getViewXRot(1f) ?: 0f)))
        // The sign flares and is wound into the clew.
        val shown = smooth(t / 0.2f) * (1 - smooth((t - 0.45f) / 0.3f))
        if (shown > 0.02f) {
            poses.pushPose()
            poses.mulPose(Axis.ZP.rotationDegrees(200 * smooth((t - 0.35f) / 0.4f)))
            sign(poses, collector, Sign.of(shot.spell), shot, lit, shown, 0.34f * size * (1 - 0.6f * smooth((t - 0.4f) / 0.35f)))
            poses.popPose()
        }
        for ((i, piece) in pieces(shot.spell).withIndex()) {
            val k = ((t - 0.15f - 0.12f * i) / 0.5f).coerceIn(0f, 1f)
            if (k <= 0f) continue
            val far = 0.4f * size * (1 - smooth(k))
            poses.pushPose()
            poses.translate(cos(i * 2.4f + k * 4) * far, sin(i * 2.4f + k * 4) * far, 0f)
            poses.mulPose(org.joml.Quaternionf().rotationAxis(age * 0.35f + i * 1.3f, Vector3f(0.3f, 1f, 0.5f * i).normalize()))
            val wide = (0.3f + 0.07f * i) * size * smooth(k * 2) * fist
            poses.scale(wide, wide, wide)
            piece(poses, collector, piece, lit, age, 1 - k, gone, if (k >= 1f) 0.5f * (1 - smooth((t - 0.7f) * 4)) else 0f)
            poses.popPose()
        }
        val brush = Painter(poses, collector, light, shot.told.tint, shot.ground, shot.link.bend == Bend.QUIET)
        for (k in 0 until 11) {
            val late = k * 0.045f
            fun at(u: Float): Vector3f { val q = u.coerceIn(0f, 1f); val a = k * 2.4f + q * 6.5f; val r = 0.6f * size * (1 - q) * (1 - q * 0.4f); return Vector3f(cos(a) * r, sin(a) * r * 0.8f - 0.12f * size * (1 - q), 0.35f * r * sin(k * 1.9f)) }
            val head = (t - late) * 1.35f
            if (head <= 0f || head > 1.5f) continue
            brush.ribbon(e, List(10) { j -> at(head - j * 0.055f) }, age * 0.05f, 0.02f * size, wide = { q -> 0.17f * (if (own) 1.9f else 1f) * size * smooth(head * 4) * (1 - q) * smooth(q * 6 + 0.3f) }, worn = { q -> 0.06f + 0.6f * q + 0.5f * smooth((head - 1) * 2) })
        }
        val swells = size * smooth((t - 0.12f) / 0.6f) * fist * gone
        val shape = smooth((t - 0.5f) / 0.35f)
        when (form) {
            Form.ARMOUR, Form.WALL, Form.SEAL -> {
                brush.clew(e, Vector3f(), 0.5f * swells * (1 - 0.7f * shape), age * 1.3f)
                if (shape > 0.02f) { poses.pushPose(); poses.scale(0.34f * size, 0.34f * size, 0.34f * size); Painter(poses, collector, lit, shot.told.tint, shot.ground).apply { figure(form, e, 40 + age, shape * fist * gone); submit() }; poses.popPose() }
            }
            Form.TOUCH -> brush.hand(e, Vector3f(), age, gone, size * (0.5f + 0.6f * shape))
            else -> brush.ball(e, Vector3f(), Vector3f(), age + 6, 0.62f * swells) { Vector3f() }
        }
        brush.submit()
        poses.popPose()
    }

    fun piece(poses: PoseStack, collector: OrderedSubmitNodeCollector, piece: Detail, light: Int, age: Float, open: Float, there: Float, white: Float) {
        when (piece) {
            is Form -> Painter(poses, collector, light).apply { figure(piece, null, age, there); submit() }
            is Bend -> Details.ring(poses, collector, piece, light, age * 2, there, white)
            is Joint -> Details.knee(poses, collector, piece, light, open, there, white)
            is Essence -> Painter(poses, collector, light).apply { essence(piece, Vector3f(), 1.15f * there, age, there); submit() }
        }
    }

    /** A blow has scattered it: the pieces fly apart and fall. */
    private fun scatter(painter: Painter, poses: PoseStack, collector: OrderedSubmitNodeCollector, shot: Shot, caster: Entity?, light: Int, age: Float) {
        val yaw = caster?.getViewYRot(1f) ?: 0f
        // What had been wound together flies off in shreds.
        for (i in 0 until 12) { val a = i * 2.4f; painter.lick(shot.spell.first.carries, Vector3f(cos(a), 0.4f * sin(i * 1.7f), sin(a)).mul(0.07f * age), Vector3f(cos(a), 0.5f, sin(a)).normalize(), 0.42f, (0.35f + age / 15f).coerceAtMost(1f), i, age) }
        for ((i, piece) in (pieces(shot.spell) + pieces(shot.spell)).withIndex()) {
            val a = i * 2.4f
            poses.pushPose()
            poses.mulPose(Axis.YP.rotationDegrees(-yaw))
            poses.translate(cos(a) * 0.05f * age, 0.06f * age * (0.6f + 0.4f * sin(a)) - 0.009f * age * age, sin(a) * 0.05f * age)
            poses.mulPose(org.joml.Quaternionf().rotationAxis(age * 0.45f, Vector3f(cos(a), 0.4f, sin(a)).normalize()))
            poses.scale(FIST * 0.7f, FIST * 0.7f, FIST * 0.7f)
            piece(poses, collector, piece, light, 0f, 0.6f, 1 - smooth((age - 6) / 11f), 0f)
            poses.popPose()
        }
        painter.burst(null, Vector3f(), 0.7f, age, 0f)
    }

    /** The sign, a pixel to a pixel, [wide] across, facing back at whoever looks along -z. */
    fun sign(poses: PoseStack, collector: OrderedSubmitNodeCollector, sign: Sign, shot: Spell, tint: Int, light: Int, shown: Float, wide: Float) {
        val px = wide / Sign.SIZE
        val (metal, live) = Mesh() to Mesh()
        for (y in 0 until Sign.SIZE) for (x in 0 until Sign.SIZE) {
            val tone = sign[x, y]
            if (tone == 0) continue
            // It is written from its middle outwards.
            val far = kotlin.math.hypot(x - 9f, y - 9f) / 12.8f
            val own = smooth((shown * 1.6f - far) / 0.6f)
            if (own <= 0.02f) continue
            val (px0, py0) = (x - 9) * px to (9 - y) * px
            val essence = if (tone == Sign.SECOND) shot.second?.carries else shot.first.carries
            if (tone == Sign.FRAME) metal.speck(px0, py0, 0f, px * own, 0xFFFFFF)
            else live.speck(px0, py0, px * 0.3f, px * own, blend(if (tint == ArtPayload.NO_TINT) essence?.colour ?: 0xFFFFFF else tint, 0xFFFFFF, 0.25f), glow = true)
        }
        metal.submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), light)
        live.submit(poses, collector, RenderTypes.entityCutout(Plaster.GRAIN), LightCoordsUtil.FULL_BRIGHT)
    }

    private fun sign(poses: PoseStack, collector: OrderedSubmitNodeCollector, sign: Sign, shot: Shot, light: Int, shown: Float, wide: Float) = sign(poses, collector, sign, shot.spell, shot.told.tint, light, shown, wide)

    private fun local(at: Vec3) = Vector3f(at.x.toFloat(), at.y.toFloat(), at.z.toFloat())
    private fun vec(at: Vector3f) = Vec3(at.x.toDouble(), at.y.toDouble(), at.z.toDouble())

    private const val HELD = 60
    private const val FADE = 9
    private const val FIST = 0.2f
    private val WARM = LightCoordsUtil.pack(10, 0)
}
