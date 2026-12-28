package me.vangoo.mysteries

import me.vangoo.mysteries.pathways.whitetower.WhiteTower
import me.vangoo.mysteries.pathways.visionary.Visionary
import me.vangoo.mysteries.pathways.sun.Sun
import me.vangoo.mysteries.pathways.tyrant.Tyrant
import me.vangoo.mysteries.pathways.justiciar.Justiciar
import me.vangoo.mysteries.pathways.fool.Fool
import me.vangoo.mysteries.pathways.error.Error
import me.vangoo.mysteries.pathways.door.Door
import me.vangoo.mysteries.pathways.death.Death
import me.vangoo.mysteries.pathways.common.CommonHooks
import me.vangoo.mysteries.ability.Restraints
import me.vangoo.mysteries.ability.Disguise
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.creature.Creatures
import me.vangoo.mysteries.beyonder.AbilityRequests
import me.vangoo.mysteries.beyonder.BeyonderStore
import me.vangoo.mysteries.effect.Eyes
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.entity.Ephemeral
import me.vangoo.mysteries.entity.ModEntities
import me.vangoo.mysteries.item.Ingredients
import me.vangoo.mysteries.item.Loot
import me.vangoo.mysteries.item.ModComponents
import me.vangoo.mysteries.item.ModItems
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.server.MysteriesCommand
import me.vangoo.mysteries.world.Otherworlds
import me.vangoo.mysteries.world.SpiritWorld
import net.fabricmc.api.ModInitializer
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import org.slf4j.LoggerFactory

/**
 * The shared entrypoint: everything the client and a dedicated server need alike.
 * The client half is [me.vangoo.mysteries.client.MysteriesAboveClient].
 */
object MysteriesAboveMod : ModInitializer {

    private val log = LoggerFactory.getLogger(MOD_ID)

    override fun onInitialize() {
        // Packet types are registered on both sides and from exactly here: a client that
        // registered a different set from the server is "sometimes broken", not an error.
        ModChannels.registerTypes()

        // The component before the item: the item already requires it.
        ModComponents.register()
        ModItems.register()
        Ingredients.register()
        Loot.install()
        ModEntities.register()
        me.vangoo.mysteries.pathways.whitetower.arts.Conjured.register()

        // The sensory vocabulary: particles and sounds are registered on both sides — the
        // server sends them in packets, the client draws and plays them.
        ModParticles.register()
        ModSounds.register()

        // The ability backbone: the Beyonder registry, cooldowns, messaging, the cast executor.
        // Each further phase adds its own service here.
        AbilityServices.bootstrap()

        // The creature engine (phase 12): three datapack registries and the hooks that wake a mind
        // in every creature that enters a level. Before Death and the Marionettes on purpose — their
        // load hooks must strip a servant's or a puppet's will after the mind is rebuilt, not before.
        Creatures.registerData()
        Creatures.install()
        Ephemeral.install()

        // Each pathway joins with everything it keeps in the world. The order is that of the hooks, and it matters: chat goes
        // to a bound soul, then to a worn puppet, then to a borrowed face, and only then to a telepath.
        AbilityServices.attach(ModPathways)
        AbilityServices.attach(CommonHooks)
        AbilityServices.attach(Error)
        AbilityServices.attach(Fool)

        // A borrowed face is a lie told to each client separately, so a player who joins while
        // the mask is up has to be told it too — the one gap the vanilla join sequence leaves.
        Disguise.install()

        // The worlds beyond are data in themselves, but a player who left the game inside one would
        // stay there forever: the session that could bring them back goes out together with
        // their connection. Each world registers itself; the Underworld and the Mind World with their pathways.
        Otherworlds.install()
        SpiritWorld.install()

        AbilityServices.attach(Death)
        AbilityServices.attach(Sun)
        AbilityServices.attach(Tyrant)
        AbilityServices.attach(Justiciar)
        Restraints.install()
        me.vangoo.mysteries.ability.Numbness.install()
        AbilityServices.attach(Door)
        AbilityServices.attach(Visionary)
        AbilityServices.attach(WhiteTower)

        // The suns in a Seeker's eyes are synced to every client, so both sides must know the attachment.
        Eyes.install()

        // Last on purpose: the handlers above still change a Beyonder on the way out (a
        // Marionettist leaving their puppet), and the save must see the result.
        BeyonderStore.install()

        // Every player intent: the cast key, the wheel, Z/X and the group hotkeys. An absent
        // identity means "whatever is selected" — the server picks it, as it always has.
        ModChannels.ABILITY_ACTION.receiveOnServer { payload, context ->
            AbilityRequests.act(context.player(), payload)
        }

        CommandRegistrationCallback.EVENT.register { dispatcher, _, _ -> MysteriesCommand.register(dispatcher) }

        log.info(
            "Mysteries Above: спільна частина піднялась — каналів {}, шляхів {}",
            ModChannels.all.size,
            ModPathways.all.size,
        )
    }
}
