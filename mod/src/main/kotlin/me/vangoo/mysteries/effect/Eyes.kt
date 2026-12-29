package me.vangoo.mysteries.effect

import me.vangoo.mysteries.modId
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate
import net.fabricmc.fabric.api.attachment.v1.AttachmentType
import net.minecraft.network.codec.ByteBufCodecs
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.monster.Shulker

/** Which eyes burn in a player's face: each is a texture of four pixels, drawn the way a spider's are. */
enum class EyeGlow(val texture: String) {
    /** The two suns of the Sun's Night Vision. */
    SUN("sun_eyes"),

    /** The Arbiter's stare pressing down. */
    GOLD("law_eyes_gold"),

    /** Bone-white: the Interrogator's piercing, held behind the eyes. */
    WHITE("law_eyes_white"),

    /** The Visionary's wide pupils, pale blue round a violet core: a blow at a mind is about to be struck. */
    VISIONARY("visionary_eyes"),

    /** Glassy, dull eyes: a mind someone else is in. */
    GLASSY("glassy_eyes"),

    /** A thin rim of matt brass round the pupil: a mind of the White Tower is reading. */
    TOWER("tower_eyes"),

    /** Faint deep blue: a Seafarer looking about in dark water. */
    SEA("sea_eyes"),

    /** The colour of a sea in a storm, burning: the anger of a Folk of Rage has nowhere left to grow. */
    FURY("fury_eyes"),
}

/**
 * Whose eyes burn and how, for everyone who sees them. Synced to every client that tracks the player, never
 * written to disk. One slot: a body has one pair of eyes, and the last power to light them wins.
 */
object Eyes {

    val GLOW: AttachmentType<EyeGlow> by lazy {
        AttachmentRegistry.create(modId("eyes")) {
            it.syncWith(
                ByteBufCodecs.VAR_INT.map({ id -> EyeGlow.entries[id.coerceIn(0, EyeGlow.entries.lastIndex)] }, { glow -> glow.ordinal }),
                AttachmentSyncPredicate.all(),
            )
        }
    }

    /** An attachment unknown when a player loads is dropped from them, so it is created during init. */
    fun install() {
        GLOW
    }

    /** Lights [entity]'s eyes — a no-op if they already burn so, so it may be asked every tick. */
    fun light(entity: Entity, glow: EyeGlow) {
        if (entity.getAttached(GLOW) == glow) return
        entity.setAttached(GLOW, glow)
        // Eyes behind a shut shell look at nothing.
        (entity as? Shulker)?.setRawPeekAmount(100)
    }

    fun dim(entity: Entity) {
        entity.removeAttached(GLOW)
        (entity as? Shulker)?.setRawPeekAmount(0)
    }
}
