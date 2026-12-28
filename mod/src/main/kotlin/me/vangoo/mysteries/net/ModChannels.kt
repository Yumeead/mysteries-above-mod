package me.vangoo.mysteries.net

import me.vangoo.mysteries.net.payload.AbilityActionPayload
import me.vangoo.mysteries.net.payload.DossiersPayload
import me.vangoo.mysteries.net.payload.AbilityRosterPayload
import me.vangoo.mysteries.net.payload.AbilityStatePayload
import me.vangoo.mysteries.net.payload.ChoiceAnswerPayload
import me.vangoo.mysteries.net.payload.ChoiceOfferPayload
import me.vangoo.mysteries.net.payload.CreatureMovePayload
import me.vangoo.mysteries.net.payload.DangerPayload
import me.vangoo.mysteries.net.payload.FaceGalleryPayload
import me.vangoo.mysteries.net.payload.WornFacePayload
import me.vangoo.mysteries.net.payload.HintPayload
import me.vangoo.mysteries.net.payload.MarionetteOrderPayload
import me.vangoo.mysteries.net.payload.MemoryMapPayload
import me.vangoo.mysteries.net.payload.RecollectionsPayload
import me.vangoo.mysteries.net.payload.MarionetteStatePayload
import me.vangoo.mysteries.net.payload.SpiritMarkPayload
import me.vangoo.mysteries.net.payload.SpiritVillagePayload
import me.vangoo.mysteries.net.payload.ThreadSightPayload
import me.vangoo.mysteries.net.payload.WorldEffectPayload
import me.vangoo.mysteries.net.payload.MiniaturePayload
import me.vangoo.mysteries.net.payload.ArtPayload
import me.vangoo.mysteries.net.payload.RitePayload
import me.vangoo.mysteries.net.payload.CrimePayload
import me.vangoo.mysteries.net.payload.SanityThreatPayload
import me.vangoo.mysteries.net.payload.SceneClockPayload
import me.vangoo.mysteries.net.payload.SwingPayload
import me.vangoo.mysteries.net.payload.WorkshopHandPayload
import me.vangoo.mysteries.net.payload.TowerChoicePayload
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.net.payload.TowerReadyPayload
import me.vangoo.mysteries.net.payload.WorkshopPayload
import net.minecraft.network.RegistryFriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.custom.CustomPacketPayload

/**
 * The single place the mod's packets live in.
 *
 * The most common class of bug in mods — the server knows something the client does not —
 * grows out of ad-hoc messages scattered across features. Here declaring a channel is
 * registering it: [clientbound]/[serverbound] put the channel straight into [declared], and
 * [registerTypes] walks the list. Forgetting to register a channel declared here is impossible;
 * a channel assembled past this object will fail on its very first send — the vanilla registry
 * does not know its type.
 *
 * [registerTypes] is called from the main entrypoint, i.e. on both sides.
 */
object ModChannels {

    private val declared = mutableListOf<Channel<*>>()
    private var registered = false

    /**
     * The rare snapshot: the ability list, their descriptions, costs and icons.
     * It flies only when the list itself changes — a handful of times per session.
     */
    val ABILITY_ROSTER: ClientboundChannel<AbilityRosterPayload> =
        clientbound(AbilityRosterPayload.TYPE, AbilityRosterPayload.CODEC)

    /** The frequent small snapshot: spirituality, cooldowns, toggles. No more than once a second. */
    val ABILITY_STATE: ClientboundChannel<AbilityStatePayload> =
        clientbound(AbilityStatePayload.TYPE, AbilityStatePayload.CODEC)

    /** One player intent: select, cast, select and cast, toggle. */
    val ABILITY_ACTION: ServerboundChannel<AbilityActionPayload> =
        serverbound(AbilityActionPayload.TYPE, AbilityActionPayload.CODEC)

    /**
     * The row of threads (Fool, Seq. 5). Its own rhythm: once a second, and only for the one
     * player in a thousand who is holding puppets at all.
     */
    val MARIONETTE_STATE: ClientboundChannel<MarionetteStatePayload> =
        clientbound(MarionetteStatePayload.TYPE, MarionetteStatePayload.CODEC)

    /** The Marionettist's hands: pick a thread, give an order, cut it, steer, strike. */
    val MARIONETTE_ORDER: ServerboundChannel<MarionetteOrderPayload> =
        serverbound(MarionetteOrderPayload.TYPE, MarionetteOrderPayload.CODEC)

    /** Spirit Vision (Fool, Seq. 5): who holds whom. Twice a second, to Marionettists only. */
    val THREAD_SIGHT: ClientboundChannel<ThreadSightPayload> =
        clientbound(ThreadSightPayload.TYPE, ThreadSightPayload.CODEC)

    /** An ability waiting on the caster's pick: opens the choice screen. */
    val CHOICE_OFFER: ClientboundChannel<ChoiceOfferPayload> =
        clientbound(ChoiceOfferPayload.TYPE, ChoiceOfferPayload.CODEC)

    /** The pick, or the screen closed without one. */
    val CHOICE_ANSWER: ServerboundChannel<ChoiceAnswerPayload> =
        serverbound(ChoiceAnswerPayload.TYPE, ChoiceAnswerPayload.CODEC)

    /** A creature's technique, by the name of its animation — for the bodies that have a model. */
    val CREATURE_MOVE: ClientboundChannel<CreatureMovePayload> =
        clientbound(CreatureMovePayload.TYPE, CreatureMovePayload.CODEC)

    /** The Faceless's gallery: the faces they have seen, to pick one to wear. */
    val FACE_GALLERY: ClientboundChannel<FaceGalleryPayload> =
        clientbound(FaceGalleryPayload.TYPE, FaceGalleryPayload.CODEC)

    /** The face this player wears, for their own eyes (F5 and the arm); empty — their own. */
    val WORN_FACE: ClientboundChannel<WornFacePayload> =
        clientbound(WornFacePayload.TYPE, WornFacePayload.CODEC)

    /** The Sheriff's files of those they have recognised: footprints in the world, «Справи» in the book. */
    val DOSSIERS: ClientboundChannel<DossiersPayload> =
        clientbound(DossiersPayload.TYPE, DossiersPayload.CODEC)

    /** The Visionary's Memory: Good Memory's cards, filled by Telepathy, for the book's «Пам'ять». */
    val RECOLLECTIONS: ClientboundChannel<RecollectionsPayload> =
        clientbound(RecollectionsPayload.TYPE, RecollectionsPayload.CODEC)

    /** A home seen in a dream, as a snow globe over the dreamer's head: Telepathy, to the reader alone. */
    val MINIATURE: ClientboundChannel<MiniaturePayload> =
        clientbound(MiniaturePayload.TYPE, MiniaturePayload.CODEC)

    /** What a mind of the White Tower knows and reads: the shelf, a thing taken apart, remembered chests, all the runes. */
    val TOWER: ClientboundChannel<TowerPayload> =
        clientbound(TowerPayload.TYPE, TowerPayload.CODEC)

    /** …and the one thing out of what is read that they mean to use. */
    val TOWER_CHOICE: ServerboundChannel<TowerChoicePayload> =
        serverbound(TowerChoicePayload.TYPE, TowerChoicePayload.CODEC)

    /** …and, from the book, the power they mean to hold ready for imitation, or no longer. */
    val TOWER_READY: ServerboundChannel<TowerReadyPayload> =
        serverbound(TowerReadyPayload.TYPE, TowerReadyPayload.CODEC)

    /** A rite as everybody near sees it, and what answers it. */
    val RITE: ClientboundChannel<RitePayload> =
        clientbound(RitePayload.TYPE, RitePayload.CODEC)

    /** The Master of Mysticism's workshop over a lectern: opened and finished… */
    val WORKSHOP: ClientboundChannel<WorkshopPayload> =
        clientbound(WorkshopPayload.TYPE, WorkshopPayload.CODEC)

    /** …the hand over it… */
    val WORKSHOP_HAND: ServerboundChannel<WorkshopHandPayload> =
        serverbound(WorkshopHandPayload.TYPE, WorkshopHandPayload.CODEC)

    /** …and a spell in a fight, stage by stage. */
    val ART: ClientboundChannel<ArtPayload> =
        clientbound(ArtPayload.TYPE, ArtPayload.CODEC)

    /** What happened at a place, for the Detective to walk through before everybody near… */
    val SCENE: ClientboundChannel<CrimePayload> =
        clientbound(CrimePayload.TYPE, CrimePayload.CODEC)

    /** …by the wheel of their own mouse. */
    val SCENE_CLOCK: ServerboundChannel<SceneClockPayload> =
        serverbound(SceneClockPayload.TYPE, SceneClockPayload.CODEC)

    /** A blow that met nobody, for powers that leave the hand with the swing itself. */
    val SWING: ServerboundChannel<SwingPayload> =
        serverbound(SwingPayload.TYPE, SwingPayload.CODEC)

    /** What one steers by in the Spirit World: the projection of a real village, once as one flies near it… */
    val SPIRIT_VILLAGE: ClientboundChannel<SpiritVillagePayload> =
        clientbound(SpiritVillagePayload.TYPE, SpiritVillagePayload.CODEC)

    /** …and the lodestones, and for a Traveller the place they came in by. */
    val SPIRIT_MARK: ClientboundChannel<SpiritMarkPayload> =
        clientbound(SpiritMarkPayload.TYPE, SpiritMarkPayload.CODEC)

    /** One map fragment of the Visionary's Memory: a remembered home or grave. */
    val MEMORY_MAP: ClientboundChannel<MemoryMapPayload> =
        clientbound(MemoryMapPayload.TYPE, MemoryMapPayload.CODEC)

    /** A threat the Seer feels coming: an arrow around the crosshair turns towards it. */
    val DANGER: ClientboundChannel<DangerPayload> =
        clientbound(DangerPayload.TYPE, DangerPayload.CODEC)

    /** What the player is about will cost them sanity, and can still be left. */
    val SANITY_THREAT: ClientboundChannel<SanityThreatPayload> =
        clientbound(SanityThreatPayload.TYPE, SanityThreatPayload.CODEC)

    /** A power that did not come: the fizzle at the hand, and the reason for those who want it. */
    val HINT: ClientboundChannel<HintPayload> =
        clientbound(HintPayload.TYPE, HintPayload.CODEC)

    /**
     * Light the client builds itself: a beam, a flash. One packet per shape instead of a stream of
     * particles per tick — the client knows how to draw it, the server only says where and how long.
     */
    val WORLD_EFFECT: ClientboundChannel<WorldEffectPayload> =
        clientbound(WorldEffectPayload.TYPE, WorldEffectPayload.CODEC)

    /** Every declared channel — for logs and tests. */
    val all: List<Channel<*>> get() = declared.toList()

    fun registerTypes() {
        check(!registered) { "Канали вже зареєстровані" }
        registered = true
        declared.forEach { it.registerType() }
    }

    private fun <T : CustomPacketPayload> clientbound(
        type: CustomPacketPayload.Type<T>,
        codec: StreamCodec<RegistryFriendlyByteBuf, T>,
    ): ClientboundChannel<T> = declare(ClientboundChannel(type, codec))

    private fun <T : CustomPacketPayload> serverbound(
        type: CustomPacketPayload.Type<T>,
        codec: StreamCodec<RegistryFriendlyByteBuf, T>,
    ): ServerboundChannel<T> = declare(ServerboundChannel(type, codec))

    /**
     * Identical ids are caught here, during class initialisation, rather than later in the
     * vanilla registry: a copy-pasted channel is exactly the mistake this object exists for.
     */
    private fun <C : Channel<*>> declare(channel: C): C {
        require(declared.none { it.id == channel.id }) { "Канал ${channel.id} уже оголошено" }
        declared += channel
        return channel
    }
}
