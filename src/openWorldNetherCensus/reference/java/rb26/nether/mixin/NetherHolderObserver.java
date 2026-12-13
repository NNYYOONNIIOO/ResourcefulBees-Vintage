package rb26.nether.mixin;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.TicketStorage;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import rb26.nether.NetherFence;

import java.util.List;
import java.util.Map;

@Mixin(ChunkMap.class)
abstract class NetherHolderObserver implements NetherFence.HolderView {
    @Shadow @Final private ServerLevel level;
    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> updatingChunkMap;
    @Shadow private volatile Long2ObjectLinkedOpenHashMap<ChunkHolder> visibleChunkMap;
    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> pendingUnloads;
    @Shadow @Final private List<?> pendingGenerationTasks;
    @Shadow @Final private TicketStorage ticketStorage;

    @Override
    public Map<String, Integer> rb26Nether$holderCounts() {
        // getLoadedChunksCount covers only visibleChunkMap, not all native holder state.
        return Map.of("visible", visibleChunkMap.size(), "updating", updatingChunkMap.size(), "pending_unloads", pendingUnloads.size(),
                "pending_generation", pendingGenerationTasks.size(), "has_tickets", ticketStorage.hasTickets() ? 1 : 0);
    }

    // The native method overwrites its ChunkHolder parameter before returning. Observe the actual insertion.
    @Inject(method = "updateChunkScheduling(JILnet/minecraft/server/level/ChunkHolder;I)Lnet/minecraft/server/level/ChunkHolder;",
            at = @At(value = "INVOKE", shift = At.Shift.AFTER,
                    target = "Lit/unimi/dsi/fastutil/longs/Long2ObjectLinkedOpenHashMap;put(JLjava/lang/Object;)Ljava/lang/Object;"),
            remap = false, require = 1, allow = 1)
    private void rb26Nether$holder(long pos, int next, ChunkHolder chunk, int prior, CallbackInfoReturnable<ChunkHolder> ci) {
        NetherFence.holderEntry(level, pos);
    }

    // The fixed readChunk future enters this parser only with existing chunk data. ChunkDataEvent.Load
    // is not an adequate substitute: its Level is null for a disk-loaded plain ProtoChunk.
    @Inject(method = "lambda$scheduleChunkLoad$1(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/world/level/chunk/storage/SerializableChunkData;",
            at = @At("HEAD"), remap = false, require = 1)
    private void rb26Nether$diskData(ChunkPos pos, CompoundTag raw, CallbackInfoReturnable<SerializableChunkData> ci) {
        NetherFence.disk(level);
    }
}
