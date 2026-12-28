package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.pipeline.BindGroupLayout
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.shaders.UniformType
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.FilterMode
import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.modId
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.resources.Identifier
import org.lwjgl.system.MemoryStack
import java.util.Optional
import kotlin.math.ceil

/**
 * The world through a film of water over one's own face: it runs and bends, blurs towards the edges, and is cold. A pass of its own
 * after [MindLens]'s manner, so it can come and go by degrees. Under a shader pack no such pass reaches the screen: a sheet of the
 * same water runs over it instead.
 */
internal object FilmLens {

    fun register() {
        LevelRenderEvents.END_MAIN.register { if (!ShaderPacks.inUse) draw() }
        HudElementRegistry.attachElementBefore(VanillaHudElements.CROSSHAIR, modId("film_lens")) { graphics, _ ->
            val much = much()
            if (much <= 0f || !ShaderPacks.inUse) return@attachElementBefore
            val (w, h) = graphics.guiWidth() to graphics.guiHeight()
            for ((size, slow, thick) in listOf(Triple(128, 14, 0.3f), Triple(192, 9, 0.24f))) {
                val run = (seconds() * slow).toInt() % size
                for (x in 0 until ceil(w / size.toDouble()).toInt()) for (y in -1 until ceil(h / size.toDouble()).toInt())
                    graphics.blit(RenderPipelines.GUI_TEXTURED, Waters.Stuff.water, x * size, y * size + run, 0f, 0f, size, size, size, size, UiTheme.argb(0x4FA3B0, thick * much))
            }
        }
    }

    private fun much(): Float {
        val client = Minecraft.getInstance()
        return if (client.options.cameraType.isFirstPerson) Films.own(client.deltaTracker.getGameTimeDeltaPartialTick(false)) else 0f
    }

    private val LAYOUT: BindGroupLayout = BindGroupLayout.builder().withSampler("InSampler").withUniform("WaterFilmConfig", UniformType.UNIFORM_BUFFER).build()

    private val PIPELINE: RenderPipeline = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
        .withLocation(modId("pipeline/water_film"))
        .withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
        .withFragmentShader(modId("post/water_film"))
        .withBindGroupLayout(LAYOUT)
        .build()

    private val SceneColor = FrameCopy(modId("water_film_scene"), "Water film scene") { Minecraft.getInstance().gameRenderer.mainRenderTarget().colorTexture }

    private const val SIZE = 16
    private var buffer: GpuBuffer? = null
    private val start = System.nanoTime()
    private fun seconds(): Float = (System.nanoTime() - start) / 1e9f

    private fun draw() {
        val much = much()
        if (much <= 0f) return
        val out = Minecraft.getInstance().gameRenderer.mainRenderTarget().colorTextureView ?: return
        SceneColor.capture()
        if (!SceneColor.ready) return
        val device = RenderSystem.getDevice()
        val ubo = buffer ?: device.createBuffer({ "Water film config" }, GpuBuffer.USAGE_UNIFORM or GpuBuffer.USAGE_COPY_DST, SIZE.toLong()).also { buffer = it }
        val encoder = device.createCommandEncoder()
        MemoryStack.stackPush().use { stack ->
            encoder.writeToBuffer(ubo.slice(), Std140Builder.onStack(stack, SIZE).putVec4(seconds(), much, if (ClientOptions.reducedMotion) 0.4f else 1f, 0f).get())
        }
        encoder.createRenderPass({ "Water film" }, out, Optional.empty()).use { pass ->
            pass.setPipeline(PIPELINE)
            RenderSystem.bindDefaultUniforms(pass)
            pass.setUniform("WaterFilmConfig", ubo)
            pass.bindTexture("InSampler", SceneColor.getTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR))
            pass.draw(3, 1, 0, 0)
        }
    }
}
