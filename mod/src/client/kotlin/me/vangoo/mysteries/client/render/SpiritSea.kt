package me.vangoo.mysteries.client.render

import com.mojang.blaze3d.GpuFormat
import com.mojang.blaze3d.buffers.GpuBuffer
import com.mojang.blaze3d.buffers.Std140Builder
import com.mojang.blaze3d.pipeline.BindGroupLayout
import com.mojang.blaze3d.pipeline.BlendFunction
import com.mojang.blaze3d.pipeline.ColorTargetState
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.shaders.UniformType
import com.mojang.blaze3d.systems.RenderSystem
import com.mojang.blaze3d.textures.FilterMode
import com.mojang.blaze3d.textures.GpuTexture
import com.mojang.blaze3d.textures.GpuTextureView
import me.vangoo.mysteries.client.ClientOptions
import me.vangoo.mysteries.modId
import me.vangoo.mysteries.world.SpiritWorld
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelTerrainRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.client.renderer.texture.AbstractTexture
import net.minecraft.client.renderer.texture.OverlayTexture
import net.minecraft.resources.Identifier
import net.minecraft.world.phys.Vec3
import org.joml.Matrix4f
import org.joml.Vector3f
import org.joml.Vector4f
import org.lwjgl.system.MemoryStack
import java.util.Optional

/**
 * The Spirit World's space (Door plan, §4.1): northern lights on every side, a volume one flies through. The look is the
 * shader's (`post/spirit_sea`); this hands it the camera, the time and the frame's depth, so a curtain hanging before an
 * island lies over it.
 *
 * Under a shader pack a pass of our own never reaches the screen. There the same shader paints a picture of our own
 * ([Picture]), and that is hung round the eye as ordinary entity geometry, which the pack does draw.
 */
object SpiritSea {

    private val LAYOUT: BindGroupLayout = BindGroupLayout.builder()
        .withSampler("Noise")
        .withSampler("Depth")
        .withUniform("SpiritSkyConfig", UniformType.UNIFORM_BUFFER)
        .build()

    private val PIPELINE: RenderPipeline = RenderPipeline.builder(RenderPipelines.POST_PROCESSING_SNIPPET)
        .withLocation(modId("pipeline/spirit_sea"))
        .withVertexShader(Identifier.withDefaultNamespace("core/screenquad"))
        .withFragmentShader(modId("post/spirit_sea"))
        .withBindGroupLayout(LAYOUT)
        .withColorTargetState(ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
        .build()

    private val NOISE = modId("textures/environment/spirit_sky_noise.png")
    private val DEPTH = modId("spirit_sea_depth")
    private val PICTURE = modId("spirit_sea_picture")

    private val Depth = FrameCopy(DEPTH, "Spirit sea depth") { Minecraft.getInstance().gameRenderer.mainRenderTarget().depthTexture }

    /** A mat4 and two vec4s, std140. */
    private const val SIZE = 16 * 6
    private var buffer: GpuBuffer? = null

    private val here get() = Minecraft.getInstance().level?.dimension() == SpiritWorld.LEVEL

    fun draw(context: LevelTerrainRenderContext) {
        if (!here) return
        val target = Minecraft.getInstance().gameRenderer.mainRenderTarget()
        val camera = context.levelState().cameraRenderState
        val unproject = Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix).invert()
        if (ShaderPacks.inUse) {
            Picture.fit(target.width, target.height)
            pass(Picture.textureView!!, unproject.scale(MARGIN, MARGIN, 1f), camera.pos, 0f, null)
            return
        }
        Depth.capture()
        val colour = target.colorTextureView ?: return
        val kept = if (RenderSystem.getDevice().deviceInfo.isZZeroToOne) 1f else 2f
        pass(colour, unproject, camera.pos, kept, Depth.textureView ?: return)
    }

    private fun pass(into: GpuTextureView, unproject: Matrix4f, eye: Vec3, kept: Float, depth: GpuTextureView?) {
        val device = RenderSystem.getDevice()
        val ubo = buffer ?: device.createBuffer({ "Spirit sea config" }, GpuBuffer.USAGE_UNIFORM or GpuBuffer.USAGE_COPY_DST, SIZE.toLong()).also { buffer = it }
        val encoder = device.createCommandEncoder()
        val partial = Minecraft.getInstance().deltaTracker.getGameTimeDeltaPartialTick(false)
        MemoryStack.stackPush().use { stack ->
            val data = Std140Builder.onStack(stack, SIZE)
                .putMat4f(unproject)
                .putVec4(eye.x.toFloat(), eye.y.toFloat(), eye.z.toFloat(), seconds())
                .putVec4(kept, SpiritVisions.stillness(partial), SpiritVisions.ebb(partial), 0f)
                .get()
            encoder.writeToBuffer(ubo.slice(), data)
        }
        val noise = Minecraft.getInstance().textureManager.getTexture(NOISE).textureView
        encoder.createRenderPass({ "Spirit sea" }, into, Optional.empty()).use { pass ->
            pass.setPipeline(PIPELINE)
            RenderSystem.bindDefaultUniforms(pass)
            pass.setUniform("SpiritSkyConfig", ubo)
            pass.bindTexture("Noise", noise, RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR))
            pass.bindTexture("Depth", depth ?: noise, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST))
            pass.draw(3, 1, 0, 0)
        }
    }

    /** The picture round the eye, for a shader pack: each corner lies the way its own spot of the picture looks. */
    fun submit(context: LevelRenderContext) {
        if (!here || !ShaderPacks.inUse) return
        val mc = Minecraft.getInstance()
        val camera = context.levelState().cameraRenderState
        val unproject = Matrix4f(camera.projectionMatrix).mul(camera.viewRotationMatrix).invert().scale(MARGIN, MARGIN, 1f)
        // Well inside the render distance: towards its edge a pack melts everything into a pale sky of its own.
        val far = mc.options.effectiveRenderDistance * 16f * 0.45f
        Picture.fit(mc.gameRenderer.mainRenderTarget().width, mc.gameRenderer.mainRenderTarget().height)
        fun sheet(type: RenderType, reach: Float, shade: Int) = context.submitNodeCollector().submitCustomGeometry(context.poseStack(), type) { pose, buffer ->
            for (i in 0 until ACROSS) for (j in 0 until DOWN) for ((a, b) in CORNERS) {
                val u = (i + a) / ACROSS.toFloat()
                val v = (j + b) / DOWN.toFloat()
                val at = unproject.transform(Vector4f(u * 2 - 1, v * 2 - 1, 1f, 1f))
                val way = Vector3f(at.x / at.w, at.y / at.w, at.z / at.w).normalize(reach)
                buffer.addVertex(pose, way.x, way.y, way.z).setColor(shade).setUv(u, v)
                    .setOverlay(OverlayTexture.NO_OVERLAY).setLight(0xF000F0).setNormal(pose, 0f, 1f, 0f)
            }
        }
        // The far sheet only hides the pack's clouds and sun, which show through anything see-through; a pack
        // lights it like a body, and on black no shadow shows. The near one shines by itself and is the one that is seen.
        sheet(RenderTypes.entityCutout(PICTURE), far, BLACK)
        sheet(RenderTypes.entityTranslucentEmissive(PICTURE), far * 0.98f, SHINE)
    }

    /** The sea stands still for one whom moving things make ill. */
    private fun seconds(): Float = if (ClientOptions.reducedMotion) 40f else DreamLayer.seconds()

    private object Picture : AbstractTexture() {
        fun fit(width: Int, height: Int) {
            if (texture?.takeIf { !it.isClosed && it.getWidth(0) == width && it.getHeight(0) == height } != null) return
            val fresh = texture == null
            releaseTextures()
            val device = RenderSystem.getDevice()
            val picture = device.createTexture("Spirit sea picture", GpuTexture.USAGE_TEXTURE_BINDING or GpuTexture.USAGE_RENDER_ATTACHMENT, GpuFormat.RGBA8_UNORM, width, height, 1, 1)
            texture = picture
            textureView = device.createTextureView(picture)
            sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)
            if (fresh) Minecraft.getInstance().textureManager.register(PICTURE, this)
        }
    }

    /** The picture reaches past the screen's edge: the camera sways a little as one moves. */
    private const val MARGIN = 1.12f
    /** A pack brightens what shines: the picture is handed over a little darker. */
    private const val SHINE = 0xFFE0E0E0.toInt()
    private const val BLACK = 0xFF000000.toInt()
    private const val ACROSS = 32
    private const val DOWN = 18
    private val CORNERS = listOf(0 to 0, 1 to 0, 1 to 1, 0 to 1)
}
