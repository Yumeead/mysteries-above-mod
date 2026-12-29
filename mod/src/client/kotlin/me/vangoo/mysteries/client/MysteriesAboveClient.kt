package me.vangoo.mysteries.client

import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.model.npc.VillagerModel
import net.minecraft.client.model.EntityModel
import net.minecraft.client.renderer.entity.LivingEntityRenderer
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState
import me.vangoo.mysteries.client.render.Currents
import me.vangoo.mysteries.client.render.MindBody
import me.vangoo.mysteries.MOD_ID
import me.vangoo.mysteries.client.beyonder.ClientAbilityState
import me.vangoo.mysteries.client.dev.WheelShots
import me.vangoo.mysteries.client.beyonder.ClientMarionettes
import me.vangoo.mysteries.client.beyonder.SanityAmbience
import me.vangoo.mysteries.client.render.BbModelRenderer
import me.vangoo.mysteries.client.render.CreatureMoves
import me.vangoo.mysteries.client.render.HumanRenderer
import me.vangoo.mysteries.client.render.MarionetteRenderer
import me.vangoo.mysteries.client.render.PaperScrapParticle
import me.vangoo.mysteries.client.screen.ChoiceScreen
import me.vangoo.mysteries.client.render.SpiritGlyphParticle
import me.vangoo.mysteries.client.render.DragonScales
import me.vangoo.mysteries.client.render.Drenched
import me.vangoo.mysteries.client.render.BeastArms
import me.vangoo.mysteries.client.render.Films
import me.vangoo.mysteries.client.render.FishScales
import me.vangoo.mysteries.client.render.Gales
import me.vangoo.mysteries.client.render.Rages
import me.vangoo.mysteries.client.render.SoulLight
import me.vangoo.mysteries.client.render.Tides
import me.vangoo.mysteries.client.render.SunEyesLayer
import me.vangoo.mysteries.client.render.SpiritLightParticle
import me.vangoo.mysteries.client.render.SpiritMoteParticle
import me.vangoo.mysteries.client.render.MindMoteParticle
import me.vangoo.mysteries.client.render.SpiritBodies
import me.vangoo.mysteries.client.render.SpiritThreads
import me.vangoo.mysteries.client.render.WorldEffects
import me.vangoo.mysteries.client.hud.DangerArrows
import me.vangoo.mysteries.client.render.PuppetSkins
import me.vangoo.mysteries.client.screen.FaceGalleryScreen
import me.vangoo.mysteries.client.hud.Dread
import me.vangoo.mysteries.client.hud.AngerHud
import me.vangoo.mysteries.client.hud.HintHud
import me.vangoo.mysteries.client.hud.PracticeHud
import me.vangoo.mysteries.effect.ModParticles
import me.vangoo.mysteries.entity.ModEntities
import me.vangoo.mysteries.client.hud.AbilityHud
import me.vangoo.mysteries.client.hud.MarionetteHud
import me.vangoo.mysteries.client.hud.SpiritualityHud
import me.vangoo.mysteries.client.hud.BottomHud
import me.vangoo.mysteries.client.input.ModKeys
import me.vangoo.mysteries.client.net.receiveOnClient
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.TowerPayload
import net.fabricmc.api.ClientModInitializer
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.particle.v1.ParticleProviderRegistry
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback
import net.minecraft.client.model.player.PlayerModel
import net.minecraft.client.renderer.entity.RenderLayerParent
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.world.entity.EntityTypes
import org.slf4j.LoggerFactory

/**
 * The client entrypoint. Everything absent on a dedicated server is loaded from here — and
 * compiles only in the `client` source set.
 */
object MysteriesAboveClient : ClientModInitializer {

    private val log = LoggerFactory.getLogger("$MOD_ID/client")

    override fun onInitializeClient() {
        // The first thing done: after this both the HUD and the keys read the settings as
        // something that already exists.
        ClientOptions.load()
        me.vangoo.mysteries.client.render.Swaying.install()
        if (System.getenv("MYSTERIES_WHEEL_SHOTS") != null) WheelShots.install()

        // Both snapshots land in the client store and nowhere else: the HUD, the wheel and the
        // book all draw from it.
        ModChannels.ABILITY_ROSTER.receiveOnClient { payload, _ -> ClientAbilityState.accept(payload) }
        ModChannels.ABILITY_STATE.receiveOnClient { payload, _ -> ClientAbilityState.accept(payload) }

        // Fool's threads. A third store beside the two above, and separate for the same reason
        // they are separate from each other: its packet arrives only for the one player holding
        // puppets, and never at all for anybody else.
        ModChannels.MARIONETTE_STATE.receiveOnClient { payload, _ -> ClientMarionettes.accept(payload) }
        ModChannels.THREAD_SIGHT.receiveOnClient { payload, _ -> SpiritThreads.accept(payload) }

        // An ability waiting on a pick. The screen holds the whole offer; nothing is stored here.
        ModChannels.CHOICE_OFFER.receiveOnClient { payload, context -> context.client().gui.setScreen(ChoiceScreen(payload)) }

        // A power that did not come, and the light of one that did: both are drawn here, by this client alone.
        ModChannels.HINT.receiveOnClient { payload, _ -> HintHud.accept(payload) }
        ModChannels.SPIRIT_VILLAGE.receiveOnClient { payload, _ -> me.vangoo.mysteries.client.render.SpiritVisions.accept(payload) }
        ModChannels.SPIRIT_MARK.receiveOnClient { payload, _ -> me.vangoo.mysteries.client.render.SpiritVisions.accept(payload) }
        ModChannels.SANITY_THREAT.receiveOnClient { payload, _ -> Dread.accept(payload) }
        ModChannels.DANGER.receiveOnClient { payload, _ -> DangerArrows.accept(payload) }
        ModChannels.DOSSIERS.receiveOnClient { payload, _ -> me.vangoo.mysteries.client.beyonder.ClientDossiers.accept(payload) }
        ModChannels.RECOLLECTIONS.receiveOnClient { payload, _ -> me.vangoo.mysteries.client.beyonder.ClientMemory.accept(payload) }
        ModChannels.MINIATURE.receiveOnClient { payload, _ -> me.vangoo.mysteries.client.render.DreamMiniature.accept(payload) }
        ModChannels.TOWER.receiveOnClient { payload, _ ->
            when (payload) {
                is TowerPayload.Shelf -> me.vangoo.mysteries.client.beyonder.ClientLibrary.accept(payload)
                is TowerPayload.Runes -> me.vangoo.mysteries.client.render.RuneTablets.accept(payload)
                is TowerPayload.Clue -> me.vangoo.mysteries.client.render.Deductions.accept(payload)
                is TowerPayload.Noticed -> me.vangoo.mysteries.client.render.Observations.accept(payload)
                is TowerPayload.Missing -> me.vangoo.mysteries.client.render.Observations.accept(payload)
                is TowerPayload.Used -> me.vangoo.mysteries.client.render.Tracing.accept(payload)
                is TowerPayload.Mastered -> me.vangoo.mysteries.client.render.Imitations.accept(payload)
                is TowerPayload.Worn -> me.vangoo.mysteries.client.render.Imitations.accept(payload)
                is TowerPayload.Remains -> me.vangoo.mysteries.client.render.Fallen.accept(payload)
                is TowerPayload.Pulled -> me.vangoo.mysteries.client.render.Unwinding.accept(payload)
                is TowerPayload.Trace -> me.vangoo.mysteries.client.render.Tracing.accept(payload)
                is TowerPayload.Traced -> me.vangoo.mysteries.client.render.Tracing.accept(payload)
                is TowerPayload.Undone -> me.vangoo.mysteries.client.render.Tracing.accept(payload)
                is TowerPayload.Making -> me.vangoo.mysteries.client.render.Imitations.accept(payload)
                is TowerPayload.Made -> me.vangoo.mysteries.client.render.Imitations.accept(payload)
                is TowerPayload.Arts -> me.vangoo.mysteries.client.beyonder.ClientArts.accept(payload)
                is TowerPayload.Drawn -> me.vangoo.mysteries.client.render.arts.Drawings.accept(payload)
                is TowerPayload.Mirror -> me.vangoo.mysteries.client.render.Mirrors.accept(payload)
                is TowerPayload.Weapon -> me.vangoo.mysteries.client.render.Weapons.accept(payload)
                else -> me.vangoo.mysteries.client.render.Readings.accept(payload)
            }
        }
        ModChannels.WORKSHOP.receiveOnClient { payload, _ -> me.vangoo.mysteries.client.render.arts.Workshop.accept(payload) }
        ModChannels.ART.receiveOnClient { payload, _ -> me.vangoo.mysteries.client.render.arts.Shots.accept(payload) }
        ModChannels.RITE.receiveOnClient { payload, _ -> me.vangoo.mysteries.client.render.Rites.accept(payload) }
        me.vangoo.mysteries.client.render.LastSights.install()
        ModChannels.SCENE.receiveOnClient { payload, _ -> me.vangoo.mysteries.client.render.Crimes.accept(payload) }
        ModChannels.MEMORY_MAP.receiveOnClient { payload, _ -> me.vangoo.mysteries.client.beyonder.ClientMemory.acceptMap(payload) }
        ModChannels.FACE_GALLERY.receiveOnClient { payload, context -> context.client().gui.setScreen(FaceGalleryScreen(payload)) }
        ModChannels.WORN_FACE.receiveOnClient { payload, _ -> PuppetSkins.mask(payload.wearer, payload.face) }
        ModChannels.WORLD_EFFECT.receiveOnClient { payload, _ -> WorldEffects.accept(payload) }

        // The cooldown clock. The client tick, not wall time: a paused single-player game stands
        // still — the server and the countdown along with it.
        ClientTickEvents.END_CLIENT_TICK.register {
            ClientAbilityState.tick()
            // The whisper and the screen chain are derived from the state just updated, so they
            // come right after it rather than as a separate subscription with an undefined order.
            Dread.tick()
            SanityAmbience.tick()
            SpiritThreads.tick()
            HintHud.tick()
            AngerHud.tick()
            PracticeHud.tick()
            DangerArrows.tick()
            WorldEffects.tick()
            Tides.steer()
            me.vangoo.mysteries.client.render.DreamThread.tick()
            me.vangoo.mysteries.client.render.SpiritVisions.tick()
        }

        // A mote's motion and fade are the client's: the server only sends "where and what colour".
        ParticleProviderRegistry.getInstance().register(ModParticles.SPIRIT_MOTE) { sprites ->
            // The set, not the sprite: the particle atlas has not been assembled at this moment,
            // and `first()` here fails with a `NullPointerException` on the game's splash screen.
            SpiritMoteParticle.Provider(sprites)
        }
        ParticleProviderRegistry.getInstance().register(ModParticles.SPIRIT_GLYPH) { sprites ->
            SpiritGlyphParticle.Provider(sprites)
        }
        ParticleProviderRegistry.getInstance().register(ModParticles.SPIRIT_LIGHT) { sprites ->
            SpiritLightParticle.Provider(sprites)
        }
        ParticleProviderRegistry.getInstance().register(ModParticles.SPIRIT_LIGHT_GLYPH) { sprites ->
            SpiritGlyphParticle.Provider(sprites, SpiritLightParticle.LAYER, SpiritLightParticle.GLYPH_SIZE)
        }
        ParticleProviderRegistry.getInstance().register(ModParticles.PAPER_SCRAP) { sprites ->
            PaperScrapParticle.Provider(sprites)
        }
        ParticleProviderRegistry.getInstance().register(ModParticles.MIND_MOTE) { sprites ->
            MindMoteParticle.Provider(sprites)
        }

        // The next world starts with a clean slate: someone else's roster is neither drawable nor wanted.
        // The marionette wears a player model and a stolen face; the renderer is the mod's first,
        // and it exists because `AvatarRenderer`'s own bound is a client-only interface the shared
        // entity class cannot implement. See `MarionetteRenderer`.
        EntityRendererRegistry.register(ModEntities.MARIONETTE, ::MarionetteRenderer)
        // The creature engine's people: the player model, a default skin chosen by the entity's id.
        EntityRendererRegistry.register(ModEntities.HUMAN, ::HumanRenderer)
        // The plugin's four BetterModel creatures: vanilla bodies, the model drawn over them by the
        // renderer itself. The names are the generator's files; the siren was drawn small and shown at 1.6.
        EntityRendererRegistry.register(ModEntities.SEA_CONDOR) { BbModelRenderer(it, "sea_condor") }
        EntityRendererRegistry.register(ModEntities.SIREN) { BbModelRenderer(it, "tyrant_siren_5", size = 1.6f) }
        EntityRendererRegistry.register(ModEntities.ANCIENT_WRAITH) { BbModelRenderer(it, "fool_ancient_wraith_5") }
        EntityRendererRegistry.register(ModEntities.THOUSAND_FACED_HUNTER) { BbModelRenderer(it, "fool_thousand_faced_hunter_6") }
        EntityRendererRegistry.register(ModEntities.SPIRIT_DWELLER, ::SpiritBodies)
        // The suns of the Sun's Night Vision: one more layer on the vanilla player renderer, wide and slim alike.
        LivingEntityRenderLayerRegistrationCallback.EVENT.register { type, renderer, helper, _ ->
            // The current of a power runs in anything that lives.
            @Suppress("UNCHECKED_CAST")
            helper.register(Currents.Layer(renderer as LivingEntityRenderer<*, LivingEntityRenderState, EntityModel<LivingEntityRenderState>>))
            // Wet cloth and wet hide are darker, whoever wears them.
            @Suppress("UNCHECKED_CAST")
            helper.register(Drenched.Layer(renderer as LivingEntityRenderer<*, LivingEntityRenderState, EntityModel<LivingEntityRenderState>>))
            // The light of a soul is round anything that lives.
            @Suppress("UNCHECKED_CAST")
            helper.register(SoulLight.Layer(renderer as LivingEntityRenderer<*, LivingEntityRenderState, EntityModel<LivingEntityRenderState>>))
            // A film of water is drawn over the head, whosever it is.
            @Suppress("UNCHECKED_CAST")
            helper.register(Films.Layer(renderer as LivingEntityRenderer<*, LivingEntityRenderState, EntityModel<LivingEntityRenderState>>))
            // Wind and water gathered in the limbs of whatever is not a player.
            @Suppress("UNCHECKED_CAST")
            if (type != EntityTypes.PLAYER) helper.register(BeastArms.Layer(renderer as LivingEntityRenderer<*, LivingEntityRenderState, EntityModel<LivingEntityRenderState>>))
            // What a Visionary reads off a body: on everything built like a person, and on villagers.
            @Suppress("UNCHECKED_CAST")
            if (renderer.model is HumanoidModel<*> || renderer.model is VillagerModel) {
                helper.register(MindBody.Layer(renderer as LivingEntityRenderer<*, LivingEntityRenderState, EntityModel<LivingEntityRenderState>>))
            }
            @Suppress("UNCHECKED_CAST")
            if (type == EntityTypes.PLAYER) {
                helper.register(SunEyesLayer(renderer as RenderLayerParent<AvatarRenderState, PlayerModel>))
                helper.register(DragonScales.Layer(renderer))
                helper.register(FishScales.Layer(renderer))
                helper.register(Rages.Layer(renderer))
                helper.register(Gales.Layer(renderer))
            }
        }
        ModChannels.CREATURE_MOVE.receiveOnClient { payload, _ -> CreatureMoves.accept(payload) }

        ClientPlayConnectionEvents.DISCONNECT.register { _, _ ->
            ClientAbilityState.clear()
            ClientMarionettes.clear()
            SanityAmbience.clear()
            Dread.clear()
            SpiritThreads.clear()
            CreatureMoves.clear()
            HintHud.clear()
            AngerHud.clear()
            PracticeHud.clear()
            DangerArrows.clear()
            me.vangoo.mysteries.client.beyonder.ClientDossiers.clear()
            me.vangoo.mysteries.client.beyonder.ClientMemory.clear()
            me.vangoo.mysteries.client.beyonder.ClientLibrary.clear()
            me.vangoo.mysteries.client.beyonder.ClientArts.clear()
            me.vangoo.mysteries.client.render.SkinEyes.clear()
            PuppetSkins.masks.clear()
            WorldEffects.clear()
            me.vangoo.mysteries.client.render.SpiritVisions.clear()
        }

        SpiritualityHud.register()
        Dread.register()
        HintHud.register()
        AngerHud.register()
        PracticeHud.register()
        DangerArrows.register()
        me.vangoo.mysteries.client.hud.DreamVision.register()
        WorldEffects.register()
        AbilityHud.register()
        MarionetteHud.register()
        BottomHud.register()
        me.vangoo.mysteries.client.render.InventorySkin.register()
        me.vangoo.mysteries.client.render.RuneTablets.register()
        ModKeys.register()

        log.info("Mysteries Above: client side is up")
    }
}
