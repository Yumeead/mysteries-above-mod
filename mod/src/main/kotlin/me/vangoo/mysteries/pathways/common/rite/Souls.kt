package me.vangoo.mysteries.pathways.common.rite

import me.vangoo.mysteries.ability.runtime.AbilityServices
import me.vangoo.mysteries.effect.ModSounds
import me.vangoo.mysteries.effect.privateSound
import me.vangoo.mysteries.effect.privateText
import me.vangoo.mysteries.effect.worldText
import me.vangoo.mysteries.net.ModChannels
import me.vangoo.mysteries.net.payload.RitePayload
import me.vangoo.mysteries.pathways.door.abilities.AntiDivination
import me.vangoo.mysteries.schedule.TaskHandle
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.phys.Vec3
import java.util.UUID

/**
 * Soulfall (White Tower, Seq. 7): the soul of somebody far away, if they answer, stands at the altar as a cast and speaks for
 * a minute; and before them stands the one who called. Whatever either says is heard in both places and nowhere else.
 */
internal object Souls {

    private class Link(val ceremony: Ceremony, val caller: UUID, val called: UUID, val here: Vec3, val there: Vec3) {
        val id = Ceremony.newId()
        val mirrored = Ceremony.newId()
        var handle: TaskHandle? = null
        var age = 0
    }

    private val links = ArrayList<Link>()

    fun install() = ServerMessageEvents.ALLOW_CHAT_MESSAGE.register { message, speaker, _ -> !speak(speaker, message.decoratedContent()) }

    /** Everyone a voice could reach: not at this altar already, and not hidden from divination. */
    fun reachable(ceremony: Ceremony?, caller: ServerPlayer): List<ServerPlayer> = caller.level().server.playerList.players.filter {
        it !== caller && it.isAlive && !AntiDivination.hides(it.uuid) && links.none { link -> link.called == it.uuid || link.caller == it.uuid } &&
            (it.level() !== caller.level() || it.position().distanceTo(ceremony?.centre ?: caller.position()) > Ceremony.RADIUS)
    }

    fun call(ceremony: Ceremony, caller: ServerPlayer) {
        val people = reachable(ceremony, caller)
        ceremony.answerTicks = WAIT
        AbilityServices.pendingChoices.offer(caller.uuid, Component.literal("Чия душа має почути?"), people.map { it.name }) { index, _ ->
            val called = AbilityServices.playerOf(people[index].uuid)
            if (called == null || Ceremonies.of(ceremony.owner) !== ceremony) ceremony.answerTicks = 1 else ask(ceremony, caller, called)
        }
    }

    /** They bow their head, and that is consent; nobody's soul is dragged out. */
    private fun ask(ceremony: Ceremony, caller: ServerPlayer, called: ServerPlayer) {
        val ahead = called.lookAngle.let { Vec3(it.x, 0.0, it.z) }.let { if (it.lengthSqr() < 0.01) Vec3(0.0, 0.0, 1.0) else it.normalize() }
        val there = called.position().add(ahead.scale(2.4))
        privateSound(called, called.eyePosition, ModSounds.WHISPER, 1f, 1.1f)
        privateText(called, there.add(0.0, 1.9, 0.0), Component.literal("${caller.name.string} кличе вашу душу. Присядьте, щоб відгукнутися"), ANSWERS)
        val from = caller.uuid
        val to = called.uuid
        val away = ceremony.altar.subtract(ceremony.centre).let { Vec3(it.x, 0.0, it.z) }.let { if (it.lengthSqr() < 0.01) ahead.scale(-1.0) else it.normalize() }
        var bowed = 0
        var age = 0
        var handle: TaskHandle? = null
        handle = AbilityServices.scheduling.every(2) {
            val soul = AbilityServices.playerOf(to)
            age += 2
            bowed = if (soul?.isShiftKeyDown == true) bowed + 2 else 0
            if (soul == null || age > ANSWERS || Ceremonies.of(ceremony.owner) !== ceremony) {
                handle?.cancel()
                ceremony.answerTicks = 1
            } else if (bowed >= BOW) {
                handle?.cancel()
                begin(Link(ceremony, from, to, ceremony.altar.add(away.scale(1.1)), there))
            }
        }
    }

    private fun begin(link: Link) {
        links += link
        link.ceremony.answerTicks = MINUTE * 2
        link.ceremony.sound(link.here, ModSounds.DREAM_CHIME, 1f, 0.7f)
        link.handle = AbilityServices.scheduling.every(2, delayTicks = 0) {
            val caller = AbilityServices.playerOf(link.caller)
            val called = AbilityServices.playerOf(link.called)
            link.age += 2
            if (caller == null || called == null || link.age > MINUTE || !called.isAlive || Ceremonies.of(link.ceremony.owner) !== link.ceremony || called.position().distanceTo(link.there) > LEAVES) {
                end(link, caller, called)
            } else {
                link.ceremony.tell(guest(link.id, link.here, called, true))
                ModChannels.RITE.sendTo(listOf(called), guest(link.mirrored, link.there, caller, true))
            }
        }
    }

    private fun end(link: Link, caller: ServerPlayer?, called: ServerPlayer?) {
        link.handle?.cancel()
        links -= link
        link.ceremony.answerTicks = 1
        val face = called ?: caller ?: return
        link.ceremony.tell(guest(link.id, link.here, face, false))
        called?.let { ModChannels.RITE.sendTo(listOf(it), guest(link.mirrored, link.there, it, false)) }
    }

    private fun guest(id: Int, at: Vec3, who: ServerPlayer, there: Boolean) = RitePayload.Guest(
        id, at, ResolvableProfile.createResolved(who.gameProfile), EquipmentSlot.entries.filter { it.type != EquipmentSlot.Type.ANIMAL_ARMOR && it != EquipmentSlot.SADDLE }.map { who.getItemBySlot(it).copy() },
        who.yBodyRot, who.yHeadRot, who.xRot, who.isCrouching, there,
    )

    private fun speak(speaker: ServerPlayer, said: Component): Boolean {
        val link = links.firstOrNull { it.caller == speaker.uuid || it.called == speaker.uuid } ?: return false
        val soul = AbilityServices.playerOf(link.called) ?: return false
        worldText(AbilityServices.scheduling, speaker.level(), speaker.position().add(0.0, 2.5, 0.0), said, SPOKEN, 4)
        if (speaker.uuid == link.called) worldText(AbilityServices.scheduling, link.ceremony.level, link.here.add(0.0, 2.4, 0.0), said, SPOKEN, 4)
        else worldText(AbilityServices.scheduling, soul.level(), link.there.add(0.0, 2.4, 0.0), said, SPOKEN, 4)
        return true
    }

    fun reset() = links.clear()

    private const val WAIT = 700
    private const val ANSWERS = 300
    private const val BOW = 10
    private const val MINUTE = 1200
    private const val LEAVES = 10.0
    private const val SPOKEN = 90
}
