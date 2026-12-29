package me.vangoo.mysteries.gametest

import net.minecraft.client.CameraType
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3

private const val SCENE = "tyrant"

private fun CreatureScene.Stage.camera(type: CameraType) = context.runOnClient<Throwable> { it.options.cameraType = type }

/** One blow at the creature, from where the player stands. */
private fun CreatureScene.Stage.strike(harm: Float = 6f) = on { srv ->
    val beast = beast(srv)
    beast.invulnerableTime = 0
    beast.hurtServer(srv.overworld(), srv.overworld().damageSources().playerAttack(me(srv)), harm)
}

/** The player is where they were, whatever has carried them off, and dry. */
private fun CreatureScene.Stage.back(z: Double = 0.5, pitch: Float = 4f, rest: Int = 30) {
    context.waitTicks(rest)
    on { srv -> me(srv).let { p: ServerPlayer -> p.deltaMovement = Vec3.ZERO; p.health = p.maxHealth; p.clearFire() } }
    stand(0.5, z, 0f, pitch)
}

/** Seq. 9 and 8: a lunge, scales under a blow, the sea in a fist, and a wrath. */
class TyrantCreatureRageClientGameTest : CreatureScene(SCENE, {
    stand(0.5, 0.5, 0f, 4f)
    creature("tyrant_murloc_9", 0.5, 8.5, 180f, still = false)
    use("sea_lunge")
    series("lunge", 2, 4, 6, 8, 10, 12, 15, 20)
    back()
    creature("tyrant_murloc_9", 0.5, 3.2, 180f)
    use("illusory_scales")
    strike()
    series("scales", 1, 3, 5, 8, 11, 14, 18)
    creature("tyrant_deep_diver_8", 0.5, 4.5, 180f)
    use("raging_blow")
    series("fist", 3, 7, 11, 15, 17, 19, 21, 25)
    back()
    creature("tyrant_deep_diver_8", 0.5, 4.5, 180f)
    use("wrath")
    series("wrath", 3, 8, 14, 30, 60)
})

/** Seq. 7: a wave, a film, a trident that turns after its mark, living water; and the curtain of Seq. 6 that falls. */
class TyrantCreatureWaterClientGameTest : CreatureScene(SCENE, {
    stand(0.5, 0.5, 0f, 4f)
    creature("tyrant_deep_diver_8", 0.5, 9.5, 180f)
    use("azure_wave")
    series("wave", 4, 9, 14, 18, 22, 26, 30, 36)
    back()
    creature("tyrant_deep_diver_8", 0.5, 7.0, 180f)
    use("water_film")
    series("film", 3, 7, 10, 13, 16, 24, 40)
    back(rest = 120)
    creature("tyrant_deep_diver_8", 0.5, 11.0, 180f)
    use("precise_throw")
    series("throw", 4, 9, 13, 15, 16, 17, 18, 20)
    back()
    creature("tyrant_deep_diver_8", 0.5, 4.5, 180f)
    use("restorative_water")
    series("living", 3, 8, 14, 30, 60)
    creature("tyrant_siren_5", 0.5, 8.5, 180f)
    use("water_curtain")
    series("curtain", 5, 10, 20, 45, 68, 72, 76, 80, 86)
})

/** Seq. 6 and the bonds of Seq. 5: blades on the arms and off them, a breath and a squall, a whirl. */
class TyrantCreatureWindClientGameTest : CreatureScene(SCENE, {
    for (x in -5..5) for (z in 2..9) if ((x + z) % 3 == 0) on { it.overworld().setBlockAndUpdate(origin.offset(x, 0, z), Blocks.SHORT_GRASS.defaultBlockState()) }
    stand(0.5, 0.5, 0f, 4f)
    creature("tyrant_siren_5", 0.5, 6.5, 180f)
    use("windblades")
    series("blades", 3, 8, 13, 17, 22, 24, 26, 29, 31, 36, 40)
    back()
    creature("tyrant_sea_condor_6", 0.5, 6.5, 180f)
    use("windblades")
    series("condor", 5, 14, 22, 25)
    back()
    creature("tyrant_siren_5", 0.5, 5.0, 180f)
    use("pressure_wave")
    series("squall", 3, 7, 10, 12, 14, 17, 22)
    back()
    creature("tyrant_siren_5", 0.5, 6.0, 180f)
    camera(CameraType.THIRD_PERSON_BACK)
    use("wind_binding")
    series("bonds", 3, 10, 25, 45)
    camera(CameraType.FIRST_PERSON)
})

/** Seq. 5: a lightning, a deluge, and the siren's song from the first wave to the fifth, for a listener who stays. */
class TyrantCreatureStormClientGameTest : CreatureScene(SCENE, {
    stand(0.5, 0.5, 0f, 4f)
    creature("tyrant_siren_5", 0.5, 8.0, 180f)
    camera(CameraType.THIRD_PERSON_BACK)
    use("lightning_strike")
    series("bolt", 4, 9, 12, 14, 15, 17, 20)
    back(rest = 50)
    use("deluge")
    series("deluge", 10, 24, 34, 40, 70, 120)
    camera(CameraType.FIRST_PERSON)
    back(rest = 120)
    creature("tyrant_siren_5", 0.5, 9.5, 180f)
    use("charm")
    series("charm", 6, 12, 18, 32, 52, 72, 92, 104, 120, 140, 160)
})

/** The Despot: lightnings after whoever runs, a voice of thunder, and three waves at once. */
class TyrantCreatureBossClientGameTest : CreatureScene("boss", {
    stand(0.5, 0.5, 0f, 4f)
    creature("drowned_despot", 0.5, 9.5, 180f)
    use("storm_mark")
    series("mark", 10, 22, 27, 34, 39, 46, 52, 64)
    back()
    use("thunder_roar")
    series("roar", 6, 14, 19, 21, 23, 26, 32)
    back(rest = 60)
    use("tidal_crash")
    series("crash", 6, 13, 18, 23, 28, 34)
})
