package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.vertex.PoseStack
import com.mojang.math.Axis
import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.client.render.arts.Painter
import me.vangoo.mysteries.client.render.arts.chance
import me.vangoo.mysteries.net.payload.TyrantShape
import me.vangoo.mysteries.net.payload.TyrantShape.Bolt
import me.vangoo.mysteries.pathways.tyrant.Charge
import me.vangoo.mysteries.pathways.tyrant.Thunder
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.model.Model
import net.minecraft.client.model.geom.ModelPart
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.AbstractClientPlayer
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FormattedText
import net.minecraft.network.chat.Style
import net.minecraft.util.FormattedCharSequence
import net.minecraft.util.LightCoordsUtil
import net.minecraft.util.Mth
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.ClipContext
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.CollisionContext
import org.joml.Matrix4f
import org.joml.Vector3f
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The lightning of an Ocean Songster ([Thunder]) from the first hair that rises to the scorched spot: a cloud draws together over
 * the one it is meant for, the leader feels its way down and a thread goes up to meet it, the pillar burns, and what it was goes
 * on from body to body and out over the ground. Also lightning kept in a hand, laid into an arrow, or sent with words.
 */
object Thunders {

    private class Called(val told: Bolt, val sky: Vec3, val open: Double, var head: Vec3, val floor: Tides.Ground) {
        var age = told.age
        var struck = -1
        /** Where it went after all. */
        var end: Vec3? = null
    }

    private class Spread(val told: TyrantShape.Discharge, val floor: Tides.Ground) { var age = 0; val small get() = told.id == 0 }
    private class Line(val told: TyrantShape.Shaft, val from: Vec3) { var age = 0; val sky = from.lerp(told.to, 0.12).add(-2.0, 15.0, 1.5) }
    private class Glyph(val seq: FormattedCharSequence, val x: Float, val y: Float)
    private class Words(val at: Vec3, val yaw: Float, val glyphs: List<Glyph>, val high: Float) { var age = 0 }

    private val calls = ArrayList<Called>()
    private val spreads = ArrayList<Spread>()
    private val lines = ArrayList<Line>()
    private val words = ArrayList<Words>()

    /** How much lightning each body keeps in its hand, and how far a bow with it is drawn, 0 → 1. */
    private val charges = HashMap<Int, FloatArray>()

    /** Ticks since each body was struck. */
    private val struck = HashMap<Int, Int>()

    fun accept(payload: Bolt) {
        val level = Minecraft.getInstance().level ?: return
        val mark = level.getEntity(payload.mark)
        val head = mark?.let { it.position().add(0.0, it.bbHeight.toDouble(), 0.0) } ?: payload.at
        // Under a roof the cloud gathers beneath it.
        val roof = level.clip(ClipContext(head.add(0.0, 0.1, 0.0), head.add(0.0, HIGH, 0.0), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()))
        val open = if (roof.type == HitResult.Type.MISS) HIGH else (roof.location.y - head.y - 0.5).coerceAtLeast(0.6)
        calls += Called(payload, head.add((payload.seed and 3) - 1.5, open, (payload.seed shr 2 and 3) - 1.5), open, head, Tides.Ground(level, payload.at.y))
    }

    fun accept(payload: TyrantShape.Discharge) {
        val level = Minecraft.getInstance().level ?: return
        calls.lastOrNull { it.told.id == payload.id }?.let { it.struck = it.age; it.end = payload.at; if (it.age < Bolt.STRIKES) it.age = Bolt.STRIKES }
        spreads += Spread(payload, Tides.Ground(level, payload.at.y))
        for (k in payload.struck.indices step 2) struck[payload.struck[k + 1]] = 0
        // The whole sky answers it, for whoever has not turned that off.
        if (payload.id != 0 && !Minecraft.getInstance().options.hideLightningFlash().get()) level.setSkyFlashTime(2)
    }

    fun accept(payload: TyrantShape.Shaft) {
        val body = Minecraft.getInstance().level?.getEntity(payload.body)
        // Out of one's own bow it leaves beside the eye, not out of it.
        val way = payload.to.subtract(payload.from).normalize()
        val from = if (body != null && Whips.firstPerson(body)) payload.from.add(way.scale(1.3)).add(way.cross(Vec3(0.0, 1.0, 0.0)).normalize().scale(0.35)).add(0.0, -0.3, 0.0) else payload.from
        lines += Line(payload, from)
    }

    fun accept(payload: TyrantShape.Herald) {
        val client = Minecraft.getInstance()
        val eye = client.player?.eyePosition ?: return
        val font = client.font
        val said = if (payload.text.isBlank()) "${payload.from} кличе вас" else "${payload.from}:\n${payload.text}"
        val rows = said.split('\n').flatMap { font.splitter.splitLines(FormattedText.of(it), WIDE, Style.EMPTY) }
        val glyphs = rows.flatMapIndexed { row, line ->
            val text = line.string
            var x = -font.width(text) / 2f
            text.map { c -> Glyph(Component.literal(c.toString()).visualOrderText, x, row * 10f).also { x += font.width(c.toString()) } }.filter { it.seq !== FormattedCharSequence.EMPTY }
        }
        val off = eye.subtract(payload.at)
        words += Words(payload.at, Math.toDegrees(Mth.atan2(off.x, off.z)).toFloat(), glyphs, rows.size * 10f)
    }

    fun clear() {
        calls.clear(); spreads.clear(); lines.clear(); words.clear(); charges.clear(); struck.clear()
    }

    fun tick() {
        val level = Minecraft.getInstance().level ?: return clear()
        for (call in calls) {
            call.age++
            // It follows whoever it is meant for, until it has them.
            if (call.age < Bolt.STRIKES) level.getEntity(call.told.mark)?.let { mark ->
                val head = mark.position().add(0.0, mark.bbHeight.toDouble(), 0.0)
                if (call.age <= Bolt.THREAD || head.distanceTo(call.head) < 3) call.head = head
            }
        }
        calls.removeIf { it.age > Bolt.STRIKES + LINGERS }
        spreads.removeIf { ++it.age > if (it.small) 14 else SCORCHED }
        lines.removeIf { ++it.age > TyrantShape.Shaft.FALLS + 16 }
        words.removeIf { ++it.age > TyrantShape.Herald.TICKS }
        struck.entries.removeIf { it.setValue(it.value + 1); it.value > SPARKS }
        for (player in level.players()) {
            val into = Charge.of(player)
            if (into == null && player.id !in charges) continue
            val mine = charges.getOrPut(player.id) { FloatArray(2) }
            mine[0] = (mine[0] + if (into != null) 0.12f else -0.2f).coerceIn(0f, 1f)
            mine[1] = (mine[1] + if (into == Charge.Into.BOW && player.isUsingItem) 0.06f else -0.08f).coerceIn(0f, 1f)
        }
        charges.entries.removeIf { (id, much) -> much[0] <= 0f && much[1] <= 0f || level.getEntity(id) == null }
    }

    // ── The bodies ───────────────────────────────────────────────────────────

    /** [up]: the arm that calls it; [hair]: how much of it stands on end; [numb]: how hard the limbs are thrown about. */
    private class Shown(val up: Float, val hair: Float, val numb: Float, val time: Float, val left: Boolean)

    private val SHOWN: RenderStateDataKey<Shown> = RenderStateDataKey.create { "mysteries_above:thunder" }

    private fun up(body: Int, partial: Float): Float {
        val age = ((calls.lastOrNull { it.told.body == body } ?: return 0f).age + partial).toDouble()
        return (ease(age / 6) * (1 - ease((age - Bolt.STRIKES) / 5))).toFloat()
    }

    private fun hair(body: Int, partial: Float): Float {
        val call = calls.lastOrNull { (it.told.body == body || it.told.mark == body) && it.age <= Bolt.STRIKES + 4 }
        val own = call?.let { val age = (it.age + partial).toDouble(); ease(age / 6) * (1 - ease((age - Bolt.STRIKES) / 4)) } ?: 0.0
        return maxOf(own.toFloat(), charges[body]?.get(1) ?: 0f)
    }

    private fun numb(body: Int, partial: Float): Float = struck[body]?.let { (1 - ease((it + partial - 8.0) / 14)).toFloat() } ?: 0f

    @JvmStatic
    fun extract(entity: LivingEntity, state: LivingEntityRenderState, partial: Float) {
        val shown = Shown(up(entity.id, partial), hair(entity.id, partial), numb(entity.id, partial), state.ageInTicks, entity.mainArm == HumanoidArm.LEFT)
        state.setData(SHOWN, shown.takeIf { it.up > 0f || it.hair > 0f || it.numb > 0f })
    }

    internal fun bend(model: Model<*>, state: Any?) {
        val how = (state as? LivingEntityRenderState)?.getData(SHOWN) ?: return
        val root = model.root()
        fun part(name: String, act: (ModelPart) -> Unit) { if (root.hasChild(name)) act(root.getChild(name)) }
        part(if (how.left) "left_arm" else "right_arm") {
            it.xRot = Mth.lerp(how.up, it.xRot, -2.75f)
            it.yRot = Mth.lerp(how.up, it.yRot, 0f)
            it.zRot = Mth.lerp(how.up, it.zRot, if (how.left) 0.15f else -0.15f)
        }
        part("head") { head ->
            head.xRot = head.xRot - 0.45f * how.up
            if (head.hasChild("hat")) head.getChild("hat").let { it.yScale *= 1 + 0.16f * how.hair; it.xScale *= 1 + 0.05f * how.hair; it.zScale *= 1 + 0.05f * how.hair }
        }
        if (how.numb <= 0f) return
        for ((k, name) in LIMBS.withIndex()) part(name) {
            it.xRot += 0.3f * how.numb * sin(how.time * 3.1f + k * 1.7f)
            it.zRot += (0.16f * sin(how.time * 3.7f + k * 2.3f) + if (name == "right_arm") 0.3f else if (name == "left_arm") -0.3f else 0f) * how.numb
        }
    }

    /** One's own hand goes up to the sky. */
    @JvmStatic
    fun raise(poses: PoseStack) {
        val client = Minecraft.getInstance()
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        val up = up(client.player?.id ?: return, partial)
        poses.translate(0.0, 0.24 * up, 0.04 * up)
        poses.mulPose(Axis.XP.rotationDegrees(14 * up))
    }

    /** Sparks on one's own bare arm: of what is kept in it, and of what has struck one. */
    @JvmStatic
    fun hand(pose: PoseStack, collector: SubmitNodeCollector, light: Int, arm: ModelPart) {
        val player = Minecraft.getInstance().player ?: return
        val main = (arm.x < 0) == (player.mainArm == HumanoidArm.RIGHT)
        val much = maxOf(numb(player.id, 0f), if (main) charges[player.id]?.get(0) ?: 0f else 0f)
        if (much <= 0f) return
        pose.pushPose()
        arm.translateAndRotate(pose)
        val round = Rages.onArm(player, arm.x < 0)
        sparks(pose, collector, player, much, 9, 0.08) { q, a -> round(0.5 + 0.5 * q, a, 1.2) }
        pose.popPose()
    }

    /** And along a [thing] held in it. */
    @JvmStatic
    fun grip(pose: PoseStack, collector: SubmitNodeCollector, light: Int, player: AbstractClientPlayer, thing: ItemStack) {
        val mine = charges[player.id] ?: return
        val round = Rages.onThing(thing)
        sparks(pose, collector, player, mine[0], (11 + 5 * mine[1]).toInt(), 0.07) { q, a -> round(0.2 + 0.8 * q, a, 1.6) }
    }

    private fun sparks(pose: PoseStack, collector: SubmitNodeCollector, player: AbstractClientPlayer, much: Float, many: Int, thick: Double, at: (Double, Double) -> Vec3) {
        val age = player.tickCount + Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false).toDouble()
        val eye = Matrix4f(pose.last().pose()).invert().transformPosition(Vector3f())
        val from = Vec3(eye.x.toDouble(), eye.y.toDouble(), eye.z.toDouble())
        val bolts = Bolts()
        for (i in 0 until many) {
            val clock = age / 2.4 + chance(i, 5, 1)
            val beat = clock.toInt()
            if (chance(i, beat, 6) > 0.7) continue
            val q = chance(i, beat, 2) * 0.75
            val a = 2 * PI * chance(i, beat, 3)
            val to = q + 0.12 + 0.2 * chance(i, beat, 4)
            // Along the skin, never through it: over a few places on the way.
            // A little nearer to the eye than the skin is, or half of it is under that.
            val points = List(4) { k -> at(q + (to - q) * k / 3, a + 0.45 * k * if (i % 2 == 0) 1 else -1).lerp(from, 0.04) }
            for ((p, n) in points.zipWithNext()) bolts.spark(p, n, beat * 41L + i, much * (1 - 0.6 * (clock - beat)).toFloat(), thick, 0.2, 0.02)
        }
        pose.pushPose()
        pose.translate(from.x, from.y, from.z)
        bolts.submit(pose, collector, from)
        pose.popPose()
    }

    // ── Drawing ──────────────────────────────────────────────────────────────

    fun submit(context: LevelRenderContext) {
        if (calls.isEmpty() && spreads.isEmpty() && lines.isEmpty() && words.isEmpty() && charges.isEmpty() && struck.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        val bolts = Bolts()
        for (call in calls) call(context, level, bolts, call, call.age + partial.toDouble(), partial)
        for (spread in spreads) spread(context, level, bolts, spread, spread.age + partial.toDouble(), partial)
        for (line in lines) line(context, bolts, line, line.age + partial.toDouble())
        for (word in words) write(context, bolts, word, word.age + partial)
        for ((id, since) in struck) {
            val body = level.getEntity(id) ?: continue
            if (Whips.firstPerson(body)) continue
            val much = 1 - ease((since + partial) / SPARKS.toDouble())
            // On metal it burns out last.
            val clad = body is LivingEntity && Thunder.conducts(body)
            bolts.crawl(body.getPosition(partial), body.bbWidth + 0.1, body.bbHeight.toDouble(), (if (clad) 9 else 5) * much * (0.5 + body.bbWidth), id, since + partial.toDouble(), much.toFloat().coerceAtLeast(0.35f), 0.28)
        }
        for ((id, mine) in charges) {
            val body = level.getEntity(id) ?: continue
            val age = body.tickCount + partial.toDouble()
            val at = body.getPosition(partial)
            // The sky darkens over a drawn bow.
            if (mine[1] > 0f) cloud(context, at.add(0.0, 11.0, 0.0), 4.5, mine[1].toDouble(), age, id, 0.35 * mine[1])
            if (Whips.firstPerson(body)) continue
            val fist = Whips.grip(body, partial)
            bolts.crawl(fist.add(0.0, -0.22, 0.0), 0.34, 0.5, 5.0 * mine[0], id, age, mine[0], 0.24)
            if (mine[1] > 0.1f) bolts.spark(at.add(0.0, body.bbHeight.toDouble(), 0.0), fist, (age / 2).toLong() + id, mine[1], 0.3)
        }
        bolts.submit(context)
    }

    private fun call(context: LevelRenderContext, level: ClientLevel, bolts: Bolts, call: Called, age: Double, partial: Float) {
        val since = age - Bolt.STRIKES
        val there = ease(age / 9) * (1 - ease((since - 18) / (LINGERS - 20)))
        val lit = if (since < 0) 0.4 * ease((age - 5) / 8) else (1 - ease(since / 12)) * (0.6 + 0.4 * chance(age.toInt(), 3, 3))
        val wide = (1.4 + call.open * 0.22).coerceAtMost(5.0)
        cloud(context, call.sky.add(0.0, 0.35, 0.0), wide, there, age, call.told.seed, lit)
        val head = call.end ?: level.getEntity(call.told.mark)?.takeIf { it.position().distanceTo(call.head) < 4 }?.getPosition(partial)?.add(0.0, call.head.y - (level.getEntity(call.told.mark)?.y ?: 0.0), 0.0) ?: call.head
        // Its shade lies on the ground under it before there is anything else.
        stain(context, level, call.told.at, 3.2, 0x05070C, call.floor) { q, _, _ -> (0.34 * there * (1 - ease(since / 10)) * (1 - ease(q))).toFloat() }
        if (since < 14) bolts.strike(call.sky, head, call.told.seed.toLong(), age - (Bolt.STRIKES - Bolts.STRIKE))
        if (since >= 0) return
        level.getEntity(call.told.body)?.let { by ->
            // Whoever calls it has it on them first.
            val own = Whips.firstPerson(by)
            val palm = by.getPosition(partial).add(0.0, by.bbHeight * 1.18, 0.0)
            val much = ease(age / 5) * (1 - ease((age - 10) / 4))
            if (!own) bolts.crawl(by.getPosition(partial).add(0.0, by.bbHeight * 0.6, 0.0), 0.75, by.bbHeight * 0.65, 6 * much, by.id, age, much.toFloat(), 0.22)
            if (!own && much > 0.2) bolts.spark(palm, palm.add(0.25 * sin(age), 0.7 + 0.5 * much, 0.25 * cos(age * 1.3)), (age / 1.5).toLong(), much.toFloat() * 0.8f, 0.3)
        }
        val mark = level.getEntity(call.told.mark) ?: return
        if (Whips.firstPerson(mark)) return
        val drawn = ease((age - 5) / 7)
        val foot = mark.getPosition(partial)
        // The hair, thread by thread, and one of them longest.
        for (k in 0 until 6) {
            val a = k * PI / 3 + age * 0.1
            val root = Vec3(head.x + cos(a) * mark.bbWidth * 0.3, foot.y + mark.bbHeight, head.z + sin(a) * mark.bbWidth * 0.3)
            bolts.spark(root, root.add(cos(a) * 0.08, (0.12 + 0.4 * chance(k, call.told.seed, 1)) * drawn, sin(a) * 0.08), (age / 1.6).toLong() + k, drawn.toFloat() * 0.7f, 0.16)
        }
        if (mark is LivingEntity && Thunder.conducts(mark)) bolts.crawl(foot, mark.bbWidth + 0.08, mark.bbHeight.toDouble(), 6 * drawn, mark.id, age, drawn.toFloat(), 0.2)
    }

    private fun spread(context: LevelRenderContext, level: ClientLevel, bolts: Bolts, spread: Spread, age: Double, partial: Float) {
        val told = spread.told
        val foot = Vec3(told.at.x, spread.floor.at(told.at.x, told.at.z), told.at.z)
        val ids = told.struck
        val much = 1 - ease((age - 4) / 6)
        if (much > 0.02) for (k in ids.indices step 2) {
            if (ids[k] == Bolt.NOBODY) continue
            val (from, to) = (level.getEntity(ids[k]) ?: continue) to (level.getEntity(ids[k + 1]) ?: continue)
            fun heart(it: Entity) = it.getPosition(partial).add(0.0, it.bbHeight * 0.6, 0.0)
            val beat = (age / 1.7).toLong() * 53 + k
            bolts.spark(heart(from), heart(to), beat, much.toFloat(), 0.75 * much + 0.25, 0.13)
            bolts.spark(heart(from), heart(to), beat + 7, much.toFloat() * 0.6f, 0.3, 0.2)
        }
        if (spread.small) return bolts.snakes(foot, 1.6, 3, told.at.hashCode() and 255, age, spread.floor::at)
        bolts.snakes(foot, told.reach.toDouble(), 9, told.id, age, spread.floor::at)
        // The ground is burnt where it went in: hot in its cracks at first.
        val left = 1 - ease((age - SCORCHED * 0.6) / (SCORCHED * 0.4))
        stain(context, level, foot, 1.7, 0x0B0908, spread.floor) { q, i, k -> ((1.15 - q - 0.5 * chance(i, k, told.id)).coerceIn(0.0, 0.8) * ease(age / 2) * left).toFloat() }
        val hot = 1 - ease((age - 3) / 26)
        if (hot > 0.02) stain(context, level, foot, 1.3, 0xCFE4FF, spread.floor, glow = true) { q, i, k -> (if (chance(i, k, told.id + 1) > 0.72 + 0.2 * q) hot * (1 - q) else 0.0).toFloat() }
        if (age < 40) {
            val camera = context.levelState().cameraRenderState.pos
            val painter = Painter(context.poseStack(), context.submitNodeCollector(), Waters.lit(level, foot.add(0.0, 0.6, 0.0)))
            for (i in 0 until 7) {
                val t = ((age - 2 - 9 * chance(i, told.id, 4)) / 26).coerceIn(0.0, 1.0)
                if (t <= 0.0 || t >= 1.0) continue
                val a = 2 * PI * chance(i, told.id, 5)
                val p = foot.add(cos(a) * (0.4 + 0.5 * t), 0.15 + 1.5 * t, sin(a) * (0.4 + 0.5 * t)).subtract(camera)
                painter.billow(Vector3f(p.x.toFloat(), p.y.toFloat(), p.z.toFloat()), (0.22 + 0.35 * t).toFloat(), 0x8D949C, i, (0.4 * sin(PI * t)).toFloat())
            }
            painter.submit()
        }
    }

    /** It is an arrow for a moment yet; then it is lightning, all the way at once. */
    private fun line(context: LevelRenderContext, bolts: Bolts, line: Line, age: Double) {
        val told = line.told
        val since = age - TyrantShape.Shaft.FALLS
        cloud(context, line.sky, 3.6, ease((age + 5) / 6) * (1 - ease((since - 4) / 10)), age, told.seed, 1 - ease(since / 8))
        val way = told.to.subtract(line.from)
        val meet = line.from.add(way.normalize().scale(minOf(way.length(), 5.0)))
        if (since < 11) bolts.strike(line.sky, meet, told.seed.toLong(), age + Bolts.STRIKE - TyrantShape.Shaft.FALLS)
        if (since < 0) return
        val burn = 1 - ease((since - 1) / 11)
        bolts.line(line.from, told.to, told.seed, since, burn.toFloat(), 0.4 + 0.9 * (1 - ease(since / 5)))
        // Twigs of it stand off all along.
        val n = (way.length() / 2.2).toInt()
        for (i in 0 until n) {
            val p = line.from.add(way.scale((i + chance(i, told.seed, 6)) / n.toDouble()))
            val a = 2 * PI * chance(i, told.seed, 7)
            val far = (0.5 + 0.9 * chance(i, told.seed, 8)) * ease(since / 3)
            bolts.spark(p, p.add(way.normalize().scale(0.9)).add(cos(a) * far, sin(a) * far, sin(a * 2) * far * 0.6), (age / 2).toLong() * 17 + i, (burn * 0.8).toFloat(), 0.3)
        }
    }

    /** Letter by letter sparks come up out of the ground and stay in the air as writing, and at the end fall down again. */
    private fun write(context: LevelRenderContext, bolts: Bolts, word: Words, age: Float) {
        val camera = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        val turn = Math.toRadians(word.yaw.toDouble())
        val right = Vec3(cos(turn), 0.0, -sin(turn))
        val top = word.at.add(0.0, 1.55 + word.high * TEXT / 2, 0.0)
        val pace = minOf(0.9f, 38f / word.glyphs.size.coerceAtLeast(1))
        fun place(g: Glyph) = top.add(right.scale((g.x + 3.0) * TEXT)).add(0.0, -(g.y + 4.0) * TEXT, 0.0)
        for ((i, g) in word.glyphs.withIndex()) {
            val since = age - 4 - i * pace
            if (since < 0) continue
            val at = place(g)
            val ends = age - (TyrantShape.Herald.TICKS - 26) - 12 * chance(i, 3, 3)
            if (since < 4) bolts.spark(word.at.add(right.scale(0.3 * (chance(i, 1, 1) - 0.5))), at, (age / 1.2).toLong() + i, 1 - since / 5, 0.24)
            val alpha = ease(since / 3.0).toFloat() * (1 - ease(ends / 6.0)).toFloat()
            if (ends > 0 && ends < 14) {
                val low = at.add(0.0, -0.012 * ends * ends, 0.0)
                bolts.spark(low, low.add(0.05 * sin(i * 3.0), -0.12, 0.05 * cos(i * 3.0)), i.toLong(), (1 - ends / 14), 0.12)
            }
            if (alpha < 0.08f) continue
            // White as it is struck, then silver, and never quite still. A pack dims letters by a half.
            val heat = 1 - ease((since - 2) / 12.0)
            val flick = 0.82f + 0.18f * chance(i, (age / 2).toInt(), 9)
            val color = argbOf(blend(if (ShaderPacks.inUse) 0xEAF4FF else 0xB8DAFF, 0xFFFFFF, maxOf(heat.toFloat(), (flick - 0.82f) * 4)), alpha * flick)
            poses.pushPose()
            poses.translate(top.x - camera.x, top.y - camera.y, top.z - camera.z)
            poses.mulPose(Axis.YP.rotationDegrees(word.yaw))
            poses.scale(TEXT.toFloat(), -TEXT.toFloat(), TEXT.toFloat())
            val shake = 0.35f * (chance(i, age.toInt(), 5) - 0.5f)
            context.submitNodeCollector().submitText(poses, g.x + shake, g.y + shake, g.seq, false, Font.DisplayMode.POLYGON_OFFSET, LightCoordsUtil.FULL_BRIGHT, color, 0, argbOf(0x0C2246, alpha))
            poses.popPose()
            // What it is made of still leaps from one letter to the next.
            if (chance(i, (age / 3).toInt(), 11) > 0.86f && i + 1 < word.glyphs.size && word.glyphs[i + 1].y == g.y && ends < 0) bolts.spark(at.add(0.0, 0.06, 0.0), place(word.glyphs[i + 1]).add(0.0, -0.05, 0.0), (age / 3).toLong() + i, 0.8f, 0.12, 0.3, 0.05)
        }
    }

    // ── What storms are made of ──────────────────────────────────────────────

    /** A thundercloud [wide] blocks to each side of [at]: it draws together from afar, and light goes about in it ([lit]). */
    internal fun cloud(context: LevelRenderContext, at: Vec3, wide: Double, there: Double, age: Double, seed: Int, lit: Double) {
        if (there <= 0.02) return
        val camera = context.levelState().cameraRenderState.pos
        val painter = Painter(context.poseStack(), context.submitNodeCollector(), LightCoordsUtil.FULL_BRIGHT)
        val many = (wide * wide * 2.2).toInt().coerceIn(14, 74)
        val day = Minecraft.getInstance().level?.let { it.getMaxLocalRawBrightness(net.minecraft.core.BlockPos.containing(at)) / 15f } ?: 1f
        for (i in 0 until many) {
            val come = ease(there * 1.7 - 0.7 * chance(i, seed, 1))
            if (come <= 0.02) continue
            val share = sqrt((i + 0.5) / many)
            val a = i * 2.39996 + age * 0.006 * (1.4 - share)
            val r = wide * share * (1 + 1.1 * (1 - come))
            // Heaped in the middle, flat below.
            val high = wide * 0.42 * (1 - share * share) * chance(i, seed, 2) + 0.12 * sin(age * 0.05 + i)
            val p = at.add(cos(a) * r, high, sin(a) * r).subtract(camera)
            val size = (0.75 + 0.6 * chance(i, seed, 3)) * (1 - 0.35 * share) * (0.95 + wide * 0.21) * (0.4 + 0.6 * come)
            val glow = lit * (if (chance(i, (age / 2).toInt(), seed) > 0.62f) 1.0 else 0.25) * (1 - 0.5 * share)
            val base = blend(0x22262F, 0x4C5462, (0.65f * chance(i, seed, 4) + 0.35f * (high / wide).toFloat()).coerceIn(0f, 1f))
            painter.billow(Vector3f(p.x.toFloat(), p.y.toFloat(), p.z.toFloat()), size.toFloat(), blend(blend(0, base, 0.25f + 0.75f * day), 0xD5E4FF, glow.toFloat().coerceIn(0f, 1f)), i, (0.92 * come).toFloat())
        }
        painter.submit()
    }

    /** What lies on the ground round [at] in quarters of a block: [alpha] is asked how much of it, by how far out (0 → 1) and which square it is. */
    internal fun stain(context: LevelRenderContext, level: ClientLevel, at: Vec3, radius: Double, rgb: Int, ground: Tides.Ground, glow: Boolean = false, lift: Double = 0.013, alpha: (Double, Int, Int) -> Float) {
        val camera = context.levelState().cameraRenderState.pos
        val light = if (glow) LightCoordsUtil.FULL_BRIGHT else Waters.lit(level, at.add(0.0, 0.6, 0.0))
        val n = (radius * 4).toInt() + 1
        val (ci, ck) = Mth.floor(at.x * 4) to Mth.floor(at.z * 4)
        context.submitNodeCollector().order(-1).submitCustomGeometry(context.poseStack(), Waters.Stuff.film(Plaster.PLAIN)) { pose, buffer ->
            for (i in ci - n..ci + n) for (k in ck - n..ck + n) {
                val (x, z) = i / 4.0 to k / 4.0
                val q = sqrt((x + 0.125 - at.x) * (x + 0.125 - at.x) + (z + 0.125 - at.z) * (z + 0.125 - at.z)) / radius
                if (q >= 1) continue
                val much = alpha(q, i, k)
                if (much <= 0.02f) continue
                val y = ground.at(x + 0.125, z + 0.125)
                // There is no ground there, or a wall stands on it.
                if (y <= at.y - 0.99) continue
                fun put(dx: Double, dz: Double) = buffer.addVertex(pose, (x + dx - camera.x).toFloat(), (y + lift - camera.y).toFloat(), (z + dz - camera.z).toFloat()).setColor(argbOf(rgb, much)).setUv(0.5f, 0.5f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0f, 1f, 0f)
                put(0.0, 0.25); put(0.25, 0.25); put(0.25, 0.0); put(0.0, 0.0)
            }
        }
    }

    private val LIMBS = listOf("right_arm", "left_arm", "right_leg", "left_leg", "head")

    /** How high over a head the cloud stands. */
    private const val HIGH = 17.0
    private const val LINGERS = 66
    private const val SCORCHED = 260
    private const val SPARKS = 28

    /** A pixel of the writing in blocks, and how many go to a line. */
    private const val TEXT = 0.019
    private const val WIDE = 150
}
