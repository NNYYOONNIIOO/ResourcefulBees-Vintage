package com.teamresourceful.resourcefulbees.honey;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.FarmlandWaterManager;
import net.minecraftforge.common.ticket.SimpleTicket;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.IdentityHashMap;
import java.util.Map;

/** Supplies the extra water check in Forge's vanilla farmland tick, not a new water material. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class HoneyFarmlandHydration {
    // Forge holds tickets weakly. Keep one per loaded server chunk only when a variant opts in.
    private static final Map<World, Long2ObjectMap<Ticket>> WORLDS = new IdentityHashMap<>();
    private static final ChunkPos[] NO_OTHER_CHUNKS = {};
    private static boolean enabled;

    private HoneyFarmlandHydration() {}

    static void enable() { enabled = true; }

    @SubscribeEvent public static void load(ChunkEvent.Load event) {
        World world = event.getWorld();
        if (world.isRemote || !enabled) return;
        Chunk chunk = event.getChunk();
        Long2ObjectMap<Ticket> loaded = WORLDS.computeIfAbsent(world, ignored -> new Long2ObjectOpenHashMap<>());
        long key = ChunkPos.asLong(chunk.x, chunk.z);
        Ticket previous = loaded.get(key);
        if (previous != null) {
            if (previous.chunk == chunk) return;
            previous.invalidate();
        }
        loaded.put(key, FarmlandWaterManager.addCustomTicket(world, new Ticket(loaded, chunk), chunk.getPos(), NO_OTHER_CHUNKS));
    }

    @SubscribeEvent public static void unloadChunk(ChunkEvent.Unload event) {
        if (event.getWorld().isRemote) return;
        Long2ObjectMap<Ticket> loaded = WORLDS.get(event.getWorld());
        if (loaded == null) return;
        Chunk chunk = event.getChunk();
        long key = ChunkPos.asLong(chunk.x, chunk.z);
        Ticket ticket = loaded.get(key);
        if (ticket != null && ticket.chunk == chunk) {
            loaded.remove(key);
            ticket.invalidate();
        }
    }

    @SubscribeEvent public static void unloadWorld(WorldEvent.Unload event) {
        if (event.getWorld().isRemote) return;
        Long2ObjectMap<Ticket> loaded = WORLDS.remove(event.getWorld());
        if (loaded != null) {
            for (Ticket ticket : loaded.values()) ticket.invalidate();
            loaded.clear();
        }
    }

    private static final class Ticket extends SimpleTicket<Vec3d> {
        private final Long2ObjectMap<Ticket> loaded;
        private final Chunk chunk;

        private Ticket(Long2ObjectMap<Ticket> loaded, Chunk chunk) {
            this.loaded = loaded;
            this.chunk = chunk;
        }

        @Override public boolean matches(Vec3d center) {
            int x = MathHelper.floor(center.x), y = MathHelper.floor(center.y), z = MathHelper.floor(center.z);
            int minX = x - 4, maxX = x + 4, minZ = z - 4, maxZ = z + 4;
            // Same footprint as 26.3 farmland. Read live states (source or flowing), so placement,
            // spread and removal don't need separate tickets. Never load or pin a neighbor chunk.
            for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
                for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                    Ticket neighbor = loaded.get(ChunkPos.asLong(cx, cz));
                    if (neighbor == null) continue;
                    int lastX = Math.min(maxX, (cx << 4) + 15), lastZ = Math.min(maxZ, (cz << 4) + 15);
                    for (int px = Math.max(minX, cx << 4); px <= lastX; px++) {
                        for (int pz = Math.max(minZ, cz << 4); pz <= lastZ; pz++) {
                            for (int py = y; py <= y + 1; py++) {
                                Block block = neighbor.chunk.getBlockState(px, py, pz).getBlock();
                                if (block instanceof BlockHoneyLiquid && ((BlockHoneyLiquid) block).hydratesFarmland) return true;
                            }
                        }
                    }
                }
            }
            return false;
        }
    }
}
