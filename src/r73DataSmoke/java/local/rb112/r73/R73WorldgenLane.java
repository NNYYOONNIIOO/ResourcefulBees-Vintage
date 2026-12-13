package local.rb112.r73;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/** A controlled dry pad in native Overworld chunks, not a measurement of wild spawn or nest frequencies. */
public final class R73WorldgenLane {
    private static final String SCHEMA = "rb-r73-worldgen/v1";
    private static final String AIR = "minecraft:air", STONE = "minecraft:stone";
    private static final String NEST = "resourcefulbees:nest/prismarine/1", TILE = "resourcefulbees:tiered_beehive";
    private static final ResourceLocation BEE = new ResourceLocation("resourcefulbees:r73_native_worldgen_bee");
    private static final long SEED = 9983436L;
    private static final int Y = 224, DURATION = 12000, WEIGHT = 37;
    // The Forge 2859 chunk RNG succeeds at both interior columns, with two occupants on the target pad.
    private static final BlockPos TARGET = new BlockPos(5239, Y, 5227), BLACKLISTED = new BlockPos(5430, Y, 5447);
    private static final BlockPos NON_TARGET = new BlockPos(5233, Y, 5217);
    private static final int[] INITIAL = {9859, 2463};
    private static final String[] DEFAULT_LAND = {"coal", "beeper", "diamond", "dungeon", "iron", "lapis",
            "redstone", "rgbee", "skeleton", "zombee"};

    private R73WorldgenLane() {}

    public static JsonObject capture(WorldServer world, EntityPlayerMP player, String phase, JsonObject writerEvidence) throws Exception {
        boolean writing = "write".equals(phase);
        require(writing ? writerEvidence == null : "read".equals(phase) && writerEvidence != null, "Wrong worldgen phase/evidence");
        require(!world.isRemote && player.world == world && world.provider.getDimension() == 0
                && world.getWorldType() == WorldType.DEFAULT && world.getSeed() == SEED
                && "rb112-r73-data".equals(world.getWorldInfo().getWorldName()), "Wrong native worldgen world");
        require(WorldGenConfig.generateBeeNests && WorldGenConfig.hiveMaxBees >= INITIAL.length, "Native nesting is disabled or capped");

        EntityEntry registered = ForgeRegistries.ENTITIES.getValue(BEE);
        require(registered != null && BEE.equals(registered.getRegistryName()) && EntityList.getClass(BEE) == registered.getEntityClass()
                && BEE.equals(EntityList.getKey(registered.getEntityClass()))
                && EntityResourcefulBee.class.isAssignableFrom(registered.getEntityClass()) && BeeContent.isDefined(BEE),
                "Startup fixture is not a registered resourceful bee: " + BEE);
        int duration = BeeContent.definition(BEE).hiveTime();
        require(duration == DURATION, "Startup fixture hive time was not loaded");

        JsonObject proof = new JsonObject();
        proof.addProperty("schema", SCHEMA);
        proof.addProperty("phase", phase);
        proof.addProperty("world_seed", world.getSeed());
        proof.addProperty("world_type", world.getWorldType().getName());
        proof.addProperty("dimension", world.provider.getDimension());
        proof.addProperty("registered_bee", registered.getRegistryName().toString());
        proof.addProperty("hive_time", duration);
        if (!writing) require(SCHEMA.equals(writerEvidence.get("schema").getAsString())
                && "write".equals(writerEvidence.get("phase").getAsString())
                && BEE.toString().equals(writerEvidence.get("registered_bee").getAsString()), "Not the original worldgen writer evidence");

        JsonObject sites = new JsonObject();
        JsonObject previous = writing ? null : writerEvidence.getAsJsonObject("sites");
        require(writing || previous != null && previous.has("target") && previous.has("blacklisted"), "Missing writer sites");
        sites.add("target", measureSite(world, TARGET, Biomes.OCEAN, true, writing ? null : previous.getAsJsonObject("target")));
        sites.add("blacklisted", measureSite(world, BLACKLISTED, Biomes.DEEP_OCEAN, false,
                writing ? null : previous.getAsJsonObject("blacklisted")));
        proof.add("sites", sites);
        JsonObject tables = spawnTables(world, registered);
        if (!writing) require(tables.equals(writerEvidence.getAsJsonObject("spawn_tables")), "Spawn tables changed on reopen");
        proof.add("spawn_tables", tables);
        return proof;
    }

    private static JsonObject measureSite(WorldServer world, BlockPos expected, Biome biome, boolean target, JsonObject writer) {
        BlockPos site = writer == null ? expected : savedPosition(writer.getAsJsonArray("pos"));
        require(expected.equals(site), "Wrong writer site: " + site);
        int cx = site.getX() >> 4, cz = site.getZ() >> 4;
        ChunkProviderServer chunks = world.getChunkProvider();
        boolean preloaded = chunks.getLoadedChunk(cx, cz) != null;
        require(!preloaded, "Witness chunk already loaded: " + site);
        boolean onDisk = chunks.isChunkGeneratedAt(cx, cz);
        require(onDisk == (writer != null), "Unexpected disk state before the witness: " + site);
        JsonObject evidence = new JsonObject();
        evidence.add("pos", numbers(site.getX(), site.getY(), site.getZ()));
        evidence.add("chunk", numbers(cx, cz));
        evidence.addProperty("preloaded", preloaded);
        evidence.addProperty("present_on_disk_before", onDisk);
        Chunk chunk;
        if (writer == null) {
            Random seed = new Random(world.getSeed());
            long sx = seed.nextLong() >> 3, sz = seed.nextLong() >> 3;
            Random candidate = new Random((cx * sx + cz * sz) ^ world.getSeed());
            require(candidate.nextFloat() < 1.0F / 65 && candidate.nextInt(16) == (site.getX() & 15)
                    && candidate.nextInt(16) == (site.getZ() & 15), "Fixture is not at a successful native placement draw");
            chunk = chunks.provideChunk(cx, cz);
            preparePad(world, chunk, site, biome);
            if (target) setBiome(chunk, NON_TARGET, Biomes.PLAINS);
            JsonObject before = observe(world, chunk, site, false);
            require(!chunk.isTerrainPopulated(), "Chunk was populated before its neighbors arrived: " + site);
            evidence.add("before_population", before);
            chunks.provideChunk(cx + 1, cz);
            chunks.provideChunk(cx, cz + 1);
            require(!chunk.isTerrainPopulated() && chunks.getLoadedChunk(cx + 1, cz + 1) == null,
                    "Chunk was populated before the fourth corner: " + site);
            // Real Chunk.populate -> Forge GameRegistry.generateWorld -> production NaturalBeeNests.
            chunks.provideChunk(cx + 1, cz + 1);
            evidence.addProperty("source", "forge_population");
        } else {
            int count = chunks.getLoadedChunkCount();
            chunk = chunks.loadChunk(cx, cz); // Never provideChunk, repopulate, or reapply the terrain fixture on read.
            require(chunk != null && chunks.getLoadedChunkCount() == count + 1, "Saved chunk did not cold-load alone: " + site);
            evidence.addProperty("source", "anvil_disk_load");
        }
        require(chunk.isTerrainPopulated() && world.getBiome(site) == biome, "Wrong population or biome at " + site);
        JsonObject after = observe(world, chunk, site, target);
        if (writer == null && target) {
            JsonArray residents = after.getAsJsonArray("residents");
            for (int i = 0; i < INITIAL.length; i++) require(residents.get(i).getAsJsonObject().get("elapsed").getAsInt() == INITIAL[i],
                    "Initial resident does not match the native seeded draw at " + site);
        } else if (writer != null) {
            JsonObject saved = writer.getAsJsonObject("after");
            for (String key : new String[]{"population", "support", "block", "facing", "tile", "nest_count"}) {
                require(Objects.equals(after.get(key), saved.get(key)), "Native nest state changed on reopen: " + site + ", " + key);
            }
            JsonArray residents = after.getAsJsonArray("residents"), old = saved.getAsJsonArray("residents");
            require(residents.size() == old.size(), "Resident count changed on reopen: " + site);
            for (int i = 0; i < residents.size(); i++) {
                JsonObject row = residents.get(i).getAsJsonObject(), prior = old.get(i).getAsJsonObject();
                require(row.get("entity_data").equals(prior.get("entity_data")) && row.get("minimum").equals(prior.get("minimum"))
                        && row.get("elapsed").getAsInt() >= prior.get("elapsed").getAsInt(), "Resident changed on reopen: " + site);
            }
        }
        evidence.add("after", after);
        return evidence;
    }

    private static void preparePad(WorldServer world, Chunk chunk, BlockPos site, Biome biome) {
        require(!chunk.isTerrainPopulated() && countNests(chunk) == 0, "Not a fresh terrain chunk: " + site);
        setBiome(chunk, site, biome);
        // Only terrain input: one dry high column, and exactly one open horizontal exit.
        put(world, site.down(), Blocks.STONE.getDefaultState());
        for (int y = site.getY(); y < FFDHeightHooks.maxYExclusive(world); y++) {
            put(world, new BlockPos(site.getX(), y, site.getZ()), Blocks.AIR.getDefaultState());
        }
        for (EnumFacing facing : EnumFacing.HORIZONTALS) {
            put(world, site.offset(facing), (facing == EnumFacing.WEST ? Blocks.AIR : Blocks.BEDROCK).getDefaultState());
        }
        require(world.getBiome(site) == biome, "Native terrain does not expose the staged biome at " + site);
    }

    private static void put(WorldServer world, BlockPos pos, IBlockState state) {
        if (world.getBlockState(pos) != state) require(world.setBlockState(pos, state, 2), "Could not stage terrain at " + pos);
    }

    private static void setBiome(Chunk chunk, BlockPos site, Biome biome) {
        int id = Biome.getIdForBiome(biome);
        require(id >= 0 && id < 255, "Not a native byte biome: " + biome);
        chunk.getBiomeArray()[((site.getZ() & 15) << 4) | (site.getX() & 15)] = (byte) id;
        chunk.markDirty();
    }

    private static long countNests(Chunk chunk) {
        return chunk.getTileEntityMap().values().stream().filter(TileResourcefulNest.class::isInstance).count();
    }

    private static JsonObject observe(WorldServer world, Chunk chunk, BlockPos site, boolean expectNest) {
        IBlockState state = world.getBlockState(site);
        String block = state.getBlock().getRegistryName().toString(), support = world.getBlockState(site.down()).getBlock().getRegistryName().toString();
        long nestCount = countNests(chunk);
        TileEntity tile = world.getTileEntity(site);
        require(STONE.equals(support) && nestCount == (expectNest ? 1 : 0)
                && (expectNest ? NEST : AIR).equals(block), "Unexpected native terrain/nest at " + site + ": " + block);
        JsonObject row = new JsonObject();
        row.addProperty("population", chunk.isTerrainPopulated());
        row.addProperty("support", support);
        row.addProperty("block", block);
        row.addProperty("nest_count", nestCount);
        JsonArray residents = new JsonArray();
        if (expectNest) {
            EnumFacing facing = state.getValue(BlockResourcefulNest.FACING);
            require(facing == EnumFacing.WEST && world.isAirBlock(site.offset(facing)) && tile instanceof TileResourcefulNest
                    && !tile.isInvalid() && site.equals(tile.getPos()), "Missing or misoriented native nest tile at " + site);
            NBTTagCompound nbt = tile.writeToNBT(new NBTTagCompound());
            require(TILE.equals(nbt.getString("id")) && nbt.hasKey("Bees", NBT.TAG_LIST) && nbt.hasKey("Honeycombs", NBT.TAG_LIST)
                    && nbt.getTagList("Honeycombs", NBT.TAG_COMPOUND).tagCount() == 0, "Wrong initial native tile NBT at " + site);
            row.addProperty("facing", facing.getName());
            row.addProperty("tile", nbt.getString("id"));
            NBTTagList bees = nbt.getTagList("Bees", NBT.TAG_COMPOUND);
            require(bees.tagCount() == INITIAL.length, "Wrong native resident count at " + site);
            for (int i = 0; i < bees.tagCount(); i++) {
                NBTTagCompound occupant = bees.getCompoundTagAt(i), entity = occupant.getCompoundTag("EntityData");
                int elapsed = occupant.getInteger("TicksInHive"), minimum = occupant.getInteger("MinOccupationTicks");
                require(entity.getKeySet().equals(Collections.singleton("id")) && entity.hasKey("id", NBT.TAG_STRING)
                        && BEE.toString().equals(entity.getString("id")) && occupant.hasKey("TicksInHive", NBT.TAG_INT)
                        && occupant.hasKey("MinOccupationTicks", NBT.TAG_INT) && minimum == 2 * DURATION
                        && elapsed >= 0 && elapsed < minimum, "Not a native initial resident: " + occupant);
                JsonObject record = new JsonObject(), entityData = new JsonObject();
                entityData.addProperty("id", entity.getString("id"));
                record.add("entity_data", entityData);
                record.addProperty("elapsed", elapsed);
                record.addProperty("minimum", minimum);
                residents.add(record);
            }
        } else {
            require(tile == null, "Empty native site has a tile: " + site);
        }
        row.add("residents", residents);
        return row;
    }

    private static JsonObject spawnTables(WorldServer world, EntityEntry custom) {
        EnumCreatureType category = EnumCreatureType.valueOf("RESOURCEFULBEES_BEE");
        JsonObject result = new JsonObject();
        List<Biome.SpawnListEntry> targetRows = effective(world, category, TARGET);
        require(targetRows.size() == 1 && targetRows.get(0).entityClass == custom.getEntityClass(), "Custom bee absent from native target pool");
        Biome.SpawnListEntry entry = targetRows.get(0);
        JsonObject wantCustom = new JsonObject(), wantLand = new JsonObject();
        wantCustom.add(BEE.toString(), numbers(WEIGHT, 2, 4));
        for (String name : DEFAULT_LAND) wantLand.add("resourcefulbees:" + name + "_bee", numbers(8, 1, "dungeon".equals(name) ? 1 : 3));
        JsonObject empty = new JsonObject();
        result.add("target", table(world, category, TARGET, Biomes.OCEAN, entry, empty, wantCustom, true));
        result.add("blacklisted", table(world, category, BLACKLISTED, Biomes.DEEP_OCEAN, entry, empty, empty, false));
        result.add("non_target", table(world, category, NON_TARGET, Biomes.PLAINS, entry, wantLand, wantLand, false));
        return result;
    }

    private static JsonObject table(WorldServer world, EnumCreatureType category, BlockPos site, Biome expectedBiome,
                                    Biome.SpawnListEntry custom, JsonObject expectedBase, JsonObject expectedEffective, boolean accepts) {
        Biome biome = world.getBiome(site);
        JsonObject base = rows(world.getChunkProvider().getPossibleCreatures(category, site));
        JsonObject live = rows(effective(world, category, site));
        boolean nativeMembership = world.canCreatureTypeSpawnHere(category, custom, site);
        require(biome == expectedBiome && base.equals(rows(biome.getSpawnableList(category))) && base.equals(expectedBase)
                && live.equals(expectedEffective) && nativeMembership == accepts, "Wrong native spawn pool for " + biome.getRegistryName()
                + " at " + site + ": base " + base + ", effective " + live + ", admits custom " + nativeMembership);
        JsonObject table = new JsonObject();
        table.add("pos", numbers(site.getX(), site.getY(), site.getZ()));
        table.addProperty("biome", biome.getRegistryName().toString());
        table.add("base", base);
        table.add("effective", live);
        table.addProperty("admits_custom", nativeMembership);
        return table;
    }

    private static List<Biome.SpawnListEntry> effective(WorldServer world, EnumCreatureType category, BlockPos site) {
        // Same chunk-provider query and Forge event as WorldServer's native spawner, without consuming world RNG.
        List<Biome.SpawnListEntry> rows = ForgeEventFactory.getPotentialSpawns(world, category, site,
                world.getChunkProvider().getPossibleCreatures(category, site));
        require(rows != null, "Native spawn list was cancelled at " + site);
        return rows;
    }

    private static JsonObject rows(List<Biome.SpawnListEntry> entries) {
        JsonObject rows = new JsonObject();
        for (Biome.SpawnListEntry entry : entries) {
            ResourceLocation id = EntityList.getKey(entry.entityClass);
            require(id != null && EntityResourcefulBee.class.isAssignableFrom(entry.entityClass) && !rows.has(id.toString()),
                    "Foreign, unregistered or duplicate row in native bee pool: " + entry);
            rows.add(id.toString(), numbers(entry.itemWeight, entry.minGroupCount, entry.maxGroupCount));
        }
        return rows;
    }

    private static BlockPos savedPosition(JsonArray pos) {
        require(pos.size() == 3, "Invalid saved position");
        return new BlockPos(pos.get(0).getAsInt(), pos.get(1).getAsInt(), pos.get(2).getAsInt());
    }

    private static JsonArray numbers(int... values) {
        JsonArray array = new JsonArray();
        for (int value : values) array.add(new JsonPrimitive(value));
        return array;
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }
}
