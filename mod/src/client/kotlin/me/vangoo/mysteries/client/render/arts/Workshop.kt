package me.vangoo.mysteries.client.render.arts

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.domain.spells.Bend
import me.vangoo.domain.spells.Detail
import me.vangoo.domain.spells.Draft
import me.vangoo.domain.spells.Essence
import me.vangoo.domain.spells.Facet
import me.vangoo.domain.spells.Form
import me.vangoo.domain.spells.Joint
import me.vangoo.domain.spells.Sign
import me.vangoo.domain.spells.Spell
import me.vangoo.mysteries.client.net.sendToServer
import me.vangoo.mysteries.client.render.Mesh
import me.vangoo.mysteries.client.render.Plaster
import me.vangoo.mysteries.client.render.argbOf
import me.vangoo.mysteries.client.render.smooth
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.client.screen.NameSpellScreen
import me.vangoo.mysteries.net.payload.WorkshopHandPayload
import me.vangoo.mysteries.net.payload.WorkshopPayload
import me.vangoo.mysteries.net.payload.WorkshopPayload.What
import me.vangoo.mysteries.pathways.whitetower.arts.Benches
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.renderer.OrderedSubmitNodeCollector
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.block.LecternBlock
import net.minecraft.world.phys.Vec3
import org.joml.Vector3f
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * The workshop over a lectern (Mystic Arts design §1): frames and their rings on the left, essences on the right, the knees above,
 * the bare stand in the middle and the theatre on the book. A thing is looked at, taken with a right click, carried by the eye
 * with a weight of its own, and set with another; a left click takes the last thing off again. The power's key closes the book.
 *
 * The server keeps the stand and tells everybody near; a client only knows how things get from one place to another. The hands of
 * the Master are felt here at once and asked for there.
 *
 * All places are in the lectern's own space: x to the reader's right, y up from its foot, z towards the reader.
 */
object Workshop {

    /** A detail in its place on an arc. It is a principle and not a thing: set on the stand, it grows back there. */
    private class Piece(val id: String, val home: Vector3f, val order: Int) {
        val detail: Detail? = Detail.of(id)
        val facet: Facet? = Facet.entries.firstOrNull { it.id == id }
        val at = Vector3f(BOOK)
        val was = Vector3f(BOOK)
        val speed = Vector3f()
        var near = 0f
        var nearWas = 0f
        /** How much of it there is, and since when it may grow. */
        var there = 0f
        var thereWas = 0f
        var waits = 0
        /** Ticks since it was turned away; it trembles. */
        var refused = 100
    }

    /** A detail on the stand, or on its way off it. */
    private class Seat(val detail: Detail, val link: Int, from: Vector3f) {
        val at = Vector3f(from)
        val was = Vector3f(from)
        val speed = Vector3f()
        /** Ticks since it sat down; before that, -1. */
        var sat = -1
        var leaves = -1
    }

    /** Two essences being pressed into one frame. */
    private class Press(val a: Essence, val b: Essence, val link: Int, val holds: Boolean) { var age = 0 }

    private class Spark(val at: Vector3f, val way: Vector3f, val rgb: Int) { var age = 0; val was = Vector3f(at) }

    private class Shop(val pos: BlockPos, val yaw: Float, var master: Int) {
        val pieces = ArrayList<Piece>()
        val seats = ArrayList<Seat>()
        val sparks = ArrayList<Spark>()
        val stage = Stage()
        var draft = Draft()
        var room = 4
        var tint = -1
        var press: Press? = null
        var age = 0
        /** Ticks since it began to shut, and the spell that went into the book. */
        var shut = -1
        var made: Spell? = null
        var shake = 100
        var stare = 0
        var gazed: Piece? = null
        var held: String = ""
        /** The half of the stand under the eye; -1: neither. */
        var over = -1
        /** 0: one fork in the middle; 1: two, with a knee between them. */
        var apart = 0f
        var apartWas = 0f
        fun piece(id: String) = pieces.firstOrNull { it.id == id }
        val carried get() = if (held.isEmpty()) null else piece(held)
        fun seat(link: Int, kind: (Detail) -> Boolean) = seats.lastOrNull { it.leaves < 0 && it.link == link && kind(it.detail) }
    }

    private val shops = HashMap<BlockPos, Shop>()

    /** The one this client's own player stands at. */
    private val mine: Shop? get() = Minecraft.getInstance().player?.let { me -> shops.values.firstOrNull { it.master == me.id && it.shut < 0 } }

    @JvmStatic
    val isOpen: Boolean get() = mine != null

    /** The theatre may want light, and light wants the depth of the ground. */
    val shining: Boolean get() = shops.isNotEmpty()

    /** For client game tests: where a thing stands in the world, by its id; "0" and "1" for the halves of the stand. */
    @JvmStatic
    fun spot(id: String): Vec3 = mine!!.let { s -> world(s, s.piece(id)?.home ?: middle(s, id.toIntOrNull() ?: 0)) }

    @JvmStatic
    fun standing(): String = mine?.let { s -> "${s.draft.code}|${s.held}" } ?: "none"

    fun install() = ClientTickEvents.START_CLIENT_TICK.register(::hands)

    fun clear() { shops.clear(); unnamed = null to 0 }

    private val OVER = setOf(What.DONE, What.SIGN, What.SHUT)

    /** The spell that has gone into the page without a name, and how soon the pen is held out: its sign has to come down first. */
    private var unnamed: Pair<String?, Int> = null to 0
    private const val SIGNS = 20

    private fun pen(mc: Minecraft) {
        val (code, soon) = unnamed
        if (code == null || mc.gui.screen() != null) return
        if (soon > 0) { unnamed = code to soon - 1; return }
        unnamed = null to 0
        mc.gui.setScreen(NameSpellScreen(code))
    }

    // ── What the server says ────────────────────────────────────────────────

    fun accept(payload: WorkshopPayload) {
        val level = Minecraft.getInstance().level ?: return
        if (payload.what == What.OPEN) shops.remove(payload.at)
        val s = shops[payload.at] ?: run {
            if (payload.what in OVER) return
            val front = level.getBlockState(payload.at).let { if (it.hasProperty(LecternBlock.FACING)) it.getValue(LecternBlock.FACING) else return }
            Shop(payload.at, atan2(front.stepX.toFloat(), front.stepZ.toFloat()), payload.master).also {
                shops[payload.at] = it
                // Whoever comes later finds it already standing.
                if (payload.what != What.OPEN) it.age = READY
            }
        }
        val own = Minecraft.getInstance().player?.id == payload.master
        s.room = payload.room
        s.tint = payload.tint
        offer(s, payload.details)
        val taken = s.held
        if (!own || payload.what == What.FUSED || payload.what == What.BURST) s.held = payload.held
        when (payload.what) {
            What.FUSED, What.BURST -> {
                val (a, b) = s.draft.part(payload.link).essence to (Detail.of(payload.held) as? Essence)
                if (a != null && b != null) s.press = Press(a, b, payload.link, payload.what == What.FUSED)
                s.piece(payload.held)?.let { it.there = 0f; it.waits = Benches.PRESS + 10 }
                s.held = ""
            }
            What.REFUSED -> s.piece(payload.held)?.let { it.refused = 0 }
            What.OFF -> { s.shake = 4; if (own && payload.held.isNotEmpty()) s.held = payload.held }
            What.DYED -> { s.shake = 2; sparks(s, middle(s, 0), 26, payload.tint); sparks(s, middle(s, 1).takeIf { s.apart > 0.5f } ?: middle(s, 0), 10, payload.tint) }
            else -> {}
        }
        Draft.of(payload.stand)?.let { stand(s, it, if (payload.what == What.SAT) taken.ifEmpty { payload.held } else "", payload.what == What.OPEN) }
        if (payload.what == What.SAT) {
            // A stone is cut and goes; a detail grows back in its place.
            s.piece(taken)?.let { it.there = 0f; it.waits = 8; it.at.set(it.home); it.was.set(it.home) }
            if (s.piece(taken)?.facet != null) { s.shake = 0; sparks(s, middle(s, 0), 30, 0xFFE9B0) }
            s.held = ""
        }
        if (payload.what in OVER) {
            s.made = if (payload.what == What.SHUT) null else s.draft.spell
            if (own && payload.what == What.SIGN) unnamed = s.made?.code to SIGNS
            s.shut = 0
            s.held = ""
        }
    }

    private fun offer(s: Shop, ids: List<String>) {
        s.pieces.removeAll { it.id !in ids }
        for (id in ids) if (s.piece(id) == null) {
            val home = home(id) ?: continue
            s.pieces += Piece(id, home, s.pieces.size).also { if (s.age >= READY) { it.at.set(home); it.was.set(home) } }
        }
    }

    /** Whatever [next] has and the stand has not comes in; whatever it has no more goes home. [brought]: the one in the hand. */
    private fun stand(s: Shop, next: Draft, brought: String, whole: Boolean) {
        val wanted = ArrayList<Pair<Int, Detail>>()
        for (link in 0..1) next.part(link).let { p -> listOfNotNull(p.form, p.essence, p.bend).forEach { wanted += link to it } }
        next.joint?.let { wanted += KNEE to it }
        for (seat in s.seats) if (seat.leaves < 0 && wanted.none { it.first == seat.link && it.second == seat.detail }) {
            seat.leaves = 0
            seat.speed.add((home(seat.detail.id)?.x ?: 0f) * 0.12f, 0.08f, 0.12f)
        }
        for ((link, detail) in wanted) if (s.seats.none { it.leaves < 0 && it.link == link && it.detail == detail }) {
            val from = if (detail.id == brought) s.piece(brought)?.at else null
            s.seats += Seat(detail, link, from ?: seatAt(s, link)).also { if (from == null || whole) it.sat = if (s.press != null) -Benches.PRESS else 0 }
        }
        s.draft = next
    }

    // ── Hands ───────────────────────────────────────────────────────────────

    /** Before the game reads the mouse: over the workshop both buttons are its own. */
    private fun hands(mc: Minecraft) {
        pen(mc)
        val s = mine ?: return
        if (s.age < READY || mc.gui.screen() != null || !facing(s)) return
        while (mc.options.keyUse.consumeClick()) take(s)
        while (mc.options.keyAttack.consumeClick()) back(s)
        mc.options.keyUse.setDown(false)
        mc.options.keyAttack.setDown(false)
    }

    private fun ask(what: WorkshopHandPayload.What, id: String, link: Int) = ModChannels.WORKSHOP_HAND.sendToServer(WorkshopHandPayload(what, id, link.coerceIn(0, 1)))

    private fun take(s: Shop) {
        if (s.press != null) return
        val carried = s.carried
        if (carried == null) {
            val piece = s.gazed ?: return
            s.held = piece.id
            ask(WorkshopHandPayload.What.HOLD, piece.id, 0)
            sound(s, SoundEvents.COPPER_BULB_TURN_OFF, 1.5f, piece.at)
            return
        }
        if (s.over < 0) return drop(s)
        ask(WorkshopHandPayload.What.SET, carried.id, s.over)
    }

    private fun drop(s: Shop) {
        val at = s.carried?.at ?: return
        s.held = ""
        ask(WorkshopHandPayload.What.HOLD, "", 0)
        sound(s, SoundEvents.COPPER_BULB_TURN_OFF, 1.1f, at)
    }

    private fun back(s: Shop) {
        if (s.press != null) return
        if (s.carried != null) return drop(s)
        if (s.over >= 0) ask(WorkshopHandPayload.What.OFF, "", s.over)
    }

    // ── Time ────────────────────────────────────────────────────────────────

    fun tick() {
        val level = Minecraft.getInstance().level
        shops.values.removeAll { s -> level == null || level.getBlockState(s.pos).block !is LecternBlock || !tick(s, level.getEntity(s.master)) }
    }

    /** `false`: there is nothing left of it. */
    private fun tick(s: Shop, master: Entity?): Boolean {
        s.age++
        s.shake++
        if (master == null && s.shut < 0) s.shut = 0
        if (s.shut >= 0 && ++s.shut > SHUTTING) return false
        s.apartWas = s.apart
        s.apart += ((if (s.draft.joint != null || (s.carried?.detail is Joint && s.over >= 0)) 1f else 0f) - s.apart) * 0.22f
        gaze(s, master)
        for (piece in s.pieces) move(s, piece, master)
        for (seat in s.seats) move(s, seat)
        s.seats.removeAll { it.leaves > 12 }
        s.press?.let { press ->
            val at = seatAt(s, press.link)
            press.age++
            if (press.age % 4 == 0) sound(s, SoundEvents.COPPER_BULB_TURN_ON, 0.6f + 0.05f * press.age, at, 0.5f)
            if (press.age % 2 == 0) sparks(s, at, 2, if (press.age % 4 == 0) press.a.colour else press.b.colour)
            if (press.age >= Benches.PRESS) {
                s.press = null
                s.shake = 0
                sparks(s, at, if (press.holds) 34 else 60, if (press.holds) 0xFFF2CC else press.b.colour)
            }
        }
        // What would be there if the thing in the eye were set.
        val offered = (s.carried ?: s.gazed)?.detail
        val play = offered?.let { (s.draft.set(if (s.over > 0) 1 else 0, it, 99) as? Draft.Set.Sat)?.draft } ?: s.draft
        s.stage.show(play, s.tint)
        if (s.age > READY) s.stage.tick()
        s.sparks.removeAll { spark ->
            spark.was.set(spark.at)
            spark.at.add(spark.way)
            spark.way.mul(0.9f).add(0f, -0.006f, 0f)
            ++spark.age > 14
        }
        return true
    }

    private fun gaze(s: Shop, master: Entity?) {
        master ?: return
        val eye = local(s, master.eyePosition)
        val look = turn(s, master.getViewVector(1f))
        fun off(at: Vector3f): Float = acos(Vector3f(at).sub(eye).normalize().dot(look).coerceIn(-1f, 1f))
        val forks = if (s.apart > 0.5f) listOf(0, 1) else listOf(0)
        s.over = forks.minByOrNull { off(middle(s, it)) }?.takeIf { off(middle(s, it)) < if (forks.size > 1) 0.16f else 0.2f } ?: -1
        if (master !== Minecraft.getInstance().player) return
        val seen = if (s.held.isNotEmpty() || s.shut >= 0 || s.press != null) null else s.pieces.filter { it.there > 0.6f }.minByOrNull { off(it.home) }?.takeIf { off(it.home) < 0.15f && (s.over < 0 || off(it.home) < off(middle(s, s.over))) }
        if (seen != null) s.over = if (s.over >= 0 && seen !== s.gazed) -1 else s.over
        s.stare = if (seen != null && seen === s.gazed) s.stare + 1 else 0
        if (seen != null && seen !== s.gazed) sound(s, SoundEvents.AMETHYST_BLOCK_STEP, 1.2f + 0.04f * seen.order, seen.at, 0.25f)
        s.gazed = seen
    }

    private fun move(s: Shop, p: Piece, master: Entity?) {
        p.was.set(p.at)
        p.nearWas = p.near
        p.thereWas = p.there
        p.refused++
        p.near += ((if (p === s.gazed) 1f else 0f) - p.near) * 0.3f
        val mine = p.id == s.held
        if (s.age < FIRST + p.order) return
        if (s.age == FIRST + p.order) {
            // One after another, out of the book.
            p.speed.set(p.home.x * 0.1f, 0.16f, 0.02f)
            if (p.order % 3 == 0) sound(s, SoundEvents.COPPER_BULB_TURN_ON, 0.9f + p.order * 0.03f, p.home, 0.35f)
        }
        if (p.waits > 0) p.waits-- else p.there += (1.02f - p.there).coerceAtMost(0.12f)
        p.there = p.there.coerceAtMost(1f)
        // It shivers at the stand, and only then goes.
        if (p.refused == 7 && mine && s === Workshop.mine) drop(s)
        val goal = Vector3f(p.home)
        var (pull, drag) = 0.2f to 0.68f
        if (s.shut >= 0) { goal.set(BOOK); pull = 0.14f; drag = 0.6f }
        else if (mine && master != null) {
            val eye = local(s, master.eyePosition)
            val fork = middle(s, s.over.coerceAtLeast(0))
            goal.set(eye).fma((eye.distance(fork) * 0.86f).coerceIn(0.8f, 1.6f), turn(s, master.getViewVector(1f)))
            // The stand draws it in before the hand has quite brought it.
            if (s.over >= 0) goal.lerp(Vector3f(fork).add(0f, 0.05f, 0.24f), 0.75f)
            pull = 0.17f; drag = 0.62f
        } else goal.add(0f, 0f, 0.12f * p.near).add(0f, 0.012f * sin(s.age * 0.06f + p.order), 0f)
        p.speed.add(goal.sub(p.at).mul(pull)).mul(drag)
        p.at.add(p.speed)
    }

    private fun move(s: Shop, p: Seat) {
        p.was.set(p.at)
        val goal = seatAt(s, p.link)
        if (p.leaves >= 0) {
            p.leaves++
            goal.set(home(p.detail.id) ?: BOOK)
            p.speed.add(goal.sub(p.at).mul(0.16f)).mul(0.7f)
            p.at.add(p.speed)
            return
        }
        if (p.sat >= 0) { p.sat++; p.at.set(goal); return }
        if (p.sat < -1) { p.at.set(goal); if (++p.sat == -1) { p.sat = 0; clack(s, p) }; return }
        p.speed.add(Vector3f(goal).sub(p.at).mul(0.42f)).mul(0.5f)
        p.at.add(p.speed)
        if (p.at.distance(goal) < 0.05f) { p.sat = 0; clack(s, p) }
    }

    /** It is home: the brass rings, sparks fly, the stand shudders; and the first core in a frame catches. */
    private fun clack(s: Shop, p: Seat) {
        s.shake = 0
        val at = seatAt(s, p.link)
        val part = s.draft.part(p.link.coerceIn(0, 1))
        val alive = part.link != null && p.detail !is Joint
        sound(s, SoundEvents.VAULT_INSERT_ITEM, 1.1f, at)
        sound(s, SoundEvents.COPPER_BULB_TURN_ON, if (alive) 1.5f else 1.1f, at)
        if (alive) sound(s, voice(part.link!!.carries), 1.3f, at, 0.45f)
        sparks(s, at, if (alive) 22 else 12, if (alive) part.link!!.carries.colour else 0xFFD27A)
    }

    private fun voice(e: Essence): Any = when (e) {
        Essence.FIRE, Essence.WHIRL, Essence.EMBER, Essence.SMOULDER -> SoundEvents.FIRECHARGE_USE
        Essence.WIND, Essence.PULL, Essence.BLIZZARD -> SoundEvents.BREEZE_INHALE
        Essence.LIFE, Essence.ROOTS, Essence.WITHER -> SoundEvents.AZALEA_LEAVES_PLACE
        Essence.STONE, Essence.THIRST -> SoundEvents.DEEPSLATE_PLACE
        Essence.LIGHTNING, Essence.STORM -> SoundEvents.TRIDENT_HIT_GROUND
        else -> SoundEvents.AMETHYST_BLOCK_CHIME
    }

    private fun sparks(s: Shop, at: Vector3f, many: Int, rgb: Int) {
        val r = Minecraft.getInstance().level?.getRandom() ?: return
        repeat(many) {
            val a = r.nextFloat() * 6.283f
            val out = Vector3f(cos(a), 0.35f + r.nextFloat() * 0.6f, sin(a)).mul(0.03f + 0.05f * r.nextFloat())
            s.sparks += Spark(Vector3f(at).fma(2f, out), out, me.vangoo.mysteries.client.render.blend(rgb and 0xFFFFFF, 0xFFFFFF, 0.5f * r.nextFloat()))
        }
    }

    // ── The look of it ──────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        for (s in shops.values) submit(context, s)
    }

    private fun submit(context: LevelRenderContext, s: Shop) {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val view = context.levelState().cameraRenderState
        val poses = context.poseStack()
        val collector = context.submitNodeCollector()
        val age = s.age + partial
        val shut = if (s.shut < 0) 0f else s.shut + partial
        val place = LightCoordsUtil.getLightCoords(level, s.pos.above())
        val lit = FloatArray(2) { link -> life(s, link, partial) }
        val shines = (0..1).maxOf { link -> if (s.draft.part(link).link?.carries in SHINING) lit[link] else 0f } * (1 - smooth(shut / 10))
        // A lit core lights the brass round it.
        val light = LightCoordsUtil.max(place, LightCoordsUtil.pack((13 * shines + 1.5f * sin(age * 0.9f) * shines).toInt().coerceIn(0, 15), 0))
        val origin = Vec3.atBottomCenterOf(s.pos)
        val eye = local(s, view.pos)
        val stands = smooth((age - 4) / 12f) * (1 - smooth((shut - 14) / 8f))

        poses.pushPose()
        poses.translate(origin.x - view.pos.x, origin.y - view.pos.y, origin.z - view.pos.z)
        poses.mulPose(Axis.YP.rotation(s.yaw))

        poses.pushPose()
        poses.translate(STAGE.x, STAGE.y, STAGE.z)
        poses.mulPose(Axis.XP.rotationDegrees(TILT))
        s.stage.draw(poses, collector, view, light, partial, stands * (1 - smooth((shut - 6) / 8f)))
        poses.popPose()

        mechanism(s, poses, collector, light, place, age, shut, stands, lit, partial)

        // Where something could be and is not.
        for ((id, at) in HOMES) if (s.piece(id) == null && Detail.of(id).let { it !is Essence || it.isPlain } && Detail.of(id) != null) {
            poses.pushPose()
            poses.translate(at.x, at.y, at.z)
            poses.mulPose(Axis.YP.rotation(atan2(eye.x - at.x, eye.z - at.z)))
            poses.scale(0.26f, 0.26f, 0.26f)
            Details.socket(poses, collector, place, smooth((age - 26) / 8f) * (1 - smooth(shut / 10f)))
            poses.popPose()
        }
        for (p in s.pieces) piece(context, s, p, poses, collector, place, eye, age, shut, partial)

        val motes = Mesh()
        for (spark in s.sparks) {
            val at = Vector3f(spark.was).lerp(spark.at, partial)
            motes.speck(at.x, at.y, at.z, 0.026f * (1 - (spark.age + partial) / 15f), spark.rgb, glow = true)
        }
        motes.submit(poses, collector, RenderTypes.entityCutout(Plaster.GRAIN), LightCoordsUtil.FULL_BRIGHT)
        dust(age, shut).submit(poses, collector, RenderTypes.entityCutout(Plaster.PLAIN), place)
        poses.popPose()
    }

    /** How far the core of [link] has caught. */
    private fun life(s: Shop, link: Int, partial: Float): Float {
        if (s.draft.part(link).link == null) return 0f
        val since = minOf(s.seat(link) { it is Form }?.sat ?: -1, s.seat(link) { it is Essence }?.sat ?: -1)
        return if (since < 0) 0f else smooth((since + partial) / 10f)
    }

    /** The stand, one fork or two, and all that is set in it, shuddering together; shut on a spell it is squeezed and falls onto the page as a sign. */
    private fun mechanism(s: Shop, poses: PoseStack, collector: OrderedSubmitNodeCollector, light: Int, place: Int, age: Float, shut: Float, stands: Float, lit: FloatArray, partial: Float) {
        val t = s.shake + partial
        val kick = if (t < 12) sin(t * 1.9f) * (1 - t / 12f) else 0f
        val flash = if (t < 5) 0.5f * (1 - t / 5f) else 0f
        val made = s.made
        val squeeze = if (made != null) smooth(shut / 8f) else 0f
        val sink = if (made != null) smooth((shut - 9) / 9f) else 0f
        val apart = s.apartWas + (s.apart - s.apartWas) * partial
        val wide = (SET + (PAIR - SET) * apart)
        val whole = stands * (1 - sink)

        for (link in 0..1) {
            val grown = if (link == 0) 1f else smooth((apart - 0.3f) / 0.6f)
            if (grown <= 0.02f) continue
            val at = middle(apart, link)
            poses.pushPose()
            poses.translate(at.x * (1 - squeeze), at.y, at.z)
            poses.mulPose(Axis.ZP.rotationDegrees(kick * 7))
            poses.mulPose(Axis.XP.rotationDegrees(kick * 4))
            poses.scale(wide * grown, wide * grown, wide * grown)
            Details.stand(poses, collector, light, whole, flash)
            if (s.draft.part(link).isEmpty) {
                val beat = 0.75f + 0.12f * sin(age * 0.12f)
                poses.scale(beat, beat, beat)
                poses.mulPose(Axis.YP.rotationDegrees(age * 2))
                Details.socket(poses, collector, light, whole * (1 - smooth(shut / 8f)))
            }
            poses.popPose()
        }
        // The sockets there are, and those that are taken: studs along the foot.
        if (whole > 0.9f) {
            val studs = Mesh()
            val used = s.draft.sockets
            for (i in 0 until s.room) studs.box(-0.026f * s.room + 0.052f * i + 0.008f, 0f, 0f, -0.026f * s.room + 0.052f * i + 0.044f, if (i < used) 0.045f else 0.02f, 0.036f, 16f, if (i < used) 0xFFFFFF else 0x6A6258)
            poses.pushPose()
            poses.translate(0f, MIDDLE.y - 0.98f * SET - 0.02f, MIDDLE.z + 0.24f)
            studs.submit(poses, collector, RenderTypes.entityCutout(Plaster.BRASS), light, white = flash * 0.6f)
            poses.popPose()
        }

        val fall = sink * (MIDDLE.y - BOOK.y - 0.12f)
        for (seat in s.seats) {
            val at = Vector3f(seat.was).lerp(seat.at, partial)
            val settled = if (seat.sat >= 0) smooth((seat.sat + partial) / 4f) else 0f
            val gone = if (seat.leaves >= 0) 1 - smooth((seat.leaves + partial - 4) / 8f) else 1f
            val born = if (seat.sat < -1) 0f else 1f
            val there = born * gone * smooth((age - 8) / 8f) * (1 - smooth((shut - if (made != null) 12f else 3f) / 8f))
            if (there <= 0.02f) continue
            val size = (HOME + (wide - HOME) * maxOf(settled, 0.4f)) * (1 - 0.5f * squeeze) * (1 - 0.6f * sink) * if (seat.link == KNEE) 0.7f else 1f
            val white = maxOf(if (seat.sat in 0..4) 0.6f * (1 - (seat.sat + partial) / 5f) else 0f, 0.8f * squeeze * (1 - sink))
            poses.pushPose()
            poses.translate(at.x * (1 - squeeze), at.y - fall, at.z)
            poses.mulPose(Axis.ZP.rotationDegrees(kick * 7))
            poses.mulPose(Axis.YP.rotationDegrees(sink * 540))
            poses.scale(size, size, size)
            val link = seat.link.coerceIn(0, 1)
            when (val d = seat.detail) {
                is Form -> {
                    // Set in the stand it is what it does; what has been put into it is seen doing it.
                    val e = s.draft.part(link).link?.carries?.takeIf { s.press?.link != seat.link && lit[link] > 0.05f }
                    val beat = if (seat.sat in 0..6) 1 + 0.35f * sin(seat.sat * 0.5f) else 1f
                    Painter(poses, collector, place, if (e == null) Painter.NONE else s.tint).apply { figure(d, e, age, there * beat * 1.12f, lit[link]); submit() }
                }
                is Bend -> Details.ring(poses, collector, d, light, age, there, white, settled)
                is Joint -> Details.knee(poses, collector, d, light, 0.35f + 0.12f * sin(age * 0.05f), there, white)
                is Essence -> {
                    if (s.press?.link != seat.link && s.draft.part(link).form == null) core(s, d, poses, collector, place, age, there, settled, if (seat.sat in 0..6) 1 + 0.6f * sin(seat.sat * 0.5f) else 1f)
                }
            }
            poses.popPose()
        }
        s.press?.let { press -> squeezed(s, press, poses, collector, light, partial, wide) }
        // What is left of it is its own sign, burning into the page.
        if (made != null && sink > 0.1f) {
            poses.pushPose()
            poses.translate(STAGE.x, BOOK.y + 0.14f + (1 - sink) * 0.7f, STAGE.z)
            poses.mulPose(Axis.XP.rotationDegrees(TILT - 90))
            Shots.sign(poses, collector, Sign.of(made), made, s.tint, LightCoordsUtil.max(light, WARM), sink * (1 - smooth((shut - SHUTTING + 9) / 9f)), 0.56f)
            poses.popPose()
        }
    }

    /** An essence on the stand with no form yet to go into. */
    private fun core(s: Shop, e: Essence, poses: PoseStack, collector: OrderedSubmitNodeCollector, place: Int, age: Float, there: Float, settled: Float, beat: Float) {
        val painter = Painter(poses, collector, place, s.tint)
        painter.essence(e, Vector3f(), 1.15f * there * beat * (0.5f + 0.5f * settled), age, 0.3f)
        painter.submit()
    }

    /** Both of them go round one another in one frame, closer and closer, and it is not clear yet which will win. */
    private fun squeezed(s: Shop, press: Press, poses: PoseStack, collector: OrderedSubmitNodeCollector, light: Int, partial: Float, wide: Float) {
        val t = ((press.age + partial) / Benches.PRESS).coerceIn(0f, 1f)
        val at = seatAt(s, press.link)
        poses.pushPose()
        poses.translate(at.x + 0.02f * t * sin(press.age * 5f), at.y + 0.02f * t * cos(press.age * 7f), at.z)
        poses.scale(wide, wide, wide)
        val painter = Painter(poses, collector, light, s.tint)
        for ((k, e) in listOf(press.a, press.b).withIndex()) {
            val a = (press.age + partial) * (0.2f + 0.6f * t) + k * 3.1416f
            val far = 0.42f * (1 - t) + 0.05f
            painter.essence(e, Vector3f(cos(a) * far, 0.1f * sin(a * 0.7f), 0.12f + sin(a) * far * 0.6f), 0.75f * (1 - 0.35f * t), press.age + partial, 1f)
        }
        painter.submit()
        poses.popPose()
    }

    private fun piece(context: LevelRenderContext, s: Shop, p: Piece, poses: PoseStack, collector: OrderedSubmitNodeCollector, place: Int, eye: Vector3f, age: Float, shut: Float, partial: Float) {
        val there = (p.thereWas + (p.there - p.thereWas) * partial) * (1 - smooth((shut - 3) / 9f))
        if (there <= 0.02f) return
        val at = Vector3f(p.was).lerp(p.at, partial)
        val near = p.nearWas + (p.near - p.nearWas) * partial
        val held = p.id == s.held
        val shiver = if (p.refused < 8) sin((p.refused + partial) * 4f) * (1 - (p.refused + partial) / 8f) else 0f
        // The rest draw back a little from the one that is looked at.
        val back = if (s.gazed != null && s.gazed !== p) 0.94f else 1f
        val size = (if (p.detail is Bend) RING else if (p.detail is Joint) 0.3f else if (p.facet != null) 0.26f else if (p.detail is Essence) 0.33f else HOME) * (if (held) 1.15f else back) * (1 + 0.28f * near)
        poses.pushPose()
        poses.translate(at.x + shiver * 0.03f, at.y, at.z)
        poses.mulPose(Axis.YP.rotation(atan2(eye.x - at.x, eye.z - at.z)))
        // Carried, it swings after the hand.
        poses.mulPose(Axis.ZP.rotationDegrees((-p.speed.x * 160).coerceIn(-35f, 35f) + shiver * 14))
        poses.mulPose(Axis.XP.rotationDegrees((p.speed.y * 120).coerceIn(-25f, 25f)))
        poses.scale(size, size, size)
        val open = if (held) (if (s.over >= 0) 1f else 0.35f) else 0.25f * near
        when (val d = p.detail) {
            is Form -> {
                Painter(poses, collector, LightCoordsUtil.max(place, BARE)).apply { figure(d, null, age + p.order * 17, there, near); submit() }
            }
            is Bend -> { poses.mulPose(Axis.YP.rotationDegrees(-18 + 6 * Details.wobble(age, p.order))); Details.ring(poses, collector, d, place, age, there, lively = 0.55f + 0.45f * near) }
            is Joint -> { poses.mulPose(Axis.YP.rotationDegrees(-20 + 8 * Details.wobble(age, p.order))); Details.knee(poses, collector, d, place, 0.2f + 0.5f * near + 0.05f * Details.wobble(age, p.order), there) }
            is Essence -> {
                val painter = Painter(poses, collector, LightCoordsUtil.max(place, WARM))
                painter.essence(d, Vector3f(), there, age, 0.6f * near)
                painter.submit()
            }
            null -> p.facet?.let { poses.mulPose(Axis.YP.rotationDegrees(age * 1.5f)); Details.facet(poses, collector, it, place, there) }
        }
        poses.popPose()
        if (p === s.gazed) name(context, name(p.id), Vector3f(at).add(0f, 0.23f, 0.05f).lerp(eye, 0.18f), smooth((s.stare - 1 + partial) / 4f), s.yaw)
    }

    /** White dust off the pages: it comes up as they open and goes back into them. */
    private fun dust(age: Float, shut: Float): Mesh {
        val mesh = Mesh()
        val r = net.minecraft.util.RandomSource.create(77)
        for (i in 0 until 70) {
            val (a, far, high) = Triple(r.nextFloat() * 6.283f, r.nextFloat(), r.nextFloat())
            val late = r.nextFloat() * 10
            val t = if (shut > 0f) 1 - (shut - late * 0.6f) / 14f else (age - late) / 24f
            if (t !in 0f..1f) continue
            val out = (0.1f + 0.7f * far) * smooth(t)
            mesh.speck(BOOK.x + cos(a + t) * out, BOOK.y + (0.3f + 0.7f * high) * t, BOOK.z + sin(a + t) * out * 0.5f, 0.03f * (1 - t), 0xFFFFFF, 64f)
        }
        return mesh
    }

    private fun name(context: LevelRenderContext, text: String, at: Vector3f, alpha: Float, yaw: Float) {
        if (alpha < 0.1f) return
        val font = Minecraft.getInstance().font
        val line = Component.literal(text).visualOrderText
        val poses = context.poseStack()
        poses.pushPose()
        poses.translate(at.x, at.y, at.z)
        poses.mulPose(Axis.YP.rotation(-yaw))
        poses.mulPose(context.levelState().cameraRenderState.orientation)
        poses.scale(0.008f, -0.008f, 0.008f)
        context.submitNodeCollector().submitText(poses, -font.width(line) / 2f, 0f, line, true, Font.DisplayMode.NORMAL, LightCoordsUtil.FULL_BRIGHT, argbOf(0xF6EEDC, alpha), argbOf(0x1A1410, 0.55f * alpha), 0)
        poses.popPose()
    }

    // ── Space ───────────────────────────────────────────────────────────────

    private fun facing(s: Shop): Boolean {
        val player = Minecraft.getInstance().player ?: return false
        return turn(s, player.getViewVector(1f)).dot(Vector3f(MIDDLE).sub(local(s, player.eyePosition)).normalize()) > 0.5f
    }

    private fun local(s: Shop, at: Vec3): Vector3f = turn(s, at.subtract(Vec3.atBottomCenterOf(s.pos)))
    private fun turn(s: Shop, way: Vec3): Vector3f = Vector3f(way.x.toFloat(), way.y.toFloat(), way.z.toFloat()).rotateY(-s.yaw)
    private fun world(s: Shop, at: Vector3f): Vec3 = Vector3f(at).rotateY(s.yaw).let { Vec3.atBottomCenterOf(s.pos).add(it.x.toDouble(), it.y.toDouble(), it.z.toDouble()) }

    private fun middle(apart: Float, link: Int): Vector3f = Vector3f(MIDDLE).add((if (link == 0) -BESIDE else BESIDE) * apart, 0f, 0f)
    private fun middle(s: Shop, link: Int): Vector3f = middle(s.apart, link)
    private fun seatAt(s: Shop, link: Int): Vector3f = if (link == KNEE) Vector3f(MIDDLE).add(0f, 0.02f, 0.03f) else middle(s, link)

    private fun sound(s: Shop, event: Any, pitch: Float, at: Vector3f, volume: Float = 0.7f) {
        val where = world(s, at)
        val sound = event as? SoundEvent ?: (event as net.minecraft.core.Holder<*>).value() as SoundEvent
        Minecraft.getInstance().level?.playLocalSound(where.x, where.y, where.z, sound, SoundSource.PLAYERS, volume, pitch, false)
    }

    /** Where every detail there is has its place, known or not: the hand learns where to go. */
    private val HOMES: Map<String, Vector3f> by lazy { buildMap {
        fun row(ids: List<String>, from: Float, to: Float, far: Float) = ids.forEachIndexed { i, id -> put(id, arc(if (ids.size == 1) from else from + (to - from) * i / (ids.size - 1), far)) }
        row(Form.entries.map { it.id }, 131f, 218f, 1.12f)
        row(Bend.entries.map { it.id }, 140f, 212f, 1.66f)
        row(Essence.plain.map { it.id }, 54f, -40f, 1.12f)
        row(Essence.alloys.map { it.id }, 46f, -44f, 1.64f)
        row(Joint.entries.map { it.id }, 112f, 68f, 1.06f)
        row(Facet.entries.map { it.id }, 104f, 76f, 1.4f)
    }
    }

    private fun home(id: String): Vector3f? = HOMES[id]

    /** The names of details, for the caption that fades. */
    fun name(id: String): String = NAMES[id] ?: id

    private val NAMES = mapOf(
        "ray" to "Промінь", "ball" to "Куля", "wall" to "Стіна", "armour" to "Обладунок", "seal" to "Печать", "touch" to "Дотик",
        "fire" to "Вогонь", "frost" to "Мороз", "wind" to "Вітер", "light" to "Світло", "stone" to "Камінь", "lightning" to "Блискавка", "life" to "Життя",
        "smoulder" to "Тління", "thirst" to "Спрага", "pull" to "Тяга", "dark" to "Пітьма", "lift" to "Легкість", "hush" to "Тиша", "wither" to "В'янення",
        "steam" to "Пара", "whirl" to "Вихор", "ember" to "Жар", "blizzard" to "Хуртовина", "crystal" to "Кришталь", "storm" to "Гроза", "roots" to "Коріння", "dawn" to "Світанок",
        "echo" to "Луна", "leap" to "Стрибок", "split" to "Розщеплення", "return" to "Повернення", "quiet" to "Тихий хід", "invert" to "Вивертання",
        "struck" to "Коли влучить", "later" to "Згодом", "hurt" to "Коли вдарять", "click" to "За клацанням",
        "cut_swift" to "Грань швидкості", "cut_wide" to "Грань розмаху", "cut_quiet" to "Грань тиші",
    )

    private const val KNEE = 2
    private val MIDDLE = Vector3f(0f, 2.12f, -0.3f)
    private val BOOK = Vector3f(0f, 1.2f, 0.05f)
    private val STAGE = Vector3f(0f, 1.3f, 0.06f)
    private val WARM = LightCoordsUtil.pack(9, 0)
    /** An empty form is its own light, whatever it is made of. */
    private val BARE = LightCoordsUtil.pack(14, 0)
    private val SHINING = setOf(Essence.FIRE, Essence.LIGHT, Essence.LIGHTNING, Essence.WHIRL, Essence.EMBER, Essence.STORM, Essence.DAWN, Essence.CRYSTAL)
    private const val TILT = 20f
    private const val HOME = 0.32f
    private const val RING = 0.24f
    private const val SET = 0.6f
    /** One of two frames is so big, and stands so far from the middle. */
    private const val PAIR = 0.44f
    private const val BESIDE = 0.4f
    private const val FIRST = 10
    private const val READY = 34
    private const val SHUTTING = 34

    /** A place on the arc round the stand, [degrees] anticlockwise from the reader's right; its ends come towards the reader. */
    private fun arc(degrees: Float, far: Float): Vector3f {
        val a = Math.toRadians(degrees.toDouble()).toFloat()
        return Vector3f(MIDDLE.x + cos(a) * 1.12f * far, MIDDLE.y + sin(a) * 0.98f * far - 0.08f, MIDDLE.z + 0.42f * far)
    }
}
