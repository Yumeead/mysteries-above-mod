package me.vangoo.mysteries.pathways.door.abilities

import me.vangoo.mysteries.effect.sound
import me.vangoo.mysteries.effect.later
import me.vangoo.mysteries.effect.lasting
import me.vangoo.mysteries.effect.trick
import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.domain.valueobjects.Sequence
import me.vangoo.mysteries.ability.AbilityMode
import me.vangoo.mysteries.ability.AbilityOutcome
import me.vangoo.mysteries.ability.ActiveAbility
import me.vangoo.mysteries.ability.CastContext
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.context.Scheduling
import me.vangoo.mysteries.ability.grantAttribute
import me.vangoo.mysteries.ability.modifierId
import me.vangoo.mysteries.ability.revokeAttribute
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload.Trick
import me.vangoo.mysteries.pathways.door.Veils
import me.vangoo.mysteries.schedule.TICKS_PER_SECOND
import net.fabricmc.fabric.api.networking.v1.PlayerLookup
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.core.particles.BlockParticleOption
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.BlockTags
import net.minecraft.tags.FluidTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.AbstractCandleBlock
import net.minecraft.world.level.block.BaseFireBlock
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.CampfireBlock
import net.minecraft.world.level.block.CandleBlock
import net.minecraft.world.level.block.CandleCakeBlock
import net.minecraft.world.level.block.SoundType
import net.minecraft.world.level.block.TntBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.ceil

/**
 * Door, Seq. 8 (Trickmaster): **Petty Tricks**.
 *
 * The novel's Trickmaster has a dozen of them, each worth a laugh and together worth a fight. Five live here, told apart
 * by what they do to a thing and not by how hard they hit:
 *
 * | trick | what it does |
 * |---|---|
 * | ignite | a snap of the fingers sets alight whatever is within reach, a candle as well as a coat |
 * | cold | a chain of ice grows out of the palm to its mark: it chills, puts out, freezes water |
 * | shock | a touch; it runs on along whatever conducts ([conducts]) and bites everyone who touches the same thing |
 * | gust | a wind that pushes, puts out, knocks arrows down and blows fog away |
 * | slick | grease under someone's feet, or, crouching, wherever one looks: whoever stands still stays up, whoever takes a step falls |
 *
 * Crouching means something in slick, so it does not switch the modes.
 */
class PettyTricks : ActiveAbility(AbilityIdentity.of("door_burning")) {

    override val displayName: Component = Component.literal("Дрібні фокуси")

    override val spiritualityCost: Int = 15

    override fun cooldownSeconds(sequence: Sequence): Int = COOLDOWN_SECONDS

    override fun modes(sequence: Sequence): List<AbilityMode> = listOf(
        AbilityMode(IGNITE, Component.literal("Підпал")),
        AbilityMode(COLD, Component.literal("Холод")),
        AbilityMode(SHOCK, Component.literal("Розряд")),
        AbilityMode(GUST, Component.literal("Порив")),
        AbilityMode(SLICK, Component.literal("Слизько")),
    )

    override fun description(sequence: Sequence): Component = Component.literal(
        "П'ять фокусів, кожен на один помах.\n" +
            "▪ Підпал: клацніть пальцями за ${TOUCH.toInt()} бл. від цілі. Займеться істота, свічка, багаття чи динаміт\n" +
            "▪ Холод: льодовий ланцюг до ${COLD_REACH.toInt()} бл. Студить, гасить вогонь, морозить воду\n" +
            "▪ Розряд: лише дотиком, шкода ${damage(sequence)}. Біжить водою й металом, металева броня його притягує\n" +
            "▪ Порив: відкидає на ${GUST_REACH.toInt()} бл., гасить вогонь, збиває стріли, розганяє туман\n" +
            "▪ Слизько: калюжа під ціллю до ${SLIP_REACH.toInt()} бл. або, присівши, куди дивитесь, на ${PUDDLE_TICKS / TICKS_PER_SECOND} с. Хто зробить крок, падає; стояти чи йти присівши безпечно\n" +
            "▪ Відкат ${COOLDOWN_SECONDS} с",
    )

    /** Only a fall takes someone's body from them; the rest is weather. */
    override fun contestedTarget(context: CastContext): LivingEntity? =
        if (mode(context) == SLICK && !context.caster.isShiftKeyDown) context.targeting.lookingAt(SLIP_REACH) else null

    override fun cast(context: CastContext): AbilityOutcome = when (mode(context)) {
        COLD -> cold(context)
        SHOCK -> shock(context)
        GUST -> gust(context)
        SLICK -> if (context.caster.isShiftKeyDown) puddle(context) else slip(context)
        else -> ignite(context)
    }

    // ── Ignite ───────────────────────────────────────────────────────────────────

    private fun ignite(context: CastContext): AbilityOutcome {
        val level = context.level
        val target = context.targeting.lookingAt(TOUCH)
        val hit = context.caster.pick(TOUCH, 1f, false) as? BlockHitResult
        val catches: () -> Unit = when {
            target != null -> ({ target.igniteForSeconds(FIRE_SECONDS) })
            hit != null && hit.type == HitResult.Type.BLOCK -> kindling(context, hit) ?: return AbilityOutcome.failed("Тут нема чому горіти")
            else -> return AbilityOutcome.failed("Немає що підпалити")
        }
        val at = target?.boundingBox?.center ?: hit!!.location
        snap(context.scheduling, level, context.caster, at, catches)
        return AbilityOutcome.Done()
    }

    /** The fingers of [caster] snap, and a spark hops over to [at], where [catches] happens. */
    internal fun snap(scheduling: Scheduling, level: ServerLevel, caster: LivingEntity, at: Vec3, catches: () -> Unit) {
        trick(level, Trick(Trick.Kind.SNAP, caster.eyePosition, at, caster.id))
        sound(level, caster.position(), SoundEvents.FLINTANDSTEEL_USE, 0.8f, 1.6f)
        later(scheduling, Trick.SPARK_TICKS) {
            catches()
            level.sendParticles(ParticleTypes.SMALL_FLAME, at.x, at.y, at.z, 8, 0.12, 0.12, 0.12, 0.01)
            level.playSound(null, at.x, at.y, at.z, SoundEvents.FIRECHARGE_USE, SoundSource.PLAYERS, 0.4f, 1.6f)
        }
    }

    /** What a flame does to the block at [hit]; `null` — it does not take there. */
    private fun kindling(context: CastContext, hit: BlockHitResult): (() -> Unit)? {
        val level = context.level
        val pos = hit.blockPos
        val state = level.getBlockState(pos)
        if (CampfireBlock.canLight(state) || CandleBlock.canLight(state) || CandleCakeBlock.canLight(state)) {
            return { level.setBlockAndUpdate(pos, level.getBlockState(pos).trySetValue(BlockStateProperties.LIT, true)) }
        }
        if (state.block is TntBlock) return { if (TntBlock.prime(level, pos)) level.removeBlock(pos, false) }
        val beside = pos.relative(hit.direction)
        if (!BaseFireBlock.canBePlacedAt(level, beside, context.caster.direction)) return null
        return { if (level.getBlockState(beside).isAir) level.setBlockAndUpdate(beside, BaseFireBlock.getState(level, beside)) }
    }

    // ── Cold ─────────────────────────────────────────────────────────────────────

    private fun cold(context: CastContext): AbilityOutcome {
        val level = context.level
        val eye = context.eye
        val target = context.targeting.lookingAt(COLD_REACH)
        val hit = level.clip(ClipContext(eye, eye.add(context.look.scale(COLD_REACH)), ClipContext.Block.OUTLINE, ClipContext.Fluid.WATER, context.caster))
        val at = target?.boundingBox?.center ?: hit.location
        val rimed = if (target == null && hit.type == HitResult.Type.BLOCK) hit.direction else null
        chain(context.scheduling, level, context.caster, at, rimed) {
            if (target != null) chill(target) else if (rimed != null) freeze(level, hit)
        }
        return AbilityOutcome.Done()
    }

    /** A chain of ice grows from the hand of [caster] to [at], a wall's face [rimed] if it ends on one; [lands] when it gets there. */
    internal fun chain(scheduling: Scheduling, level: ServerLevel, caster: LivingEntity, at: Vec3, rimed: Direction? = null, lands: () -> Unit) {
        val eye = caster.eyePosition
        trick(level, Trick(Trick.Kind.FROST, eye, at, caster.id, if (rimed != null) rimed.ordinal + 2 else 1))
        sound(level, caster.position(), SoundEvents.PLAYER_HURT_FREEZE, 0.6f, 1.4f)
        later(scheduling, ceil(eye.distanceTo(at) / Trick.FROST_SPEED).toInt()) {
            level.playSound(null, at.x, at.y, at.z, SoundEvents.GLASS_PLACE, SoundSource.PLAYERS, 0.9f, 1.5f)
            level.sendParticles(ParticleTypes.SNOWFLAKE, at.x, at.y, at.z, 10, 0.25, 0.25, 0.25, 0.01)
            lands()
        }
    }

    internal fun chill(body: LivingEntity) {
        body.clearFire()
        if (body.canFreeze()) body.ticksFrozen = maxOf(body.ticksFrozen, body.ticksRequiredToFreeze + CHILL_TICKS)
    }

    private fun freeze(level: ServerLevel, hit: BlockHitResult) {
        val centre = hit.blockPos
        for (pos in BlockPos.betweenClosed(centre.offset(-2, -1, -2), centre.offset(2, 1, 2))) {
            if (pos.distSqr(centre) > ICE_RADIUS_SQ) continue
            if (!quench(level, pos) && level.getFluidState(pos).let { it.`is`(FluidTags.WATER) && it.isSource } &&
                level.getBlockState(pos).block === Blocks.WATER && level.getBlockState(pos.above()).isAir
            ) {
                // Vanilla's own thin ice: it melts by itself.
                level.setBlockAndUpdate(pos, Blocks.FROSTED_ICE.defaultBlockState())
                level.scheduleTick(pos.immutable(), Blocks.FROSTED_ICE, ICE_TICKS + level.random.nextInt(ICE_TICKS))
            }
        }
    }

    /** Puts out whatever burns at [pos]. */
    private fun quench(level: ServerLevel, pos: BlockPos): Boolean {
        val state = level.getBlockState(pos)
        when {
            state.`is`(BlockTags.FIRE) -> level.removeBlock(pos, false)
            state.block is CampfireBlock && state.getValue(CampfireBlock.LIT) -> {
                CampfireBlock.dowse(null, level, pos, state)
                level.setBlockAndUpdate(pos, state.setValue(CampfireBlock.LIT, false))
            }
            state.block is AbstractCandleBlock && state.getValue(BlockStateProperties.LIT) -> AbstractCandleBlock.extinguish(null, state, level, pos)
            else -> return false
        }
        level.playSound(null, pos, SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 0.4f, 1.6f)
        return true
    }

    // ── Shock ────────────────────────────────────────────────────────────────────

    private fun shock(context: CastContext): AbilityOutcome {
        val level = context.level
        val eye = context.eye
        val target = context.targeting.lookingAt(TOUCH)
        val hit = level.clip(ClipContext(eye, eye.add(context.look.scale(TOUCH)), ClipContext.Block.OUTLINE, ClipContext.Fluid.WATER, context.caster))
        val (at, roots) = when {
            target != null -> target.boundingBox.center to touching(level, target)
            hit.type == HitResult.Type.BLOCK && conducts(level.getBlockState(hit.blockPos)) -> hit.location to listOf(hit.blockPos)
            else -> return AbilityOutcome.failed("Торкніться істоти, води або металу")
        }
        discharge(level, context.caster, at, roots, target, damage(context.sequence).toFloat()) { true }
        return AbilityOutcome.Done()
    }

    /**
     * The hand of [caster] lets go of a discharge at [at]: it bites [struck], runs on from [roots] along whatever conducts,
     * and bites everyone touching the same thing whom it [bites] at all.
     */
    internal fun discharge(
        level: ServerLevel, caster: LivingEntity, at: Vec3, roots: List<BlockPos>, struck: LivingEntity?, damage: Float,
        bites: (LivingEntity) -> Boolean,
    ) {
        val eye = caster.eyePosition
        val points = arrayListOf(at)
        val parents = arrayListOf(-1)
        val bitten = LinkedHashSet<LivingEntity>(listOfNotNull(struck))
        val run = spread(level, roots, points, parents)
        level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(at, SPREAD * 2.0, SPREAD * 2.0, SPREAD * 2.0)) {
            it !== caster && it.isAlive && it !in bitten && bites(it) && touching(level, it).any(run::contains)
        }.forEach { bitten += it }

        ModChannels.WORLD_EFFECT.sendTo(PlayerLookup.around(level, eye, 64.0), WorldEffectPayload.Current(caster.id, points, parents))
        level.playSound(null, eye.x, eye.y, eye.z, SoundEvents.LIGHTNING_BOLT_IMPACT, SoundSource.PLAYERS, 0.5f, 2f)
        for (body in bitten) {
            val metal = EquipmentSlot.entries.any { slot -> body.getItemBySlot(slot).get(DataComponents.EQUIPPABLE)?.equipSound() in METAL_ARMOUR }
            body.hurtServer(level, level.damageSources().indirectMagic(caster, caster), damage * if (metal) ARMOUR_DRAWS else 1f)
            // The muscles act on their own: both arms jerk, whatever they held up drops.
            body.stopUsingItem()
            body.swing(InteractionHand.MAIN_HAND, true)
            body.swing(InteractionHand.OFF_HAND, true)
        }
    }

    /** Whether something that conducts runs from [one] body to [other], near enough for a discharge. */
    internal fun joined(level: ServerLevel, one: Entity, other: Entity): Boolean {
        val far = touching(level, other)
        return far.isNotEmpty() && spread(level, touching(level, one), ArrayList(), ArrayList()).let { run -> far.any(run::contains) }
    }

    /** The conducting blocks [body] stands on, in or against. */
    internal fun touching(level: ServerLevel, body: Entity): List<BlockPos> =
        BlockPos.betweenClosedStream(body.boundingBox.inflate(0.1)).filter { conducts(level.getBlockState(it)) }.map { it.immutable() }.toList()

    /** Runs from [roots] along everything that conducts, writing down the way it goes over their surfaces. */
    private fun spread(level: ServerLevel, roots: List<BlockPos>, points: MutableList<Vec3>, parents: MutableList<Int>): Set<BlockPos> {
        val origin = roots.firstOrNull() ?: return emptySet()
        val seen = HashSet<BlockPos>(roots)
        val queue = ArrayDeque(roots.map { it to 0 })
        while (queue.isNotEmpty()) {
            val (pos, parent) = queue.removeFirst()
            val at = surface(level, pos)
            var here = parent
            if (at != null && points.size < WorldEffectPayload.Current.MAX_POINTS) {
                here = points.size
                points += at
                parents += parent
            }
            for (side in Direction.entries) {
                val next = pos.relative(side)
                if (seen.size >= MAX_NODES || next.distSqr(origin) > SPREAD * SPREAD || next in seen || !conducts(level.getBlockState(next))) continue
                seen += next
                queue += next to here
            }
        }
        return seen
    }

    /** The middle of the face of [pos] an arc can crawl over: the top if it is bare, or any other; `null` — none is. */
    private fun surface(level: ServerLevel, pos: BlockPos): Vec3? {
        val face = FACES.firstOrNull { level.getBlockState(pos.relative(it)).let { near -> near.isAir || !near.isSolid && !conducts(near) } } ?: return null
        val shape = level.getBlockState(pos).getShape(level, pos)
        val box = if (shape.isEmpty) AABB(0.0, 0.0, 0.0, 1.0, 0.9, 1.0) else shape.bounds()
        val middle = box.center
        val out = 0.04
        return Vec3(
            pos.x + if (face.stepX == 0) middle.x else (if (face.stepX > 0) box.maxX + out else box.minX - out),
            pos.y + if (face.stepY == 0) middle.y else (if (face.stepY > 0) box.maxY + out else box.minY - out),
            pos.z + if (face.stepZ == 0) middle.z else (if (face.stepZ > 0) box.maxZ + out else box.minZ - out),
        )
    }

    // ── Gust ─────────────────────────────────────────────────────────────────────

    private fun gust(context: CastContext): AbilityOutcome {
        blow(context.level, context.caster, context.look) { true }
        return AbilityOutcome.Done()
    }

    /** A wind out of the sleeve of [caster] along [way]; of the living it takes only those it [takes]. */
    internal fun blow(level: ServerLevel, caster: LivingEntity, way: Vec3, takes: (LivingEntity) -> Boolean) {
        val from = caster.eyePosition
        trick(level, Trick(Trick.Kind.GUST, from, way, caster.id))
        sound(level, caster.position(), SoundEvents.BREEZE_SHOOT, 0.9f, 0.8f)
        Veils.scatter(level, from, way, GUST_REACH)

        val box = AABB(from, from.add(way.scale(GUST_REACH))).inflate(3.0)
        level.getEntitiesOfClass(Entity::class.java, box) {
            it !== caster && (it !is LivingEntity || takes(it)) && blown(from, way, it.boundingBox.center)
        }.forEach { body ->
            val near = 1 - from.distanceTo(body.boundingBox.center) / GUST_REACH
            if (body is Projectile) {
                // It loses its flight and drops where it was met.
                body.deltaMovement = way.scale(0.25)
            } else {
                body.deltaMovement = body.deltaMovement.add(way.x * (0.5 + near), way.y * 0.5 + 0.22, way.z * (0.5 + near))
                (body as? LivingEntity)?.clearFire()
            }
            body.hurtMarked = true
            body.needsSync = true
        }
        for (pos in BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ))) {
            if (!blown(from, way, Vec3.atCenterOf(pos)) || quench(level, pos)) continue
            // What the wind lifts off the ground is what lies there: real leaves, real dust.
            val state = level.getBlockState(pos)
            if (!state.isAir && level.getBlockState(pos.above()).isAir && level.random.nextInt(if (state.`is`(BlockTags.LEAVES)) 1 else 4) == 0) {
                level.sendParticles(BlockParticleOption(ParticleTypes.BLOCK, state), pos.x + 0.5, pos.y + 1.05, pos.z + 0.5, 0, way.x, way.y + 0.25, way.z, 0.5)
            }
        }
    }

    private fun blown(from: Vec3, way: Vec3, at: Vec3): Boolean {
        val off = at.subtract(from)
        val distance = off.length()
        return distance <= GUST_REACH && off.dot(way) >= distance * GUST_SPREAD
    }

    // ── Slick ────────────────────────────────────────────────────────────────────

    private fun slip(context: CastContext): AbilityOutcome {
        val target = context.targeting.lookingAt(SLIP_REACH) ?: return AbilityOutcome.failed("Немає цілі")
        if (!target.onGround()) return AbilityOutcome.failed("Під ногами в цілі порожньо")
        spill(context.scheduling, context.level, context.caster, target.position())
        return AbilityOutcome.Done()
    }

    private fun fall(level: ServerLevel, body: LivingEntity) {
        trick(level, Trick(Trick.Kind.FALL, body.position(), entity = body.id, ticks = DOWN_TICKS))
        sound(level, body.position(), SoundEvents.SLIME_SQUISH, 0.7f, 1.5f)
        Restraints.hold(body, DOWN_TICKS)
    }

    private fun puddle(context: CastContext): AbilityOutcome {
        val hit = context.caster.pick(SLIP_REACH, 1f, false) as? BlockHitResult
        if (hit == null || hit.type != HitResult.Type.BLOCK || hit.direction != Direction.UP) return AbilityOutcome.failed("Дивіться на землю")
        spill(context.scheduling, context.level, context.caster, hit.location)
        return AbilityOutcome.Done()
    }

    /** Grease on the ground round [at]: everyone slides on it, and a step taken there ends on one's back. Not [owner], who spilt it. */
    internal fun spill(scheduling: Scheduling, level: ServerLevel, owner: LivingEntity, at: Vec3) {
        trick(level, Trick(Trick.Kind.SLICK, at, ticks = PUDDLE_TICKS))
        sound(level, at, SoundEvents.HONEY_BLOCK_SLIDE, 0.9f, 1.5f)
        val sliding = HashSet<LivingEntity>()
        val stood = HashMap<UUID, Vec3>()
        val steadyUntil = HashMap<UUID, Int>()
        lasting(scheduling, PUDDLE_TICKS, period = 2, end = { sliding.forEach { it.revokeAttribute(Attributes.FRICTION_MODIFIER, SLIPPERY) } }) { age ->
            val reach = Trick.SLICK_RADIUS * (age.toDouble() / Trick.SLICK_SPREAD).coerceAtMost(1.0)
            val on = level.getEntitiesOfClass(LivingEntity::class.java, AABB.ofSize(at, reach * 2, 1.6, reach * 2)) {
                it.isAlive && it.position().distanceToSqr(at.x, it.y, at.z) <= reach * reach
            }
            sliding.filter { it !in on }.forEach {
                it.revokeAttribute(Attributes.FRICTION_MODIFIER, SLIPPERY)
                sliding -= it
            }
            for (body in on) {
                if (sliding.add(body)) {
                    body.grantAttribute(Attributes.FRICTION_MODIFIER, SLIPPERY, NO_GRIP, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
                }
                val before = stood.put(body.uuid, body.position())
                // Whoever spilt it knows where it is. The rest get a moment after each fall to pick their way out.
                if (body === owner || age < steadyUntil.getOrDefault(body.uuid, 0) || !stepping(body, before)) continue
                steadyUntil[body.uuid] = age + DOWN_TICKS + STEADY_TICKS
                fall(level, body)
            }
            true
        }
    }

    /**
     * Whether [body] is walking, and not merely carried: a player by the keys they hold, for sliding is no step; a creature
     * by having moved since it was at [before]. Creeping is careful enough for any floor.
     */
    private fun stepping(body: LivingEntity, before: Vec3?): Boolean {
        if (!body.onGround() || body.isPassenger || body.isCrouching || Restraints.isRestrained(body)) return false
        if (body is ServerPlayer) return body.lastClientInput.let { it.forward() || it.backward() || it.left() || it.right() }
        return before != null && body.position().subtract(before).horizontalDistance() > STEP
    }

    private fun damage(sequence: Sequence): Int = scale(BASE_DAMAGE, sequence, SequenceScaler.ScalingStrategy.MODERATE)

    companion object {
        const val IGNITE = "ignite"
        const val COLD = "cold"
        const val SHOCK = "shock"
        const val GUST = "gust"
        const val SLICK = "slick"

        /** Water, and whatever rings like metal when it is struck: iron, copper, chains, rails, anvils, of any mod. */
        fun conducts(state: BlockState): Boolean = state.fluidState.`is`(FluidTags.WATER) || state.soundType in METAL

        private val METAL = setOf(
            SoundType.METAL, SoundType.IRON, SoundType.COPPER, SoundType.COPPER_BULB, SoundType.COPPER_GRATE, SoundType.COPPER_GOLEM_STATUE,
            SoundType.CHAIN, SoundType.ANVIL, SoundType.LANTERN, SoundType.NETHERITE_BLOCK,
        )
        private val METAL_ARMOUR = setOf(
            SoundEvents.ARMOR_EQUIP_IRON, SoundEvents.ARMOR_EQUIP_GOLD, SoundEvents.ARMOR_EQUIP_CHAIN, SoundEvents.ARMOR_EQUIP_COPPER, SoundEvents.ARMOR_EQUIP_NETHERITE,
        )
        /** An arc is looked for on top first: that is where it is seen. */
        private val FACES = listOf(Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST, Direction.DOWN)

        private const val COOLDOWN_SECONDS = 4
        private const val TOUCH = 3.0
        private const val FIRE_SECONDS = 4f
        private const val COLD_REACH = 10.0
        private const val CHILL_TICKS = 5 * TICKS_PER_SECOND
        private const val ICE_RADIUS_SQ = 4.5
        private const val ICE_TICKS = 4 * TICKS_PER_SECOND
        private const val BASE_DAMAGE = 4
        private const val ARMOUR_DRAWS = 1.5f
        private const val SPREAD = 10
        private const val MAX_NODES = 256
        private const val GUST_REACH = 8.0
        /** The cosine of half the cone's angle: about thirty degrees. */
        private const val GUST_SPREAD = 0.86
        private const val SLIP_REACH = 5.0
        private const val DOWN_TICKS = TICKS_PER_SECOND
        private const val PUDDLE_TICKS = 6 * TICKS_PER_SECOND
        private const val NO_GRIP = -0.95
        /** How long a body that has just got up keeps its feet. */
        private const val STEADY_TICKS = 25
        /** What a creature covers in two ticks when it means to go somewhere, in blocks. */
        private const val STEP = 0.06
        private val SLIPPERY = modifierId("door_burning", "slick")
    }
}
