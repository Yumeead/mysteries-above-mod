package me.vangoo.mysteries.client.render

import me.vangoo.mysteries.client.render.Waters.Companion.ease
import me.vangoo.mysteries.client.render.arts.chance
import me.vangoo.mysteries.net.payload.TyrantShape
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Bonds of wind: a whirl that runs in from all sides, shuts round a body, turns with whatever it has picked up there, and flies apart. */
object Whirls {

    private class Whirl(val body: Int, val ticks: Int) {
        var age = 0
        var gone = -1
        var turn = 0.0
    }

    private val whirls = ArrayList<Whirl>()

    fun accept(payload: TyrantShape.Whirl) {
        whirls.filter { it.body == payload.body && it.gone < 0 }.forEach { it.gone = it.age }
        if (payload.ticks > 0) whirls += Whirl(payload.body, payload.ticks)
    }

    fun clear() = whirls.clear()

    fun tick() = whirls.removeIf {
        it.age++
        it.turn += SPIN
        // Should nobody say so, it ends by itself.
        if (it.gone < 0 && it.age > it.ticks + 20) it.gone = it.age
        it.gone >= 0 && it.age - it.gone > EBB
    }

    fun submit(context: LevelRenderContext) {
        if (whirls.isEmpty()) return
        val client = Minecraft.getInstance()
        val level = client.level ?: return
        val partial = client.deltaTracker.getGameTimeDeltaPartialTick(false)
        for (whirl in whirls) draw(context, level, whirl, partial)
    }

    private fun draw(context: LevelRenderContext, level: ClientLevel, whirl: Whirl, partial: Float) {
        val body = level.getEntity(whirl.body) ?: return
        val foot = body.getPosition(partial)
        val age = whirl.age + partial.toDouble()
        val gone = if (whirl.gone < 0) 0.0 else ease((age - whirl.gone) / EBB)
        val shut = ease(age / 9)
        val there = (shut * (1 - gone)).toFloat()
        val turn = whirl.turn + SPIN * partial
        val high = body.bbHeight + 0.35
        val wide = body.bbWidth * 0.62 + 0.28
        val own = Whips.firstPerson(body)
        val winds = Winds(context, level, Waters.lit(level, foot.add(0.0, 0.5, 0.0), foot.add(0.0, 1.0, 0.0)))
        // It leans about its middle, wide at the foot where it drags, and drawn in at the waist.
        fun round(q: Double, a: Double, out: Double = 1.0): Vec3 {
            // From within it stands further off, or it would be seen only edge on.
            val r = wide * out * (if (own) 2.1 else 1.0) * (1.35 - 0.55 * sin(PI * q) + 0.25 * q) * (1 + 1.9 * (1 - shut) + 2.2 * gone)
            return foot.add(cos(a) * r + 0.09 * sin(age * 0.23 + q * 3), 0.06 + high * q, sin(a) * r + 0.09 * cos(age * 0.19 + q * 3))
        }
        for (k in 0 until BANDS) {
            val q = (k + 0.5) / BANDS
            // From one's own eyes those before them would be all there is to see.
            if (own && q > 0.62) continue
            val a = turn * (1.25 - 0.4 * q) + k * 2.4
            winds.band(List(22) { i -> (i / 21.0).let { s -> round((q + 0.2 * (s - 0.5)).coerceIn(0.0, 1.0), a + s * 4.6) } }, 0.26f + 0.05f * (k % 3), (age * 0.5).toFloat() + k, there * (0.75f + 0.25f * chance(k, 2, 2)))
        }
        if (own) for (k in 0..1) winds.streaks({ q -> val a = turn * 1.1 + k * PI + q * 2.2; foot.add(cos(a) * 1.5, body.eyeHeight - 0.35 + 0.5 * k + 0.1 * sin(a * 2), sin(a) * 1.5) }, 2, 0.12, 0.05f, age.toFloat(), there, k)
        val under = BlockPos.containing(foot).below()
        val torn = if (level.getBlockState(under).isAir) null else winds.scrap(under, 1)
        for (i in 0 until SCRAPS) {
            val late = ease((age - 3 - 14 * chance(i, 1, 1)) / 10)
            if (late <= 0.0) continue
            val q = (chance(i, 2, 2) + 0.12 * sin(age * 0.11 + i)).coerceIn(0.02, 1.0) * late
            val at = round(q, turn * (0.8 + 0.4 * chance(i, 3, 3)) + i * 2.4, 1.05 + 0.45 * chance(i, 4, 4)).add(0.0, -0.8 * gone * q, 0.0)
            val size = ((3 + 3 * chance(i, 5, 5)) / 16f) * (1 - 0.8f * gone.toFloat())
            if (i % 3 == 0 || torn == null) winds.leaf(at, size, (age * 0.4 + i).toFloat(), i) else winds.tumble(at, torn.first, torn.second, size * 0.7f, (age * 0.45 + i * 2).toFloat(), i)
        }
        winds.submit()
    }

    private const val SPIN = 0.42
    private const val BANDS = 9
    private const val SCRAPS = 26
    private const val EBB = 11.0
}
