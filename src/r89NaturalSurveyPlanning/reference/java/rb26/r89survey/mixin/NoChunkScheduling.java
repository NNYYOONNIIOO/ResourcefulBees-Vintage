package rb26.r89survey.mixin;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import rb26.r89survey.PreInitFence;

@Mixin(value = ChunkMap.class, remap = false)
abstract class NoChunkScheduling implements PreInitFence.Installed {
    @Inject(method = "updateChunkScheduling(JILnet/minecraft/server/level/ChunkHolder;I)Lnet/minecraft/server/level/ChunkHolder;",
            at = @At("HEAD"), require = 1, allow = 1)
    private void r89$blockScheduling(CallbackInfoReturnable<ChunkHolder> ci) {
        PreInitFence.deny("ChunkMap.updateChunkScheduling");
    }
}
