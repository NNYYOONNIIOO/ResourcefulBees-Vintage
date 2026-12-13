package com.teamresourceful.resourcefulbees.smoke.naturalnest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.BlockRotatedPillar;
import net.minecraft.block.BlockStone;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.world.nether.ChunkGeneratorNether;
import xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource;
import xy177.farmersfuturedelight.common.world.nether.NetherGeneration;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static com.teamresourceful.resourcefulbees.smoke.naturalnest.NaturalNestProbe.require;
import static net.minecraft.util.EnumFacing.EAST;
import static net.minecraft.util.EnumFacing.NORTH;
import static net.minecraft.util.EnumFacing.SOUTH;
import static net.minecraft.util.EnumFacing.WEST;

/** Terrain inputs only. Never instantiate a nest, write its NBT, or call a placement helper. */
final class NestFixtures {
    static final long SEED = 0x4e455354L;
    private static final int SURFACE = 96;
    // Fixed 26.3 dimension_type/the_nether.json versus FFD 9983436 terrain generation.
    private static final int NETHER_BUILD_HEIGHT = 256;
    private static final int NETHER_TERRAIN_HEIGHT = 128;
    private static final int CEILING_PADDING = 10;
    private static final int ENDER_HIVE_TIME = 1800;
    private static final int ENDER_ELAPSED = 34;
    private static final EnumFacing[] SIDES = {NORTH, EAST, SOUTH, WEST};
    private static final int NETHER_SEARCH = 1_024; // Per case; at most two biome samples per RNG match and no chunks.

    enum Pad { NATURAL, WET, DRY, POLISHED, SEALED, NETHER, END }

    final String name;
    final int dimension, cap;
    final BlockPos site;
    private final BlockPos terrainBoundSite; // Range case only: same-column first draw under a 128-high scan.
    final Pad pad;
    final boolean enabled;
    final String biome, nestBiome;
    final String material;
    final EnumFacing exit;
    final String[] occupants; // ordered species:elapsed pairs; duration and schema checked separately

    private NestFixtures(String name, int dimension, BlockPos site, Pad pad, int cap, boolean enabled,
                         String biome, String nestBiome, String material, EnumFacing exit, String... occupants) {
        this(name, dimension, site, pad, cap, enabled, biome, nestBiome, material, exit, null, occupants);
    }

    private NestFixtures(String name, int dimension, BlockPos site, Pad pad, int cap, boolean enabled,
                         String biome, String nestBiome, String material, EnumFacing exit, BlockPos terrainBoundSite, String... occupants) {
        this.name = name;
        this.dimension = dimension;
        this.site = site;
        this.terrainBoundSite = terrainBoundSite;
        this.pad = pad;
        this.cap = cap;
        this.enabled = enabled;
        this.biome = biome;
        this.nestBiome = nestBiome;
        this.material = material;
        this.exit = exit;
        this.occupants = occupants;
        require(occupants.length <= cap, name + ": invalid fixture cap");
    }

    static List<NestFixtures> overworld() {
        // Fixed Forge 2859 chunk draws for SEED, NOT 26.3 world seeds. Chunks are separated
        // so a later fixture cannot populate an earlier fixture as a side effect of loading.
        List<NestFixtures> out = new ArrayList<>();
        out.add(surface("flat-natural", 368, 24, 12, 3, Pad.NATURAL, 2, "minecraft:plains", "red_mushroom", SOUTH,
                "skeleton:516"));
        out.add(surface("wet-north", 112, 40, 3, 4, Pad.WET, 2, "minecraft:plains", "oak", NORTH, "coal:65", "lapis:367"));
        out.add(surface("wet-east", 37, 27, 12, 6, Pad.WET, 1, "minecraft:plains", "spruce", EAST, "rgbee:447"));
        out.add(surface("wet-south", 126, 27, 8, 12, Pad.WET, 0, "minecraft:plains", "grass", SOUTH));
        out.add(surface("wet-west", 68, 42, 10, 5, Pad.WET, 2, "minecraft:plains", "grass", WEST, "iron:241"));
        out.add(surface("water-roll", 200, 32, 4, 4, Pad.WET, 2, "minecraft:plains", null, NORTH));
        out.add(surface("rarity-miss", 56, 16, 9, 12, Pad.DRY, 2, "minecraft:plains", null, EAST));
        out.add(surface("polished-top", 96, 64, 11, 12, Pad.POLISHED, 2, "minecraft:plains", null, EAST));
        out.add(surface("sealed", 128, 112, 9, 11, Pad.SEALED, 2, "minecraft:plains", null, EAST));
        out.add(surface("empty-ocean-pool", 304, 200, 7, 11, Pad.DRY, 2, "farmers_future_delight:warm_ocean", null, EAST));
        out.add(surface("wrong-region", 48, 208, 5, 6, Pad.DRY, 2, "minecraft:sky", null, EAST));
        out.add(surface("disabled", 120, 280, 9, 3, Pad.DRY, 2, "minecraft:plains", null, EAST));
        return out;
    }

    private static NestFixtures surface(String name, int cx, int cz, int x, int z, Pad pad, int cap,
                                        String biome, String material, EnumFacing exit, String... bees) {
        Random random = chunkRandom(cx, cz);
        require((random.nextFloat() < 1.0F / 65) != "rarity-miss".equals(name), name + ": wrong rarity fixture");
        require(random.nextInt(16) == x && random.nextInt(16) == z, name + ": wrong coordinate fixture");
        if (pad == Pad.WET) require((random.nextInt(10) == 0) == (material != null), name + ": wrong water fixture");
        return new NestFixtures(name, 0, new BlockPos((cx << 4) + x, pad == Pad.NATURAL ? 4 : SURFACE, (cz << 4) + z),
                pad, cap, !"disabled".equals(name), biome, biome, material, exit, bees);
    }

    static NestFixtures end() {
        Random random = chunkRandom(3, -3);
        require(random.nextFloat() >= 1.0F / 32 && random.nextFloat() < 1.0F / 32
                && random.nextInt(16) == 10 && random.nextInt(16) == 8, "End needs only the second rarity roll");
        random.nextInt(10); // the surface gate consumes a roll on dry end stone too
        random.nextInt(1); // sole exit
        random.nextInt(1); // cap 1
        random.nextInt(8); // weight-8 Ender row; the light threshold is not its weight
        require(random.nextInt(ENDER_HIVE_TIME) == ENDER_ELAPSED, "End fixture elapsed draw changed");
        require(BeeContent.definition(beeId("ender")).hiveTime() == ENDER_HIVE_TIME, "Expected fixed Ender hiveTime=1800");
        return new NestFixtures("end-second-attempt", 1, new BlockPos(58, 100, -40), Pad.END,
                1, true, "minecraft:sky", "minecraft:sky", "chorus", EAST, "ender:" + ENDER_ELAPSED);
    }

    static List<NestFixtures> nether(WorldServer world, JsonObject proof) {
        Object generator = world.getChunkProvider().chunkGenerator;
        NetherBiomeSource source = NetherGeneration.source(world);
        JsonObject heights = new JsonObject();
        heights.addProperty("generator", generator.getClass().getName());
        heights.addProperty("ffd_biome_source", source != null);
        int terrain = NetherGeneration.GENERATION_HEIGHT, provider = world.provider.getActualHeight();
        int unscoped = world.getActualHeight(), minY, scopeTop;
        try (FFDHeightHooks.WorldgenHeightScope legacy = FFDHeightHooks.enterLegacyWorldgenHeight();
             FFDHeightHooks.WorldgenHeightScope extended = FFDHeightHooks.enterExtendedWorldgenHeight()) {
            minY = FFDHeightHooks.minY(world);
            scopeTop = world.getActualHeight();
        }
        heights.addProperty("terrain_height", terrain);
        heights.addProperty("provider_actual_height", provider);
        heights.addProperty("world_actual_height", unscoped);
        heights.addProperty("rb_scope_world_actual_height", scopeTop);
        heights.addProperty("build_min_y", minY);
        heights.addProperty("build_max_y_inclusive", scopeTop - 1);
        // Derived reference bounds, not instrumentation of the production scan loop.
        heights.addProperty("expected_scan_min_y", minY + CEILING_PADDING);
        heights.addProperty("expected_scan_max_y_exclusive", scopeTop - 1 - CEILING_PADDING);
        heights.addProperty("expected_scan_candidates", ceilingRange(scopeTop - minY));
        heights.addProperty("terrain_control_candidates", ceilingRange(terrain));
        proof.add("nether_height", heights);
        FMLLog.log.info("[natural nest] Nether heights {}", heights);
        require(generator instanceof ChunkGeneratorNether && source != null, "Expected native FFD Nether: " + heights);
        require(terrain == NETHER_TERRAIN_HEIGHT && provider == NETHER_TERRAIN_HEIGHT && minY == 0
                        && unscoped == NETHER_BUILD_HEIGHT && scopeTop == NETHER_BUILD_HEIGHT,
                "FFD Nether must expose the fixed dimension bounds, not terrain height, to nests: " + heights);
        int loaded = world.getChunkProvider().getLoadedChunkCount();
        NestFixtures shape = netherFixture(source, true), occupied = netherFixture(source, false);
        require(world.getChunkProvider().getLoadedChunkCount() == loaded, "FFD biome sampling loaded chunks");
        heights.add("terrain_draw_pos", pos(shape.terrainBoundSite));
        heights.add("build_draw_pos", pos(shape.site));
        return Arrays.asList(shape, occupied);
    }

    private static int ceilingRange(int dimensionHeight) {
        // 26.3's getMaxY() is inclusive; BeeNestFeature's padded scan upper endpoint is exclusive.
        return dimensionHeight - 1 - 2 * CEILING_PADDING;
    }

    private static NestFixtures netherFixture(NetherBiomeSource source, boolean rangeCase) {
        String name = rangeCase ? "nether-scan-256" : "nether-third-attempt";
        for (int n = 0; n < NETHER_SEARCH; n++) {
            // Separate grids: populating one witness cannot populate the other.
            int cx = (rangeCase ? 300 : 33) + 5 * (n % 32), cz = -33 - 5 * (n / 32);
            Random random = thirdNetherRoll(cx, cz);
            if (random == null) continue;
            int lx = random.nextInt(16), lz = random.nextInt(16);
            if (lx < 3 || lz < 3 || lx > 12 || lz > 12) continue;
            int y = CEILING_PADDING + random.nextInt(ceilingRange(NETHER_BUILD_HEIGHT));
            int x = (cx << 4) + lx, z = (cz << 4) + lz;
            BlockPos terrainBoundSite = null;
            if (rangeCase) {
                if (y < NETHER_TERRAIN_HEIGHT + 4) continue;
                Random terrainRoll = thirdNetherRoll(cx, cz);
                terrainRoll.nextInt(16);
                terrainRoll.nextInt(16);
                int low = CEILING_PADDING + terrainRoll.nextInt(ceilingRange(NETHER_TERRAIN_HEIGHT));
                if (low < 24 || low > 105) continue;
                terrainBoundSite = new BlockPos(x, low, z);
            } else if (y < 24 || y > 105) continue;

            String origin = biome(source, x, 0, z), placed = biome(source, x, y, z);
            String pool = netherPool(placed);
            // The in-terrain witness checks exact occupant data against a matched pool,
            // not a rare origin-vs-placement biome transition. The range case seeds no bee.
            if (!rangeCase && !pool.equals(netherPool(origin))) continue;
            random.nextInt(1); // sole exit
            String originForest = forest(origin);
            boolean primary = random.nextBoolean();
            String material = originForest == null ? (primary ? "netherrack" : "wither")
                    : originForest + (primary ? "" : "_nylium");
            BlockPos site = new BlockPos(x, y, z);
            if (rangeCase) {
                return new NestFixtures(name, -1, site, Pad.NETHER, 0, true, origin, placed, material, WEST, terrainBoundSite);
            }
            random.nextInt(1); // cap 1
            String[] species = pool.split(" ");
            String selected = species[random.nextInt(species.length * 8) / 8];
            int elapsed = random.nextInt(BeeContent.definition(beeId(selected)).hiveTime());
            return new NestFixtures(name, -1, site, Pad.NETHER, 1, true, origin, placed, material, WEST, selected + ":" + elapsed);
        }
        throw new AssertionError(name + ": no fixture in " + NETHER_SEARCH + " RNG/biome samples");
    }

    static String netherPool(String biome) {
        // Fixed equal-weight spawn rows in modifier-ID order, independent of the live installed list.
        switch (biome) {
            case "farmers_future_delight:crimson_forest": return "crimson_fungus gold pigman nether_quartz";
            case "farmers_future_delight:warped_forest": return "gold pigman nether_quartz warped_fungus";
            case "farmers_future_delight:soul_sand_valley":
            case "farmers_future_delight:basalt_deltas":
            case "minecraft:hell": return "gold pigman nether_quartz";
            default: throw new AssertionError("Unmapped native FFD Nether fixture biome " + biome);
        }
    }

    private static Random thirdNetherRoll(int cx, int cz) {
        Random random = chunkRandom(cx, cz);
        return random.nextFloat() >= 1.0F / 8 && random.nextFloat() >= 1.0F / 8
                && random.nextFloat() < 1.0F / 8 ? random : null;
    }

    private static String forest(String id) {
        if ("farmers_future_delight:crimson_forest".equals(id)) return "crimson";
        if ("farmers_future_delight:warped_forest".equals(id)) return "warped";
        return null;
    }

    private static String biome(NetherBiomeSource source, int x, int y, int z) {
        return NetherBiomeSource.legacy(source.get(x, y, z)).getRegistryName().toString();
    }

    private static Random chunkRandom(int x, int z) {
        // Forge 2859 GameRegistry.generateWorld resets each registered generator to this chunk seed.
        Random world = new Random(SEED);
        long sx = world.nextLong() >> 3, sz = world.nextLong() >> 3;
        return new Random((sx * x + sz * z) ^ SEED);
    }

    JsonObject exercise(WorldServer world, boolean generate) {
        FMLLog.log.info("[natural nest] {} {} at {} in dim {}", generate ? "populate" : "cold load", name, site, dimension);
        require(world.provider.getDimension() == dimension, name + ": wrong world");
        ChunkProviderServer chunks = world.getChunkProvider();
        int x = site.getX() >> 4, z = site.getZ() >> 4;
        require(chunks.getLoadedChunk(x, z) == null, name + ": chunk loaded before test");
        Chunk chunk;
        if (generate) {
            int restoreCap = WorldGenConfig.hiveMaxBees;
            boolean restoreEnabled = WorldGenConfig.generateBeeNests;
            try {
                WorldGenConfig.hiveMaxBees = cap;
                WorldGenConfig.generateBeeNests = enabled;
                chunk = chunks.provideChunk(x, z);
                require(!chunk.isTerrainPopulated() && countNests(chunk) == 0, name + ": fixture already populated");
                prepare(world, chunk);
                require(world.isAirBlock(site) && countNests(chunk) == 0, name + ": precondition is not an empty site");
                chunks.provideChunk(x + 1, z);
                chunks.provideChunk(x, z + 1);
                require(!chunk.isTerrainPopulated() && chunks.getLoadedChunk(x + 1, z + 1) == null,
                        name + ": population started early");
                // Vanilla/FFD's actual Chunk.populate call, including Forge GameRegistry and FFD's height guard.
                chunks.provideChunk(x + 1, z + 1);
            } finally {
                WorldGenConfig.hiveMaxBees = restoreCap;
                WorldGenConfig.generateBeeNests = restoreEnabled;
            }
        } else {
            int loaded = chunks.getLoadedChunkCount();
            chunk = chunks.loadChunk(x, z); // Disk only; never provideChunk as a fallback.
            require(chunk != null && chunks.getLoadedChunkCount() == loaded + 1, name + ": missing saved chunk or cold load spill");
        }
        require(chunk.isTerrainPopulated(), name + ": no population flag");
        return observe(world, chunk);
    }

    private void prepare(WorldServer world, Chunk chunk) {
        if (pad == Pad.NATURAL) return; // Exact unedited superflat control, not a curated pad.
        if (dimension == 0 && !"minecraft:plains".equals(biome)) {
            Biome target = ForgeRegistries.BIOMES.getValue(new ResourceLocation(biome));
            require(target != null && biome.equals(target.getRegistryName().toString()), "Missing fixture biome " + biome);
            int id = Biome.getIdForBiome(target);
            require(id >= 0 && id < 255, "Not a storable 1.12 biome ID: " + id);
            chunk.getBiomeArray()[(site.getZ() & 15) * 16 + (site.getX() & 15)] = (byte) id;
            chunk.markDirty();
        }
        put(world, site.up(), Blocks.AIR.getDefaultState());
        put(world, site, Blocks.AIR.getDefaultState());
        put(world, site.down(), ground(null));
        if (pad == Pad.POLISHED) {
            // Another otherwise viable surface lower in the same column. Do not scan through the polished top.
            put(world, site.down(2), Blocks.AIR.getDefaultState());
            put(world, site.down(3), Blocks.DIRT.getDefaultState());
        }
        for (EnumFacing face : SIDES) {
            put(world, site.offset(face), exitState(face));
            if (pad == Pad.WET) put(world, site.down().offset(face), ground(face));
        }
        if (terrainBoundSite != null) {
            put(world, terrainBoundSite, Blocks.AIR.getDefaultState());
            put(world, terrainBoundSite.down(), ground(null));
            for (EnumFacing face : SIDES) put(world, terrainBoundSite.offset(face), exitState(face));
        }
        if (pad == Pad.END) {
            // Separate empty on-ground cell, never used as candidate or nest/exit.
            BlockPos test = spawnCell();
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                BlockPos cell = test.add(dx, 0, dz);
                put(world, cell.down(), Blocks.END_STONE.getDefaultState());
                put(world, cell, Blocks.AIR.getDefaultState());
                put(world, cell.up(), Blocks.AIR.getDefaultState());
            }
        }
    }

    BlockPos spawnCell() { return site.add(3, 0, 0); }

    private IBlockState exitState(EnumFacing face) {
        return (pad != Pad.SEALED && face == exit) ? Blocks.AIR.getDefaultState() : Blocks.BEDROCK.getDefaultState();
    }

    private IBlockState ground(EnumFacing side) {
        switch (pad) {
            case NATURAL: return Blocks.GRASS.getDefaultState();
            case WET:
                if (exit == WEST && side == EAST) return Blocks.DIRT.getDefaultState(); // solid on platform axis
                if (side == exit) return Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 5);
                return Blocks.WATER.getDefaultState();
            case POLISHED: return Blocks.STONE.getDefaultState().withProperty(BlockStone.VARIANT, BlockStone.EnumType.ANDESITE_SMOOTH);
            case NETHER: return ffdBlock("tinted_glass").getDefaultState();
            case END: return Blocks.END_STONE.getDefaultState();
            default: return Blocks.DIRT.getDefaultState();
        }
    }

    private JsonObject observe(WorldServer world, Chunk chunk) {
        IBlockState state = world.getBlockState(site);
        if (terrainBoundSite != null) {
            IBlockState control = world.getBlockState(terrainBoundSite);
            if (control.getBlock() instanceof BlockResourcefulNest) {
                throw new AssertionError(name + ": nest at the 128-high terrain draw " + terrainBoundSite
                        + "; expected the 256-high world draw at " + site + " (observed " + state + ")");
            }
            require(control.getBlock() == Blocks.AIR && world.getTileEntity(terrainBoundSite) == null
                    && world.getBlockState(terrainBoundSite.down()).equals(ground(null)),
                    name + ": terrain-bound control was altered at " + terrainBoundSite + ": " + control);
            for (EnumFacing face : SIDES) {
                require(world.getBlockState(terrainBoundSite.offset(face)).equals(exitState(face)),
                        name + ": altered terrain-bound exit " + face);
            }
        }
        String actualOrigin, actualPlacement;
        if (pad == Pad.NETHER) {
            NetherBiomeSource source = NetherGeneration.source(world);
            actualOrigin = biome(source, site.getX(), 0, site.getZ());
            actualPlacement = biome(source, site.getX(), site.getY(), site.getZ());
        } else {
            actualOrigin = world.getBiome(site.down(site.getY())).getRegistryName().toString();
            actualPlacement = world.getBiome(site).getRegistryName().toString();
        }
        require(biome.equals(actualOrigin) && nestBiome.equals(actualPlacement), name + ": wrong world biome " + actualOrigin + "/" + actualPlacement);
        require(countNests(chunk) == (material == null ? 0 : 1), name + ": wrong nest tile count, site state " + state);
        JsonObject row = new JsonObject();
        row.addProperty("dimension", dimension);
        row.add("pos", pos(site));
        if (terrainBoundSite != null) row.add("empty_terrain_draw", pos(terrainBoundSite));
        row.addProperty("origin_biome", actualOrigin);
        row.addProperty("placement_biome", actualPlacement);
        row.addProperty("cap", cap);
        row.addProperty("enabled", enabled);
        row.addProperty("terrain_populated", chunk.isTerrainPopulated());
        row.addProperty("block", state.getBlock().getRegistryName().toString());
        JsonArray bees = new JsonArray();
        if (material == null) {
            require(state.getBlock() == Blocks.AIR && world.getTileEntity(site) == null, name + ": rejected site was changed");
        } else {
            require(state.getBlock() instanceof BlockResourcefulNest && ((BlockResourcefulNest) state.getBlock()).tier() == HiveTier.ONE
                    && ("resourcefulbees:nest/" + material + "/1").equals(state.getBlock().getRegistryName().toString()),
                    name + ": wrong registered tier-one block " + state + " (decoded block ID "
                            + Block.getIdFromBlock(state.getBlock()) + ")");
            require(state.getValue(BlockResourcefulNest.FACING) == exit && world.isAirBlock(site.offset(exit)),
                    name + ": facing did not pick the intended open exit: " + state);
            row.addProperty("facing", exit.getName());
            TileEntity tile = world.getTileEntity(site);
            require(tile instanceof TileResourcefulNest && tile.getPos().equals(site), name + ": missing live nest tile");
            NBTTagCompound data = tile.writeToNBT(new NBTTagCompound());
            require("resourcefulbees:tiered_beehive".equals(data.getString("id")) && ((TileResourcefulNest) tile).honeyLevel() == 0
                    && data.hasKey("Honeycombs", NBT.TAG_LIST) && data.getTagList("Honeycombs", NBT.TAG_COMPOUND).tagCount() == 0
                    && !data.getBoolean("smoked") && !data.getBoolean("ScrapeInProgress"), name + ": not a fresh nest tile " + data);
            row.addProperty("tile_id", data.getString("id"));
            readOccupants(data, bees);
        }
        row.add("occupants", bees);
        JsonObject foundation = new JsonObject();
        checkSupport(world, null, foundation);
        if (pad == Pad.WET) for (EnumFacing face : SIDES) checkSupport(world, face, foundation);
        if (pad == Pad.POLISHED) {
            require(world.isAirBlock(site.down(2)) && world.getBlockState(site.down(3)).getBlock() == Blocks.DIRT,
                    name + ": lower supported surface was changed");
        }
        row.add("support", foundation);
        if (pad != Pad.NATURAL) for (EnumFacing face : SIDES) {
            require(world.getBlockState(site.offset(face)).equals(exitState(face)), name + ": altered exit terrain " + face);
        }
        return row;
    }

    private void readOccupants(NBTTagCompound data, JsonArray bees) {
        require(data.hasKey("Bees", NBT.TAG_LIST), name + ": missing Bees list");
        NBTTagList saved = data.getTagList("Bees", NBT.TAG_COMPOUND);
        require(saved.tagCount() == occupants.length, name + ": wrong count or cap " + saved);
        for (int i = 0; i < occupants.length; i++) {
            String[] expected = occupants[i].split(":");
            ResourceLocation id = beeId(expected[0]);
            NBTTagCompound occupant = saved.getCompoundTagAt(i), entity = occupant.getCompoundTag("EntityData");
            require(occupant.hasKey("TicksInHive", NBT.TAG_INT) && occupant.hasKey("MinOccupationTicks", NBT.TAG_INT)
                    && entity.getKeySet().size() == 1 && id.toString().equals(entity.getString("id"))
                    && !entity.getBoolean("HasNectar"), name + ": wrong seeded entity data " + occupant);
            int duration = BeeContent.definition(id).hiveTime();
            int elapsed = occupant.getInteger("TicksInHive"), threshold = occupant.getInteger("MinOccupationTicks");
            require(elapsed == Integer.parseInt(expected[1]) && elapsed >= 0 && elapsed < duration && threshold == duration * 2,
                    name + ": wrong initial timing " + occupant);
            JsonObject bee = new JsonObject();
            bee.addProperty("species", id.toString());
            bee.addProperty("elapsed", elapsed);
            bee.addProperty("minimum", threshold);
            bees.add(bee);
        }
    }

    private void checkSupport(WorldServer world, EnumFacing side, JsonObject foundation) {
        IBlockState expected = ground(side);
        boolean wasWet = expected.getBlock() == Blocks.WATER || expected.getBlock() == Blocks.FLOWING_WATER;
        if (pad == Pad.WET && material != null && wasWet && (side == null || side.getAxis() == exit.getAxis())) {
            Block wood = ffdBlock("oak_wood");
            require(wood instanceof BlockRotatedPillar, "FFD oak wood is not an axis block");
            expected = wood.getDefaultState().withProperty(BlockRotatedPillar.AXIS, exit.getAxis());
        }
        BlockPos pos = side == null ? site.down() : site.down().offset(side);
        IBlockState actual = world.getBlockState(pos);
        require(actual.equals(expected), name + ": wrong support at " + pos + ": expected " + expected + ", got " + actual);
        foundation.addProperty(side == null ? "center" : side.getName(), actual.toString());
    }

    private static Block ffdBlock(String path) {
        ResourceLocation id = new ResourceLocation("farmers_future_delight", path);
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        require(block != null && id.equals(block.getRegistryName()), "Missing FFD block " + id);
        return block;
    }

    private static void put(WorldServer world, BlockPos pos, IBlockState state) {
        if (!world.getBlockState(pos).equals(state)) require(world.setBlockState(pos, state, 2), "Could not prepare " + pos);
    }

    private static long countNests(Chunk chunk) {
        return chunk.getTileEntityMap().values().stream().filter(TileResourcefulNest.class::isInstance).count();
    }

    static ResourceLocation beeId(String name) { return new ResourceLocation("resourcefulbees", name + "_bee"); }

    static JsonArray pos(BlockPos pos) {
        JsonArray xyz = new JsonArray();
        xyz.add(pos.getX());
        xyz.add(pos.getY());
        xyz.add(pos.getZ());
        return xyz;
    }
}
