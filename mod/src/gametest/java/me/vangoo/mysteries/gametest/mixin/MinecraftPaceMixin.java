package me.vangoo.mysteries.gametest.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import me.vangoo.mysteries.gametest.TestPace;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Minecraft.class)
public class MinecraftPaceMixin {
    @Shadow
    @Final
    public Gui gui;

    /** Screens slide and resources load by the clock, not by ticks: meanwhile the pace stays the game's own. */
    @ModifyReturnValue(method = "getTickTargetMillis", at = @At("RETURN"))
    private float mysteries$pace(float millis) {
        return TestPace.waiting && gui.screen() == null && gui.overlay() == null ? TestPace.MILLIS : millis;
    }
}
