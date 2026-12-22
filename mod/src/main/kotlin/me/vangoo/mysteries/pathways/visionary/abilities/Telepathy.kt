package me.vangoo.mysteries.pathways.visionary.abilities

import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.RgbColor
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.ability.session
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.dreamBubble
import me.vangoo.mysteries.effect.mindDream
import me.vangoo.mysteries.effect.mindLens
import me.vangoo.mysteries.effect.mindRipple
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.effect.privateText
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.MiniaturePayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Mind
import me.vangoo.mysteries.pathways.visionary.Visionary
import me.vangoo.mysteries.ability.context.Beyonders
import me.vangoo.mysteries.pathways.visionary.Recollections
import me.vangoo.mysteries.pathways.visionary.Whereabouts
import me.vangoo.mysteries.pathways.visionary.gap
import me.vangoo.mysteries.pathways.visionary.glaze
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents
import net.minecraft.core.BlockPos
import net.minecraft.core.GlobalPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.memory.MemoryModuleType
import net.minecraft.world.entity.npc.villager.Villager
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.AbstractCandleBlock
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.cos
import kotlin.math.sin

/**
 * Visionary, Seq. 7 (Psychiatrist): **Telepathy** (Visionary plan, §6.8).
 *
 * Through a medium — a lit candle in the world near the target, and a pinch of glowstone dust spent — the Psychiatrist
 * puts someone into a partial trance and speaks straight with their heart and mind.
 *
 * 1. The candle's flame sways and grows; whoever watches it for two seconds is in a trance (held by [Restraints]).
 *    A villager simply yields.
 * 2. A player is asked, in words only they see, and crouching lets the Psychiatrist in. Not letting them in is a contest
 *    of Sequences: a mind at least as weak as the caster's loses it.
 * 3. Let in: for thirty seconds what either of them says in chat is heard by the other alone, as words over the
 *    speaker's head. And the caster goes down to the bottom of the target's dream: their sight greys into the Sea, and
 *    round the target three things of the dream come up for a few seconds, seen by the caster alone — a pale bed lying
 *    towards the real one, the thing they keep closest, a grave towards where they last died. All of it, and their
 *    pathway, fear and the day's steps, is kept in the caster's Memory (the book's «Пам'ять»).
 * 4. Kept out: one thing of the dream only, and the intrusion hurts the target.
 *
 * ## Talk goes through chat
 *
 * The line typed is the line thought: `ALLOW_CHAT_MESSAGE` refuses it to the room and hangs it over the speaker's head
 * for the partner alone ([privateText]) — the same hook a possession and a mask already say their lines through.
 */
class Telepathy : ActiveAbility(AbilityIdentity.of("visionary_telepathy")) {

    override val displayName: Component = Component.literal("Телепатія")

    override val spiritualityCost: Int = 60

    override fun cooldownSeconds(sequence: Sequence): Int =
        (BASE_COOLDOWN_SECONDS / SequenceScaler.calculateMultiplier(sequence.level, SequenceScaler.ScalingStrategy.MODERATE)).roundToInt()

    override fun description(sequence: Sequence): Component = Component.literal(
        "Через полум'я свічки вводить ціль у транс і говорить з її розумом. Біля цілі має горіти свічка, а у вас бути світлопил.\n" +
            "▪ Ціль дві секунди дивиться на вогонь і завмирає; гравець може впустити вас, присівши\n" +
            "▪ Впустила або слабша за вас: ${TALK_TICKS / TICKS_PER_SECOND} с ваш чат чує лише вона, " +
            "а ви бачите на дні її сну дім, найдорожчу річ і місце смерті\n" +
            "▪ Усе побачене лишається в книзі, у вкладці «Пам'ять»: дім і могила на карті, шлях цілі, її страх і куди вона ходила\n" +
            "▪ Сильніша й не впустила: ви бачите лише одне, а вона відчуває біль\n" +
            "▪ Дальність ${RANGE.toInt()} бл.",
    )

    override fun cast(context: CastContext): AbilityOutcome {
        val target = context.targeting.lookingAt(RANGE)?.takeIf { it is ServerPlayer || it is Villager }
            ?: return AbilityOutcome.failed("Під поглядом немає людини")
        val candle = candleNear(context.level, target) ?: return AbilityOutcome.failed("Біля цілі має горіти свічка")
        if (!context.caster.isCreative && context.caster.inventory.countItem(Items.GLOWSTONE_DUST) == 0) {
            return AbilityOutcome.failed("Потрібен світлопил")
        }
        val ticket = context.cast
        val beyonders = context.beyonders
        val messaging = context.messaging
        val scheduling = context.scheduling
        val level = context.level
        val flame = Vec3.atBottomCenterOf(candle).add(0.0, FLAME_HEIGHT, 0.0)

        context.session {
            try {
                // The flame sways and grows; whoever watches it long enough is taken by it.
                var watched = 0
                var age = 0
                while (watched < GAZE_TICKS) {
                    if (age >= FLAME_TICKS || !target.isAlive || !isCandleLit(level, candle)) {
                        messaging.hint(ownerId, Component.literal("Ціль не подивилась на вогонь"), Fizzle.SPARK)
                        return@session
                    }
                    waitTicks(STEP_TICKS)
                    age += STEP_TICKS
                    sway(level, flame, age)
                    if (target !is ServerPlayer || watches(target, flame)) watched += STEP_TICKS
                }
                val caster = owner ?: return@session
                val sequence = beyonder?.sequence ?: return@session
                ticket.complete()
                if (!caster.isCreative) caster.inventory.clearOrCountMatchingItems({ it.`is`(Items.GLOWSTONE_DUST) }, 1, caster.inventory)
                Restraints.hold(target, CONSENT_TICKS + DREAM_TICKS)
                glaze(target, CONSENT_TICKS + DREAM_TICKS, scheduling)
                level.playSound(null, flame.x, flame.y, flame.z, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1f, 0.5f)

                var letIn = target !is ServerPlayer
                if (target is ServerPlayer) {
                    mindLens(target, Mind.Lens.TRANCE, CONSENT_TICKS)
                    privateText(target, flame.add(0.0, ASK_LIFT, 0.0), Component.literal(ASK), CONSENT_TICKS, ASK_TINT)
                    repeat(CONSENT_TICKS / STEP_TICKS) {
                        waitTicks(STEP_TICKS)
                        if (target.isShiftKeyDown) letIn = true
                    }
                }
                val me = owner ?: return@session
                val won = letIn || gap(beyonders, sequence, target) >= 0
                mindLens(me, Mind.Lens.DREAM, DREAM_TICKS, target)
                privateSound(me, target.eyePosition, ModSounds.DREAM_CHIME, 0.8f, 0.8f)
                if (won) {
                    dream(me, target, all = true)
                    remember(me, target, all = true, beyonders, sequence)
                    if (target is ServerPlayer) talk(me, target, level.server.tickCount.toLong())
                } else {
                    dream(me, target, all = false)
                    remember(me, target, all = false, beyonders, sequence)
                    mindRipple(level, me, target)
                    target.hurtServer(level, level.damageSources().indirectMagic(me, me), PAIN)
                    if (target is ServerPlayer) privateSound(target, target.eyePosition, ModSounds.MIND_PULSE, 1f, 1.2f)
                }
                waitTicks(DREAM_TICKS)
                owner?.let { carryOff(it, target) }
            } finally {
                if (Restraints.isRestrained(target)) Restraints.release(target)
            }
        }
        return AbilityOutcome.Awaiting()
    }

    /** The things of [dreamer]'s dream, round them for [viewer] alone; one only when they kept the caster out. */
    private fun dream(viewer: ServerPlayer, dreamer: LivingEntity, all: Boolean) {
        val things = buildList {
            homeOf(dreamer)?.let { add(Triple(Mind.Dream.BED, it, null as ItemStack?)) }
            if (all) (dreamer as? ServerPlayer)?.lastDeathLocation?.orElse(null)?.let { add(Triple(Mind.Dream.GRAVE, it, null)) }
            // Last: it points nowhere, so it is the one that moves aside.
            if (all) keepsake(dreamer)?.let { add(Triple(Mind.Dream.KEEPSAKE, null, it)) }
        }.ifEmpty { listOfNotNull(keepsake(dreamer)?.let { Triple(Mind.Dream.KEEPSAKE, null, it) }) }

        val taken = mutableListOf<Float>()
        for ((thing, place, item) in things) {
            val toward = place?.takeIf { it.dimension() == dreamer.level().dimension() }?.pos()
            val yaw = apart(toward?.let { yawTo(dreamer.position(), Vec3.atCenterOf(it)) } ?: yawTo(dreamer.position(), viewer.position()), taken)
            taken += yaw
            mindDream(viewer, dreamer, thing, yaw, DREAM_TICKS, item?.item)
        }
    }

    /**
     * What the dream showed, kept on [viewer]'s card of [dreamer] (the book's «Пам'ять»): where they sleep and died, what
     * they hold dear, their pathway, whom they fear and where they went today. A mind that kept the caster out gives
     * one thing only, as it shows only one.
     */
    private fun remember(viewer: ServerPlayer, dreamer: LivingEntity, all: Boolean, beyonders: Beyonders, sequence: Sequence) {
        val home = homeOf(dreamer)?.let(::placeOf)
        val treasure = keepsake(dreamer)?.let { BuiltInRegistries.ITEM.getKey(it.item).toString() }
        val dream = if (!all) {
            Recollections.Dream(home, null, treasure.takeIf { home == null }, null, 0, null, emptyList(), System.currentTimeMillis())
        } else {
            val gap = gap(beyonders, sequence, dreamer)
            Recollections.Dream(
                home = home,
                grave = (dreamer as? ServerPlayer)?.lastDeathLocation?.orElse(null)?.let(::placeOf),
                treasure = treasure,
                pathway = beyonders.of(dreamer.uuid)?.pathway?.name,
                stronger = -gap.sign,
                fear = Whereabouts.fearOf(dreamer.uuid),
                trail = Whereabouts.trailOf(dreamer.uuid),
                at = System.currentTimeMillis(),
            )
        }
        val opened = viewer.level().server.tickCount
        Recollections.dreamt(viewer, dreamer, dream) { reader, level ->
            // The home's land has come: if the dream is still open, it shows over the dreamer's head.
            val left = DREAM_TICKS - (reader.level().server.tickCount - opened)
            if (left > GLOBE_MIN_TICKS && dreamer.isAlive) globe(reader, dreamer, level, dream.home!!, left)
        }
    }

    /**
     * The dreamer's home as a snow globe over their head, for [reader] alone: a bubble of the dream's film, and inside it
     * the real blocks round their bed, small, turning slowly.
     */
    private fun globe(reader: ServerPlayer, dreamer: LivingEntity, level: ServerLevel, home: Whereabouts.Place, ticks: Int) {
        val at = dreamer.eyePosition.add(0.0, GLOBE_LIFT, 0.0)
        val side = GLOBE_REACH * 2 + 1
        val states = IntArray(side * side * GLOBE_HEIGHT)
        val cursor = BlockPos.MutableBlockPos()
        var i = 0
        for (y in 0 until GLOBE_HEIGHT) for (z in 0 until side) for (x in 0 until side) {
            cursor.set(home.pos.x - GLOBE_REACH + x, home.pos.y - 1 + y, home.pos.z - GLOBE_REACH + z)
            states[i++] = net.minecraft.world.level.block.Block.getId(level.getBlockState(cursor))
        }
        dreamBubble(reader, at, GLOBE_RADIUS, ticks, WorldEffectPayload.Bubble.WAKE)
        ModChannels.MINIATURE.sendTo(reader, MiniaturePayload(at, side, GLOBE_HEIGHT, states, ticks))
    }

    /** The dream closes: what it showed flies as thoughts from the dreamer's head into the reader's chest. */
    private fun carryOff(reader: ServerPlayer, dreamer: LivingEntity) {
        val from = dreamer.eyePosition.add(0.0, 0.4, 0.0)
        val to = reader.position().add(0.0, reader.bbHeight * 0.6, 0.0)
        val way = to.subtract(from)
        val heading = way.normalize()
        val mote = ModParticles.thought(me.vangoo.domain.PathwayBranding.liquidOf(Visionary.NAME))
        for (k in 0 until CARRIED) {
            val at = from.add(way.scale(k / CARRIED.toDouble() * 0.6))
            reader.level().sendParticles(reader, mote, true, true, at.x, at.y, at.z, 0, heading.x, 0.0, heading.z, 1.0)
        }
        privateSound(reader, to, ModSounds.MIND_WHISPER, 0.5f, 1.3f)
    }

    private fun placeOf(at: GlobalPos) = Whereabouts.Place(at.pos(), at.dimension().identifier().toString())

    // ponytail: "kept longest" has no record in vanilla; the rarest thing carried stands for it. Track pickup times if it reads wrong.
    private fun keepsake(body: LivingEntity): ItemStack? {
        val carried = when (body) {
            is ServerPlayer -> body.inventory.nonEquipmentItems.toList()
            is Villager -> (0 until body.inventory.containerSize).map(body.inventory::getItem)
            else -> emptyList()
        } + body.mainHandItem
        return carried.filter { !it.isEmpty }.maxWithOrNull(compareBy({ it.rarity.ordinal }, { it.count }))
    }

    private fun talk(caster: ServerPlayer, target: ServerPlayer, now: Long) {
        val until = now + TALK_TICKS
        talks[caster.uuid] = Talk(target.uuid, until)
        talks[target.uuid] = Talk(caster.uuid, until)
    }

    private fun sway(level: ServerLevel, flame: Vec3, age: Int) {
        val grow = (age.toDouble() / GAZE_TICKS).coerceAtMost(1.5)
        val lean = sin(age * 0.4) * 0.06 * grow
        level.sendParticles(ModParticles.light(FLAME_TINT), flame.x + lean, flame.y + 0.1 * grow, flame.z, 0, lean * 0.2, 0.02 + 0.02 * grow, 0.0, 1.0)
    }

    private fun watches(viewer: LivingEntity, at: Vec3): Boolean {
        val to = at.subtract(viewer.eyePosition)
        return to.length() <= RANGE && to.normalize().dot(viewer.getViewVector(1f)) > GAZE_DOT
    }

    private fun candleNear(level: ServerLevel, target: LivingEntity): BlockPos? =
        BlockPos.betweenClosed(target.blockPosition().offset(-MEDIUM_REACH, -2, -MEDIUM_REACH), target.blockPosition().offset(MEDIUM_REACH, 2, MEDIUM_REACH))
            .firstOrNull { isCandleLit(level, it) }?.immutable()

    private fun isCandleLit(level: ServerLevel, pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        return state.block is AbstractCandleBlock && AbstractCandleBlock.isLit(state)
    }

    private fun yawTo(from: Vec3, to: Vec3): Float = (Mth.RAD_TO_DEG * atan2(-(to.x - from.x), to.z - from.z)).toFloat()

    /**
     * [wanted], turned off the yaws already [taken] until it is [MIN_APART] from each: a home and a grave in the same
     * direction (or a keepsake, which has none, facing the caster) would otherwise stand on one spot, labels and all.
     */
    private fun apart(wanted: Float, taken: List<Float>): Float {
        var yaw = wanted
        var step = 1
        while (taken.any { abs(Mth.wrapDegrees(it - yaw)) < MIN_APART }) {
            yaw = wanted + MIN_APART * (if (step % 2 == 1) (step + 1) / 2 else -(step / 2))
            step++
        }
        return yaw
    }

    private class Talk(val partner: UUID, val until: Long)

    companion object {
        private val talks = HashMap<UUID, Talk>()

        /** Where [body] sleeps when at home: a player's respawn bed, a villager's own bed. Guidance reads it too. */
        fun homeOf(body: LivingEntity): GlobalPos? = when (body) {
            is ServerPlayer -> body.respawnConfig?.respawnData()?.globalPos()
            is Villager -> body.brain.getMemory(MemoryModuleType.HOME).orElse(null)
            else -> null
        }

        /** Thoughts said in chat go to the partner alone, as words over the speaker's head. */
        fun install() {
            ServerMessageEvents.ALLOW_CHAT_MESSAGE.register { message, sender, _ ->
                val server = sender.level().server
                val talk = talks[sender.uuid]?.takeIf { it.until > server.tickCount } ?: return@register true
                val partner = server.playerList.getPlayer(talk.partner) ?: return@register true
                privateText(partner, sender.eyePosition.add(0.0, WORDS_LIFT, 0.0), message.decoratedContent(), WORDS_TICKS, anchor = sender)
                false
            }
        }

        private const val RANGE = 8.0
        private const val MEDIUM_REACH = 4
        private const val BASE_COOLDOWN_SECONDS = 45
        private const val STEP_TICKS = 2
        private const val FLAME_TICKS = 8 * TICKS_PER_SECOND
        private const val GAZE_TICKS = 2 * TICKS_PER_SECOND
        private const val GAZE_DOT = 0.96
        private const val FLAME_HEIGHT = 0.55
        private const val CONSENT_TICKS = 5 * TICKS_PER_SECOND
        private const val DREAM_TICKS = 6 * TICKS_PER_SECOND
        private const val TALK_TICKS = 30 * TICKS_PER_SECOND
        private const val MIN_APART = 70f
        private const val GLOBE_LIFT = 1.3
        private const val GLOBE_RADIUS = 0.95
        private const val GLOBE_REACH = 5
        /** The floor and three storeys of wall: no roof, so the room inside is what the globe shows, as in a dollhouse. */
        private const val GLOBE_HEIGHT = 4
        private const val GLOBE_MIN_TICKS = 20
        private const val CARRIED = 9
        private const val ASK_LIFT = 0.9
        private const val WORDS_LIFT = 0.6
        private const val WORDS_TICKS = 4 * TICKS_PER_SECOND
        private const val PAIN = 2f
        private const val ASK = "Хтось просить впустити його у ваші думки. Присядьте, щоб дозволити."
        private val FLAME_TINT: RgbColor = RgbColor.of(255, 196, 120)
        private val ASK_TINT: RgbColor = RgbColor.of(210, 226, 255)
    }
}
