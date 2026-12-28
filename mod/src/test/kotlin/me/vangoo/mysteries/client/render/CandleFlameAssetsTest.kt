package me.vangoo.mysteries.client.render

import com.google.gson.JsonParser
import me.vangoo.mysteries.pathways.common.rite.Candles
import me.vangoo.mysteries.pathways.common.rite.Hauntings
import net.minecraft.world.item.DyeColor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import javax.imageio.ImageIO

/** A colour without a palette burns as a black and purple square, and only in the game. */
class CandleFlameAssetsTest {

    private val atlas = javaClass.getResource("/assets/minecraft/atlases/particles.json")!!.readText().let(JsonParser::parseString)
        .asJsonObject.getAsJsonArray("sources").single().asJsonObject

    @Test
    fun everyCandleHasAFlameOfItsColour() {
        val swaps = atlas.getAsJsonObject("permutations")
        for (colour in DyeColor.entries.map { Candles.flame(it.getName()) } + Hauntings.BLACK) {
            val name = CandleFlame.name(colour)
            assertNotNull(swaps.get(name), "no flame for $name")
            assertEquals(4, picture(swaps.get(name).asString).width, name)
        }
        assertEquals(CandleFlame.PLAIN, Candles.flame(""))
    }

    /** The key must be the colours vanilla's flame really has, or it stays orange. */
    @Test
    fun theKeyIsTheVanillaFlame() {
        val flame = ImageIO.read(javaClass.getResource("/assets/minecraft/textures/particle/flame.png"))
        val seen = (0 until flame.width).flatMap { x -> (0 until flame.height).map { flame.getRGB(x, it) } }.filter { it ushr 24 > 0 }.toSet()
        val key = picture(atlas.get("palette_key").asString)
        assertEquals(seen, (0 until key.width).map { key.getRGB(it, 0) }.toSet())
    }

    private fun picture(id: String) = id.split(":").let { (space, path) -> ImageIO.read(javaClass.getResource("/assets/$space/textures/$path.png")) }
}
