package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.net.payload.TowerPayload
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.level.block.TripWireBlock
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

/**
 * What a Student of the White Tower notices (plan, §7.3; server: `whitetower/Observation`): a trap or a hiding place turns to
 * plaster for a moment, and in a robbed chest the ghost of the thing lies on plaster, in a rim of brass, in every place it was taken from.
 */
object Observations {

    private class Pale(val at: BlockPos) { var age = 0 }

    private val pale = ArrayList<Pale>()
    private var missing: TowerPayload.Missing? = null

    val paled: List<BlockPos> get() = pale.map { it.at }
    val imprints: Int get() = missing?.things?.size ?: 0

    fun accept(payload: TowerPayload.Noticed) {
        payload.places.forEachIndexed { i, at -> pale += Pale(at).also { it.age = -minOf(i * 2, 20) } }
    }

    fun accept(payload: TowerPayload.Missing) { missing = payload }

    fun clear() {
        pale.clear()
        missing = null
    }

    fun tick() {
        pale.removeAll { ++it.age > LIFE }
    }

    fun install() {
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*>) ScreenEvents.afterExtract(screen).register { _, graphics, x, y, _ -> imprints(screen, graphics, x, y) }
        }
    }

    fun submit(context: LevelRenderContext) {
        val mc = Minecraft.getInstance()
        val level = mc.level ?: return
        val partial = mc.deltaTracker.getGameTimeDeltaPartialTick(false)
        val eye = context.levelState().cameraRenderState.pos
        val poses = context.poseStack()
        for (it in pale) {
            val age = it.age + partial
            val there = smooth(age / 9f) * (1 - smooth((age - LIFE + 22) / 22f))
            if (there <= 0.01f) continue
            val mesh = Mesh()
            // A hair over the block itself.
            for (box in shape(level, it.at)) box.inflate(0.004).let { b -> mesh.box(b.minX.toFloat(), b.minY.toFloat(), b.minZ.toFloat(), b.maxX.toFloat(), b.maxY.toFloat(), b.maxZ.toFloat(), 64f) }
            poses.pushPose()
            poses.translate(it.at.x - eye.x, it.at.y - eye.y, it.at.z - eye.z)
            // The air before it, not the stone itself, which has no light in it.
            val lit = BlockPos.containing(Vec3.atCenterOf(it.at).add(eye.subtract(Vec3.atCenterOf(it.at)).normalize()))
            mesh.submit(poses, context.submitNodeCollector(), RenderTypes.entityCutoutDissolve(Plaster.PLAIN, Casts.SHARDS), LightCoordsUtil.getLightCoords(level, lit), alpha = there)
            poses.popPose()
        }
    }

    /** The body of a block; a thread is a thread, not the plate it is stepped on by. */
    private fun shape(level: ClientLevel, at: BlockPos): List<AABB> {
        val state = level.getBlockState(at)
        if (state.block !is TripWireBlock) return state.getShape(level, at).toAabbs()
        val along = state.getValue(TripWireBlock.EAST) || state.getValue(TripWireBlock.WEST)
        val across = state.getValue(TripWireBlock.NORTH) || state.getValue(TripWireBlock.SOUTH)
        return listOfNotNull(AABB(0.0, 0.08, 0.47, 1.0, 0.13, 0.53).takeIf { along || !across }, AABB(0.47, 0.08, 0.0, 0.53, 0.13, 1.0).takeIf { across })
    }

    private fun imprints(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val gone = missing?.takeIf { it.menu == screen.menu.containerId } ?: return
        for ((n, thing) in gone.things) {
            val slot = screen.menu.slots.getOrNull(n)?.takeIf { !it.hasItem() } ?: continue
            val (x, y) = screen.leftPos + slot.x to screen.topPos + slot.y
            graphics.blit(RenderPipelines.GUI_TEXTURED, Plaster.PLAIN, x, y, (n * 7 % 48).toFloat(), (n * 13 % 48).toFloat(), 16, 16, 16, 16, 64, 64, 0xFFA3947C.toInt())
            graphics.outline(x - 1, y - 1, 18, 18, 0xFF000000.toInt() or SceneCast.BRASS)
            // The thing itself, as the game draws what a recipe still lacks: seen for what it is, and seen not to be there.
            graphics.fakeItem(thing, x, y)
            graphics.fill(x, y, x + 16, y + 16, 0x48E8DFCC)
            graphics.itemDecorations(Minecraft.getInstance().font, thing, x, y)
            if (mouseX in x until x + 16 && mouseY in y until y + 16 && screen.menu.carried.isEmpty) {
                val name = if (thing.count > 1) Component.translatable("observation.mysteries_above.lay.many", thing.hoverName, thing.count) else Component.translatable("observation.mysteries_above.lay", thing.hoverName)
                graphics.setTooltipForNextFrame(Minecraft.getInstance().font, name, mouseX, mouseY)
            }
        }
    }

    private const val LIFE = 64
}
