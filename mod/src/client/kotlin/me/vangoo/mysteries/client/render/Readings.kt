package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.client.beyonder.ClientLibrary
import me.vangoo.mysteries.client.net.sendToServer
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerChoicePayload
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.net.payload.TowerPayload.Fact
import me.vangoo.mysteries.net.payload.TowerPayload.Fact.Kind
import me.vangoo.mysteries.net.payload.TowerPayload.Reading
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FontDescription
import net.minecraft.network.chat.Style
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import net.minecraft.util.FormattedCharSequence
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.ChestBlock
import net.minecraft.world.level.block.state.properties.ChestType
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What a Reader of the White Tower sees and nobody else does (plan, §7.1–7.2; server: `whitetower/abilities/Reading`).
 *
 * | figure | |
 * |---|---|
 * | a reading | the thing comes up to the reader and parts into its pieces ([Dismantle]); what it is comes out of its middle, each fact to its place: what it is made of in a row beneath, its enchantments as tablets beside. A body stays whole: its fears stand to the left of it, what it drops to the right, its powers over its head |
 * | knowledge too high | eyes of brass open on the pieces, one after another, and look at whoever reads |
 * | a power learnt | a spark of its light comes from the breast of whoever used it to the reader |
 * | a fact held by the gaze | brass rises over it from below, and what it is gives way to what will be done with it. Full, it leaves the row for where it belongs: the reader, the body, the block; a curse breaks |
 * | a power one was ready for | the same spark, gone grey on the way |
 * | chests remembered | their edges in brass and the thing that lies in them, through walls |
 *
 * All of it is matt and lit by the place it hangs in, only never quite dark: it is thought, not light.
 */
object Readings {

    /** One fact with its body, where it stands and how near the gaze is. */
    private class Shown(val fact: Fact, val part: Dismantle.Parted?, val doll: EntityRenderState?, val tall: Float, var name: FormattedCharSequence, val glyphs: FormattedCharSequence, var wide: Int, val deed: FormattedCharSequence?, val deedWide: Int) {
        /** A power met for the first time gets its name only once it is on the shelf. */
        var named = false
        var x = 0f
        var y = 0f
        var near = 0f
        var nearWas = 0f
        /** 0 → 1: how much of it the gaze has turned to brass. */
        var held = 0f
        var heldWas = 0f
        /** The choice is on its way to the server, or was refused: it takes a fresh look to try again. */
        var asked = false
        /** The age of the reading at which it was made use of, and left the row. */
        var taken = -1
        /** 0: a cast in plaster, 1: its own colours. */
        var known = 0f
        var knownWas = 0f
        val tablet get() = part == null && doll == null
        /** A tablet with words on it, against the blank one of a power one has never met. */
        val worded get() = tablet && fact.kind != Kind.POWER
    }

    /** Which way from the eye something hangs, and how near, of [REACH]: it goes where the eye goes, but does not turn with it. */
    internal open class Hover(var aim: Vec3) {
        var aimWas = aim
        var scale = 1f
        var scaleWas = 1f
        private var chases = false
        fun aim(partial: Float): Vec3 = aimWas.lerp(aim, partial.toDouble()).normalize()
        fun scale(partial: Float): Float = scaleWas + (scale - scaleWas) * partial

        /** It hangs still while one looks about in it, comes after a gaze gone [limit] off it, and shrinks before what stands too near: a wall, the [beside] body itself. */
        fun follow(player: LivingEntity, look: Vec3, limit: Float, beside: AABB? = null, first: Boolean = false) {
            aimWas = aim
            scaleWas = scale
            val off = acos(look.dot(aim).coerceIn(-1.0, 1.0))
            chases = off > if (chases) CAUGHT else limit
            if (chases) aim = aim.lerp(look, 0.25).let { if (it.lengthSqr() < 0.01) look else it.normalize() }
            val eye = player.eyePosition
            val end = eye.add(aim.scale(REACH + ARMS))
            val wall = player.level().clip(ClipContext(eye, end, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player)).location.distanceTo(eye)
            // A body has arms besides its box, and holds them out.
            val room = (minOf(wall - ROOM, (beside?.clip(eye, end)?.orElse(null)?.distanceTo(eye) ?: (REACH * 2)) - ARMS) / REACH).toFloat().coerceIn(LEAST, 1f)
            scale += (room - scale) * if (first) 1f else 0.3f
        }
    }

    private class Open(val payload: Reading, val part: Dismantle.Parted?, val facts: List<Shown>) :
        Hover(Minecraft.getInstance().player?.let { payload.at.subtract(it.eyePosition).normalize() } ?: Vec3(0.0, 0.0, 1.0)) {
        var age = 0
        var hang = payload.hang.toFloat()
        val near = FloatArray(part?.pieces?.size ?: 0)
        val nearWas = FloatArray(near.size)
        /** Where the body was last, or where the pieces hang: it may be gone before they are home. */
        var middle = payload.at
        /** How far the thing itself is; one held up before the eyes has nowhere to go home to. */
        val away = Minecraft.getInstance().player?.let { payload.at.distanceTo(it.eyePosition) } ?: REACH
        val own = payload.entity < 0 && !payload.stack.isEmpty && away < REACH + 0.2
        var gazed: Shown? = null
        /** Past so wide an angle nothing of it is before the eyes any more, and it comes after them. */
        val limit get() = atan2(facts.maxOfOrNull { hypot(it.x, it.y) } ?: 0f, REACH.toFloat()) + STRAY
        val beside get() = part == null
        /** The thing itself is no more: its pieces do not come home. */
        var lost = false
        /** A block is bulky, an item is a leaf. */
        val size = if (payload.block != 0) 0.44f else 0.62f
    }

    private class Sign(val power: String, val from: Vec3, val spent: Boolean) { var age = 0 }
    private class Chest(val box: AABB, val thing: Dismantle.Parted, val heap: Int) {
        var age = 0
        /** 1: nothing of the reading stands before it. */
        var clear = 1f
        var clearWas = 1f
    }

    private var open: Open? = null
    /** The one before: its pieces are still on their way home. */
    private val closing = ArrayList<Open>()
    private val learnt = ArrayList<Sign>()
    private val chests = ArrayList<Chest>()

    fun accept(payload: TowerPayload) {
        when (payload) {
            is Reading -> { shut(); open = open(payload) }
            is TowerPayload.Shut -> shut()
            is TowerPayload.Learned -> learnt(payload.power, payload.from, payload.spent)
            is TowerPayload.Found -> found(payload)
            is TowerPayload.Chosen -> open?.let { chosen(it, payload) }
            else -> Unit
        }
    }

    private fun shut() {
        open?.let { it.hang = minOf(it.hang, it.age.toFloat()); closing += it }
        open = null
    }

    private fun chosen(o: Open, payload: TowerPayload.Chosen) {
        val fact = o.facts.getOrNull(payload.index)
        if (fact == null || !payload.done) return
        // A thing comes apart into all it was made of at once.
        for (it in if (fact.fact.kind == Kind.MATTER) o.facts.filter { it.fact.kind == Kind.MATTER } else listOf(fact)) it.taken = o.age
        o.lost = fact.fact.kind == Kind.MATTER || fact.fact.kind == Kind.RUNE && !fact.fact.bad
        o.hang = o.age.toFloat()
        closing += o
        open = null
    }

    private fun open(payload: Reading): Open {
        val part = when {
            !payload.stack.isEmpty -> Dismantle.item(payload.stack)
            payload.block != 0 -> Dismantle.block(Block.stateById(payload.block))
            else -> null
        }
        val facts = payload.facts.map { shown(it, payload.block != 0) }
        val open = Open(payload, part, facts)
        // Read at one's feet, the row goes over the thing: beneath it there is no more room to look down.
        if (open.beside) round(facts) else under(facts, (if (payload.block != 0) -0.58f else -0.74f) * if (open.aim.y < STEEP) -1 else 1)
        sound(ModSounds.PAGE_RUSTLE, payload.at, 0.35f, 1.3f)
        return open
    }

    private fun shown(fact: Fact, whole: Boolean): Shown {
        val mc = Minecraft.getInstance()
        val font = mc.font
        val body = if (fact.kind == Kind.POWER || fact.id.isEmpty()) null
        else Identifier.tryParse(fact.id)?.let { BuiltInRegistries.ENTITY_TYPE.getOptional(it).orElse(null) }?.create(mc.level!!, EntitySpawnReason.LOAD)?.also { it.id = -1 }
        val part = when {
            fact.kind == Kind.POWER -> fact.id.takeIf { it.isNotEmpty() }?.let(Dismantle::sign)
            !fact.stack.isEmpty -> Dismantle.item(fact.stack)
            else -> null
        }
        val said = when {
            fact.text.string.isNotEmpty() -> fact.text
            body != null -> body.type.description
            !fact.stack.isEmpty -> fact.stack.hoverName
            else -> Component.empty()
        }
        val deed = when {
            fact.grip == Fact.Grip.NONE -> null
            fact.kind == Kind.RUNE -> if (fact.bad) "curse" else "rune"
            fact.kind == Kind.DROP && whole -> "whole"
            else -> fact.kind.name.lowercase()
        }?.let { Component.translatable("reading.mysteries_above.do.$it", said).visualOrderText }
        // On a tablet the ink is ours: an enchantment brings a grey of its own.
        val words = if (part == null && body == null) Component.literal(said.string) else label(fact, said)
        val alt = Component.literal(said.string.filter(Char::isLetter).map { LATIN[it.code % LATIN.length] }.joinToString("")).withStyle(Style.EMPTY.withFont(GLYPHS))
        val name = words.visualOrderText
        return Shown(fact, part, body?.let { mc.entityRenderDispatcher.extractEntity(it, 1f) }, body?.let { maxOf(it.bbHeight, it.bbWidth * 1.2f) } ?: 1f, name, alt.visualOrderText, font.width(name), deed, deed?.let(font::width) ?: 0)
    }

    private fun label(fact: Fact, said: Component) = when (fact.kind) {
        Kind.POWER -> (if (fact.id in ClientLibrary.powers) me.vangoo.mysteries.client.screen.ShelfPage.nameOf(fact.id) else null) ?: Component.translatable("reading.mysteries_above.unknown_power")
        else -> Component.translatable("reading.mysteries_above.${fact.kind.name.lowercase()}", said)
    }.copy()

    // ── Where each fact stands ──────────────────────────────────────────────

    /** Things beneath the pieces in an even row, tablets with words in a column beside them. */
    private fun under(facts: List<Shown>, beneath: Float) {
        val (worded, things) = facts.partition { it.worded }
        things.forEachIndexed { i, it -> it.x = (i - (things.size - 1) / 2f) * STEP; it.y = beneath }
        worded.forEachIndexed { i, it -> it.x = 0.6f + it.wide * TEXT / 2; it.y = ((worded.size - 1) / 2f - i) * 0.2f }
    }

    /** A body: fears to the left, drops to the right, powers above, and between them room to see it. */
    private fun round(facts: List<Shown>) {
        fun column(of: List<Shown>, x: Float) = of.onEachIndexed { i, it -> it.x = x; it.y = ((of.size - 1) / 2f - i) * WIDE }
        val sides = column(facts.filter { it.fact.kind == Kind.FEAR }, -ASIDE) + column(facts.filter { it.fact.kind == Kind.DROP }, ASIDE)
        val top = (sides.maxOfOrNull { it.y } ?: 0f) + WIDE
        val powers = facts.filter { it.fact.kind == Kind.POWER }
        powers.forEachIndexed { i, it ->
            val a = i - (powers.size - 1) / 2f
            it.x = a * WIDE
            it.y = top - a * a * 0.035f
        }
    }

    // ── Time ────────────────────────────────────────────────────────────────

    fun tick() {
        (closing + listOfNotNull(open)).forEach(::tick)
        closing.removeAll { it.age > it.hang + GONE }
        open?.let { if (it.age > it.hang + GONE) open = null }
        learnt.removeAll { ++it.age > SIGN }
        chests.removeAll { ++it.age > TowerPayload.Found.TICKS }
        val eye = Minecraft.getInstance().player?.eyePosition ?: return
        for (it in chests) {
            it.clearWas = it.clear
            val hidden = open?.let { o -> it.box.center.subtract(eye).normalize().cross(o.middle.subtract(eye)).length() < SHADE } ?: false
            it.clear += ((if (hidden) 0f else 1f) - it.clear) * 0.25f
        }
    }

    private fun tick(o: Open) {
        o.age++
        val mc = Minecraft.getInstance()
        val player = mc.player ?: return
        val look = player.lookAngle
        o.follow(player, look, o.limit, if (o.beside) player.level().getEntity(o.payload.entity)?.boundingBox else null, o.age <= 1)
        o.middle = middle(o, 1f)
        // The gaze on the plane the facts lie in.
        val plane = Facing(o.aim, Vec3.ZERO)
        val ahead = look.dot(o.aim)
        val (gx, gy) = (look.dot(plane.right) / ahead * REACH).toFloat() to (look.dot(plane.up) / ahead * REACH).toFloat()
        /** Under 1: it is this one that is meant. The one already looked at lets go last. */
        fun off(it: Shown): Float {
            val aside = abs(gx - it.x)
            val far = if (it.worded) hypot((aside - it.wide * TEXT / 2).coerceAtLeast(0f), gy - it.y) / 0.16f else hypot(aside, gy - it.y) / CATCH
            return if (it === o.gazed) far * 0.75f else far
        }
        val steady = o.age > 18 && o.age < o.hang
        val gazed = if (steady && ahead > 0.2) o.facts.minByOrNull(::off)?.takeIf { off(it) < 1f } else null
        o.gazed = gazed
        for (it in o.facts) {
            it.nearWas = it.near
            it.near += ((if (it === gazed) 1f else 0f) - it.near) * 0.35f
            hold(o, it, it === gazed)
            it.knownWas = it.known
            val of = if (it.fact.kind == Kind.POWER) it.fact.id in ClientLibrary.powers && (!o.payload.danger || o.age >= Reading.HANG - 1) else it.fact.kind != Kind.LACK
            if (of && !it.named && it.fact.kind == Kind.POWER) {
                it.named = true
                it.name = label(it.fact, Component.empty()).visualOrderText
                it.wide = mc.font.width(it.name)
            }
            if (o.age > 16) it.known += ((if (of) 1f else 0f) - it.known) * 0.16f
        }
        val part = o.part ?: return
        for (i in o.near.indices) {
            o.nearWas[i] = o.near[i]
            val along = (i - (o.near.size - 1) / 2f) * 0.42f * o.size * (REACH / o.middle.distanceTo(player.eyePosition).coerceAtLeast(0.5)).toFloat()
            val upright = abs(part.axis.x) < 0.9f
            val on = steady && gazed == null && ahead > 0.2 && hypot(gx - if (upright) 0f else along, gy - if (upright) along else 0f) < 0.12f
            o.near[i] += ((if (on) 1f else 0f) - o.near[i]) * 0.3f
        }
        if (o.age in 12..24 step 3) sound(ModSounds.PIECE_CLICK, o.middle, 0.5f, 1.1f + (o.age - 12) * 0.03f)
        if (o.age - o.hang.toInt() in 2..11 && o.age % 3 == 0) sound(ModSounds.PIECE_CLICK, o.middle, 0.4f, 0.95f)
        if (o.payload.danger && o.age < o.hang && eyes(o).any { EYES + it * EYE_STEP == o.age }) sound(ModSounds.BRASS_TOLL, o.middle, 0.35f, 0.6f)
    }

    /** Where the thing is now: a body in its place; a thing comes up before the eyes to be taken apart, and goes back when it is done. */
    private fun middle(o: Open, partial: Float): Vec3 {
        val mc = Minecraft.getInstance()
        if (o.beside) return mc.level?.getEntity(o.payload.entity)?.let { it.getPosition(partial).add(0.0, it.bbHeight / 2.0, 0.0) } ?: o.middle
        val eye = mc.player?.getEyePosition(partial) ?: return o.middle
        val age = o.age + partial
        val near = eye.add(o.aim(partial).scale(minOf(o.away, BEFORE) * o.scale(partial)))
        if (o.own) return near
        return o.payload.at.lerp(near, (smooth(age / 12f) * (1 - smooth((age - o.hang - 6) / 12f))).toDouble())
    }

    /** A place among the facts, in the world: things all as far from the eye, tablets on one plane, like lines of a page. */
    private fun spot(aim: Vec3, scale: Float, it: Shown, eye: Vec3): Vec3 {
        val plane = Facing(aim, Vec3.ZERO)
        val to = aim.scale(REACH).add(plane.right.scale(it.x.toDouble())).add(plane.up.scale(it.y.toDouble()))
        return eye.add((if (it.worded) to else to.normalize().scale(REACH)).scale(scale.toDouble()))
    }

    /** Where the first fact of [kind] that something can be done with hangs now; for the client tests, whose gaze has to find it. */
    fun whereabouts(kind: Kind, bad: Boolean): Vec3? {
        val (o, eye) = (open ?: return null) to (Minecraft.getInstance().player?.eyePosition ?: return null)
        return o.facts.firstOrNull { it.fact.kind == kind && it.fact.grip != Fact.Grip.NONE && it.fact.bad == bad }?.let { spot(o.aim, o.scale, it, eye) }
    }

    /** The gaze upon one fact: brass climbs over it while it is looked at, runs off as soon as it is not, and full, it is asked for. */
    private fun hold(o: Open, it: Shown, gazed: Boolean) {
        it.heldWas = it.held
        if (it.fact.grip == Fact.Grip.NONE || it.taken >= 0) return
        if (!gazed) it.asked = false
        val climbing = gazed && !it.asked && o === open && it.near > 0.6f
        if (!climbing) {
            // A slip of the eye does not undo it.
            it.held = (it.held - 0.04f).coerceAtLeast(0f)
            return
        }
        it.held = (it.held + 1f / it.fact.grip.ticks).coerceAtMost(1f)
        // What is being held does not go home.
        o.hang = maxOf(o.hang, o.age + 6f)
        if (o.age % 6 == 0) sound(ModSounds.PIECE_CLICK, o.middle, 0.3f, 0.8f + 0.7f * it.held)
        if (it.held < 1f) return
        it.asked = true
        ModChannels.TOWER_CHOICE.sendToServer(TowerChoicePayload(o.facts.indexOf(it)))
    }

    private fun eyes(o: Open): IntRange = 0 until (if (o.part != null) o.part.pieces.size else o.facts.size).coerceAtMost(6)

    internal fun sound(event: SoundEvent, at: Vec3, volume: Float, pitch: Float) =
        Minecraft.getInstance().soundManager.play(SimpleSoundInstance(event, SoundSource.PLAYERS, volume, pitch, RandomSource.create(), at.x, at.y, at.z))

    fun clear() {
        open = null
        closing.clear()
        learnt.clear()
        chests.clear()
    }

    // ── The look of it ──────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        if (open == null && closing.isEmpty() && learnt.isEmpty() && chests.isEmpty()) return
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        for (o in closing) reading(context, o, partial)
        open?.let { reading(context, it, partial) }
        for (sign in learnt) sign(context, sign, partial)
        for (chest in chests.asReversed()) chest(context, chest, partial)
    }

    /** The poses stand at [at], turned to the eye, or [way]: x to its right, +z to it. */
    internal inline fun facing(context: LevelRenderContext, at: Vec3, tilt: Boolean, way: Vec3? = null, draw: (PoseStack, Int) -> Unit) {
        val level = Minecraft.getInstance().level ?: return
        val from = context.levelState().cameraRenderState.pos.subtract(at)
        val to = way ?: from
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(-from.x, -from.y, -from.z)
        poses.mulPose(Axis.YP.rotation(atan2(to.x, to.z).toFloat()))
        if (tilt) poses.mulPose(Axis.XP.rotation(-atan2(to.y, sqrt(to.x * to.x + to.z * to.z)).toFloat()))
        val here = LightCoordsUtil.getLightCoords(level, BlockPos.containing(at))
        draw(poses, LightCoordsUtil.pack(maxOf(LightCoordsUtil.block(here), LEAST_LIGHT), LightCoordsUtil.sky(here)))
        poses.popPose()
    }

    private fun reading(context: LevelRenderContext, o: Open, partial: Float) {
        val age = o.age + partial
        val eye = Minecraft.getInstance().player?.getEyePosition(partial) ?: return
        val at = middle(o, partial)
        val collector = context.submitNodeCollector()
        facing(context, at, true) { poses, light ->
            o.part?.let { part ->
                // As large to the eye beside its facts however near all of it had to come.
                val grown = o.size * (at.distanceTo(eye) / minOf(o.away, REACH)).toFloat().coerceIn(0.2f, 1f) * Dismantle.back(age / 9f) * (1 - smooth((age - o.hang - (if (o.lost) 0 else 12)) / 9f))
                if (grown > 0.01f) {
                    poses.pushPose()
                    poses.scale(grown, grown, grown)
                    // A thing with a body is seen from a corner, or it would be a square.
                    val solid = part.lean == 0f && part.axis.y > 0.9f && o.payload.stack.isEmpty
                    if (solid) { poses.mulPose(Axis.XP.rotationDegrees(18f)); poses.mulPose(Axis.YP.rotationDegrees(28f)) }
                    Dismantle.draw(poses, collector, part, light, age, o.hang, near = { o.nearWas[it] + (o.near[it] - o.nearWas[it]) * partial }) { i ->
                        if (o.payload.danger && i in eyes(o)) {
                            if (solid) { poses.mulPose(Axis.YP.rotationDegrees(-28f)); poses.mulPose(Axis.XP.rotationDegrees(-18f)); poses.translate(0f, 0f, 0.62f) } else poses.translate(0f, 0f, 0.09f)
                            eye(context, poses, light, age, i, o.hang, 0.34f)
                        }
                    }
                    poses.popPose()
                }
            }
        }
        o.facts.forEachIndexed { i, it -> fact(context, o, it, i, age, partial, at, eye) }
    }

    /** One fact, from [middle] of the thing to its place before [eye], and to wherever it is used. */
    private fun fact(context: LevelRenderContext, o: Open, it: Shown, index: Int, age: Float, partial: Float, middle: Vec3, eye: Vec3) {
        val taken = it.taken >= 0
        // Out of the middle of the thing and back into it, the last out the first home.
        val out = Dismantle.back((age - 13 - index * 2.5f) / 9f) * (if (taken) 1f else 1 - smooth((age - o.hang - (o.facts.size - 1 - index) * 1.5f) / 8f))
        if (out <= 0.02f) return
        val near = it.nearWas + (it.near - it.nearWas) * partial
        val known = it.knownWas + (it.known - it.knownWas) * partial
        val held = if (taken) 1f else it.heldWas + (it.held - it.heldWas) * partial
        val aim = o.aim(partial)
        val scale = o.scale(partial)
        val place = middle.lerp(spot(aim, scale, it, eye), out.toDouble()).lerp(eye, 0.09 * near)
        if (taken && it.fact.bad && it.worded) {
            facing(context, place, true, aim.reverse()) { poses, light -> poses.scale(scale, scale, scale); shatter(context, poses, light, it, age - it.taken) }
            return
        }
        // Used, it gathers itself and goes where it belongs.
        val go = if (taken) ((age - it.taken - 5) / 14f).coerceIn(0f, 1f).let { t -> t * t } else 0f
        if (go >= 1f) return
        val at = place.lerp(home(o, it, middle, eye, aim), go.toDouble()).add(0.0, (0.012f * sin(age * 0.06f + index * 1.7f) + 0.35f * sin(go * 3.14159f)).toDouble(), 0.0)
        val size = 1 + (scale - 1) * out.coerceAtMost(1f)
        facing(context, at, true, if (it.worded) aim.reverse() else null) { poses, light -> poses.scale(size, size, size); figure(context, poses, light, o, it, index, age, out, near, known, held, go) }
    }

    private fun figure(context: LevelRenderContext, poses: PoseStack, light: Int, o: Open, it: Shown, index: Int, age: Float, out: Float, near: Float, known: Float, held: Float, go: Float) {
        val taken = it.taken >= 0
        val swell = (1 + 0.12f * held + (if (taken) 0.2f * sin(((age - it.taken) / 6f).coerceIn(0f, 1f) * 3.14159f) else 0f)) * (1 - 0.85f * go)
        val size = (if (o.beside) SMALL_BESIDE else SMALL) * out.coerceAtMost(1f) * (1 + 0.3f * near) * swell
        when {
            it.worded -> tablet(context, poses, light, it, index, age, out.coerceAtMost(1f) * (1 + 0.12f * near) * swell, held)
            it.doll != null -> {
                poses.pushPose()
                val scale = size * 1.25f / it.tall
                poses.translate(0f, -it.tall * scale / 2, 0f)
                poses.scale(scale, scale, scale)
                poses.mulPose(Axis.YP.rotationDegrees(-28f + 10f * sin(age * 0.05f)))
                it.doll.lightCoords = light
                if (held < 1f) Casts.put(poses, context.submitNodeCollector(), context.levelState().cameraRenderState, it.doll, Casts.Look(tall = it.tall))
                if (held > 0f) {
                    // A second cast over the first, poured of brass from the feet up.
                    poses.translate(0f, -it.tall * 0.015f, 0f)
                    poses.scale(1.03f, 1.03f, 1.03f)
                    Casts.put(poses, context.submitNodeCollector(), context.levelState().cameraRenderState, it.doll, Casts.Look(grown = held, tall = it.tall, tint = BRASS))
                }
                poses.popPose()
            }
            else -> {
                poses.pushPose()
                poses.scale(size, size, size)
                poses.mulPose(Axis.YP.rotationDegrees(12f * sin(age * 0.05f + index)))
                val part = it.part
                if (part != null && it.fact.kind == Kind.POWER) HOLLOW.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.PLAIN), light, tint = DARK)
                if (part == null) BLANK.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.PLAIN), light)
                else Dismantle.whole(poses, context.submitNodeCollector(), part, light, if (it.fact.kind == Kind.POWER || it.fact.kind == Kind.LACK) 0.78f * (1 - known) else 0f, held)
                if (it.fact.kind == Kind.POWER) RIM.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.BRASS), light)
                poses.popPose()
            }
        }
        if (o.payload.danger && o.part == null && it.fact.kind == Kind.POWER) {
            poses.pushPose()
            poses.translate(0f, 0f, 0.07f)
            eye(context, poses, light, age, index, o.hang, 0.2f)
            poses.popPose()
        }
        // While the brass climbs, what it is gives way to what will be done with it.
        val told = smooth((held - 0.12f) / 0.16f)
        // A little beast is thicker than a sign, and its name stands clear of it and of the next one.
        if (it.doll != null) poses.translate(0f, 0f, 0.2f)
        // In a column the name stands outside it, clear of the next one and of the body; in a row, beneath or above.
        val column = o.beside && it.fact.kind != Kind.POWER
        val line = if (column) 0.035f else if (o.beside) size * 0.62f + 0.09f else -size * 0.62f - 0.02f
        fun aside(wide: Int) = if (column) (if (it.x < 0) -1 else 1) * (size * 0.62f + 0.05f + wide * TEXT / 2) else 0f
        if (!it.worded && near > 0.12f && told < 0.5f) words(context, poses, it.name, it.wide, aside(it.wide), line, near * (1 - told * 2))
        if (!it.worded && it.deed != null && !taken && told >= 0.5f) words(context, poses, it.deed, it.deedWide, aside(it.deedWide), line, told * 2 - 1)
    }

    private fun words(context: LevelRenderContext, poses: PoseStack, text: FormattedCharSequence, wide: Int, x: Float, y: Float, alpha: Float) {
        poses.pushPose()
        poses.translate(x, y, 0.02f)
        poses.scale(TEXT, -TEXT, TEXT)
        val color = ((alpha.coerceIn(0.12f, 1f)) * 255).toInt() shl 24 or IVORY
        context.submitNodeCollector().submitText(poses, -wide / 2f, 0f, text, true, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT, color, 0, 0)
        poses.popPose()
    }

    /** Plaster in a rim of brass, and cut into it runes that turn to words from the left; a curse is on black. */
    private fun tablet(context: LevelRenderContext, poses: PoseStack, light: Int, it: Shown, index: Int, age: Float, size: Float, held: Float) {
        val collector = context.submitNodeCollector()
        poses.pushPose()
        poses.scale(size, size, size)
        // The words change under the brass, and the plate runs out to the right for longer ones.
        val told = if (it.deed == null) 0f else smooth((held - 0.12f) / 0.16f)
        val more = (it.deedWide - it.wide).coerceAtLeast(0) * TEXT / 2 * told
        poses.translate(more, 0f, 0f)
        val half = it.wide * TEXT / 2 + 0.05f + more
        val tall = 0.078f
        Mesh().box(-half, -tall, -0.02f, half, tall, 0.02f, 64f, rgb = if (it.fact.bad) SOOT else 0xFFFFFF).submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), light)
        val b = 0.014f
        Mesh().box(-half - b, -tall - b, -0.028f, half + b, -tall, 0.028f, 16f).box(-half - b, tall, -0.028f, half + b, tall + b, 0.028f, 16f)
            .box(-half - b, -tall, -0.028f, -half, tall, 0.028f, 16f).box(half, -tall, -0.028f, half + b, tall, 0.028f, 16f)
            .submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), light)
        // Brass runs in from the left, a pixel of the plate at a time.
        if (held > 0f) Mesh().box(-half, -tall, 0f, -half + (2 * half * held * 64).toInt() / 64f, tall, 0.0225f, 16f).submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), light)
        poses.translate(0f, 0f, 0.026f)
        poses.scale(TEXT, -TEXT, TEXT)
        val read = smooth((age - 26 - index * 5) / 12f)
        val ink = if (it.fact.bad) blend(0xC9B79A, DEEP, smooth(held * 2)) else blend(INK, DEEP, smooth(held * 2))
        fun line(text: FormattedCharSequence, alpha: Float, wide: Int = it.wide) {
            if (alpha > 0.11f) collector.submitText(poses, -wide / 2f, -4f, text, false, Font.DisplayMode.POLYGON_OFFSET, light, (alpha * 255).toInt() shl 24 or ink, 0, 0)
        }
        line(it.glyphs, 1 - read * 1.6f)
        line(it.name, minOf(read * 1.6f - 0.6f, 1 - told * 2))
        it.deed?.let { deed -> line(deed, told * 2 - 1, it.deedWide) }
        poses.popPose()
    }

    /** Where a fact goes once it is used: into the body, the block, the thing on the floor, or to the reader. */
    private fun home(o: Open, it: Shown, middle: Vec3, eye: Vec3, aim: Vec3): Vec3 = when {
        it.fact.kind == Kind.DROP && o.beside -> middle
        it.fact.kind == Kind.DROP -> o.payload.at.add(o.payload.at.subtract(eye).normalize().scale(0.9)).add(0.0, -0.5, 0.0)
        // A thing lies under its own reading; one's own is at hand.
        it.fact.kind == Kind.MATTER && o.payload.entity > 0 -> o.payload.at.add(0.0, -0.85, 0.0)
        else -> eye.add(aim.scale(0.7)).add(0.0, -0.42, 0.0)
    }

    /** A curse breaks: the black plate goes to pieces, and they fall. */
    private fun shatter(context: LevelRenderContext, poses: PoseStack, light: Int, it: Shown, since: Float) {
        val half = it.wide * TEXT / 2 + 0.05f
        val count = (half * 2 / 0.09f).toInt().coerceIn(4, 14)
        val left = 1 - smooth((since - 8) / 12f)
        if (left > 0.02f) for (i in 0 until count * 2) {
            val r = RandomSource.create(i * 911L + 5)
            val x = -half + (i / 2 + 0.5f) * 2 * half / count
            val y = if (i % 2 == 0) 0.039f else -0.039f
            val t = (since - 2 - r.nextFloat() * 2).coerceAtLeast(0f)
            poses.pushPose()
            poses.translate(x + (r.nextFloat() - 0.5f) * 0.05f * t, y + 0.012f * t - 0.0042f * t * t, 0.012f * r.nextFloat() * t)
            poses.mulPose(Axis.ZP.rotationDegrees((r.nextFloat() - 0.5f) * 30f * t))
            poses.mulPose(Axis.XP.rotationDegrees((r.nextFloat() - 0.5f) * 40f * t))
            poses.scale(left, left, left)
            SHARD.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(if (i % 5 == 0) Plaster.BRASS else Plaster.PLAIN), light, tint = if (i % 5 == 0) 0xFFFFFF else SOOT)
            poses.popPose()
        }
    }

    /** An eye of plaster and brass, opening as lids do; the pupil keeps to whoever looks. */
    internal fun eye(context: LevelRenderContext, poses: PoseStack, light: Int, age: Float, index: Int, hang: Float, size: Float) {
        val since = age - EYES - index * EYE_STEP
        val blink = 1 - 0.9f * smooth(1 - abs(((age + index * 23) % 64) - 32) / 2.2f)
        val open = Dismantle.back(since / 7f) * (1 - smooth((age - hang) / 5f)) * (if (since > 20) blink else 1f)
        if (since <= 0f || open <= 0.03f) return
        poses.pushPose()
        poses.scale(size, size * open, size)
        for ((skin, mesh) in EYE) mesh.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(skin), light)
        poses.popPose()
        // It strains after the eye that reads it: a slow drift, and back.
        poses.pushPose()
        poses.translate(size * 0.05f * sin(age * 0.045f + index), size * 0.02f * sin(age * 0.07f), 0.012f)
        poses.scale(size, size * open, size)
        IRIS.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.BRASS), light)
        PUPIL.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutout(Plaster.PLAIN), light, tint = 0x17120E)
        poses.popPose()
    }

    // ── A power learnt ──────────────────────────────────────────────────────

    /** The light of it comes home, its tail behind it; one that is [Sign.spent] goes grey on the way. */
    private fun sign(context: LevelRenderContext, sign: Sign, partial: Float) {
        val player = Minecraft.getInstance().player ?: return
        val camera = context.levelState().cameraRenderState.pos
        val age = sign.age + partial
        val home = player.getEyePosition(partial).add(player.getViewVector(partial).scale(0.7)).add(0.0, -0.5, 0.0)
        val side = home.subtract(sign.from).cross(Vec3(0.0, 1.0, 0.0)).let { if (it.lengthSqr() < 1e-6) Vec3(1.0, 0.0, 0.0) else it.normalize() }
        fun at(t: Float): Vec3 {
            val go = span(t, 6f, SIGN - 4f).let { it * it * (1.6f - 0.6f * it) }
            // Not straight, but as something alive that has caught the scent.
            val sway = sin(go * 3.14159)
            return sign.from.lerp(home, go.toDouble()).add(side.scale(0.35 * sway * sin(t * 0.22))).add(0.0, 0.3 * sway, 0.0)
        }
        val here = smooth(age / 6f) * (1 - smooth((age - SIGN + 5) / 5f))
        val colour = blend(Outlet.colour(sign.power), 0xB8B4AC, if (sign.spent) smooth((age - 12) / 14f) else 0f)
        val head = at(age)
        val eye = camera.subtract(head).normalize().toVector3f()
        // As large to the eye from afar as from near.
        val large = (0.7f + 0.09f * head.distanceTo(camera).toFloat()).coerceAtMost(2.6f) * here
        val paint = Paint()
        fun spot(at: Vec3) = at.subtract(head).scale(16.0).toVector3f()
        paint.thread((0..14).map { i -> val t = i / 14f; Bead(spot(at(age - i * 0.8f)), eye, 1.5f * large * (1 - t), blend(Paint.WHITE, colour, t * 1.6f), (1 - t) * here, colour) }, 2.4f * large)
        val right = Vector3f(0f, 1f, 0f).cross(eye).let { if (it.lengthSquared() < 1e-6f) it.set(1f, 0f, 0f) else it.normalize() }
        val middle = Spot(Vector3f(), right, Vector3f(right).cross(eye), eye)
        paint.disc(middle, 0.9f * large, Paint.WHITE, blend(colour, Paint.WHITE, 0.4f))
        paint.shine(middle, 5f * large, colour, 0.8f * here)
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(head.x - camera.x, head.y - camera.y, head.z - camera.z)
        paint.submit(poses, context.submitNodeCollector())
        poses.popPose()
    }

    internal fun learnt(power: String, from: Vec3, spent: Boolean = false) { learnt += Sign(power, from, spent) }

    // ── Where there is more of it ───────────────────────────────────────────

    private fun found(payload: TowerPayload.Found) {
        val level = Minecraft.getInstance().level ?: return
        val eye = Minecraft.getInstance().player?.eyePosition ?: return
        val thing = Dismantle.item(payload.thing) ?: return
        chests.clear()
        payload.chests.map { (at, count) ->
            val state = level.getBlockState(at)
            var box = AABB(at).deflate(0.05)
            if (state.block is ChestBlock && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) box = box.minmax(AABB(ChestBlock.getConnectedBlockPos(at, state)).deflate(0.05))
            Chest(box, thing, if (count > 32) 3 else if (count > 4) 2 else 1)
        }.sortedBy { it.box.center.distanceTo(eye) }.forEachIndexed { i, it -> it.age = -i * 4; chests += it }
    }

    /** The chest's edges in brass, and what lies in it, through whatever stands between: a thought of a place, not the place. */
    private fun chest(context: LevelRenderContext, chest: Chest, partial: Float) {
        val age = chest.age + partial
        if (age <= 0f) return
        val middle = chest.box.center
        val camera = context.levelState().cameraRenderState.pos
        val far = middle.distanceTo(camera).toFloat()
        val fade = (1 - smooth((age - TowerPayload.Found.TICKS + 24) / 24f)) * (chest.clearWas + (chest.clear - chest.clearWas) * partial)
        if (fade < 0.02f) return
        val drawn = smooth(age / 14f)
        // A pixel of a block close by, and never thinner than can be seen from afar.
        val w = maxOf(1 / 32f, far * 0.0024f)
        val (x, y, z) = Triple((chest.box.xsize / 2).toFloat(), (chest.box.ysize / 2).toFloat(), (chest.box.zsize / 2).toFloat())
        val edges = Mesh()
        // Every edge grows out of its own middle until the corners meet.
        for (a in SIDES) for (b in SIDES) {
            edges.box(-x * drawn, a * y - w, b * z - w, x * drawn, a * y + w, b * z + w, 16f)
            edges.box(a * x - w, -y * drawn, b * z - w, a * x + w, y * drawn, b * z + w, 16f)
            edges.box(a * x - w, b * y - w, -z * drawn, a * x + w, b * y + w, z * drawn, 16f)
        }
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(middle.x - camera.x, middle.y - camera.y, middle.z - camera.z)
        edges.submit(poses, context.submitNodeCollector(), RenderTypes.textSeeThrough(Plaster.BRASS), LightCoordsUtil.FULL_BRIGHT, alpha = 0.85f * fade)
        poses.popPose()
        val size = maxOf(0.55f, far * 0.05f) * Dismantle.back((age - 8) / 8f)
        if (size <= 0.02f) return
        facing(context, middle, true) { turned, _ ->
            turned.translate(0f, 0.02f * sin(age * 0.07f), 0f)
            turned.scale(size, size, size)
            for (i in chest.heap - 1 downTo 0) {
                turned.pushPose()
                turned.translate((i - (chest.heap - 1) / 2f) * 0.22f, (i - (chest.heap - 1) / 2f) * 0.12f, 0f)
                Dismantle.whole(turned, context.submitNodeCollector(), chest.thing, LightCoordsUtil.FULL_BRIGHT, 0f, alpha = fade, matter = RenderTypes::textSeeThrough)
                turned.popPose()
            }
        }
    }

    // ── Matter ──────────────────────────────────────────────────────────────

    /** The tablet of a power one has never met: nothing is on it. */
    private val BLANK = Mesh().box(-0.42f, -0.42f, -0.06f, 0.42f, 0.42f, 0.06f, 64f)

    /** One chip of a broken tablet. */
    private val SHARD = Mesh().box(-0.042f, -0.037f, -0.02f, 0.042f, 0.037f, 0.02f, 64f)

    /** The recess a sign lies in, as on the shelf's page. */
    internal val HOLLOW = Mesh().box(-0.53f, -0.53f, -0.05f, 0.53f, 0.53f, -0.02f, 64f)

    /** The brass seam round whatever is a power. */
    internal val RIM = Mesh().apply {
        val (o, i, z) = Triple(0.6f, 0.53f, 0.05f)
        box(-o, -o, -z, o, -i, z, 16f).box(-o, i, -z, o, o, z, 16f).box(-o, -i, -z, -i, i, z, 16f).box(i, -i, -z, o, i, z, 16f)
    }

    /** Almond, in whole pixels: lids of brass, white of plaster. A block across. */
    private val EYE = run {
        val white = Mesh()
        val lids = Mesh()
        val px = 1 / 16f
        val rows = intArrayOf(4, 7, 8, 8, 7, 4)
        rows.forEachIndexed { r, half ->
            val y = (r - 3) * px
            white.box(-half * px, y, -0.02f, half * px, y + px, 0.01f, 64f)
            val beyond = if (r == 0 || r == rows.size - 1) half else minOf(half + 1, 9)
            lids.box(-beyond * px, y, -0.03f, beyond * px, y + px, -0.012f, 16f)
        }
        lids.box(-5 * px, 3 * px, -0.02f, 5 * px, 4 * px, 0.03f, 16f).box(-5 * px, -4 * px, -0.02f, 5 * px, -3 * px, 0.03f, 16f)
        for (side in listOf(-1, 1)) for ((x, y) in listOf(6 to 2, 6 to -3, 8 to 1, 8 to -2)) {
            val x0 = if (side > 0) x * px else -(x + 1.5f) * px
            lids.box(x0, y * px, -0.02f, x0 + 1.5f * px, (y + 1) * px, 0.028f, 16f)
        }
        mapOf(Plaster.PLAIN to white, Plaster.BRASS to lids)
    }
    private val IRIS = Mesh().apply { val p = 1 / 16f; box(-2 * p, -3 * p, 0f, 2 * p, 3 * p, 0.012f, 16f).box(-3 * p, -2 * p, 0f, 3 * p, 2 * p, 0.012f, 16f) }
    private val PUPIL = Mesh().apply { val p = 1 / 16f; box(-p, -2 * p, 0.01f, p, 2 * p, 0.02f, 64f) }

    private val GLYPHS = FontDescription.Resource(Identifier.withDefaultNamespace("alt"))
    private const val LATIN = "abcdefghijklmnopqrstuvwxyz"

    private const val SMALL = 0.25f
    private const val SMALL_BESIDE = 0.3f
    private const val STEP = 0.36f
    private const val TEXT = 0.0095f
    /** The facts hang so far from the eye; the thing itself comes no nearer than a little behind them. */
    internal const val REACH = 1.7
    private const val BEFORE = 2.1
    /** What is left between them and whatever is behind, and the least they shrink to. */
    private const val ROOM = 0.25
    private const val ARMS = 0.7
    private const val LEAST = 0.3f
    /** Round a body: how far to the side, and from one to the next. */
    private const val ASIDE = 0.72f
    private const val WIDE = 0.44f
    /** A gaze so near a fact is meant for it: more than half the way to the next. */
    private const val CATCH = 0.27f
    /** Radians past the outermost fact. */
    private const val STRAY = 0.3f
    /** Radians off the gaze at which it has caught up. */
    private const val CAUGHT = 0.12f
    private const val STEEP = -0.6
    private const val IVORY = 0xF6EEDC
    private const val INK = 0x4A3820
    internal const val DARK = 0x3A312A
    /** Ink on brass. */
    private const val DEEP = 0x20150A
    /** Plaster under it comes out as brass. */
    private const val BRASS = 0xE0A94A
    private val SIDES = intArrayOf(-1, 1)
    private const val SOOT = 0x2B2422
    internal const val LEAST_LIGHT = 9
    private const val GONE = 34
    private const val SIGN = 40
    /** How far to the side of a reading a chest behind it is no longer in its way. */
    private const val SHADE = 0.75
    internal const val EYES = 28
    private const val EYE_STEP = 7
}
