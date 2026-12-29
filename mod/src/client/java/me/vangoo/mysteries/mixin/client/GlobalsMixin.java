package me.vangoo.mysteries.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import me.vangoo.mysteries.client.render.Breeze;
import net.minecraft.client.renderer.GlobalSettingsUniform;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The wind that shows the way ({@link Breeze}) goes to the shader of the terrain at the end of what the game tells every shader (`globals.glsl`). */
@Mixin(GlobalSettingsUniform.class)
abstract class GlobalsMixin {

    @ModifyExpressionValue(method = "<clinit>", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/buffers/Std140SizeCalculator;putInt()Lcom/mojang/blaze3d/buffers/Std140SizeCalculator;", ordinal = 1))
    private static Std140SizeCalculator mysteries_above$roomForWind(Std140SizeCalculator size) {
        return size.putVec4().putVec4();
    }

    @ModifyExpressionValue(method = "update", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/buffers/Std140Builder;putInt(I)Lcom/mojang/blaze3d/buffers/Std140Builder;", ordinal = 1))
    private Std140Builder mysteries_above$wind(Std140Builder told, @Local(argsOnly = true) Vec3 camera) {
        return Breeze.tell(told, camera);
    }
}
