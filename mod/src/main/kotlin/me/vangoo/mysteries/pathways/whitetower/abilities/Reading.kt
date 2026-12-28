package me.vangoo.mysteries.pathways.whitetower.abilities

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.effect.EyeGlow
import me.vangoo.mysteries.effect.Eyes
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.item.ModComponents
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.SanityThreatPayload
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.net.payload.TowerPayload.Fact
import me.vangoo.mysteries.net.payload.TowerPayload.Fact.Grip
import me.vangoo.mysteries.net.payload.TowerPayload.Reading.Companion.HANG
import me.vangoo.mysteries.net.payload.TowerPayload.Reading.Companion.HOME
import me.vangoo.mysteries.net.payload.TowerPayload.Reading.Companion.OPEN
import me.vangoo.mysteries.pathways.whitetower.Insight
import me.vangoo.mysteries.pathways.whitetower.Keepsakes
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Nature
import kotlinx.coroutines.isActive
import net.minecraft.core.Direction
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.AbstractCandleBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.entity.LecternBlockEntity
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * White Tower, Seq. 9 (Reader): **Reading** (plan, §7.1).
 *
 * A Reader does not look at a thing, they read it: under the gaze it comes apart into its pieces, and round them stands what
 * it is by **nature** ([Nature]): what it is made of, what it fears, what takes it. A state, blood or a mood, is the
 * Visionary's to see, not theirs.
 *
 * | ticks | what happens |
 * |---|---|
 * | 0 → [OPEN] | a rim of brass in the eyes; the thing pales and its pieces part. Looking away costs nothing |
 * | [OPEN] | it is read: the price is taken, what is safe to know goes on the shelf ([Library]) |
 * | → `hang` | the facts hang round the reader, wherever they go; the one looked at comes nearer |
 * | [HANG] | what is two Sequences above the reader has been looking back all this while; not to have looked away is to know it, and to pay for it |
 *
 * Only the reader sees any of it, but for the brass in their eyes.
 */
class Reading : ActiveAbility(IDENTITY) {

    override val displayName: Component = Component.literal("Читання")

    override val spiritualityCost: Int = 10

    override fun cooldownSeconds(sequence: Sequence): Int = 3

    override fun description(sequence: Sequence): Component = Component.literal(
        "Під вашим поглядом річ розходиться на частини й каже, чим вона є. Затримайте погляд на одній із них, і вона стане вам у пригоді.\n" +
            "▪ Істота: налякайте її тим, чого вона боїться, або здобудьте з неї саме те, що треба\n" +
            "▪ Потойбічний: оберіть його силу, і наступного разу вона вдарить по вас удвічі слабше\n" +
            "▪ Предмет: розберіть на матеріали, перенесіть чари в чисту книгу чи зламайте прокляття\n" +
            "▪ Блок: ламайте такі самі голою рукою або візьміть один цілим\n" +
            "▪ Вівтар: який це обряд і чого бракує\n" +
            "▪ Трактат, Характеристика чи зілля поповнюють Бібліотеку\n" +
            "▪ Присядьте, щоб прочитати річ у власній руці: стане видно скрині, де ви бачили таку саму\n" +
            "▪ Знання, набагато вище за вас, дивиться у відповідь. Відведіть очі, якщо не готові заплатити глуздом",
    )

    /** What is read and where its row hangs; [body] is who the figure stands by, if anyone. */
    private class Target(val name: String, val answer: Nature.Answer, val at: Vec3, val stack: ItemStack = ItemStack.EMPTY, val block: Int = 0, val body: Entity? = null, val own: Boolean = false) {
        /** Only what is one's own, or nobody's, can be made use of; a thing in another's hand or in a frame is only read. */
        val facts: List<Fact> = if (stack.isEmpty || own || body is ItemEntity) answer.facts else answer.facts.map { it.copy(grip = Grip.NONE) }
    }

    override fun cast(context: CastContext): AbilityOutcome {
        val target = target(context) ?: return AbilityOutcome.failed("Тут немає чого читати")
        val answer = target.answer
        val gap = answer.level?.let { context.sequence.level - it } ?: 0
        val shelf = Library.of(context.caster)
        val danger = gap >= ABOVE && answer.knowledge.any { (power, degree) -> shelf[power]?.let { it < degree } ?: true }
        // A living body does not explain its powers; only one so far above cannot be looked into without them coming out.
        val learns = danger || target.body !is LivingEntity || !target.stack.isEmpty
        val shown = TowerPayload.Reading(target.body?.id ?: NOBODY, target.at, target.stack, target.block, target.facts, danger)
        val pending = context.cast
        val body = target.body

        choices.remove(context.caster.uuid)
        // Of a reading this one takes the place of.
        SanityThreatPayload.lift(context.caster)
        context.session {
            var whole = false
            var settled = false
            // Taken in and paid for, once: at the end of the hang, or the moment the reader makes use of anything.
            fun settle(reader: ServerPlayer) {
                if (settled || !danger && !learns) return
                settled = true
                if (danger) SanityThreatPayload.lift(reader)
                take(reader, answer)
                if (danger) beyonder?.increaseSanityLoss(PRICE * gap)
                AbilityServices.statePump.markDirty(reader.uuid)
            }
            try {
                owner?.let { Eyes.light(it, EyeGlow.TOWER) }
                val last = shown.hang + HOME
                for (tick in 1..last + LINGER) {
                    waitTicks(1)
                    val reader = owner ?: return@session
                    val at = if (body != null && target.stack.isEmpty) body.boundingBox.center else target.at
                    val gone = body != null && (body.isRemoved || body.level() !== reader.level())
                    val watched = tick < OPEN || danger && tick < HANG
                    if (watched && (gone || !faces(reader, at, if (tick < OPEN) LEAVES else AVERTED))) return@session
                    if (tick == OPEN) {
                        pending.complete()
                        Library.quench(reader, listOf(target.name))
                        // Until the end of it one can still look away.
                        if (danger) SanityThreatPayload.over(reader, PRICE * gap, ticks = HANG - OPEN) else settle(reader)
                        if (target.own) recall(reader, target.stack)
                    }
                    if (tick == HANG && danger) settle(reader)
                    if (tick == last) {
                        Eyes.dim(reader)
                        whole = true
                    }
                    val index = choices.remove(reader.uuid)?.takeIf { tick >= OPEN } ?: continue
                    val fact = target.facts.getOrNull(index)?.takeIf { it.grip != Grip.NONE } ?: continue
                    val done = !gone && Insight.use(reader, fact, Insight.Subject(target.stack, target.block, target.own, body))
                    ModChannels.TOWER.sendTo(listOf(reader), TowerPayload.Chosen(index, done))
                    if (done) {
                        settle(reader)
                        whole = true
                        waitTicks(USED)
                        return@session
                    }
                }
                whole = true
            } finally {
                // A session cut short by the next reading ends a tick into it: the eyes and the row are the next one's already.
                val replaced = !isActive && AbilityServices.scheduling.sessionOf(ownerId, IDENTITY) != null
                if (!replaced) owner?.let {
                    Eyes.dim(it)
                    if (danger) SanityThreatPayload.lift(it)
                    if (!whole) ModChannels.TOWER.sendTo(listOf(it), TowerPayload.Shut)
                }
            }
        }
        // The client itself sends home whatever was open before.
        ModChannels.TOWER.sendTo(listOf(context.caster), shown)
        return AbilityOutcome.Awaiting()
    }

    private fun take(reader: ServerPlayer, answer: Nature.Answer) {
        // The signs in the row take on colour by themselves, once the shelf has them.
        if (Library.learn(reader, answer.knowledge).isNotEmpty()) privateSound(reader, reader.eyePosition, ModSounds.BRASS_TOLL, 0.7f, 1f)
    }

    /** The chests one remembers a thing like [stack] in. */
    private fun recall(reader: ServerPlayer, stack: ItemStack) {
        val chests = Keepsakes.of(reader, stack.item)
        if (chests.isNotEmpty()) ModChannels.TOWER.sendTo(listOf(reader), TowerPayload.Found(stack.copyWithCount(1), chests))
    }

    private fun faces(reader: ServerPlayer, at: Vec3, leaves: Double): Boolean {
        val to = at.subtract(reader.eyePosition)
        return to.length() < RANGE * 1.6 && (to.length() < 0.7 || to.normalize().dot(reader.getViewVector(1f)) > leaves)
    }

    // ── What is looked at ───────────────────────────────────────────────────

    private fun target(context: CastContext): Target? {
        val caster = context.caster
        val held = caster.mainHandItem
        // Before a wall it is held up nearer, or it would open inside the stone.
        val open = caster.eyePosition.add(context.look.scale((caster.pick(BEFORE + ROOM, 1f, false).location.distanceTo(caster.eyePosition) - ROOM).coerceAtLeast(0.6)))
        if (!held.isEmpty && (caster.isShiftKeyDown || held.has(ModComponents.TREATISE))) return thing(context, held, open, own = true)

        lying(caster)?.let { found ->
            val stack = if (found is ItemEntity) found.item else (found as ItemFrame).item
            return thing(context, stack, found.boundingBox.center.add(if (found is ItemEntity) Vec3(0.0, 0.75, 0.0) else found.lookAngle.scale(0.7)), found)
        }
        context.targeting.lookingAt(RANGE)?.let { body ->
            if (!body.mainHandItem.isEmpty && atHand(caster, body)) return thing(context, body.mainHandItem, handOf(body).lerp(caster.eyePosition, 0.25), body)
            return Target(Library.nameOf(body), Nature.of(body, caster), body.boundingBox.center, body = body)
        }
        val hit = (caster.pick(RANGE, 1f, false) as? BlockHitResult)?.takeIf { it.type == HitResult.Type.BLOCK }
            ?: return if (held.isEmpty) null else thing(context, held, open, own = true)
        val at = hit.blockPos
        val state = context.level.getBlockState(at)
        (context.level.getBlockEntity(at) as? LecternBlockEntity)?.book?.takeIf { it.has(ModComponents.TREATISE) }
            ?.let { return thing(context, it, Vec3.atCenterOf(at).add(0.0, 1.1, 0.0)) }
        val answer = (if (state.block is AbstractCandleBlock) Nature.altar(context.level, at, context.origin, context.sequence.level) else null) ?: Nature.of(state, at, context.level)
        // It is drawn out of the face looked at, into the room there, and up: its row must not sink into the floor.
        val out = if (hit.direction == Direction.DOWN) hit.direction.unitVec3.scale(1.1) else hit.direction.unitVec3.scale(if (hit.direction == Direction.UP) 1.15 else 1.0).add(0.0, if (hit.direction == Direction.UP) 0.0 else 0.5, 0.0)
        return Target("block/" + BuiltInRegistries.BLOCK.getKey(state.block), answer, Vec3.atCenterOf(at).add(out), block = Block.getId(state))
    }

    private fun thing(context: CastContext, stack: ItemStack, at: Vec3, body: Entity? = null, own: Boolean = false): Target =
        Target("item/" + BuiltInRegistries.ITEM.getKey(stack.item), Nature.of(stack, context.level), at, stack.copyWithCount(1), body = body, own = own)

    /** Something lying about or hung in a frame, nearest to the line of sight. */
    private fun lying(caster: ServerPlayer): Entity? {
        val eye = caster.eyePosition
        val look = caster.getViewVector(1f)
        return caster.level().getEntities(caster, caster.boundingBox.inflate(RANGE)) { it is ItemEntity || it is ItemFrame && !it.item.isEmpty }
            .filter { it.boundingBox.center.distanceTo(eye) < RANGE && caster.hasLineOfSight(it) }
            .map { it to it.boundingBox.center.add(0.0, 0.1, 0.0).subtract(eye) }
            .filter { (_, to) -> to.cross(look).length() < 0.4 && to.dot(look) > 0 }
            .minByOrNull { (_, to) -> to.cross(look).length() }?.first
    }

    private fun handOf(body: LivingEntity): Vec3 {
        val yaw = Math.toRadians(body.yBodyRot.toDouble())
        val ahead = Vec3(-sin(yaw), 0.0, cos(yaw))
        val aside = Vec3(-cos(yaw), 0.0, -sin(yaw))
        return body.position().add(0.0, body.bbHeight * 0.45, 0.0).add(ahead.scale(0.35 * body.bbWidth / 0.6)).add(aside.scale(0.38 * body.bbWidth / 0.6))
    }

    private fun atHand(caster: ServerPlayer, body: LivingEntity): Boolean {
        val to = handOf(body).subtract(caster.eyePosition)
        return to.cross(caster.getViewVector(1f)).length() < 0.24
    }

    companion object {
        /** What each reader's gaze has settled on, till the session of that reading comes round to it. */
        private val choices = HashMap<UUID, Int>()

        fun choose(reader: ServerPlayer, index: Int) {
            if (AbilityServices.scheduling.sessionOf(reader.uuid, IDENTITY) != null) choices[reader.uuid] = index
        }

        val IDENTITY: AbilityIdentity = AbilityIdentity.of("whitetower_reading")

        private const val RANGE = 8.0
        /** How far before the eyes a thing out of one's own hand is held up. */
        private const val BEFORE = 1.7
        /** What it needs behind it. */
        private const val ROOM = 0.35
        /** The cosine past which the eyes have left it. */
        private const val LEAVES = 0.8
        /** The same once the facts hang round the reader: to look at the outermost of them is not to look away. */
        private const val AVERTED = 0.68
        /** Knowledge so many Sequences above the reader looks back. */
        private const val ABOVE = 2
        /** Sanity, for every Sequence between. */
        private const val PRICE = 4
        /** A gaze that settled late may still be holding on when the rest has gone home: the longest grip. */
        private const val LINGER = 62
        /** The eyes stay lit a little longer than the use takes. */
        private const val USED = 16
        private const val NOBODY = -1
    }
}
