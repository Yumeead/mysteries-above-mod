package me.vangoo.mysteries.spike

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Spike 0(e): bodies that sleep with no bed under them ([me.vangoo.mysteries.mixin.BedlessSleepSpikeMixin]). Throwaway. */
object BedlessSleep {
    @JvmField
    val bodies: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
}
