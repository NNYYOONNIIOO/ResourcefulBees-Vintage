package rb26.nether.mixin;

import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import rb26.nether.NetherFence;

@Mixin(ServerChunkCache.class)
abstract class NetherCacheObserver implements NetherFence.CacheHook {
    @Inject(method = {
            "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;",
            "getChunkFuture(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Ljava/util/concurrent/CompletableFuture;",
            "getChunkFutureMainThread(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Ljava/util/concurrent/CompletableFuture;"
    }, at = @At("HEAD"), remap = false, require = 3, allow = 3)
    private void rb26Nether$provider(int x, int z, ChunkStatus status, boolean load, CallbackInfoReturnable<?> ci) {
        NetherFence.providerEntry(((ServerChunkCache) (Object) this).level);
    }

    @Inject(method = "getChunkNow(II)Lnet/minecraft/world/level/chunk/LevelChunk;",
            at = @At("HEAD"), remap = false, require = 1)
    private void rb26Nether$readyChunk(int x, int z, CallbackInfoReturnable<?> ci) {
        NetherFence.providerEntry(((ServerChunkCache) (Object) this).level);
    }

    @Inject(method = "addTicket(Lnet/minecraft/server/level/Ticket;Lnet/minecraft/world/level/ChunkPos;)V",
            at = @At("HEAD"), remap = false, require = 1)
    private void rb26Nether$ticket(Ticket ticket, ChunkPos pos, CallbackInfo ci) {
        NetherFence.providerEntry(((ServerChunkCache) (Object) this).level);
    }

    @Inject(method = "addTicketWithRadius(Lnet/minecraft/server/level/TicketType;Lnet/minecraft/world/level/ChunkPos;I)V",
            at = @At("HEAD"), remap = false, require = 1)
    private void rb26Nether$ticketRadius(TicketType type, ChunkPos pos, int radius, CallbackInfo ci) {
        NetherFence.providerEntry(((ServerChunkCache) (Object) this).level);
    }

    @Inject(method = "addTicketAndLoadWithRadius(Lnet/minecraft/server/level/TicketType;Lnet/minecraft/world/level/ChunkPos;I)Ljava/util/concurrent/CompletableFuture;",
            at = @At("HEAD"), remap = false, require = 1)
    private void rb26Nether$ticketLoad(TicketType type, ChunkPos pos, int radius, CallbackInfoReturnable<?> ci) {
        NetherFence.providerEntry(((ServerChunkCache) (Object) this).level);
    }
}
