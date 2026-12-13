package rb26.r89survey.mixin;

import net.minecraft.server.level.ServerChunkCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import rb26.r89survey.PreInitFence;

@Mixin(value = ServerChunkCache.class, remap = false)
abstract class NoChunkTicks implements PreInitFence.Installed {
    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At("HEAD"), require = 1, allow = 1)
    private void r89$blockTick(CallbackInfo ci) {
        PreInitFence.deny("ServerChunkCache.tick");
    }
}
