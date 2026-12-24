package me.vangoo.mysteries.pathways.common.rite

import me.vangoo.domain.rituals.Need
import me.vangoo.domain.rituals.Rite
import me.vangoo.domain.rituals.RiteDomain
import me.vangoo.domain.rituals.SacrificeAppraiser
import me.vangoo.domain.rituals.SacrificeKind
import me.vangoo.domain.services.SequenceScaler
import me.vangoo.domain.services.SequenceScaler.ScalingStrategy
import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateGlow
import me.vangoo.mysteries.item.Charms
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.RitePayload
import me.vangoo.mysteries.net.payload.ScenePayload
import me.vangoo.mysteries.net.payload.TowerPayload
import me.vangoo.mysteries.pathways.ModPathways
import me.vangoo.mysteries.pathways.common.Altar
import me.vangoo.mysteries.pathways.door.abilities.AntiDivination
import me.vangoo.mysteries.pathways.whitetower.Library
import me.vangoo.mysteries.pathways.whitetower.Scenes
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.util.Mth
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.enchantment.EnchantmentHelper
import net.minecraft.tags.EnchantmentTags
import net.minecraft.world.phys.Vec3
import java.util.Optional
import java.util.UUID

/** What a rite takes and what it gives (White Tower plan, §5.3). */
internal object RiteEffects {

    // ── Taking ──────────────────────────────────────────────────────────────

    /** The offering leaves the ground: from here on it is gone, however the rite ends. */
    fun offer(ceremony: Ceremony, player: ServerPlayer) {
        val rite = ceremony.rite
        val taken = ArrayList<ItemStack>()
        for (offering in rite.offerings) {
            val names = offering.accepted(ceremony.expert)
            var left = offering.count
            // The thing named first, its kin only when there is not enough of it.
            for (entity in ceremony.laid.sortedBy { names.indexOf(name(it.item)) }) {
                if (left <= 0) break
                if (!entity.isAlive || name(entity.item) !in names) continue
                val part = take(entity, left)
                left -= part.count
                taken += part
            }
        }
        if (Need.THING in rite.needs) ceremony.thing = ceremony.laid.firstOrNull { it.isAlive && Altar.hallowable(it.item) }
        if (Need.POWER in rite.needs) ceremony.laid.firstOrNull { it.isAlive && Altar.powerIn(it.item) != null }?.let { taken += take(it, 1) }
        if (Need.VALUABLE in rite.needs) {
            ceremony.laid.filter { it.isAlive && Altar.worth(it.item) != SacrificeKind.TRIFLE }.forEach { taken += take(it, GIFT) }
        }
        if (Need.BLOOD in rite.needs) player.hurtServer(ceremony.level, ceremony.level.damageSources().magic(), BLOOD)
        ceremony.offering = taken
    }

    private fun name(stack: ItemStack): String = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.item).path

    private fun take(entity: ItemEntity, count: Int): ItemStack {
        val left = entity.item.copy()
        val part = left.split(count)
        if (left.isEmpty) entity.discard() else entity.item = left
        return part
    }

    // ── Giving ──────────────────────────────────────────────────────────────

    /** Whoever a master lets into the circle and who bows their head gets what the rite gives. */
    private fun receiver(ceremony: Ceremony, caster: ServerPlayer): ServerPlayer =
        if (!ceremony.master) caster
        else ceremony.level.players().firstOrNull { it !== caster && it.isShiftKeyDown && it.position().distanceToSqr(ceremony.centre) < Ceremony.STRAY * Ceremony.STRAY } ?: caster

    /** One's own strength is weak in the weak; a master asks oneself as one would a being. */
    private fun strength(ceremony: Ceremony, strategy: ScalingStrategy): Double =
        SequenceScaler.calculateMultiplier(ceremony.sequence.level, strategy) * if (ceremony.wicks.size == 1 && ceremony.master) 1.5 else 1.0

    fun answer(ceremony: Ceremony, caster: ServerPlayer) {
        val given = receiver(ceremony, caster)
        ceremony.sound(ceremony.altar, voice(ceremony.domain), 1f, 1f)
        when (ceremony.rite) {
            Rite.LUCK -> Unit
            Rite.SANCTIFICATION -> hallow(ceremony)
            Rite.SACRIFICE -> sacrifice(ceremony, caster, given)
            Rite.BESTOWMENT -> bestow(ceremony, caster)
            Rite.DUALITY -> divide(ceremony)
            Rite.MEDIUMSHIP -> lastSight(ceremony, given)
            Rite.MIRROR -> mirror(ceremony, given)
            Rite.WALL -> {
                ceremony.keepWall = true
                StandingWalls.raise(ceremony, (WALL_TICKS * strength(ceremony, ScalingStrategy.STRONG)).toInt())
            }
            Rite.SOULFALL -> Souls.call(ceremony, given)
            Rite.SECRET_DEED -> secret(ceremony, caster)
        }
    }

    private fun voice(domain: RiteDomain?) = when (domain) {
        RiteDomain.NIGHT -> ModSounds.RITE_NIGHT
        RiteDomain.STORM -> ModSounds.RITE_STORM
        RiteDomain.MYSTERY -> ModSounds.RITE_MIST
        else -> ModSounds.RITE_ANSWER
    }

    private fun hallow(ceremony: Ceremony) {
        val thing = ceremony.thing?.takeIf { it.isAlive } ?: return
        val stack = thing.item.copy()
        val strong = ceremony.domain == RiteDomain.SUN
        val mended = (HALLOW * strength(ceremony, ScalingStrategy.STRONG) * if (strong) 3 else 1).toInt()
        if (stack.isDamageableItem) stack.damageValue = (stack.damageValue - mended).coerceAtLeast(0)
        // Only the sun burns a curse out; one's own strength has nothing to burn it with.
        if (strong) EnchantmentHelper.updateEnchantments(stack) { runes -> runes.keySet().filter { it.`is`(EnchantmentTags.CURSE) }.forEach { runes.set(it, 0) } }
        thing.item = stack
    }

    private fun sacrifice(ceremony: Ceremony, caster: ServerPlayer, given: ServerPlayer) {
        val worth = ceremony.offering.sumOf { SacrificeAppraiser.spiritualityFor(Altar.worth(it)) * it.count }
        AbilityServices.beyonders.of(given.uuid)?.let { it.setSpirituality(it.spirituality.increment((worth * strength(ceremony, ScalingStrategy.WEAK)).toInt())) }
        AbilityServices.statePump.markDirty(given.uuid)
        ceremony.domain?.let { RiteGifts.remember(caster, it, worth) }
    }

    private fun bestow(ceremony: Ceremony, caster: ServerPlayer) {
        val domain = ceremony.domain ?: return
        RiteGifts.remember(caster, domain, -RiteGifts.DEBT)
        place(ceremony, Charms.of(domain, if (ceremony.master) 2 else 1))
    }

    private fun divide(ceremony: Ceremony) {
        val (pathway, sequence) = ceremony.offering.firstNotNullOfOrNull(Altar::powerIn) ?: return
        place(ceremony, Charms.of(RiteDomain.ofPathway(pathway), if (sequence <= 7) 3 else 2))
    }

    /** What was made comes down onto the altar; it hangs there till the farewell. */
    private fun place(ceremony: Ceremony, stack: ItemStack) {
        val at = ceremony.altar
        val entity = ItemEntity(ceremony.level, at.x, at.y + 1.6, at.z, stack, 0.0, 0.0, 0.0)
        entity.isNoGravity = true
        entity.setPickUpDelay(20)
        ceremony.level.addFreshEntity(entity)
        ceremony.thing = entity
    }

    // ── The dead and the mirror ─────────────────────────────────────────────

    fun lastDeath(level: ServerLevel, at: Vec3): Scenes.Moment? =
        Scenes.near(level, at, DEAD_NEAR).lastOrNull { it.kind == Scenes.Kind.DEATH && it.victim != null }

    private fun lastSight(ceremony: Ceremony, viewer: ServerPlayer) {
        val death = lastDeath(ceremony.level, ceremony.altar) ?: return
        val (scene, ids) = Scenes.payload(ceremony.level, death.at, 20.0, death.tick - RitePayload.LastSight.BEFORE, death.tick, null)
        val who = ids.indexOf(death.victim!!.id)
        if (who < 0) return
        ModChannels.RITE.sendTo(listOf(viewer), RitePayload.LastSight(faceless(scene, ids), who))
        ceremony.answerTicks = RitePayload.LastSight.BEFORE + RitePayload.LastSight.DARK * 2
    }

    /** Whoever hides from divination is there, but as plaster without a face. */
    private fun faceless(scene: ScenePayload, ids: List<UUID>): ScenePayload =
        scene.copy(actors = scene.actors.mapIndexed { i, actor -> if (AntiDivination.hides(ids[i])) ScenePayload.Actor(actor.type, Optional.empty(), actor.things, actor.ticks, actor.places, actor.rest) else actor })

    fun passed(level: ServerLevel, at: Vec3, asker: UUID): List<Pair<Scenes.Track, Scenes.Frame>> {
        val now = AbilityServices.scheduling.tick
        return Scenes.passing(level, at, REFLECTED, now - REMEMBERED, now).filterKeys { it.id != asker }
            .map { (track, frames) -> track to frames.last() }.sortedByDescending { it.second.tick }.take(RitePayload.Mirror.MAX)
    }

    private fun mirror(ceremony: Ceremony, viewer: ServerPlayer) {
        val seen = passed(ceremony.level, ceremony.altar, ceremony.owner)
        val faces = seen.map { (track, frame) ->
            RitePayload.Face(track.type, Optional.ofNullable(track.face), frame.things.map { track.things.getOrNull(it.toInt() and 0xFF) ?: ItemStack.EMPTY }, AntiDivination.hides(track.id))
        }
        val to = viewer.position().subtract(ceremony.altar)
        ceremony.tell(RitePayload.Mirror(ceremony.altar, Mth.atan2(to.z, to.x).toFloat(), faces))
        ceremony.answerTicks = RitePayload.Mirror.ticks(faces.size)
        // Whoever is still about stands out for the one who asked, as long as the glass is awake.
        val near = seen.filter { !AntiDivination.hides(it.first.id) }.mapNotNull { ceremony.level.getEntityInAnyDimension(it.first.id) as? LivingEntity }
            .filter { it.level() === ceremony.level && it.position().distanceTo(ceremony.altar) < STILL_ABOUT }
        privateGlow(viewer, near, ceremony.answerTicks)
    }

    // ── Knowledge ───────────────────────────────────────────────────────────

    /** Powers of the world the caster has not yet understood, no higher than themselves; the ones of [domain] before the rest. */
    fun unknown(caster: ServerPlayer, sequence: Int, domain: RiteDomain?): List<String> {
        val shelf = Library.of(caster)
        val (near, far) = ModPathways.all.partition { RiteDomain.ofPathway(it.name) == domain }
        fun of(pathways: List<me.vangoo.domain.entities.Pathway>) = pathways.flatMap { p -> (sequence..9).flatMap { p.abilitiesFor(it) } }
            .filter(Library::shelved).map { me.vangoo.mysteries.pathways.door.Notebook.source(it.identity.id) }.distinct()
            .filter { (shelf[it] ?: Library.Degree.SEEN) < Library.Degree.UNDERSTOOD || it !in shelf }
        return of(near).ifEmpty { of(far) }
    }

    private fun secret(ceremony: Ceremony, caster: ServerPlayer) {
        val power = unknown(caster, ceremony.sequence.level, ceremony.domain).randomOrNull() ?: return
        Library.learn(caster, mapOf(power to Library.Degree.UNDERSTOOD))
        ModChannels.TOWER.sendTo(listOf(caster), TowerPayload.Learned(power, ceremony.altar.add(0.0, 1.0, 0.0)))
        AbilityServices.beyonders.of(caster.uuid)?.increaseSanityLoss(SECRET_PRICE)
        AbilityServices.statePump.markDirty(caster.uuid)
    }

    private const val GIFT = 5
    private const val BLOOD = 4f
    private const val HALLOW = 120
    private const val WALL_TICKS = 1200
    private const val DEAD_NEAR = 12.0
    private const val REFLECTED = 12.0
    private const val REMEMBERED = 12_000L
    private const val STILL_ABOUT = 48.0
    private const val SECRET_PRICE = 8
}
