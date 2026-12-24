package me.vangoo.mysteries.gametest

import me.vangoo.mysteries.client.render.Rents
import me.vangoo.mysteries.client.render.TowerSpike
import me.vangoo.mysteries.client.render.WorldEffects
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.entity.state.EntityRenderState
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.Mannequin
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3

/**
 * Phase 0 of the White Tower plan, the client half: plaster casts, things taken apart, the mirror. Throwaway.
 * The screenshots land in `mod/build/run/clientGameTest/screenshots`.
 */
@Suppress("UnstableApiUsage")
class TowerSpikeClientGameTest : FabricClientGameTest {

    override fun runTest(context: ClientGameTestContext) {
        if (skipped()) return
        context.worldBuilder().create().use { world ->
            world.connection.waitForChunksRender()
            val server = world.server
            for (line in listOf(
                "gamerule doDaylightCycle false", "gamerule doMobSpawning false", "time set noon", "gamemode creative @a",
                "fill ~-12 ~-1 ~-8 ~12 ~-1 ~16 minecraft:stone_bricks", "fill ~-12 ~ ~-8 ~12 ~6 ~16 minecraft:air",
                "fill ~-12 ~ ~9 ~12 ~5 ~9 minecraft:spruce_planks", "tp @a ~ ~ ~ 0 8",
            )) server.runCommand(line)
            context.waitTicks(20)
            context.runOnClient<Throwable> { it.gui.hud.toggle() }

            fun <T> client(block: (Minecraft) -> T): T = context.computeOnClient<T, Throwable> { block(it) }
            fun shots(name: String, ages: List<Int>) {
                var now = 0
                for (age in ages) {
                    context.waitTicks(age - now)
                    now = age
                    client { WorldEffects.held = true }
                    context.takeScreenshot("tower-$name-%03d".format(age))
                    client { WorldEffects.held = false }
                }
                client { TowerSpike.clear() }
            }

            client { mc ->
                val feet = mc.player!!.position()
                fun stand(x: Double, z: Double, known: Boolean, body: LivingEntity, vararg worn: Pair<EquipmentSlot, ItemStack>, pose: (LivingEntityRenderState) -> Unit = {}) {
                    worn.forEach { (slot, stack) -> body.setItemSlot(slot, stack) }
                    body.yRot = 180f; body.yBodyRot = 180f; body.yBodyRotO = 180f; body.yHeadRot = 180f; body.yHeadRotO = 180f
                    val at = feet.add(x, 0.0, z)
                    val state: EntityRenderState = Rents.figure(body, at, null)
                    pose(state as LivingEntityRenderState)
                    TowerSpike.cast(state, at, body.bbHeight, known, 70)
                }
                fun man() = Mannequin.create(EntityTypes.MANNEQUIN, mc.level!!)!!
                fun mob(type: EntityType<out LivingEntity>) = type.create(mc.level!!, EntitySpawnReason.COMMAND) as LivingEntity
                stand(3.2, 5.0, false, man()) { it.walkAnimationPos = 2.2f; it.walkAnimationSpeed = 0.9f; it.bodyRot = 130f; it.yRot = 0f }
                stand(1.6, 4.6, false, man(), EquipmentSlot.HEAD to ItemStack(Items.IRON_HELMET), EquipmentSlot.CHEST to ItemStack(Items.DIAMOND_CHESTPLATE), EquipmentSlot.LEGS to ItemStack(Items.IRON_LEGGINGS), EquipmentSlot.FEET to ItemStack(Items.LEATHER_BOOTS), EquipmentSlot.MAINHAND to ItemStack(Items.IRON_SWORD))
                stand(0.0, 4.6, true, man(), EquipmentSlot.MAINHAND to ItemStack(Items.TORCH))
                stand(-1.6, 4.6, false, mob(EntityTypes.VILLAGER))
                stand(-3.4, 5.2, false, mob(EntityTypes.IRON_GOLEM))
            }
            shots("cast", listOf(6, 14, 18, 22, 28, 44, 60, 76, 82, 88))

            client { mc ->
                val feet = mc.player!!.position()
                TowerSpike.item(ItemStack(Items.DIAMOND_SWORD), feet.add(2.3, 1.9, 3.4), 80f)
                TowerSpike.item(ItemStack(Items.CLOCK), feet.add(0.8, 1.9, 3.2), 80f)
                TowerSpike.sign("door_blink", feet.add(-0.8, 1.9, 3.2), 80f)
                TowerSpike.item(ItemStack(Items.BOW), feet.add(-2.3, 1.9, 3.4), 80f)
                TowerSpike.block(Blocks.FURNACE.defaultBlockState(), feet.add(1.8, 0.5, 3.4), 80f)
                TowerSpike.item(ItemStack(Items.CHEST), feet.add(0.0, 0.5, 3.4), 80f)
                TowerSpike.block(Blocks.STONECUTTER.defaultBlockState(), feet.add(-1.8, 0.5, 3.4), 80f)
            }
            shots("parts", listOf(2, 8, 12, 16, 20, 30, 50, 82, 88, 94, 104))

            server.runCommand("summon minecraft:zombie ~1 ~ ~5 {NoAI:1b,Rotation:[180f,0f],equipment:{chest:{id:\"minecraft:golden_chestplate\",count:1}}}")
            context.waitTicks(10)
            fun body(mc: Minecraft) = mc.level!!.entitiesForRendering().first { it.type == EntityTypes.ZOMBIE }
            client { TowerSpike.mirror(body(it), null) }
            context.waitTicks(12)
            context.takeScreenshot("tower-mirror-still")
            client { TowerSpike.mirror(body(it), Vec3(0.55, 0.18, 0.0)) }
            context.waitTicks(12)
            context.takeScreenshot("tower-mirror-pinched")
            client { TowerSpike.clear(); it.gui.hud.toggle() }
        }
    }
}
