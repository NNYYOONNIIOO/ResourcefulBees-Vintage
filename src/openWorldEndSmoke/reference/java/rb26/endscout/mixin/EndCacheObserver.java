package rb26.endscout.mixin;

import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import rb26.endscout.EndScoutFence;

@Mixin(value = ServerChunkCache.class, remap = false)
abstract class EndCacheObserver implements EndScoutFence.CacheHook {
    @Shadow @Final public ServerLevel level;

    @Inject(method = {
            "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;",
            "getChunkFuture(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Ljava/util/concurrent/CompletableFuture;",
            "getChunkFutureMainThread(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Ljava/util/concurrent/CompletableFuture;"
    }, at = @At("HEAD"), require = 3, allow = 3)
    private void rb26End$request(int x, int z, ChunkStatus status, boolean load, CallbackInfoReturnable<?> ci) {
        EndScoutFence.provider(level);
    }

    @Inject(method = {"getChunkNow(II)Lnet/minecraft/world/level/chunk/LevelChunk;",
            "getChunkForLighting(II)Lnet/minecraft/world/level/chunk/LightChunk;"}, at = @At("HEAD"), require = 2, allow = 2)
    private void rb26End$query(int x, int z, CallbackInfoReturnable<?> ci) {
        EndScoutFence.provider(level);
    }

    @Inject(method = "addTicket(Lnet/minecraft/server/level/Ticket;Lnet/minecraft/world/level/ChunkPos;)V", at = @At("HEAD"))
    private void rb26End$ticket(Ticket ticket, ChunkPos pos, CallbackInfo ci) {
        EndScoutFence.ticket(level);
    }

    @Inject(method = "addTicketWithRadius(Lnet/minecraft/server/level/TicketType;Lnet/minecraft/world/level/ChunkPos;I)V", at = @At("HEAD"))
    private void rb26End$radius(TicketType type, ChunkPos pos, int radius, CallbackInfo ci) {
        EndScoutFence.ticket(level);
    }

    @Inject(method = "addTicketAndLoadWithRadius(Lnet/minecraft/server/level/TicketType;Lnet/minecraft/world/level/ChunkPos;I)Ljava/util/concurrent/CompletableFuture;",
            at = @At("HEAD"))
    private void rb26End$load(TicketType type, ChunkPos pos, int radius, CallbackInfoReturnable<?> ci) {
        EndScoutFence.ticket(level);
    }
}
