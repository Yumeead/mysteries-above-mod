package me.vangoo.mysteries.gametest.mixin;

import me.vangoo.mysteries.gametest.TestPace;
import net.fabricmc.fabric.impl.client.gametest.context.ClientGameTestContextImpl;
import net.minecraft.client.Options;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only the plain waiting of a scene is hurried: what waits for a condition or takes a frame keeps the game's own pace. */
@Mixin(value = ClientGameTestContextImpl.class, remap = false)
public class ClientGameTestContextMixin {
    @Inject(method = "waitTicks", at = @At("HEAD"))
    private void mysteries$hurry(int ticks, CallbackInfo ci) {
        TestPace.waiting = true;
    }

    @Inject(method = "waitTicks", at = @At("RETURN"))
    private void mysteries$unhurry(int ticks, CallbackInfo ci) {
        TestPace.waiting = false;
    }

    /** A tick needs a frame, and vsync would hold them at sixty a second. No more than TestPace asks for: the computer is not the tests' alone. */
    @Inject(method = "initGameOptions", at = @At("HEAD"))
    private static void mysteries$freeFrames(Options options, CallbackInfo ci) {
        options.enableVsync().set(false);
        options.framerateLimit().set(120);
    }
}
