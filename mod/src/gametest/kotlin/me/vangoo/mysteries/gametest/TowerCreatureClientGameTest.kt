package me.vangoo.mysteries.gametest

import me.vangoo.domain.valueobjects.AbilityIdentity
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.event.CreatureCast
import net.minecraft.client.CameraType
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.projectile.arrow.Arrow
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

private const val SCENE = "whitetower"

private fun CreatureScene.Stage.camera(type: CameraType) = context.runOnClient<Throwable> { it.options.cameraType = type }

/** The player is whole and sturdy, with [item] in hand. */
private fun CreatureScene.Stage.arm(item: Item) {
    for (line in listOf("effect clear @a", "effect give @a minecraft:resistance infinite 2 true", "effect give @a minecraft:fire_resistance infinite 0 true")) server.runCommand(line)
    on { me(it).run { setItemInHand(InteractionHand.MAIN_HAND, ItemStack(item)); health = maxHealth; clearFire() } }
    context.waitTicks(4)
}

private fun CreatureScene.Stage.strike(arrow: Boolean = false) = on { srv ->
    val (me, beast) = me(srv) to beast(srv)
    beast.health = beast.maxHealth
    beast.invulnerableTime = 0
    val sources = srv.overworld().damageSources()
    beast.hurtServer(srv.overworld(), if (arrow) sources.arrow(Arrow(srv.overworld(), me, ItemStack(Items.ARROW), me.mainHandItem), me) else sources.playerAttack(me), 6f)
}

private fun CreatureScene.Stage.wound() = on { srv ->
    me(srv).run { health = maxHealth; invulnerableTime = 0; hurtServer(srv.overworld(), srv.overworld().damageSources().generic(), 14f) }
}

/** Seq. 9 to 7: a weapon read, a blow aped, a weak spot gone for. */
class TowerCreatureBladeClientGameTest : CreatureScene(SCENE, {
    arm(Items.IRON_SWORD)
    stand(0.5, 0.5, 0f, 12f)
    creature("whitetower_manticore_9", 0.5, 4.0, 180f)
    use("read_weapon")
    series("read-own", 2, 5, 9, 15, 22, 28, 32, 36)
    strike()
    series("dulled", 1, 3, 8, 14, 20)
    context.waitTicks(10)
    arm(Items.IRON_AXE)
    camera(CameraType.THIRD_PERSON_FRONT)
    use("read_weapon")
    series("read-front", 3, 9, 15, 22, 30, 35)
    camera(CameraType.FIRST_PERSON)

    arm(Items.IRON_SWORD)
    stand(0.5, 0.5, 0f, 4f)
    creature("whitetower_cave_monkey_8", 0.5, 4.5, 180f, still = false)
    strike()
    context.waitTicks(12)
    use("ape")
    series("ape", 2, 7, 12, 15, 17, 19, 22, 28)
    context.waitTicks(20)
    arm(Items.BOW)
    creature("whitetower_cave_monkey_8", 0.5, 8.5, 180f, still = false)
    strike(arrow = true)
    use("ape")
    series("ape-bow", 6, 12, 15, 17, 19)
    context.waitTicks(20)

    arm(Items.IRON_SWORD)
    creature("whitetower_phantom_python_7", 0.5, 5.0, 180f, still = false)
    on { me(it).swing(InteractionHand.MAIN_HAND) }
    use("deduction_keen")
    series("weak-own", 2, 5, 9, 14, 18, 21, 24, 28, 40)
    context.waitTicks(100)
    camera(CameraType.THIRD_PERSON_FRONT)
    creature("whitetower_phantom_python_7", 0.5, 5.0, 180f, still = false)
    on { me(it).swing(InteractionHand.MAIN_HAND) }
    use("deduction_keen")
    series("weak-front", 2, 6, 12, 18, 22, 26, 34)
    camera(CameraType.FIRST_PERSON)
})

/** Seq. 6: a power wound between the palms, thrown and knocked out; and one's own current followed and torn. */
class TowerCreatureWindClientGameTest : CreatureScene(SCENE, {
    arm(Items.AIR)
    stand(0.5, 0.5, 0f, 8f)
    creature("whitetower_chameleon_6", 0.5, 5.0, 180f)
    use("imitation")
    series("wind", 2, 7, 13, 20, 26, 29, 32, 36, 42)
    context.waitTicks(30)
    stand(0.5, 0.5, 0f, 8f)
    use("imitation")
    series("knocked", 12)
    strike()
    series("knocked", 14, 17, 22)
    context.waitTicks(20)
    for (view in listOf(CameraType.FIRST_PERSON, CameraType.THIRD_PERSON_FRONT)) {
        camera(view)
        stand(0.5, 0.5, 0f, 8f)
        on { AbilityServices.publish(CreatureCast(me(it), AbilityIdentity.of("fool_air_bullet"), 6)) }
        use("analysis")
        series("tear-${view.name.lowercase().take(5)}", 3, 10, 20, 32, 41, 45, 52, 70)
        context.waitTicks(10)
        creature("whitetower_chameleon_6", 0.5, 5.0, 180f)
    }
    camera(CameraType.FIRST_PERSON)
})

/** Seq. 5: the mirror and the composed spells; then the same in a wild Beyonder's hands. */
class TowerCreatureMagisterClientGameTest : CreatureScene(SCENE, {
    arm(Items.AIR)
    stand(0.5, 0.5, 0f, 4f)
    for ((who, id) in listOf("beholder" to "whitetower_void_beholder_5", "human" to "wild_beyonder")) {
        creature(id, 0.5, 6.0, 180f)
        wound()
        use("mirror_curse")
        series("mirror-$who", 3, 8, 14, 22, 30, 34, 42, 54, 66, 72)
        context.waitTicks(20)
        arm(Items.AIR)
        for (time in 1..3) {
            use("spellcast")
            series("spell-$who$time", 3, 8, 14, 20, 23, 25, 27, 30, 36, 46)
            context.waitTicks(40)
            on { srv -> net.minecraft.core.BlockPos.betweenClosed(origin.offset(-8, -1, -8), origin.offset(8, 4, 16)).forEach { if (srv.overworld().getBlockState(it).`is`(net.minecraft.world.level.block.Blocks.FIRE)) srv.overworld().removeBlock(it, false) } }
            arm(Items.AIR)
            stand(0.5, 0.5, 0f, 4f)
        }
    }
    arm(Items.IRON_SWORD)
    use("read_weapon")
    series("read-human", 9, 20)
    context.waitTicks(20)
    use("imitation")
    series("wind-human", 6, 14, 24, 30, 34)
})
