package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.pipeline.BindGroupLayout
import com.mojang.blaze3d.pipeline.DepthStencilState
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.platform.CompareOp
import com.mojang.blaze3d.shaders.UniformType
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.FilterMode
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.world.MindWorld
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelTerrainRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.resources.Identifier
import org.joml.Matrix4f
import org.lwjgl.system.MemoryStack
import java.util.Optional
import java.util.OptionalDouble

/**
 * The Sky of Spirituality (Visionary plan, §4.1): the Mind World's night and the northern lights in it, drawn wherever
 * the sky is open. The whole look is the shader's (`post/spirit_sky`); this hands it the camera and the time.
 *
 * One triangle over the screen at the far end of the depth range, tested against the terrain already drawn: only open sky is
 * worked out, and everything drawn later — dreams, bodies, particles — lies over it. Under a shader pack a pass of our own
 * never reaches the screen; [DreamLayer] hangs its ribbons there instead.
 */
object SpiritSky {

    private val LAYOUT: BindGroupLayout = BindGroupLayout.builder()
        .withSampler("Noise")
        .withUniform("SpiritSkyConfig", UniformType.UNIFORM_BUFFER)
        .build()

    private val PIPELINE: RenderPipeline = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
        .withLocation(modId("pipeline/spirit_sky"))
        .withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
        .withFragmentShader(modId("post/spirit_sky"))
        .withBindGroupLayout(LAYOUT)
        // Depth runs backwards on 26.x: the triangle lies at 0, the far end, and passes only where nothing was drawn.
        .withDepthStencilState(DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        .build()

    private val NOISE = modId("textures/environment/spirit_sky_noise.png")

    /** A mat4 and two vec4s, std140. */
    private const val SIZE = 16 * 6
    private var buffer: GpuBuffer? = null

    fun draw(context: LevelTerrainRenderContext) {
        val mc = Minecraft.getInstance()
        if (mc.level?.dimension() != MindWorld.LEVEL || ShaderPacks.inUse) return
        val target = mc.gameRenderer.mainRenderTarget()
        val colour = target.colorTextureView ?: return
        val depth = target.depthTextureView ?: return
        val camera = context.levelState().cameraRenderState
        val mist = camera.fogData.color
        val unproject = Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix).invert()

        val device = RenderSystem.getDevice()
        val ubo = buffer ?: device.createBuffer({ "Spirit sky config" }, GpuBuffer.USAGE_UNIFORM or GpuBuffer.USAGE_COPY_DST, SIZE.toLong()).also { buffer = it }
        val encoder = device.createCommandEncoder()
        MemoryStack.stackPush().use { stack ->
            val data = Std140Builder.onStack(stack, SIZE)
                .putMat4f(unproject)
                .putVec4(camera.pos.x.toFloat(), camera.pos.y.toFloat(), camera.pos.z.toFloat(), DreamLayer.seconds())
                .putVec4(mist.x, mist.y, mist.z, 1f)
                .get()
            encoder.writeToBuffer(ubo.slice(), data)
        }
        encoder.createRenderPass({ "Spirit sky" }, colour, Optional.empty(), depth, OptionalDouble.empty()).use { pass ->
            pass.setPipeline(PIPELINE)
            RenderSystem.bindDefaultUniforms(pass)
            pass.setUniform("SpiritSkyConfig", ubo)
            pass.bindTexture("Noise", mc.textureManager.getTexture(NOISE).textureView, RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR))
            pass.draw(3, 1, 0, 0)
        }
    }
}
