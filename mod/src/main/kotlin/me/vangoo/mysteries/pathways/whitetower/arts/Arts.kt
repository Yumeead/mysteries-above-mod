package me.vangoo.mysteries.pathways.whitetower.arts

import me.vangoo.mysteries.ability.context.on
import me.vangoo.domain.spells.Limits
import me.vangoo.domain.spells.Spell
import me.vangoo.mysteries.ability.AbilityContext
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.event.IncomingDamage
import me.vangoo.mysteries.net.payload.ArtPayload
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents
import net.fabricmc.fabric.api.event.player.AttackBlockCallback
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.fabricmc.fabric.api.event.player.UseItemCallback
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.LightningBolt
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.phys.Vec3

/**
 * The Mystic Arts of a Magister (White Tower, Seq. 5; `docs/pathways/whitetower-mystic-arts.md`): where the parts meet the game.
 * The rules of what fits what are in `core`; [Benches] is the workshop, [Repertoire] the memory, [Sources] where details come from,
 * [Work] a spell in the world and [Essences] what it does there.
 */
object Arts {

    fun install() {
        Repertoire.install()
        Benches.install()
        AttackEntityCallback.EVENT.register { player, level, _, body, _ ->
            if (level is ServerLevel && player is ServerPlayer && body is LivingEntity) Work.charge(player.uuid)?.let {
                it.over = true
                it.work.deliver(it.strand, body, player.lookAngle)
            }
            InteractionResult.PASS
        }
        AttackBlockCallback.EVENT.register { player, level, _, pos, side ->
            if (level is ServerLevel && player is ServerPlayer) Work.charge(player.uuid)?.let {
                it.over = true
                it.work.deliver(it.strand, Vec3.atCenterOf(pos).add(side.unitVec3.scale(0.55)), player.lookAngle)
            }
            InteractionResult.PASS
        }
        UseItemCallback.EVENT.register { player, level, hand ->
            if (level is ServerLevel && player is ServerPlayer) Repertoire.read(player, player.getItemInHand(hand))
            InteractionResult.PASS
        }
        ServerEntityEvents.ENTITY_LOAD.register { entity, level -> if (entity is LightningBolt) Sources.strike(level, entity.blockPosition()) }
    }

    fun onEvent(blow: IncomingDamage) = Work.onHurt(blow)

    fun reset() {
        Benches.reset(); Repertoire.reset(); Sources.reset(); Work.reset(); Traces.reset(); Essences.reset()
    }

    /**
     * [spell] goes together in the palm and flies; a blow in that time scatters it, and it has cost nothing. [out] is called when it
     * has flown.
     */
    fun throwing(context: AbilityContext, spell: Spell, power: String, out: () -> Unit) {
        val caster = context.caster
        val art = Repertoire.art(caster, spell.code)
        val facets = art?.facets.orEmpty().mapNotNull { id -> me.vangoo.domain.spells.Facet.entries.firstOrNull { it.id == id } }
        val ticks = spell.assembly(art?.hits ?: 0, facets)
        val tint = art?.tint ?: ArtPayload.NO_TINT
        val id = caster.uuid
        val level = caster.level()
        fun tell(whom: LivingEntity, stage: ArtPayload.Stage, lasts: Int) = Work.say(
            level, whom.position(), ArtPayload(whom.id, 0, 0, 0, spell.code, spell.first.carries.ordinal, stage, whom.position(), whom.lookAngle, lasts, 1f, tint, emptyList(), emptyList()),
        )
        tell(caster, ArtPayload.Stage.ASSEMBLE, ticks)
        Sources.witness(caster, spell)
        var broken = false
        val blow = context.events.on<IncomingDamage>(durationTicks = ticks + 1) { if (it.victim.uuid == id && it.amount > 0 && it.attacker != null && it.attacker !== it.victim) broken = true }
        // The pieces come in one by one, each a little higher than the last.
        me.vangoo.mysteries.effect.lasting(AbilityServices.scheduling, ticks, 2) { age ->
            if (!broken) level.playSound(null, caster.x, caster.eyeY, caster.z, ModSounds.PIECE_CLICK, SoundSource.PLAYERS, 0.45f, 0.9f + 0.7f * age / ticks)
            !broken
        }
        context.scheduling.after(ticks) {
            blow.cancel()
            val now = AbilityServices.playerOf(id)?.takeIf { it.isAlive && it.level() === level } ?: return@after
            if (broken) return@after tell(now, ArtPayload.Stage.BREAK, 0)
            out()
            Work(level, now, spell, context.sequence.level, facets, tint, power) { AbilityServices.playerOf(id)?.let { Repertoire.hit(it, spell.code) } }.begin()
        }
    }

    /** The same out of the hands of whoever has no memory to keep it in: a creature, a test. */
    fun conjure(level: ServerLevel, caster: LivingEntity, spell: Spell, sequence: Int, power: String = ""): Work = Work(level, caster, spell, sequence, power = power).also { it.begin() }

    /** Between any two spells of one caster. */
    const val PAUSE = Limits.BETWEEN
}
