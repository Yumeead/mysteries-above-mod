package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.payload.TowerPayload.Clue
import me.vangoo.mysteries.pathways.whitetower.Weakness
import me.vangoo.mysteries.pathways.whitetower.abilities.Deduction
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.CameraType
import net.minecraft.client.Minecraft
import net.minecraft.client.model.Model
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundSource
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What a Student of the White Tower works out about somebody (plan, §7.3; server: `whitetower/abilities/Deduction`).
 *
 * | figure | |
 * |---|---|
 * | the study begins | brass runs up the body and down again, and three empty nests stand over the head |
 * | a clue | a tablet of plaster in a rim of brass stands at the part that gave itself away, with the part cut into it; brass climbs it while it is looked at |
 * | a clue caught | it flies up into its nest |
 * | the conclusion | the three close together and go into the weak place, which turns to plaster with a crack of brass |
 * | the blow | everybody sees it: the part stays in cracked plaster for as long as it does not obey, the body hangs, kneels, reels or bends by it, and over the head stands the tablet broken in two, the brass running out of it with the time |
 *
 * Whom it was done to sees their own hands sink, their eyes go down or the world reel, and the same tablet low before them.
 */
object Deductions {

    private class Tile(val part: Weakness?, var stage: Clue.Stage, var slot: Int = 0) {
        var age = 0
        var held = 0f
        var heldWas = 0f
    }

    private class Study {
        val tiles = ArrayList<Tile>()
        var weak: Weakness? = null
        var weakAge = 0
        var closing = -1
        var over = false
        var age = 0
        var gone = 0
    }

    /** A part struck, that will not obey for [lasts] ticks. */
    private class Broken(val part: Weakness, val lasts: Int) {
        var age = 0
        fun at(partial: Float) = (age + partial).let { smooth(it / 4f) * (1 - smooth((it - lasts) / MEND)) }
    }

    /** How a body stands this frame: [part] gives way by [much]. */
    class Bent(val part: Weakness, val much: Float, val time: Float)

    @JvmField
    val BENT: RenderStateDataKey<Bent> = RenderStateDataKey.create { "mysteries_above:bent" }

    private class Crack(val at: Vec3, val bits: Int = 26) { var age = 0 }

    private val studies = HashMap<Int, Study>()
    private val cracks = ArrayList<Crack>()
    private val broken = HashMap<Int, Broken>()

    /** What is to be looked at on [body] now. For the client tests. */
    fun clues(body: Int): List<Weakness> = studies[body]?.tiles.orEmpty().filter { it.stage == Clue.Stage.SHOWN }.mapNotNull { it.part }
    fun weak(body: Int): Weakness? = studies[body]?.takeIf { it.closing < 0 }?.weak

    fun broken(body: Int): Weakness? = broken[body]?.part

    fun accept(payload: Clue) {
        if (payload.stage == Clue.Stage.CRACKED) {
            (Minecraft.getInstance().level?.getEntity(payload.body) as? LivingEntity)?.let { cracks += Crack(payload.part.spot(it)) }
            broken[payload.body] = Broken(payload.part, payload.count)
            studies[payload.body]?.weak = null
            return
        }
        val study = studies.getOrPut(payload.body, ::Study)
        when (payload.stage) {
            Clue.Stage.STUDIED -> studies[payload.body] = Study().also { fresh -> repeat(payload.count) { fresh.tiles += Tile(null, Clue.Stage.CAUGHT, it) } }
            Clue.Stage.SHOWN -> study.tiles += Tile(payload.part, Clue.Stage.SHOWN)
            Clue.Stage.CAUGHT -> study.tiles.lastOrNull { it.part == payload.part && it.stage == Clue.Stage.SHOWN }?.let { it.stage = Clue.Stage.CAUGHT; it.age = 0; it.slot = payload.count }
            Clue.Stage.FADED -> {
                study.tiles.lastOrNull { it.part == payload.part && it.stage == Clue.Stage.SHOWN }?.fade()
                if (study.weak == payload.part) study.closing = 0
            }
            Clue.Stage.WEAK -> {
                study.tiles.forEach { if (it.stage == Clue.Stage.CAUGHT) { it.stage = Clue.Stage.WEAK; it.age = 0 } else it.fade() }
                study.weak = payload.part
                // With no clues to come together there is nothing to wait for or to measure: a creature has thought it out by itself.
                val alone = study.tiles.isEmpty()
                study.weakAge = if (alone) GATHER + SINK - 3 else 0
                if (alone) study.age = MEASURED
                study.closing = -1
            }
            Clue.Stage.CRACKED -> {}
            Clue.Stage.OVER -> {
                study.over = true
                study.tiles.forEach { it.fade() }
                if (study.weak != null && study.closing < 0) study.closing = 0
            }
        }
    }

    private fun Tile.fade() { if (stage != Clue.Stage.FADED) { stage = Clue.Stage.FADED; age = 0 } }

    fun clear() {
        studies.clear()
        cracks.clear()
        broken.clear()
    }

    // ── How a struck body holds itself ──────────────────────────────────────

    /** The end of vanilla's extraction: the look rides on the state, and so whatever is drawn from it agrees. */
    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) {
        state.setData(BENT, broken[entity.id]?.let { Bent(it.part, it.at(partial), it.age + partial) })
    }

    /** After any model has taken its own pose: the parts go by their names, so a zombie's arms drop as a player's do. */
    @JvmStatic
    fun bend(model: Model<*>, state: Any?) {
        Imitations.bend(model, state)
        Mirrors.bend(model, state)
        Unwinding.bend(model, state)
        Weapons.bend(model, state)
        Tides.bend(model, state)
        Rages.bend(model, state)
        Billows.bend(model, state)
        Gales.bend(model, state)
        Songs.bend(model, state)
        Thunders.bend(model, state)
        me.vangoo.mysteries.client.render.arts.Shots.bend(model, state)
        val bent = (state as? LivingEntityRenderState)?.getData(BENT) ?: return
        val root = model.root()
        fun part(name: String, act: (ModelPart) -> Unit) { if (root.hasChild(name)) act(root.getChild(name)) }
        fun to(part: ModelPart, x: Float, y: Float, z: Float) {
            part.xRot = Mth.lerp(bent.much, part.xRot, x)
            part.yRot = Mth.lerp(bent.much, part.yRot, y)
            part.zRot = Mth.lerp(bent.much, part.zRot, z)
        }
        when (bent.part) {
            Weakness.HAND -> {
                val sway = 0.1f * sin(bent.time * 0.33f)
                part("right_arm") { to(it, sway, 0f, 0.05f) }
                part("left_arm") { to(it, -sway, 0f, -0.05f) }
            }
            Weakness.KNEE -> {
                part("right_leg") { to(it, 1.1f, 0f, 0.05f) }
                part("left_leg") { to(it, -1.0f, 0f, -0.08f) }
                part("right_front_leg") { to(it, 1.25f, 0f, 0f) }
                part("left_front_leg") { to(it, 1.0f, 0f, 0f) }
            }
            Weakness.HEAD -> {
                val roll = 0.5f * sin(bent.time * 0.42f)
                val nod = 0.3f + 0.25f * cos(bent.time * 0.42f)
                part("head") { to(it, nod, 0.3f * roll, roll) }
                part("hat") { to(it, nod, 0.3f * roll, roll) }
            }
            Weakness.BACK -> {
                part("head") { to(it, -0.5f, 0f, 0f) }
                part("right_arm") { to(it, 0.7f, 0f, 0.5f) }
                part("left_arm") { to(it, 0.7f, 0f, -0.5f) }
            }
        }
    }

    /** The whole body, after vanilla has turned it: down on the knee, forward from the blow, or swaying. */
    @JvmStatic
    fun sag(state: LivingEntityRenderState, poses: PoseStack) {
        val bent = state.getData(BENT) ?: return
        val upright = state.boundingBoxHeight > state.boundingBoxWidth * 1.8f
        when (bent.part) {
            Weakness.HAND -> {}
            Weakness.KNEE -> if (upright) poses.translate(0f, -0.19f * state.boundingBoxHeight * bent.much, 0f) else {
                poses.translate(0f, -0.1f * state.boundingBoxHeight * bent.much, 0f)
                poses.mulPose(Axis.XP.rotation(-0.24f * bent.much))
            }
            Weakness.BACK -> poses.mulPose(Axis.XP.rotation(-0.42f * bent.much))
            Weakness.HEAD -> poses.mulPose(Axis.ZP.rotation(0.09f * bent.much * sin(bent.time * 0.42f)))
        }
    }

    private fun mine(part: Weakness, partial: Float): Float =
        Minecraft.getInstance().player?.let { broken[it.id] }?.takeIf { it.part == part }?.at(partial) ?: 0f

    private fun partial() = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)

    /** One's own hands sink out of sight. */
    @JvmStatic
    fun droop(poses: PoseStack) {
        val much = mine(Weakness.HAND, partial())
        if (much <= 0f) return
        poses.translate(0f, -0.42f * much, 0.05f * much)
        poses.mulPose(Axis.XP.rotation(-0.3f * much))
    }

    /** One's own eyes go down on the knee. */
    @JvmStatic
    fun kneel(height: Float): Float = height * (1 - 0.24f * mine(Weakness.KNEE, 0f))

    /** The world swims before a struck head, and jerks at a blow in the back. */
    @JvmStatic
    fun reel(poses: PoseStack) {
        val mc = Minecraft.getInstance()
        val partial = partial()
        val scale = mc.options.screenEffectScale().get().toFloat()
        val head = mine(Weakness.HEAD, partial) * scale
        val back = mine(Weakness.BACK, partial) * scale
        if (head <= 0f && back <= 0f) return
        val time = (mc.player?.let { broken[it.id] }?.age ?: 0) + partial
        poses.mulPose(Axis.ZP.rotation(0.17f * head * sin(time * 0.42f)))
        poses.mulPose(Axis.XP.rotation(0.05f * head * cos(time * 0.42f) + 0.13f * back))
    }

    fun tick() {
        cracks.removeAll { ++it.age > 24 }
        val mc = Minecraft.getInstance()
        broken.entries.removeIf { (id, it) ->
            val body = mc.level?.getEntity(id) as? LivingEntity ?: return@removeIf true
            // It comes off by itself when the part is its own again.
            if (++it.age == it.lasts) places(it.part, body, 1f).forEach { at -> cracks += Crack(at, 9) }
            it.age > it.lasts + MEND || !body.isAlive
        }
        if (studies.isEmpty()) return
        val player = mc.player ?: return
        studies.entries.removeIf { (id, study) ->
            val body = mc.level?.getEntity(id) as? LivingEntity ?: return@removeIf true
            study.weakAge++
            study.age++
            if (study.over) study.gone++
            if (study.closing >= 0 && ++study.closing > CLOSE) { study.weak = null; study.closing = -1 }
            if (study.weakAge == GATHER) if (study.weak != null) mc.level?.playLocalSound(body.x, body.eyeY, body.z, ModSounds.PIECE_CLICK, SoundSource.PLAYERS, 0.8f, 0.7f, false)
            study.tiles.removeIf { tile ->
                tile.age++
                tile.heldWas = tile.held
                val spot = tile.part?.spot(body)
                val looked = tile.stage == Clue.Stage.SHOWN && spot != null && Weakness.off(player.eyePosition, player.lookAngle, spot) < Weakness.zone(body, spot.distanceTo(player.eyePosition))
                if (looked) tile.held = (tile.held + 1f / Deduction.HOLD).coerceAtMost(1f)
                tile.stage == Clue.Stage.FADED && tile.age > 8 || tile.stage == Clue.Stage.WEAK && tile.age > GATHER + SINK
            }
            study.tiles.isEmpty() && study.weak == null && (study.gone > 8 || study.age > 600)
        }
    }

    fun submit(context: LevelRenderContext) {
        val mc = Minecraft.getInstance()
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        for (crack in cracks) {
            // One's own head flying apart is no sight, it is a screen full of plaster.
            if (crack.at.distanceTo(context.levelState().cameraRenderState.pos) < 0.9 && mc.options.cameraType == CameraType.FIRST_PERSON) continue
            Crimes.chips(context, crack.at, crack.age + partial, crack.bits, 5L)
        }
        for ((id, study) in studies) {
            val body = mc.level?.getEntity(id) as? LivingEntity ?: continue
            if (body === mc.player && mc.options.cameraType == CameraType.FIRST_PERSON) {
                study.weak?.let { warned(context, it, study, partial) }
                continue
            }
            measure(context, body, study.age + partial, partial)
            study.weak?.let { weak(context, body, it, study, partial) }
            nests(context, body, study, partial)
            for (tile in study.tiles) tile(context, body, tile, study, partial)
        }
        for ((id, it) in broken) {
            val body = mc.level?.getEntity(id) as? LivingEntity ?: continue
            if (body === mc.player && mc.options.cameraType == CameraType.FIRST_PERSON) own(context, it, partial) else broken(context, body, it, partial)
        }
    }

    /** The study takes hold: brass runs up the body from the feet and down again. */
    private fun measure(context: LevelRenderContext, body: LivingEntity, age: Float, partial: Float) {
        val up = smooth(age / 9f) * (1 - smooth((age - MEASURED + 9) / 9f))
        if (up <= 0.01f) return
        cast(context, body, partial, Casts.Look(grown = up, tall = body.bbHeight, tint = SceneCast.BRASS))
    }

    /** A second skin over [body], a hair wider than it. */
    internal fun cast(context: LevelRenderContext, body: LivingEntity, partial: Float, look: Casts.Look) {
        val view = context.levelState().cameraRenderState
        val at = body.getPosition(partial)
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(at.x - view.pos.x, at.y - view.pos.y, at.z - view.pos.z)
        if (look.patch == null) {
            poses.translate(0f, -body.bbHeight * 0.01f, 0f)
            poses.scale(1.025f, 1.02f, 1.025f)
        }
        Casts.put(poses, context.submitNodeCollector(), view, Minecraft.getInstance().entityRenderDispatcher.extractEntity(body, partial), look)
        poses.popPose()
    }

    /** Where the plaster lies on a part that does not obey: the arms hang by then, and the legs are under the body. */
    private fun places(part: Weakness, body: LivingEntity, partial: Float): List<Vec3> = when (part) {
        Weakness.HAND -> listOf(Weakness.at(body, partial, 0.42, 0.05, 0.6), Weakness.at(body, partial, 0.42, 0.05, -0.6))
        Weakness.KNEE -> listOf(Weakness.at(body, partial, 0.13, 0.0, 0.0))
        else -> listOf(part.spot(body, partial))
    }

    private fun broken(context: LevelRenderContext, body: LivingEntity, it: Broken, partial: Float) {
        val much = it.at(partial)
        if (much <= 0.02f) return
        val wide = body.bbHeight * when (it.part) { Weakness.HAND -> 0.19f; Weakness.KNEE -> 0.36f; else -> 0.34f }
        val here = body.getPosition(partial)
        for (at in places(it.part, body, partial)) {
            cast(context, body, partial, Casts.Look(tall = body.bbHeight, patch = Casts.Patch(at.subtract(here).toVector3f(), wide * (0.5f + 0.5f * much))))
            seam(context, at, (body.bbWidth * 0.35 + 0.06).coerceAtMost(1.2), wide * 0.7f, much)
        }
        val large = large(here.distanceTo(context.levelState().cameraRenderState.pos).toFloat()) * 1.75f
        facing(context, here.add(0.0, body.bbHeight + 0.4 + 0.13 * large, 0.0), 0.0) { poses, light -> tablet(context, poses, light, it, large, partial) }
    }

    /** The same tablet low before one's own eyes: a hand that has sunk or a leg that has given way does not say by itself what was done to it. */
    private fun own(context: LevelRenderContext, it: Broken, partial: Float) {
        val view = context.levelState().cameraRenderState
        val poses = context.poseStack()
        poses.pushPose()
        poses.mulPose(view.orientation)
        poses.translate(0f, -0.25f, -0.8f)
        tablet(context, poses, LightCoordsUtil.FULL_BRIGHT, it, 0.5f, partial)
        poses.popPose()
    }

    /** Somebody has worked out where one is weak oneself: the tablet of the part, still whole, where the broken one would stand. */
    private fun warned(context: LevelRenderContext, part: Weakness, study: Study, partial: Float) {
        val size = 0.5f * Dismantle.back((study.weakAge + partial - GATHER - SINK + 3) / 6f) * if (study.closing < 0) 1f else 1 - smooth((study.closing + partial) / CLOSE)
        if (size <= 0.02f) return
        val poses = context.poseStack()
        poses.pushPose()
        poses.mulPose(context.levelState().cameraRenderState.orientation)
        poses.translate(0f, -0.25f, -0.8f)
        poses.scale(size, size, size)
        val collector = context.submitNodeCollector()
        PLATE.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), LightCoordsUtil.FULL_BRIGHT)
        FRAME.submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), LightCoordsUtil.FULL_BRIGHT)
        GLYPHS.getValue(part).submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), LightCoordsUtil.FULL_BRIGHT, tint = CUT)
        poses.popPose()
    }

    /** The tablet of the part, in two, and the time still left in brass. */
    private fun tablet(context: LevelRenderContext, poses: PoseStack, light: Int, it: Broken, large: Float, partial: Float) {
        val age = it.age + partial
        val size = large * Dismantle.back(age / 6f) * (1 - smooth((age - it.lasts) / MEND))
        if (size <= 0.02f) return
        val apart = smooth((age - 3) / 4f)
        val left = 1 - (age / it.lasts).coerceIn(0f, 1f)
        poses.scale(size, size, size)
        for (side in 0..1) {
            val way = if (side == 0) -1f else 1f
            poses.pushPose()
            poses.translate(way * 0.012f * apart, -0.012f * side * apart, 0f)
            poses.mulPose(Axis.ZP.rotation(-way * 0.1f * apart))
            val half = HALVES.getValue(it.part)[side]
            val collector = context.submitNodeCollector()
            half.rows.forEachIndexed { y, row -> row.submit(poses, collector, RenderTypes.entityCutout(if ((ROWS - 1 - y + 0.5f) / ROWS < left) Plaster.BRASS else Plaster.PLAIN), light) }
            half.glyph.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light, tint = CUT)
            poses.popPose()
        }
    }

    /** Three places for three clues, empty till they are caught: it is seen that the study goes on, and how much it lacks. */
    private fun nests(context: LevelRenderContext, body: LivingEntity, study: Study, partial: Float) {
        // What has been done to it is told in the same place, and first.
        if (study.weak != null || body.id in broken) return
        val eye = context.levelState().cameraRenderState.pos
        for (slot in 0 until Deduction.CLUES) {
            if (study.tiles.any { it.stage == Clue.Stage.CAUGHT && it.slot == slot && it.age > 7 || it.stage == Clue.Stage.WEAK }) continue
            val (at, large) = row(body, eye, slot, partial)
            val size = large * Dismantle.back((study.age + partial - 8 - slot * 3) / 7f) * (1 - smooth((study.gone + if (study.over) partial else 0f) / 8f))
            if (size <= 0.03f) continue
            facing(context, at, -0.02) { poses, light ->
                poses.scale(size, size, size)
                FRAME.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.BRASS), light)
                PLATE.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.PLAIN), light, tint = CUT)
            }
        }
    }

    private fun large(away: Float) = (0.75f + 0.09f * away).coerceIn(0.8f, 2.4f)

    /** The place of a clue over the head, and how large things are there. */
    private fun row(body: LivingEntity, eye: Vec3, slot: Int, partial: Float): Pair<Vec3, Float> {
        val at = body.getPosition(partial)
        val large = large(at.distanceTo(eye).toFloat())
        val top = at.add(0.0, body.bbHeight + 0.55 + 0.12 * large, 0.0)
        val right = Vec3(0.0, 1.0, 0.0).cross(eye.subtract(top)).normalize()
        return top.add(right.scale((slot - (Deduction.CLUES - 1) / 2.0) * 0.27 * large)) to large
    }

    /** The part itself in plaster, over the living body and moving with it, and a crack of brass where the blow must go. */
    private fun weak(context: LevelRenderContext, body: LivingEntity, part: Weakness, study: Study, partial: Float) {
        val since = study.weakAge + partial - GATHER - SINK + 3
        val there = smooth(since / 7f) * if (study.closing < 0) 1f else 1 - smooth((study.closing + partial) / CLOSE)
        if (there <= 0.02f) return
        val spot = part.spot(body, partial)
        val local = spot.subtract(body.getPosition(partial))
        // A limb is thin: as wide a patch as the head's would take the face or the other leg with it.
        val radius = (0.27f * body.bbHeight).coerceIn(0.35f, 1.1f) * if (part == Weakness.HAND || part == Weakness.KNEE) 0.62f else 1f
        cast(context, body, partial, Casts.Look(tall = body.bbHeight, patch = Casts.Patch(local.toVector3f(), radius * (0.4f + 0.6f * there) * 1.25f)))
        seam(context, spot, (body.bbWidth * 0.5 + 0.06).coerceAtMost(1.2), radius * 1.1f, smooth((since - 4) / 8f) * there)
    }

    private fun seam(context: LevelRenderContext, at: Vec3, out: Double, size: Float, drawn: Float) = facing(context, at, out) { poses, light ->
        poses.scale(size, size, size)
        for ((i, cell) in SEAM.withIndex()) if (i < SEAM.size * drawn) cell.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.BRASS), light)
    }

    private fun tile(context: LevelRenderContext, body: LivingEntity, tile: Tile, study: Study, partial: Float) {
        val age = tile.age + partial
        val eye = context.levelState().cameraRenderState.pos
        val at = body.getPosition(partial)
        val out = (body.bbWidth * 0.5 + 0.22).coerceAtMost(1.6)
        val spot = (tile.part ?: Weakness.HEAD).spot(body, partial).let { it.add(eye.subtract(it).normalize().scale(out)) }
        val (row, large) = row(body, eye, tile.slot, partial)
        val top = at.add(0.0, body.bbHeight + 0.55 + 0.12 * large, 0.0)
        var size = large
        val place = when (tile.stage) {
            Clue.Stage.SHOWN -> spot.also { size *= Dismantle.back(age / 7f) }
            Clue.Stage.CAUGHT -> if (tile.part == null) row.also { size *= Dismantle.back((age - 6) / 8f) } else sin(smooth(age / 9f) * 3.1416).let { arc ->
                // Out towards the eye on its way: straight up it would go through the body.
                spot.lerp(row, smooth(age / 9f).toDouble()).add(0.0, 0.25 * arc, 0.0).add(eye.subtract(spot).normalize().scale(0.45 * arc))
            }
            Clue.Stage.WEAK -> {
                val goal = study.weak?.spot(body, partial) ?: spot
                val sink = ((age - GATHER) / SINK).coerceIn(0f, 1f).let { it * it }
                size *= 1 - 0.8f * sink
                row.lerp(top, 0.3 * smooth(age / GATHER)).lerp(goal, sink.toDouble())
            }
            else -> spot.also { size *= 1 - smooth(age / 8f) }
        }
        if (size <= 0.03f) return
        facing(context, place, 0.0) { poses, light ->
            poses.scale(size, size, size)
            val collector = context.submitNodeCollector()
            PLATE.submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light)
            FRAME.submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), light)
            val held = if (tile.stage == Clue.Stage.SHOWN) tile.heldWas + (tile.held - tile.heldWas) * partial else if (tile.stage == Clue.Stage.FADED) 0f else 1f
            if (held > 0f) Mesh().box(-HALF, -HALF, 0f, HALF, -HALF + 2 * HALF * ((held * 7).toInt() / 7f), 0.017f, 16f).submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), light)
            GLYPHS.getValue(tile.part).submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light, tint = CUT)
        }
    }

    /** The poses stand at [at], [out] of it towards the eye, turned to the eye. */
    internal inline fun facing(context: LevelRenderContext, at: Vec3, out: Double, draw: (PoseStack, Int) -> Unit) {
        val level = Minecraft.getInstance().level ?: return
        val to = context.levelState().cameraRenderState.pos.subtract(at)
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(-to.x, -to.y, -to.z)
        poses.mulPose(Axis.YP.rotation(atan2(to.x, to.z).toFloat()))
        poses.mulPose(Axis.XP.rotation(-atan2(to.y, sqrt(to.x * to.x + to.z * to.z)).toFloat()))
        poses.translate(0.0, 0.0, out)
        val here = LightCoordsUtil.getLightCoords(level, BlockPos.containing(at))
        // Thought, not matter: never quite dark.
        draw(poses, LightCoordsUtil.pack(maxOf(LightCoordsUtil.block(here), 9), LightCoordsUtil.sky(here)))
        poses.popPose()
    }

    private const val HALF = 7 / 64f
    private const val PIXEL = 1 / 64f
    private val PLATE = Mesh().box(-HALF, -HALF, -0.015f, HALF, HALF, 0.015f, 64f)
    private val FRAME = Mesh().apply {
        val r = HALF + PIXEL
        box(-r, -r, -0.02f, r, -HALF, 0.02f, 16f).box(-r, HALF, -0.02f, r, r, 0.02f, 16f).box(-r, -HALF, -0.02f, -HALF, HALF, 0.02f, 16f).box(HALF, -HALF, -0.02f, r, HALF, 0.02f, 16f)
    }

    /** What is cut into a tablet, two of its pixels to a cell: a hand, a bent leg, a back with its spine, a head; and an eye for what was known before. */
    private val CUTS: Map<Weakness?, List<String>> = mapOf(
        Weakness.HAND to "..#.#../#.#.#.#/#.#.#.#/#######/.######/..####./..####.",
        Weakness.KNEE to ".###.../.####../..####./...###./..###../.###.../.#####.",
        Weakness.BACK to ".##.##./###.###/###.###/.##.##./.##.##./..#.#../..#.#..",
        Weakness.HEAD to ".#####./#######/#..#..#/#..#..#/###.###/.#####./.#.#.#.",
        null to "......./..###../.#...#./#..#..#/.#...#./..###../.......",
    ).mapValues { it.value.split("/") }

    private fun glyph(rows: List<String>, only: (Int, Int) -> Boolean = { _, _ -> true }) = Mesh().apply {
        rows.forEachIndexed { y, row -> row.forEachIndexed { x, c -> if (c == '#' && only(x, y)) { val (u, v) = (x - 3.5f) * CELL to (3.5f - y - 1) * CELL; box(u, v, 0.012f, u + CELL, v + CELL, 0.0195f, 64f) } } }
    }

    private val GLYPHS: Map<Weakness?, Mesh> = CUTS.mapValues { glyph(it.value) }

    /** One side of a tablet broken down the middle, row by row. */
    private class Half(val rows: List<Mesh>, val glyph: Mesh)

    private const val ROWS = 7
    private val HALVES: Map<Weakness, List<Half>> = Weakness.entries.associateWith { part ->
        fun edge(y: Int) = if (y % 2 == 0) 3 else 4
        val r = HALF + PIXEL
        (0..1).map { side ->
            Half(
                (0 until ROWS).map { y ->
                    val split = (edge(y) - 3.5f) * CELL
                    val (low, high) = r - (y + 1) * 2 * r / ROWS to r - y * 2 * r / ROWS
                    if (side == 0) Mesh().box(-r, low, -0.015f, split, high, 0.015f, 32f) else Mesh().box(split, low, -0.015f, r, high, 0.015f, 32f)
                },
                glyph(CUTS.getValue(part)) { x, y -> (x < edge(y)) == (side == 0) },
            )
        }
    }

    /** A crack, cell by cell from the top; a unit is the size of the weak place. */
    private val SEAM: List<Mesh> = listOf(1 to 4, 1 to 3, 0 to 3, 0 to 2, -1 to 2, -1 to 1, 0 to 1, 0 to 0, 1 to 0, 1 to -1, 2 to -1, 0 to -1, 0 to -2, -1 to -2, -1 to -3, -2 to -3, 0 to -3, 0 to -4).map { (x, y) ->
        Mesh().box(x * 0.09f - 0.045f, y * 0.09f - 0.045f, -0.02f, x * 0.09f + 0.045f, y * 0.09f + 0.045f, 0.02f, 16f)
    }

    private const val CELL = PIXEL * 1.7f
    private const val CUT = 0x3A2F26
    private const val GATHER = 6
    private const val SINK = 8
    /** When a body has been measured, and the brass is gone from it. */
    private const val MEASURED = 21
    private const val CLOSE = 14
    private const val MEND = 7
}
