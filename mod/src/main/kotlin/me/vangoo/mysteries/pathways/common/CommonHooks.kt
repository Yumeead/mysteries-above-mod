package me.vangoo.mysteries.pathways.common

import me.vangoo.mysteries.ability.runtime.WorldHooks
import me.vangoo.mysteries.event.GameEvent
import me.vangoo.mysteries.item.Charms
import me.vangoo.mysteries.pathways.common.rite.Ceremonies
import me.vangoo.mysteries.pathways.common.rite.Hauntings
import me.vangoo.mysteries.pathways.common.rite.RiteGifts
import me.vangoo.mysteries.pathways.common.rite.Souls
import me.vangoo.mysteries.pathways.common.soul.Auras
import me.vangoo.mysteries.pathways.common.soul.Contemplation
import me.vangoo.mysteries.pathways.common.soul.Soul

/** What the pathways share in the world: the rites with what they leave behind, the soul and the sight of it, the ward on one, faces seen and laws standing. */
object CommonHooks : WorldHooks {

    override fun install() {
        RiteGifts.install()
        Souls.install()
        // Who has seen whose face: the Faceless's gallery, the pendulum's list, the Sheriff's dossiers.
        Faces.install()
        // A Prohibition of teleportation stops a pearl or a chorus fruit before it is used.
        Prohibitions.install()
        Auras.install()
        Contemplation.install()
        Soul.install()
    }

    /** The rites of every pathway leave these behind: a day of luck, a bank of mist. */
    override fun onEvent(event: GameEvent) {
        RiteGifts.onEvent(event)
        Charms.onEvent(event)
        Contemplation.onEvent(event)
    }

    override fun reset() {
        Ceremonies.reset()
        Hauntings.reset()
        Souls.reset()
        Charms.reset()
        SoulWard.reset()
        Auras.reset()
        Contemplation.reset()
        Soul.reset()
    }
}
