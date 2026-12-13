package com.teamresourceful.resourcefulbees.smoke.loosebeespawn;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntitySpawnPlacementRegistry;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldEntitySpawner;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiome;
import xy177.farmersfuturedelight.common.world.nether.ChunkGeneratorNether;
import xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource;
import xy177.farmersfuturedelight.common.world.nether.NetherGeneration;

import java.util.List;

/** Call the actual placement/event or membership gates, not a spawn tick or a nest probe. */
public final class LooseBeeSpawnProbe {
    private static final EnumCreatureType[] NATIVE = {EnumCreatureType.MONSTER, EnumCreatureType.CREATURE,
            EnumCreatureType.AMBIENT, EnumCreatureType.WATER_CREATURE};
    private static final int RADIUS = 512;

    private LooseBeeSpawnProbe() {}

    /** Call on the server thread after FML startup, in a private modern Nether fixture. */
    public static JsonObject run(WorldServer nether, boolean expectBoundaryParity) {
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        require("14.23.5.2859".equals(ForgeVersion.getVersion()) && ffd != null && "1.7.1".equals(ffd.getVersion()),
                "Expected Forge 2859 and FFD 1.7.1; verify the original 9983436 hash in the runner");
        NetherBiomeSource source = NetherGeneration.source(nether);
        require(nether.provider.getDimension() == -1 && nether.getChunkProvider().chunkGenerator instanceof ChunkGeneratorNether
                        && source != null && !nether.getWorldInfo().isMapFeaturesEnabled(),
                "Use a native FFD modern Nether with map features disabled");
        int loaded = nether.getChunkProvider().getLoadedChunkCount();
        BlockPos[] edge = warpedBoundary(source);
        BlockPos warped = edge[0], neighbor = edge[1];
        EnumCreatureType category = EnumCreatureType.valueOf("RESOURCEFULBEES_BEE");

        // Pull the same lists the live selector sees, including PotentialSpawns, without drawing RNG.
        Biome.SpawnListEntry warpedGold = row(nether, category, warped, "gold");
        Biome.SpawnListEntry neighborGold = row(nether, category, neighbor, "gold");
        Biome.SpawnListEntry fungus = row(nether, category, warped, "warped_fungus");
        require(warpedGold != neighborGold, "Two different biomes must retain independent entry objects");
        JsonObject warpedNative = nativeRows(nether, warped), neighborNative = nativeRows(nether, neighbor);

        boolean local = nether.canCreatureTypeSpawnHere(category, warpedGold, warped)
                && nether.canCreatureTypeSpawnHere(category, neighborGold, neighbor)
                && nether.canCreatureTypeSpawnHere(category, fungus, warped);
        boolean forward = nether.canCreatureTypeSpawnHere(category, warpedGold, neighbor);
        boolean reverse = nether.canCreatureTypeSpawnHere(category, neighborGold, warped);
        // Without an old JAR, still prove strict identity would reject identical fields
        // through the same production gate. Do not install or swap any fixture entries.
        boolean identityControl = !nether.canCreatureTypeSpawnHere(category, identityCopy(warpedGold), neighbor)
                && !nether.canCreatureTypeSpawnHere(category, identityCopy(neighborGold), warped);
        boolean fungusBlocked = !nether.canCreatureTypeSpawnHere(category, fungus, neighbor);
        boolean nativeUnchanged = warpedNative.equals(nativeRows(nether, warped))
                && neighborNative.equals(nativeRows(nether, neighbor));

        JsonObject proof = new JsonObject();
        proof.addProperty("seed", nether.getSeed());
        proof.add("warped_pos", coordinates(warped));
        proof.add("neighbor_pos", coordinates(neighbor));
        proof.addProperty("warped_biome", source.get(warped.getX(), warped.getY(), warped.getZ()).registryName().toString());
        proof.addProperty("neighbor_biome", source.get(neighbor.getX(), neighbor.getY(), neighbor.getZ()).registryName().toString());
        proof.addProperty("distinct_gold_rows", true);
        proof.addProperty("same_biome", local);
        proof.addProperty("identity_copies_rejected", identityControl);
        proof.addProperty("gold_warped_to_neighbor", forward);
        proof.addProperty("gold_neighbor_to_warped", reverse);
        proof.addProperty("warped_fungus_blocked_in_neighbor", fungusBlocked);
        proof.addProperty("native_lists_unchanged", nativeUnchanged);
        proof.addProperty("loaded_chunks_unchanged", nether.getChunkProvider().getLoadedChunkCount() == loaded);
        proof.add("native_warped", warpedNative);
        proof.add("native_neighbor", neighborNative);
        FMLLog.log.info("[loose bee spawn] {}", proof);

        require(local && identityControl && fungusBlocked && nativeUnchanged && nether.getChunkProvider().getLoadedChunkCount() == loaded,
                "Loose spawn membership control failed; see witness above");
        require(forward == expectBoundaryParity && reverse == expectBoundaryParity,
                "Gold continuation did not match the requested baseline/candidate at the FFD biome boundary");
        return proof;
    }

    /** One simulated chunk in the existing private Nether; only its block layout is supplied by the probe. */
    static void firePlacement(WorldServer nether, JsonObject proof) {
        ChunkProviderServer provider = nether.getChunkProvider();
        NetherBiomeSource source = NetherGeneration.source(nether);
        require(provider.chunkGenerator instanceof ChunkGeneratorNether && source != null
                && nether.provider.getDimension() == -1, "Wrong FFD Nether for fire placement");
        require(provider.getLoadedChunkCount() == 0 && nether.playerEntities.isEmpty(), "Expected an untouched fixture world");
        ResourceLocation soulId = new ResourceLocation("farmers_future_delight", "soul_fire");
        Block soulFire = ForgeRegistries.BLOCKS.getValue(soulId);
        require(soulFire != null && soulId.equals(soulFire.getRegistryName()), "Missing registered FFD soul fire");
        ResourceLocation gold = new ResourceLocation("resourcefulbees", "gold_bee");
        String[] cases = {"dry", "fire-feet", "fire-head", "soul-fire-feet", "fire-east", "torch-feet"};
        Block[] blocks = {Blocks.AIR, Blocks.FIRE, Blocks.FIRE, soulFire, Blocks.FIRE, Blocks.TORCH};
        BlockPos[] feet = new BlockPos[cases.length], placed = new BlockPos[cases.length];
        ChunkPrimer primer = new ChunkPrimer();
        for (int i = 0; i < cases.length; i++) {
            feet[i] = new BlockPos(4 + 4 * (i % 3), 65, 4 + 4 * (i / 3));
            placed[i] = i == 2 ? feet[i].up() : i == 4 ? feet[i].east() : feet[i];
            put(primer, feet[i].down(), i == 3 ? Blocks.SOUL_SAND : Blocks.NETHERRACK);
            if (i == 2) put(primer, placed[i].east(), Blocks.PLANKS);
            if (i == 4) put(primer, placed[i].down(), Blocks.NETHERRACK);
            put(primer, placed[i], blocks[i]);
        }
        Chunk chunk = new Chunk(nether, primer, 0, 0);
        chunk.generateSkylightMap();
        chunk.setTerrainPopulated(true);
        chunk.setLightPopulated(true);
        long key = ChunkPos.asLong(0, 0);
        require(provider.id2ChunkMap.put(key, chunk) == null, "Unexpected occupied chunk");
        chunk.onLoad();
        proof.addProperty("seed", nether.getSeed());
        proof.addProperty("fixture", "single-loaded-simulated-nether-chunk");
        proof.addProperty("generator", provider.chunkGenerator.getClass().getName());
        proof.addProperty("species", gold.toString());
        JsonArray rows = new JsonArray();
        proof.add("fire_placement", rows);
        try {
            for (int i = 0; i < cases.length; i++) {
                BlockPos pos = feet[i];
                Entity raw = EntityList.createEntityByIDFromName(gold, nether);
                require(raw instanceof EntityResourcefulBee, "Missing actual registered Gold bee");
                EntityResourcefulBee bee = (EntityResourcefulBee) raw;
                float x = pos.getX() + 0.5F, y = pos.getY(), z = pos.getZ() + 0.5F;
                bee.setLocationAndAngles(x, y, z, 0, 0);
                require(pos.equals(new BlockPos(bee)) && gold.equals(bee.definition().id()), "Wrong bee feet/species");
                boolean loaded = provider.getLoadedChunk(0, 0) == chunk
                        && nether.isBlockLoaded(pos) && nether.isBlockLoaded(pos.up());
                require(loaded, "Missing loaded fire cell");
                JsonObject row = new JsonObject();
                rows.add(row);
                row.addProperty("case", cases[i]);
                row.add("pos", coordinates(pos));
                row.addProperty("loaded", loaded);
                row.addProperty("biome", NetherBiomeSource.legacy(source.get(pos.getX(), pos.getY(), pos.getZ()))
                        .getRegistryName().toString());
                row.addProperty("substrate", blockId(nether, pos.down()));
                row.addProperty("feet", blockId(nether, pos));
                row.addProperty("head", blockId(nether, pos.up()));
                row.addProperty("east", blockId(nether, pos.east()));
                boolean supported = blocks[i] == Blocks.AIR || blocks[i].canPlaceBlockAt(nether, placed[i]);
                EntityLiving.SpawnPlacementType placement = EntitySpawnPlacementRegistry.getPlacementForEntity(bee.getClass());
                boolean collides = !bee.isNotColliding();
                boolean nativePlacement = WorldEntitySpawner.canCreatureTypeSpawnAtLocation(placement, nether, pos);
                row.addProperty("supported", supported);
                row.addProperty("on_ground", placement == EntityLiving.SpawnPlacementType.ON_GROUND && nativePlacement);
                row.addProperty("collision_free", !collides);
                require(supported && placement == EntityLiving.SpawnPlacementType.ON_GROUND && nativePlacement && !collides,
                        "Native precheck could not reach the Forge event: " + row);
                // The five-arg Forge overload is for spawners. Use the six-arg entry Forge's live loop calls.
                Event.Result result = ForgeEventFactory.canEntitySpawn(bee, nether, x, y, z, false);
                row.addProperty("event", result.name());
                if (i == 1) proof.addProperty("spawner_control", ForgeEventFactory.canEntitySpawn(bee, nether, x, y, z, true).name());
                require(provider.getLoadedChunkCount() == 1 && nether.loadedEntityList.isEmpty(), "Probe left its loaded chunk or inserted a bee");
            }
        } finally {
            chunk.onUnload();
            require(provider.id2ChunkMap.remove(key) == chunk, "Prepared chunk changed identity");
        }
        require(provider.getLoadedChunkCount() == 0, "Unexpected chunk loaded by the placement checks");
        proof.addProperty("simulated_chunk_removed", true);
    }

    private static void put(ChunkPrimer primer, BlockPos pos, Block block) {
        primer.setBlockState(pos.getX(), pos.getY(), pos.getZ(), block.getDefaultState());
    }

    private static String blockId(WorldServer world, BlockPos pos) {
        return world.getBlockState(pos).getBlock().getRegistryName().toString();
    }

    private static Biome.SpawnListEntry identityCopy(Biome.SpawnListEntry source) {
        return new Biome.SpawnListEntry(source.entityClass, source.itemWeight, source.minGroupCount, source.maxGroupCount);
    }

    private static JsonArray coordinates(BlockPos pos) {
        JsonArray result = new JsonArray();
        result.add(pos.getX());
        result.add(pos.getY());
        result.add(pos.getZ());
        return result;
    }

    private static BlockPos[] warpedBoundary(NetherBiomeSource source) {
        // A pack walks horizontally at fixed Y. Find adjacent columns across a real 3D biome edge,
        // without loading terrain or assuming the two columns are suitable ground spawn sites.
        for (int y : new int[]{64, 32, 96}) {
            for (int z = -RADIUS; z <= RADIUS; z += 8) {
                FFDVerticalBiome left = source.get(-RADIUS, y, z);
                for (int x = -RADIUS + 1; x <= RADIUS; ++x) {
                    FFDVerticalBiome right = source.get(x, y, z);
                    if ((left == FFDVerticalBiome.WARPED_FOREST) != (right == FFDVerticalBiome.WARPED_FOREST)) {
                        BlockPos a = new BlockPos(x - 1, y, z), b = new BlockPos(x, y, z);
                        return left == FFDVerticalBiome.WARPED_FOREST ? new BlockPos[]{a, b} : new BlockPos[]{b, a};
                    }
                    left = right;
                }
            }
        }
        throw new AssertionError("Fixture seed has no warped forest boundary in the bounded scan");
    }

    private static Biome.SpawnListEntry row(WorldServer world, EnumCreatureType category, BlockPos pos, String species) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", species + "_bee");
        Biome.SpawnListEntry result = null;
        for (Biome.SpawnListEntry row : possible(world, category, pos)) {
            if (id.equals(EntityList.getKey(row.entityClass))) {
                require(result == null, "Duplicate " + id + " at " + pos);
                result = row;
            }
        }
        require(result != null && result.itemWeight == 8 && result.minGroupCount == 1 && result.maxGroupCount == 3,
                "Expected fixed weight-8/count-1..3 row " + id + " at " + pos);
        return result;
    }

    private static JsonObject nativeRows(WorldServer world, BlockPos pos) {
        JsonObject result = new JsonObject();
        for (EnumCreatureType category : NATIVE) {
            JsonArray rows = new JsonArray();
            for (Biome.SpawnListEntry row : possible(world, category, pos)) {
                require(!EntityResourcefulBee.class.isAssignableFrom(row.entityClass), "RB leaked into " + category);
                rows.add(row.entityClass.getName() + ":" + row.itemWeight + ":" + row.minGroupCount + ":" + row.maxGroupCount);
            }
            require(category != EnumCreatureType.MONSTER || rows.size() > 0, "Missing FFD monster control at " + pos);
            result.add(category.name(), rows);
        }
        return result;
    }

    private static List<Biome.SpawnListEntry> possible(WorldServer world, EnumCreatureType category, BlockPos pos) {
        List<Biome.SpawnListEntry> entries = ForgeEventFactory.getPotentialSpawns(world, category, pos,
                world.getChunkProvider().getPossibleCreatures(category, pos));
        require(entries != null, "PotentialSpawns was cancelled for " + category + " at " + pos);
        return entries;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
