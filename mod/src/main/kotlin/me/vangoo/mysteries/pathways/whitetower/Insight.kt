package me.vangoo.mysteries.pathways.whitetower

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.ability.Potency
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.event.MobTargeting
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.ability.context.Fizzle
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.net.payload.TowerPayload.Fact
import me.vangoo.mysteries.net.payload.TowerPayload.Fact.Kind
import me.vangoo.mysteries.pathways.common.Notebook
import me.vangoo.mysteries.pathways.whitetower.abilities.Analysis
import me.vangoo.mysteries.pathways.whitetower.abilities.Reading
import me.vangoo.mysteries.schedule.TaskHandle
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.fabricmc.fabric.api.loot.v3.LootTableEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.PathfinderMob
import net.minecraft.world.entity.ai.memory.MemoryModuleType
import net.minecraft.world.entity.ai.memory.MemoryStatus
import net.minecraft.world.entity.ai.util.DefaultRandomPos
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.monster.Creeper
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.EnchantmentHelper
import net.minecraft.world.item.enchantment.EnchantmentInstance
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.storage.loot.parameters.LootContextParams
import java.util.UUID
import kotlin.math.roundToInt

/**
 * What a Reader does with what they have read (White Tower plan, §7.1): one fact out of the row, held by the gaze, becomes a deed.
 *
 * | fact | the deed |
 * |---|---|
 * | what a body fears | it fears the reader the same way for a while |
 * | what falls from it | falls for certain, if the reader is the one to kill it |
 * | a Beyonder's power | the next time it is used, half of it reaches the reader ([Potency.guard]) |
 * | what a thing is made of | it comes apart into that, the more of it the less worn it was |
 * | an enchantment | goes over into a clean book, and the thing is no more; a curse breaks and costs sanity |
 * | the tool a block wants | such blocks give way to the bare hand for a while, as to that tool |
 * | the block itself | the next one comes away whole |
 *
 * Preparation, not a blow: everything here is decided before the fight or the work, and is spent once.
 */
object Insight {

    /** What was read: a thing, one's [own] or lying about; a block; or a [body]. */
    class Subject(val stack: ItemStack, val block: Int, val own: Boolean, val body: Entity?)

    private class Order(val reader: UUID, val thing: ItemStack, val until: Long)
    private class Ward(val caster: UUID, val power: String, val until: Long) { var struck: Long? = null }
    private class Whole(val block: Block, val until: Long)

    /** Which block gives way to the bare hand, and until what moment of the world. Synced to its owner alone: their client digs too. */
    data class Knack(val block: Int, val until: Long)

    private val KNACK: AttachmentType<Knack> by lazy {
        AttachmentRegistry.create(modId("knack")) {
            it.syncWith(
                StreamCodec.composite(ByteBufCodecs.VAR_INT, Knack::block, ByteBufCodecs.VAR_LONG, Knack::until, ::Knack).cast<RegistryFriendlyByteBuf>(),
                AttachmentSyncPredicate.targetOnly(),
            )
        }
    }

    /** By the body that is to give it up. */
    private val orders = HashMap<UUID, Order>()
    private val wards = HashMap<UUID, Ward>()
    private val wholes = HashMap<UUID, Whole>()
    /** Whom each frightened body runs from. */
    private val dread = HashMap<UUID, UUID>()

    private val now get() = AbilityServices.scheduling.tick

    fun install() {
        KNACK
        Potency.guard = { body, caster, power -> share(body, caster, power) * Analysis.reaches(body, caster) }
        ModChannels.TOWER_CHOICE.receiveOnServer { payload, context ->
            if (payload.piece) Analysis.place(context.player(), payload.index) else Reading.choose(context.player(), payload.index)
        }
        ServerPlayConnectionEvents.DISCONNECT.register { handler, _ ->
            wards.remove(handler.player.uuid)
            wholes.remove(handler.player.uuid)
        }
        LootTableEvents.MODIFY_DROPS.register { _, context, drops ->
            val body = context.getOptionalParameter(LootContextParams.THIS_ENTITY)
            val state = context.getOptionalParameter(LootContextParams.BLOCK_STATE)
            if (state != null) (body as? ServerPlayer)?.let { whole(it, state, drops) }
            // A reading rolls the same table over a living body: that is not the death that was meant.
            else if (body is LivingEntity && body.isDeadOrDying) give(body, context.getOptionalParameter(LootContextParams.LAST_DAMAGE_PLAYER), drops)
        }
    }

    /** `false`: it would not give in, and nothing was spent. */
    fun use(reader: ServerPlayer, fact: Fact, subject: Subject): Boolean {
        val beyonder = AbilityServices.beyonders.of(reader.uuid) ?: return false
        val price = (beyonder.maxSpirituality * fact.grip.share).roundToInt()
        if (!beyonder.spirituality.hasSufficient(price)) return refuse(reader, "Бракує духовності")
        val body = subject.body
        val done = when (fact.kind) {
            Kind.FEAR -> (body as? PathfinderMob)?.let { frighten(it, reader); true }
            Kind.POWER -> body?.let { wards[reader.uuid] = Ward(it.uuid, fact.id, now + WARD_TICKS); true }
            Kind.DROP -> when {
                subject.block != 0 -> { wholes[reader.uuid] = Whole(Block.stateById(subject.block).block, now + WHOLE_TICKS); true }
                body is LivingEntity -> {
                    orders.values.removeIf { it.until < now }
                    orders[body.uuid] = Order(reader.uuid, fact.stack.copy(), now + ORDER_TICKS)
                    true
                }
                else -> null
            }
            Kind.TOOL -> {
                reader.setAttached(KNACK, Knack(subject.block, reader.level().gameTime + KNACK_TICKS))
                true
            }
            Kind.MATTER -> apart(reader, subject)
            Kind.RUNE -> rune(reader, fact, subject)
            Kind.LACK -> null
        } ?: false
        if (!done) return false
        beyonder.payUpkeep(price)
        AbilityServices.statePump.markDirty(reader.uuid)
        privateSound(reader, reader.eyePosition, ModSounds.BRASS_TOLL, 0.6f, 1.25f)
        return true
    }

    private fun refuse(reader: ServerPlayer, why: String): Boolean {
        AbilityServices.messaging.hint(reader, Component.literal(why), Fizzle.SPARK)
        return false
    }

    // ── Bodies ──────────────────────────────────────────────────────────────

    /** It runs from the reader as from what it fears, whatever it was about to do. */
    private fun frighten(mob: PathfinderMob, reader: ServerPlayer) {
        val until = now + FEAR_TICKS
        dread[mob.uuid] = reader.uuid
        var beat: TaskHandle? = null
        beat = AbilityServices.scheduling.every(2, delayTicks = 0) {
            val from = AbilityServices.playerOf(reader.uuid)
            if (now >= until || !mob.isAlive || from == null || from.level() !== mob.level()) {
                beat?.cancel()
                dread.remove(mob.uuid)
                return@every
            }
            if (mob.target === from) mob.target = null
            // Its goal remembers whom it swells at, and would go off on the run.
            (mob as? Creeper)?.swellDir = -1
            val brain = mob.brain
            // Piglins and their like think by memories, and would talk their legs out of it.
            if (brain.checkMemory(MemoryModuleType.ATTACK_TARGET, MemoryStatus.REGISTERED)) brain.eraseMemory(MemoryModuleType.ATTACK_TARGET)
            if (brain.checkMemory(MemoryModuleType.AVOID_TARGET, MemoryStatus.REGISTERED)) brain.setMemoryWithExpiry(MemoryModuleType.AVOID_TARGET, from, 20L)
            if ((until - now) % 10 < 2 && mob.distanceTo(from) < FEAR_REACH) {
                DefaultRandomPos.getPosAway(mob, 14, 6, from.position())?.let { mob.navigation.moveTo(it.x, it.y, it.z, FEAR_SPEED) }
            }
        }
    }

    fun onTargeting(event: MobTargeting) {
        if (dread[event.mob.uuid] == event.target.uuid) event.deny()
    }

    private fun give(body: LivingEntity, killer: Player?, drops: MutableList<ItemStack>) {
        val order = orders[body.uuid] ?: return
        if (killer?.uuid != order.reader || order.until < now) return
        orders.remove(body.uuid)
        if (drops.none { it.item === order.thing.item }) drops += order.thing.copy()
        (killer as? ServerPlayer)?.let { privateSound(it, body.position(), ModSounds.BRASS_TOLL, 0.6f, 1.4f) }
    }

    /** Half of what the reader is ready for reaches them, for as long as that one use of it lasts. */
    private fun share(body: LivingEntity, caster: UUID, power: String): Double {
        val ward = wards[body.uuid] ?: return 1.0
        if (ward.caster != caster || ward.power != Notebook.source(power)) return 1.0
        val struck = ward.struck
        if (struck == null && now > ward.until || struck != null && now > struck + USE_TICKS) {
            wards.remove(body.uuid)
            return 1.0
        }
        if (struck == null) {
            ward.struck = now
            val reader = body as? ServerPlayer ?: return 1.0
            val from = reader.level().getEntity(caster)?.eyePosition ?: reader.eyePosition.add(reader.lookAngle.scale(3.0))
            ModChannels.TOWER.sendTo(listOf(reader), TowerPayload.Learned(ward.power, from, spent = true))
            privateSound(reader, reader.eyePosition, ModSounds.BRASS_TOLL, 0.8f, 0.8f)
        }
        return READY
    }

    // ── Things ──────────────────────────────────────────────────────────────

    /**
     * What [stack], one of it, gives when taken apart: its recipe, less what is worn off. Nothing for what is made several at a
     * time, or is full of something; what a recipe hands back empty (a bucket) was never in the thing.
     */
    fun yields(stack: ItemStack, server: MinecraftServer): List<ItemStack> {
        val made = Nature.made(server, stack.item)?.takeIf { it.alone } ?: return emptyList()
        if (stack.get(DataComponents.CONTAINER)?.nonEmptyItems()?.any() == true || stack.get(DataComponents.BUNDLE_CONTENTS)?.isEmpty == false) return emptyList()
        val left = if (stack.isDamageableItem) 1 - stack.damageValue.toDouble() / stack.maxDamage else 1.0
        val solid = made.of.filter { it.item.craftingRemainder == null }
        val parts = solid.mapNotNull { part ->
            if (part.isDamageableItem) part.copy().apply { damageValue = ((1 - left) * maxDamage).toInt().coerceAtMost(maxDamage - 1) }
            else (part.count * left).roundToInt().takeIf { it > 0 }?.let(part::copyWithCount)
        }
        return parts.ifEmpty { solid.maxByOrNull { it.count }?.let { listOf(it.copyWithCount(1)) }.orEmpty() }
    }

    /** The very thing that was read, still where it was; `null`: it has been taken or changed meanwhile. */
    private fun still(reader: ServerPlayer, subject: Subject): ItemStack? =
        (if (subject.own) reader.mainHandItem else (subject.body as? ItemEntity)?.takeIf { it.isAlive }?.item)
            ?.takeIf { ItemStack.isSameItemSameComponents(it, subject.stack) }

    /** One of it is no more, and [left] lies there or goes to the hands. */
    private fun turn(reader: ServerPlayer, subject: Subject, left: List<ItemStack>) {
        val lying = subject.body as? ItemEntity
        if (lying == null) {
            reader.mainHandItem.shrink(1)
            left.forEach { reader.inventory.placeItemBackInInventory(it) }
            return
        }
        // Set anew, and not shrunk in place: the entity tells the clients of a new stack only.
        val rest = lying.item.copyWithCount(lying.item.count - 1)
        if (rest.isEmpty) lying.discard() else lying.item = rest
        for (part in left) reader.level().addFreshEntity(ItemEntity(reader.level(), lying.x, lying.y + 0.3, lying.z, part))
    }

    private fun apart(reader: ServerPlayer, subject: Subject): Boolean {
        val stack = still(reader, subject) ?: return false
        val parts = yields(stack, reader.level().server).ifEmpty { return false }
        turn(reader, subject, parts)
        return true
    }

    private fun rune(reader: ServerPlayer, fact: Fact, subject: Subject): Boolean {
        val stack = still(reader, subject) ?: return false
        val (rune, strength) = EnchantmentHelper.getEnchantmentsForCrafting(stack).entrySet().firstOrNull { it.key.registeredName == fact.id }?.let { it.key to it.intValue } ?: return false
        if (fact.bad) {
            val clean = stack.copyWithCount(1)
            EnchantmentHelper.updateEnchantments(clean) { it.set(rune, 0) }
            turn(reader, subject, listOf(clean))
            AbilityServices.beyonders.of(reader.uuid)?.increaseSanityLoss(CURSE)
            return true
        }
        val pack = reader.inventory
        val book = (0 until pack.containerSize).firstOrNull { pack.getItem(it).item === Items.BOOK } ?: return refuse(reader, "Потрібна чиста книга")
        pack.getItem(book).shrink(1)
        turn(reader, subject, listOf(EnchantmentHelper.createBook(EnchantmentInstance(rune, strength))))
        return true
    }

    // ── Blocks ──────────────────────────────────────────────────────────────

    private fun whole(reader: ServerPlayer, state: BlockState, drops: MutableList<ItemStack>) {
        val meant = wholes[reader.uuid] ?: return
        if (meant.block !== state.block) return
        wholes.remove(reader.uuid)
        if (meant.until < now) return
        drops.clear()
        drops += ItemStack(state.block)
        privateSound(reader, reader.eyePosition, ModSounds.BRASS_TOLL, 0.6f, 1.4f)
    }

    private fun knows(player: Player, state: BlockState): ItemStack? {
        val knack = player.getAttached(KNACK) ?: return null
        if (player.level().gameTime > knack.until || Block.stateById(knack.block).block !== state.block) return null
        return Nature.tool(state).takeIf { !it.isEmpty }
    }

    /** From the mixin, on both sides: how fast [state] gives way, were it [speed] by itself. */
    @JvmStatic
    fun speed(player: Player, state: BlockState, speed: Float): Float = knows(player, state)?.let { maxOf(speed, it.getDestroySpeed(state)) } ?: speed

    @JvmStatic
    fun takes(player: Player, state: BlockState): Boolean = knows(player, state) != null

    private const val FEAR_TICKS = 240
    private const val FEAR_REACH = 18.0
    private const val FEAR_SPEED = 1.4
    private const val ORDER_TICKS = 6000L
    private const val WARD_TICKS = 6000L
    /** One use of a power is over within this. */
    private const val USE_TICKS = 200L
    private const val READY = 0.5
    private const val WHOLE_TICKS = 1200L
    private const val KNACK_TICKS = 600L
    private const val CURSE = 6
}
