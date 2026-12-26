package me.vangoo.mysteries.pathways.whitetower.arts

import com.mojang.serialization.MapCodec
import me.vangoo.domain.spells.Essence
import me.vangoo.mysteries.modId
import net.minecraft.core.BlockPos
import net.minecraft.core.HolderLookup
import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientGamePacketListener
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket
import net.minecraft.resources.ResourceKey
import net.minecraft.server.level.ServerLevel
import net.minecraft.util.RandomSource
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.BaseEntityBlock
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.RenderShape
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BlockEntityType
import net.minecraft.world.level.block.state.BlockBehaviour
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.StateDefinition
import net.minecraft.world.level.block.state.properties.BooleanProperty
import net.minecraft.world.level.block.state.properties.IntegerProperty
import net.minecraft.world.level.material.PushReaction
import net.minecraft.world.level.storage.ValueInput
import net.minecraft.world.level.storage.ValueOutput
import net.minecraft.world.phys.shapes.CollisionContext
import net.minecraft.world.phys.shapes.Shapes
import net.minecraft.world.phys.shapes.VoxelShape

/**
 * A block a spell has put into the world for a while: a wall of ice, a boulder, a red-hot crust. It remembers what stood there
 * and gives the place back by a scheduled tick, which is saved with the chunk: neither a restart nor a crash leaves it behind.
 * What it looks like is a vanilla block's state ([ConjuredEntity.look]); one that nobody can stand on ([SOLID] is false) is drawn
 * as its essence alone.
 */
class Conjured(properties: Properties) : BaseEntityBlock(properties) {

    init {
        registerDefaultState(stateDefinition.any().setValue(SOLID, true).setValue(LIGHT, 0))
    }

    override fun codec(): MapCodec<out BaseEntityBlock> = CODEC
    override fun createBlockStateDefinition(builder: StateDefinition.Builder<Block, BlockState>) { builder.add(SOLID, LIGHT) }
    override fun newBlockEntity(pos: BlockPos, state: BlockState): BlockEntity = ConjuredEntity(pos, state)
    override fun getRenderShape(state: BlockState): RenderShape = RenderShape.INVISIBLE
    override fun getShape(state: BlockState, level: BlockGetter, pos: BlockPos, context: CollisionContext): VoxelShape = if (state.getValue(SOLID)) Shapes.block() else Shapes.empty()
    override fun propagatesSkylightDown(state: BlockState): Boolean = true
    override fun getLightDampening(state: BlockState): Int = 0

    override fun spawnDestroyParticles(level: Level, player: Player, pos: BlockPos, state: BlockState) {
        val look = (level.getBlockEntity(pos) as? ConjuredEntity)?.look ?: return
        level.levelEvent(player, PARTICLES, pos, getId(look))
    }

    override fun tick(state: BlockState, level: ServerLevel, pos: BlockPos, random: RandomSource) = undo(level, pos)

    companion object {
        val CODEC: MapCodec<Conjured> = simpleCodec(::Conjured)
        val SOLID: BooleanProperty = BooleanProperty.create("solid")
        val LIGHT: IntegerProperty = IntegerProperty.create("light", 0, 15)
        private const val PARTICLES = 2001

        private val KEY = ResourceKey.create(Registries.BLOCK, modId("conjured"))

        /** The mod's first block of its own. No item: nobody can pick it up. */
        val BLOCK: Block = Registry.register(
            BuiltInRegistries.BLOCK, KEY,
            Conjured(
                BlockBehaviour.Properties.of().setId(KEY).strength(0.8f, 0.8f).noLootTable().noOcclusion().pushReaction(PushReaction.BLOCK)
                    .lightLevel { it.getValue(LIGHT) }.isSuffocating { _, _, _ -> false }.isViewBlocking { _, _, _ -> false }.isValidSpawn { _, _, _, _ -> false },
            ),
        )

        val ENTITY: BlockEntityType<ConjuredEntity> = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, modId("conjured"), BlockEntityType(::ConjuredEntity, setOf(BLOCK)))

        /** Declaring is registering, as in `ModItems`; called before the registries close. */
        fun register() = Unit

        /** Whether a spell may put a block at [pos]: over [ground], in place of the block itself; else only where a hand could. */
        fun fits(level: ServerLevel, pos: BlockPos, ground: Boolean = false): Boolean {
            val state = level.getBlockState(pos)
            if (!level.isInWorldBounds(pos) || state.hasBlockEntity()) return false
            if (!ground) return state.canBeReplaced() && state.fluidState.isEmpty
            return !state.isAir && state.fluidState.isEmpty && state.getDestroySpeed(level, pos) in 0f..50f && state.isCollisionShapeFullBlock(level, pos)
        }

        /** Puts it there for [ticks]. [look]: what it is drawn as; `null` is the essence itself, and one walks through it. */
        fun put(level: ServerLevel, pos: BlockPos, essence: Essence, look: BlockState?, ticks: Int, light: Int = 0): Boolean {
            val was = level.getBlockState(pos)
            if (!level.setBlock(pos, BLOCK.defaultBlockState().setValue(SOLID, look != null).setValue(LIGHT, light), Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE)) return false
            val entity = level.getBlockEntity(pos) as? ConjuredEntity ?: return false
            entity.was = was
            entity.look = look
            entity.essence = essence
            entity.until = level.levelData.gameTime + ticks
            entity.setChanged()
            level.scheduleTick(pos.immutable(), BLOCK, ticks)
            return true
        }

        fun at(level: BlockGetter, pos: BlockPos): ConjuredEntity? = if (level.getBlockState(pos).block === BLOCK) level.getBlockEntity(pos) as? ConjuredEntity else null

        fun undo(level: ServerLevel, pos: BlockPos) {
            val entity = at(level, pos) ?: return
            entity.look?.let { level.levelEvent(PARTICLES, pos, getId(it)) }
            level.setBlock(pos, entity.was, Block.UPDATE_ALL)
        }
    }
}

class ConjuredEntity(pos: BlockPos, state: BlockState) : BlockEntity(Conjured.ENTITY, pos, state) {
    var was: BlockState = Blocks.AIR.defaultBlockState()
    var look: BlockState? = null
    var essence: Essence = Essence.STONE
    var until = 0L
    /** For the client: when it first saw it, so that it can be seen growing. */
    @Transient var seen = -1L

    override fun loadAdditional(input: ValueInput) {
        super.loadAdditional(input)
        was = input.read("was", BlockState.CODEC).orElse(Blocks.AIR.defaultBlockState())
        look = input.read("look", BlockState.CODEC).orElse(null)
        essence = input.getString("essence").map { id -> Essence.entries.firstOrNull { it.id == id } }.orElse(null) ?: Essence.STONE
        until = input.getLongOr("until", 0L)
    }

    override fun saveAdditional(output: ValueOutput) {
        super.saveAdditional(output)
        output.store("was", BlockState.CODEC, was)
        output.storeNullable("look", BlockState.CODEC, look)
        output.putString("essence", essence.id)
        output.putLong("until", until)
    }

    override fun getUpdateTag(registries: HolderLookup.Provider): CompoundTag = saveCustomOnly(registries)
    override fun getUpdatePacket(): Packet<ClientGamePacketListener> = ClientboundBlockEntityDataPacket.create(this)
}
