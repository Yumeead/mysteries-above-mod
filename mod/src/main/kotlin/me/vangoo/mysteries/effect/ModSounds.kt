package me.vangoo.mysteries.effect

import me.vangoo.mysteries.modId
import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.sounds.SoundEvent

/**
 * The mod's sounds. Declaring them here **is** registering them, as in `ModParticles` and
 * `ModChannels`.
 *
 * ## Why an event of our own rather than `SoundEvents.AMBIENT_CAVE`
 *
 * A vanilla event is not just a file but also a volume, a pitch, a set of variants and a
 * subtitle. The whisper is a cave ambience quieted fourfold and dropped by a third; call the
 * vanilla event directly and the player hears an ordinary cave while the subtitle says
 * "Моторошний шум". An event of our own gives the mod both the mix and its own subtitle, and
 * `sounds.json` leaves it configurable from data.
 *
 * ## Why `sounds.json` points at vanilla files
 *
 * The mod carries no `.ogg` of its own yet, and that is deliberate: the composition is already
 * ours (the set of variants, the volumes, the pitches), and replacing the source with a file of
 * our own is one line in `sounds.json` and zero lines of code. The same line already drawn by
 * the potion, where the mod takes a vanilla model and paints it in its own colour.
 */
object ModSounds {

    /** Initialisation order: the list must exist before the first event. */
    private val declared = mutableListOf<SoundEvent>()

    /** A whisper at low sanity: voices that are not there. */
    val WHISPER: SoundEvent = event("whisper")

    /** A heartbeat at the edge: you hear your own body because there is nothing else left to hear. */
    val HEARTBEAT: SoundEvent = event("heartbeat")

    /** The Justiciar's law proclaimed: a dry knock, high and short. */
    val GAVEL: SoundEvent = event("gavel")

    /** One step of something that grows or goes out in steps: a link of iron taken up. */
    val RATCHET: SoundEvent = event("ratchet")

    /** Iron meeting iron: a hoop snapping shut, a law breached. */
    val CLANG: SoundEvent = event("clang")

    /** The Visionary's heartbeat: two knocks, closer and higher than the edge of sanity's. */
    val MIND_PULSE: SoundEvent = event("mind_pulse")

    /** The Visionary's far whisper, under the heartbeat: a crowd's thoughts, too far to make out. */
    val MIND_WHISPER: SoundEvent = event("mind_whisper")

    /** A dream's bubble: a glassy ring, high and thin. */
    val DREAM_CHIME: SoundEvent = event("dream_chime")

    /** The Mental Dragon's forefeet coming down. */
    val DRAGON_STEP: SoundEvent = event("dragon_step")

    /** The Scribe's quill running over paper: a pattern taken down. */
    val QUILL: SoundEvent = event("quill")

    /** A page turned by nobody: something unread is near, something new is known (White Tower). */
    val PAGE_RUSTLE: SoundEvent = event("page_rustle")

    /** A piece of a thing taken apart coming loose or sitting back: dry and small. */
    val PIECE_CLICK: SoundEvent = event("piece_click")

    /** Plaster gives way: a weak place struck, a cast that cannot be known. */
    val PLASTER_CRACK: SoundEvent = event("plaster_crack")

    /** Dust running together over a floor, or back into it. */
    val DUST_RUN: SoundEvent = event("dust_run")

    /** Low brass: a conclusion. */
    val BRASS_TOLL: SoundEvent = event("brass_toll")

    /** The Spirit World itself: a low endless swell that goes quiet as something there begins to look back. */
    val SPIRIT_SEA: SoundEvent = event("spirit_sea")

    /** The Eye has noticed one. */
    val SPIRIT_GAZE: SoundEvent = event("spirit_gaze")

    /** The jellyfish's tentacle has closed round one. */
    val SPIRIT_GRASP: SoundEvent = event("spirit_grasp")

    /** The film of a wall of spirituality closes. */
    val RITE_WALL: SoundEvent = event("rite_wall")

    /** A wick catches from spirituality alone. */
    val RITE_WICK: SoundEvent = event("rite_wick")

    /** A candle is put out as it should be. */
    val RITE_SNUFF: SoundEvent = event("rite_snuff")

    /** The offering catches fire; the prayer goes up. */
    val RITE_PRAYER: SoundEvent = event("rite_prayer")

    /** An answer: warm, bright. */
    val RITE_ANSWER: SoundEvent = event("rite_answer")

    /** An answer of the night. */
    val RITE_NIGHT: SoundEvent = event("rite_night")

    /** An answer of the storm. */
    val RITE_STORM: SoundEvent = event("rite_storm")

    /** An answer out of the gray mist. */
    val RITE_MIST: SoundEvent = event("rite_mist")

    /** The wall is let down. */
    val RITE_FALL: SoundEvent = event("rite_fall")

    /** The wall is torn, and the rite with it. */
    val RITE_TEAR: SoundEvent = event("rite_tear")

    /** A step of the lucky walk; a blow that misses. */
    val RITE_LUCK: SoundEvent = event("rite_luck")

    /** A charm is crushed in the hand. */
    val CHARM_BREAK: SoundEvent = event("charm_break")

    /** Water runs together under the feet: a low hum (Tyrant). */
    val TIDE_GATHER: SoundEvent = event("tide_gather")

    /** A swell on its way. */
    val TIDE_RUN: SoundEvent = event("tide_run")

    /** The crest falls, and its foam hisses away. */
    val TIDE_CRASH: SoundEvent = event("tide_crash")

    /** A blow lands on scales that were not there. */
    val SCALES: SoundEvent = event("scales")

    /** The scales take a crushing blow upon themselves and fly apart. */
    val SCALES_CRACK: SoundEvent = event("scales_crack")

    /** Water stirs at the feet of one who is getting angry (Tyrant). */
    val ANGER_RISES: SoundEvent = event("anger_rises")

    /** The heart of one whose anger has nowhere left to grow. */
    val ANGER_HEART: SoundEvent = event("anger_heart")

    /** All of it is let out. */
    val WRATH: SoundEvent = event("wrath")

    /** The sea comes out of a fist. */
    val RAGING_BLOW: SoundEvent = event("raging_blow")

    /** Water rises out of a pool, or out of the palms, towards the hands. */
    val WATER_DRAWN: SoundEvent = event("water_drawn")

    /** A wall of water on its way: lower and longer than a swell. */
    val WAVE_ROLLS: SoundEvent = event("wave_rolls")

    /** Water shuts over a face; it falls off it; fire boils it away. */
    val FILM_CLOSES: SoundEvent = event("film_closes")
    val FILM_FALLS: SoundEvent = event("film_falls")
    val FILM_BOILS: SoundEvent = event("film_boils")

    /** Living water climbs a body, or runs over the ground. */
    val LIVING_WATER: SoundEvent = event("living_water")

    /** A compass takes a place in. */
    val PLACE_REMEMBERED: SoundEvent = event("place_remembered")

    /** The wind that shows the way. */
    val WIND_GUIDES: SoundEvent = event("wind_guides")

    /** Wind winds itself round the forearms; a blade of it leaves them, goes through a body, strikes a wall. */
    val WIND_BLADES: SoundEvent = event("wind_blades")
    val WIND_BLADE: SoundEvent = event("wind_blade")
    val WIND_BLADE_CUTS: SoundEvent = event("wind_blade_cuts")
    val WIND_BLADE_STRIKES: SoundEvent = event("wind_blade_strikes")

    /** The air is drawn in, and let go. */
    val WIND_BREATH: SoundEvent = event("wind_breath")
    val SQUALL: SoundEvent = event("squall")

    /** The wind goes to fetch a thing. */
    val WIND_CALLS: SoundEvent = event("wind_calls")

    /** A wall of water stands up; something sticks in it; somebody wades through. */
    val CURTAIN_RISES: SoundEvent = event("curtain_rises")
    val CURTAIN_CATCHES: SoundEvent = event("curtain_catches")
    val CURTAIN_WADED: SoundEvent = event("curtain_waded")

    /** The wind comes under the feet, and is let go; it takes a fall upon itself. */
    val WIND_RISES: SoundEvent = event("wind_rises")
    val WIND_DROPS: SoundEvent = event("wind_drops")
    val WIND_CUSHION: SoundEvent = event("wind_cushion")

    /** What one who flies on it hears all the while. */
    val WIND_HUM: SoundEvent = event("wind_hum")

    /** The wind turns towards a far place, to listen. */
    val WIND_LISTENS: SoundEvent = event("wind_listens")

    /** The spirit is gathered and its eyes open: a shimmer, for the one who sits. */
    val SPIRIT_OPENS: SoundEvent = event("spirit_opens")

    /** A soul knocked half out of its body and drawn back. */
    val SOUL_STRUCK: SoundEvent = event("soul_struck")

    /** A cloud gathers for lightning; it strikes near by; it rolls far off. */
    val THUNDER_GATHERS: SoundEvent = event("thunder_gathers")
    val THUNDER_STRIKES: SoundEvent = event("thunder_strikes")
    val THUNDER_ROLLS: SoundEvent = event("thunder_rolls")

    /** Lightning goes into what the hand holds, and out of it with a blow. */
    val CHARGE_LAID: SoundEvent = event("charge_laid")
    val CHARGE_STRIKES: SoundEvent = event("charge_strikes")

    /** Water hangs under a cloud, bursts, and pours. */
    val DELUGE_GATHERS: SoundEvent = event("deluge_gathers")
    val DELUGE_BURSTS: SoundEvent = event("deluge_bursts")
    val DELUGE_POURS: SoundEvent = event("deluge_pours")

    /** A whirl shuts round a body. */
    val WIND_BINDS: SoundEvent = event("wind_binds")

    /** One heavy stroke of a heart. */
    val STORM_HEART: SoundEvent = event("storm_heart")

    /** The four songs of an Ocean Songster, each a melody of its own (`tools/tyrant/songs.py`), and how one breaks off. */
    val SONG_CHARM: SoundEvent = event("song_charm")
    val SONG_DISCORD: SoundEvent = event("song_discord")
    val SONG_THUNDER: SoundEvent = event("song_thunder")
    val SONG_SEA: SoundEvent = event("song_sea")
    val SONG_BREAKS: SoundEvent = event("song_breaks")

    /** Somebody comes up out of the water, or goes back into it. */
    val SEA_ANSWERS: SoundEvent = event("sea_answers")

    /** Forces the class to initialise before the registries close. */
    fun register() {
        declared.forEach { Registry.register(BuiltInRegistries.SOUND_EVENT, it.location(), it) }
    }

    private fun event(path: String): SoundEvent =
        SoundEvent.createVariableRangeEvent(modId(path)).also { declared += it }
}
