package rb26.r89survey.mixin;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import rb26.r89survey.PreInitFence;
import rb26.r89survey.ReferenceEntry;

@Mixin(value = MinecraftServer.class, remap = false)
abstract class OverworldCheckpoint implements PreInitFence.Installed {
    @Inject(method = "createLevels()V", at = @At(value = "INVOKE", ordinal = 0,
            target = "Lnet/minecraft/world/level/storage/ServerLevelData;isInitialized()Z"),
            cancellable = true, require = 1, allow = 1)
    private void r89$beforeInitialSpawn(CallbackInfo ci) {
        if (ReferenceEntry.atCheckpoint((MinecraftServer) (Object) this)) ci.cancel();
    }

    // Independent fail-stop if the scoped capture does not cut createLevels at the checkpoint.
    @Inject(method = "setInitialSpawn(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/storage/ServerLevelData;ZZLnet/minecraft/server/level/progress/LevelLoadListener;)V",
            at = @At("HEAD"), require = 1, allow = 1)
    private static void r89$blockInitialSpawn(CallbackInfo ci) {
        PreInitFence.deny("setInitialSpawn");
    }
}
