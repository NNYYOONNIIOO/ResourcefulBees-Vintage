package com.teamresourceful.resourcefulbees.smoke.openworldend;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import net.minecraft.block.state.IBlockState;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.terraingen.PopulateChunkEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Observe the whole previously selected central frame after normal End chunk population. */
public final class EndCensus {
    private final WorldServer world;
    private final Set<Long> populated = new HashSet<>();

    private EndCensus(WorldServer world) { this.world = world; }

    static JsonObject observe(WorldServer world, JsonArray frame, String runId, String rawHash) {
        require(WorldGenConfig.generateBeeNests && WorldGenConfig.hiveMaxBees == 2, "Unexpected nest defaults");
        ChunkProviderServer chunks = world.getChunkProvider();
        require(chunks.getLoadedChunkCount() == 0, "End already has loaded chunks");
        Map<Long, ChunkPos> requests = new LinkedHashMap<>();
        for (int index = 0; index < frame.size(); index++) {
            JsonArray target = frame.get(index).getAsJsonArray();
            int x = target.get(0).getAsInt(), z = target.get(1).getAsInt();
            for (int dz = 0; dz < 2; dz++) {
                for (int dx = 0; dx < 2; dx++) {
                    ChunkPos neighbor = new ChunkPos(x + dx, z + dz);
                    requests.putIfAbsent(ChunkPos.asLong(neighbor.x, neighbor.z), neighbor);
                }
            }
        }
        FMLLog.log.info("[end census] REQUESTS_BEGIN {} {} {}", runId, rawHash, requests.size());
        EndCensus observer = new EndCensus(world);
        MinecraftForge.EVENT_BUS.register(observer);
        try {
            for (ChunkPos pos : requests.values()) {
                Chunk chunk = chunks.provideChunk(pos.x, pos.z);
                require(chunk.x == pos.x && chunk.z == pos.z, "Provider returned wrong chunk " + pos);
                require(chunks.getLoadedChunkCount() <= requests.size() + 128, "Unexpected End generation cascade");
            }
        } finally {
            MinecraftForge.EVENT_BUS.unregister(observer);
        }
        int loaded = chunks.getLoadedChunkCount(), entries = EndRequests.providerEntries();
        JsonArray rows = new JsonArray();
        for (int index = 0; index < frame.size(); index++) {
            JsonArray target = frame.get(index).getAsJsonArray();
            int x = target.get(0).getAsInt(), z = target.get(1).getAsInt();
            Chunk chunk = chunks.getLoadedChunk(x, z);
            require(chunk != null && chunk.isTerrainPopulated() && !chunk.wasTicked()
                    && observer.populated.contains(ChunkPos.asLong(x, z)), "Missing first native population at " + target);
            JsonObject row = new JsonObject();
            row.add("chunk", target);
            row.add("nests", nests(chunk));
            rows.add(row);
        }
        require(loaded == chunks.getLoadedChunkCount() && entries == EndRequests.providerEntries(), "Census loaded extra chunks");
        require(world.playerEntities.isEmpty() && world.getTotalWorldTime() == 0 && world.getWorldTime() == 0,
                "End advanced during census");
        JsonObject result = new JsonObject();
        result.addProperty("requests", requests.size());
        result.addProperty("loaded", loaded);
        result.addProperty("populated", observer.populated.size());
        result.add("rows", rows);
        return result;
    }

    @SubscribeEvent public void populated(PopulateChunkEvent.Post event) {
        if (event.getWorld() == world) {
            long key = ChunkPos.asLong(event.getChunkX(), event.getChunkZ());
            require(populated.add(key), "End populated the same chunk twice");
        }
    }

    private static JsonArray nests(Chunk chunk) {
        JsonArray nests = new JsonArray();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = 0; y < 256; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    pos.setPos(chunk.x * 16 + x, y, chunk.z * 16 + z);
                    IBlockState state = chunk.getBlockState(pos);
                    if (!(state.getBlock() instanceof BlockResourcefulNest)) continue;
                    TileEntity tile = chunk.getTileEntityMap().get(pos);
                    require(((BlockResourcefulNest) state.getBlock()).tier() == HiveTier.ONE
                            && tile instanceof TileResourcefulNest && !tile.isInvalid(), "Invalid End nest at " + pos);
                    JsonObject nest = new JsonObject();
                    JsonArray xyz = new JsonArray();
                    xyz.add(pos.getX()); xyz.add(y); xyz.add(pos.getZ());
                    nest.add("pos", xyz);
                    nest.addProperty("material", state.getBlock().getRegistryName().toString());
                    JsonArray occupants = new JsonArray();
                    NBTTagList bees = tile.writeToNBT(new NBTTagCompound()).getTagList("Bees", Constants.NBT.TAG_COMPOUND);
                    for (int index = 0; index < bees.tagCount(); index++) {
                        NBTTagCompound bee = bees.getCompoundTagAt(index).getCompoundTag("EntityData");
                        require(bee.getKeySet().size() == 1 && bee.hasKey("id", Constants.NBT.TAG_STRING),
                                "Not an initial End occupant at " + pos);
                        occupants.add(bee.getString("id"));
                    }
                    nest.add("occupants", occupants);
                    nests.add(nest);
                }
            }
        }
        return nests;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
