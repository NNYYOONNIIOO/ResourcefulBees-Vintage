package rb26.endscout.mixin;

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
import rb26.endscout.EndScoutFence;

import java.util.List;
import java.util.Map;

@Mixin(value = ChunkMap.class, remap = false)
abstract class EndHolderObserver implements EndScoutFence.HolderView {
    @Shadow @Final private ServerLevel level;
    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> updatingChunkMap;
    @Shadow private volatile Long2ObjectLinkedOpenHashMap<ChunkHolder> visibleChunkMap;
    @Shadow @Final private Long2ObjectLinkedOpenHashMap<ChunkHolder> pendingUnloads;
    @Shadow @Final private List<?> pendingGenerationTasks;
    @Shadow @Final private TicketStorage ticketStorage;

    @Override
    public Map<String, Long> rb26End$holders() {
        return Map.of("visible_holders", (long) visibleChunkMap.size(), "updating_holders", (long) updatingChunkMap.size(),
                "pending_unloads", (long) pendingUnloads.size(), "pending_generation", (long) pendingGenerationTasks.size(),
                "has_tickets", ticketStorage.hasTickets() ? 1L : 0L);
    }

    @Inject(method = "updateChunkScheduling(JILnet/minecraft/server/level/ChunkHolder;I)Lnet/minecraft/server/level/ChunkHolder;", at = @At("HEAD"))
    private void rb26End$schedule(long pos, int next, ChunkHolder holder, int prior, CallbackInfoReturnable<ChunkHolder> ci) {
        EndScoutFence.schedule(level);
    }

    @Inject(method = "lambda$scheduleChunkLoad$1(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/world/level/chunk/storage/SerializableChunkData;",
            at = @At("HEAD"))
    private void rb26End$disk(ChunkPos pos, CompoundTag data, CallbackInfoReturnable<SerializableChunkData> ci) {
        EndScoutFence.diskData(level);
    }
}
