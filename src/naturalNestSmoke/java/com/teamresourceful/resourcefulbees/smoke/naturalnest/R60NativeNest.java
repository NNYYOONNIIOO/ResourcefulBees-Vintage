package com.teamresourceful.resourcefulbees.smoke.naturalnest;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.worldgen.NaturalBeeNests;
import net.minecraft.block.Block;
import net.minecraft.block.BlockRotatedPillar;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.RegionFile;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiome;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiomeData;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiomeManager;
import xy177.farmersfuturedelight.common.world.nether.ChunkGeneratorNether;
import xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource;
import xy177.farmersfuturedelight.common.world.nether.NetherGeneration;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.net.JarURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.CodeSource;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.teamresourceful.resourcefulbees.smoke.naturalnest.NaturalNestProbe.require;

/** One shared save. Only prepare terrain/palette in the writer; the cold reader never prepares or provides chunks. */
final class R60NativeNest {
    static final String SCOPE = "r60-habitat-wax";
    private static final String AIR = "minecraft:air";
    private static final String TILE = "resourcefulbees:tiered_beehive";
    private static final String WARPED_BEE = "resourcefulbees:warped_fungus_bee";
    private static final FFDVerticalBiome ORIGIN = FFDVerticalBiome.CRIMSON_FOREST;
    private static final FFDVerticalBiome LANDED = FFDVerticalBiome.WARPED_FOREST;
    private static final EnumFacing EXIT = EnumFacing.WEST;
    private static final String GENERATOR = "com.teamresourceful.resourcefulbees.worldgen.NaturalBeeNests";
    private static final String DISPATCH = "net.minecraftforge.fml.common.registry.GameRegistry";
    private final List<Lane> lanes = new ArrayList<>();
    private final JsonObject writes = new JsonObject();
    private final JsonObject rows = new JsonObject();
    private final JsonObject disk = new JsonObject();
    private final JsonObject palette = new JsonObject();

    R60NativeNest(JsonObject proof) throws Exception {
        String planPath = System.getProperty("rb.naturalNest.plan", "");
        require(!planPath.isEmpty(), "R60 requires the runner-staged plan");
        byte[] bytes = Files.readAllBytes(Paths.get(planPath));
        String digest = hex(bytes);
        require(digest.equals(System.getProperty("rb.naturalNest.planSha")), "Wrong R60 plan bytes");
        JsonObject plan = new JsonParser().parse(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        require(SCOPE.equals(plan.get("scope").getAsString()), "Wrong R60 plan scope");
        for (JsonElement element : plan.getAsJsonArray("cases")) {
            Lane lane = new Lane(element.getAsJsonObject());
            require(!writes.has(lane.name), "Duplicate R60 lane " + lane.name);
            lanes.add(lane);
            writes.add(lane.name, new JsonArray());
        }
        require(lanes.size() == 8, "Incomplete R60 lane set");
        proof.addProperty("plan_sha256", digest);
        proof.add("native_writes", writes);
        proof.add("fixtures", rows);
        proof.add("anvil", disk);
        proof.add("palette", palette);
    }

    void bind(File port, File ffd, JsonObject proof) throws Exception {
        File stagedPort = stagedArchive(port);
        File stagedFfd = stagedArchive(ffd);
        JsonObject result = new JsonObject();
        Class<?> gen = NaturalBeeNests.class;
        owner(gen, stagedPort, result);
        owner(Class.forName("com.teamresourceful.resourcefulbees.worldgen.NestTerrain", false, gen.getClassLoader()), stagedPort, result);
        owner(FFDVerticalBiomeManager.class, stagedFfd, result);
        owner(ChunkGeneratorNether.class, stagedFfd, result);
        proof.add("loaded_code", result);
    }

    private static File stagedArchive(File containerSource) throws IOException {
        // NaturalNestProbe has verified the names; the runner stages them under the profile's mods directory.
        File staged = new File("mods", containerSource.getName()).getCanonicalFile();
        require(staged.equals(containerSource.getCanonicalFile()),
                "Wrong mod container source: expected " + staged + " but loaded " + containerSource);
        return staged;
    }

    private static void owner(Class<?> clazz, File staged, JsonObject proof) throws Exception {
        CodeSource source = clazz.getProtectionDomain().getCodeSource();
        URL location = source == null ? null : source.getLocation();
        require(stagedOriginMatches(location, clazz.getName(), staged),
                "Class " + clazz.getName() + " is not from staged JAR " + staged + " (CodeSource: " + location + ")");
        proof.addProperty(clazz.getName(), staged.getName());
    }

    // LaunchWrapper can report a jar: root or class resource as the CodeSource.
    static boolean stagedOriginMatches(URL location, String binaryName, File staged) throws Exception {
        if (location == null || location.getQuery() != null || location.getRef() != null || !staged.isFile()) return false;
        URL backing = location;
        if ("jar".equals(location.getProtocol())) {
            URLConnection connection = location.openConnection(); // Parse only; do not open the archive.
            if (!(connection instanceof JarURLConnection)) return false;
            JarURLConnection resource = (JarURLConnection) connection;
            String entry = resource.getEntryName();
            if (entry != null && !entry.equals(binaryName.replace('.', '/') + ".class")) return false;
            backing = resource.getJarFileURL();
        }
        if (!"file".equals(backing.getProtocol())) return false;
        URI path = backing.toURI();
        return !path.isOpaque() && path.getAuthority() == null && path.getQuery() == null && path.getFragment() == null
                && path.getPath() != null && !path.getPath().isEmpty() && !path.getPath().startsWith("//")
                && staged.equals(new File(path).getCanonicalFile());
    }

    /** A passive observer around the original World#setBlockState result; no injected generator/placement. */
    boolean changed(World world, BlockPos pos, IBlockState state, int flags, boolean success) {
        if (!success || !(state.getBlock() instanceof BlockResourcefulNest)) return success;
        for (Lane lane : lanes) {
            if (lane.dim != world.provider.getDimension() || lane.cx != pos.getX() >> 4 || lane.cz != pos.getZ() >> 4) continue;
            boolean generator = false, forge = false;
            for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
                if (GENERATOR.equals(frame.getClassName()) && "generate".equals(frame.getMethodName())) generator = true;
                if (DISPATCH.equals(frame.getClassName()) && "generateWorld".equals(frame.getMethodName())) forge = true;
            }
            JsonObject event = new JsonObject();
            event.add("pos", NestFixtures.pos(pos));
            event.addProperty("block", id(state));
            event.addProperty("flags", flags);
            event.addProperty("production_generate", generator);
            event.addProperty("forge_dispatch", forge);
            writes.getAsJsonArray(lane.name).add(event);
        }
        return success;
    }

    void exercise(WorldServer over, WorldServer nether, boolean write) throws Exception {
        for (Lane lane : lanes) {
            WorldServer world = lane.dim == 0 ? over : nether;
            ChunkProviderServer chunks = world.getChunkProvider();
            require(chunks.getLoadedChunk(lane.cx, lane.cz) == null, lane.name + ": unexpectedly warm target");
            Chunk chunk = write ? populate(world, chunks, lane) : cold(chunks, lane);
            require(chunk.isTerrainPopulated(), lane.name + ": no terrain-population flag");
            require(nestCount(chunk) == (lane.positive() ? 1 : 0), lane.name + ": wrong chunk nest count");
            for (EnumFacing face : EnumFacing.Plane.HORIZONTAL) {
                require(chunk.getBlockState(lane.pos.offset(face)).equals(exit(face)), lane.name + ": altered exit geometry");
            }
            TileEntity tile = chunk.getTileEntityMap().get(lane.pos);
            require(tile == null || tile instanceof TileResourcefulNest, lane.name + ": wrong tile class");
            rows.add(lane.name, observe(lane, chunk.getBlockState(lane.pos.down()), chunk.getBlockState(lane.pos),
                    tile == null ? null : tile.writeToNBT(new NBTTagCompound())));
            if (lane.dim == -1) {
                require(layers(world, lane, ORIGIN, LANDED), lane.name + ": lost the supplied vertical layers");
                palette.addProperty("loaded_origin", ORIGIN.registryName().toString());
                palette.addProperty("loaded_landed", LANDED.registryName().toString());
                NetherBiomeSource source = NetherGeneration.source(world);
                require(source != null, "Expected native modern FFD Nether");
                FFDVerticalBiome seedOrigin = source.get(lane.pos.getX(), 0, lane.pos.getZ());
                FFDVerticalBiome seedLanded = source.get(lane.pos.getX(), lane.pos.getY(), lane.pos.getZ());
                require(seedOrigin == FFDVerticalBiome.NETHER_WASTES && seedLanded == FFDVerticalBiome.NETHER_WASTES,
                        "Fixed seed-only control changed: " + seedOrigin + "/" + seedLanded);
                palette.addProperty("seed_origin", seedOrigin.registryName().toString());
                palette.addProperty("seed_landed", seedLanded.registryName().toString());
            }
            JsonArray events = writes.getAsJsonArray(lane.name);
            require(events.size() == (write && lane.positive() ? 1 : 0), lane.name + ": wrong native write count " + events);
            if (events.size() != 0) {
                JsonObject event = events.get(0).getAsJsonObject();
                require(event.get("production_generate").getAsBoolean() && event.get("forge_dispatch").getAsBoolean()
                        && event.get("flags").getAsInt() == 2 && event.get("pos").equals(NestFixtures.pos(lane.pos))
                        && lane.block.equals(event.get("block").getAsString()), lane.name + ": unattributed write " + event);
            }
        }
    }

    private static Chunk populate(WorldServer world, ChunkProviderServer chunks, Lane lane) {
        int oldCap = WorldGenConfig.hiveMaxBees;
        boolean oldEnabled = WorldGenConfig.generateBeeNests;
        try {
            WorldGenConfig.hiveMaxBees = lane.dim == -1 ? 1 : 0;
            WorldGenConfig.generateBeeNests = true; // Default probability and RNG are untouched.
            Chunk chunk = chunks.provideChunk(lane.cx, lane.cz);
            require(!chunk.isTerrainPopulated() && nestCount(chunk) == 0, lane.name + ": target already populated");
            IBlockState support = block(lane.support).getDefaultState();
            if (lane.axis != null) support = support.withProperty(BlockRotatedPillar.AXIS, lane.axis);
            put(world, lane.pos.down(), support);
            put(world, lane.pos, Blocks.AIR.getDefaultState());
            for (EnumFacing face : EnumFacing.Plane.HORIZONTAL) put(world, lane.pos.offset(face), exit(face));
            chunks.provideChunk(lane.cx + 1, lane.cz);
            chunks.provideChunk(lane.cx, lane.cz + 1);
            require(!chunk.isTerrainPopulated() && chunks.getLoadedChunk(lane.cx + 1, lane.cz + 1) == null
                    && nestCount(chunk) == 0 && chunk.getBlockState(lane.pos).getBlock() == Blocks.AIR,
                    lane.name + ": writes before native population");
            if (lane.dim == -1) {
                // The generated chunk already has a seed palette. Replace the loaded data only, before native population.
                require(NetherGeneration.isModern(world) && world.getActualHeight() == 256, "Wrong FFD Nether population height");
                require(layers(world, lane, FFDVerticalBiome.NETHER_WASTES, FFDVerticalBiome.NETHER_WASTES),
                        "Unexpected FFD palette in the unedited native chunk");
                int[] cells = new int[FFDVerticalBiomeData.ENTRY_COUNT];
                int bottom = (40 + 64) / FFDVerticalBiomeData.CELL_SIZE * FFDVerticalBiomeData.CELLS_X * FFDVerticalBiomeData.CELLS_Z;
                Arrays.fill(cells, 0, bottom, ORIGIN.id());
                Arrays.fill(cells, bottom, cells.length, LANDED.id());
                FFDVerticalBiomeManager.put(world, lane.cx, lane.cz, new FFDVerticalBiomeData(cells));
                require(layers(world, lane, ORIGIN, LANDED), "Prepared FFD palette did not distinguish the two Y positions");
            }
            // Same four-neighbor trigger as R16: real Chunk.populate -> Forge GameRegistry.generateWorld.
            chunks.provideChunk(lane.cx + 1, lane.cz + 1);
            return chunk;
        } finally {
            WorldGenConfig.hiveMaxBees = oldCap;
            WorldGenConfig.generateBeeNests = oldEnabled;
        }
    }

    private static Chunk cold(ChunkProviderServer chunks, Lane lane) {
        int before = chunks.getLoadedChunkCount();
        Chunk chunk = chunks.loadChunk(lane.cx, lane.cz);
        require(chunk != null && chunks.getLoadedChunkCount() == before + 1, lane.name + ": missing disk chunk or cold load spill");
        return chunk;
    }

    void inspectAnvil(Path save, boolean write) throws Exception {
        for (Lane lane : lanes) {
            Path dim = lane.dim == 0 ? save : save.resolve("DIM-1");
            Path region = dim.resolve(String.format("region/r.%d.%d.mca", lane.cx >> 5, lane.cz >> 5));
            require(Files.isRegularFile(region) && Files.size(region) > 8192 && Files.size(region) % 4096 == 0,
                    lane.name + ": missing/incomplete region " + region);
            RegionFile file = new RegionFile(region.toFile());
            NBTTagCompound raw;
            try (DataInputStream in = file.getChunkDataInputStream(lane.cx & 31, lane.cz & 31)) {
                require(in != null, lane.name + ": no stored Anvil chunk");
                raw = CompressedStreamTools.read(in);
            } finally { file.close(); }
            NBTTagCompound level = raw.getCompoundTag("Level");
            require(level.getInteger("xPos") == lane.cx && level.getInteger("zPos") == lane.cz
                    && level.getBoolean("TerrainPopulated"), lane.name + ": wrong/incomplete saved chunk");
            NBTTagCompound occupantTile = null;
            NBTTagList tiles = level.getTagList("TileEntities", 10);
            for (int i = 0; i < tiles.tagCount(); i++) {
                NBTTagCompound tile = tiles.getCompoundTagAt(i);
                if (lane.pos.equals(new BlockPos(tile.getInteger("x"), tile.getInteger("y"), tile.getInteger("z")))) {
                    require(occupantTile == null, lane.name + ": duplicate saved tile");
                    occupantTile = tile;
                }
            }
            JsonObject persisted = observe(lane, savedState(level, lane.pos.down()), savedState(level, lane.pos), occupantTile);
            disk.add(lane.name, persisted);
            if (write) require(persisted.equals(rows.get(lane.name)), lane.name + ": raw disk disagrees with live writer state");
            if (lane.dim == -1) {
                require(raw.getInteger("FFDVerticalBiomeVersion") == 4 && raw.hasKey("FFDVerticalBiomes", 10),
                        lane.name + ": missing native FFD v4 palette in Anvil");
                NBTTagCompound stored = raw.getCompoundTag("FFDVerticalBiomes");
                FFDVerticalBiomeData data = FFDVerticalBiomeData.fromNBT(stored);
                require(data.get(lane.pos.down(lane.pos.getY())) == ORIGIN && data.get(lane.pos) == LANDED
                        && stored.hasKey("ZoomSeed", 4) && stored.hasKey("Cells", 7)
                        && stored.getByteArray("Cells").length == FFDVerticalBiomeData.ENTRY_COUNT,
                        lane.name + ": wrong saved palette data");
                palette.addProperty("saved_version", raw.getInteger("FFDVerticalBiomeVersion"));
                palette.addProperty("saved_cells_sha256", hex(stored.getByteArray("Cells")));
                palette.addProperty("saved_zoom_seed", stored.getLong("ZoomSeed"));
            }
        }
    }

    private static IBlockState savedState(NBTTagCompound level, BlockPos pos) {
        NBTTagList sections = level.getTagList("Sections", 10);
        for (int i = 0; i < sections.tagCount(); i++) {
            NBTTagCompound section = sections.getCompoundTagAt(i);
            if (section.getByte("Y") != pos.getY() >> 4) continue;
            byte[] blocks = section.getByteArray("Blocks"), meta = section.getByteArray("Data"), high = section.getByteArray("Add");
            require(blocks.length == 4096 && meta.length == 2048 && (high.length == 0 || high.length == 2048), "Bad Anvil section arrays");
            int index = (pos.getY() & 15) << 8 | (pos.getZ() & 15) << 4 | (pos.getX() & 15);
            int id = (blocks[index] & 255) | ((high.length == 0 ? 0 : nibble(high, index)) << 8);
            return Block.getBlockById(id).getStateFromMeta(nibble(meta, index)); // Native level.dat registry has already loaded.
        }
        return Blocks.AIR.getDefaultState();
    }

    private static int nibble(byte[] bytes, int i) { return bytes[i >> 1] >> ((i & 1) << 2) & 15; }

    private static JsonObject observe(Lane lane, IBlockState support, IBlockState state, NBTTagCompound tile) {
        require(lane.support.equals(id(support)) && (lane.axis == null || support.getValue(BlockRotatedPillar.AXIS) == lane.axis),
                lane.name + ": wrong support state " + support);
        require(lane.block.equals(id(state)), lane.name + ": expected " + lane.block + ", observed " + state);
        JsonObject row = new JsonObject();
        row.addProperty("dimension", lane.dim);
        row.add("pos", NestFixtures.pos(lane.pos));
        row.addProperty("terrain_populated", true);
        row.addProperty("support", id(support));
        if (lane.axis != null) row.addProperty("axis", support.getValue(BlockRotatedPillar.AXIS).getName());
        row.addProperty("block", id(state));
        JsonArray occupants = new JsonArray();
        row.add("occupants", occupants);
        if (!lane.positive()) {
            require(tile == null, lane.name + ": negative unexpectedly has a tile");
            return row;
        }
        require(state.getValue(BlockResourcefulNest.FACING) == EXIT && tile != null && TILE.equals(tile.getString("id")), lane.name + ": wrong facing/tile");
        require(tile.hasKey("Bees", 9) && tile.hasKey("Honeycombs", 9) && tile.getTagList("Honeycombs", 10).tagCount() == 0
                && state.getValue(BlockResourcefulNest.HONEY_LEVEL) == 0 && !tile.getBoolean("smoked") && !tile.getBoolean("ScrapeInProgress"), lane.name + ": not a fresh nest");
        row.addProperty("facing", state.getValue(BlockResourcefulNest.FACING).getName());
        row.addProperty("tile_id", tile.getString("id"));
        NBTTagList bees = tile.getTagList("Bees", 10);
        require(bees.tagCount() == (lane.dim == -1 ? 1 : 0), lane.name + ": wrong occupant count " + bees);
        if (bees.tagCount() == 1) {
            NBTTagCompound bee = bees.getCompoundTagAt(0), entity = bee.getCompoundTag("EntityData");
            int duration = BeeContent.definition(new ResourceLocation(WARPED_BEE)).hiveTime();
            int elapsed = bee.getInteger("TicksInHive"), minimum = bee.getInteger("MinOccupationTicks");
            require(WARPED_BEE.equals(entity.getString("id")) && entity.getKeySet().size() == 1
                    && bee.hasKey("TicksInHive", 3) && bee.hasKey("MinOccupationTicks", 3)
                    && elapsed >= 0 && elapsed < duration && minimum == 2 * duration, lane.name + ": wrong seeded data " + bee);
            JsonObject result = new JsonObject();
            result.addProperty("species", entity.getString("id"));
            result.addProperty("elapsed", elapsed);
            result.addProperty("minimum", minimum);
            occupants.add(result);
        }
        return row;
    }

    private static boolean layers(World world, Lane lane, FFDVerticalBiome origin, FFDVerticalBiome landed) {
        return FFDVerticalBiomeManager.getBiome(world, lane.pos.down(lane.pos.getY())) == origin
                && FFDVerticalBiomeManager.getBiome(world, lane.pos) == landed;
    }

    private static int nestCount(Chunk chunk) {
        return (int) chunk.getTileEntityMap().values().stream().filter(TileResourcefulNest.class::isInstance).count();
    }

    private static IBlockState exit(EnumFacing face) { return (face == EXIT ? Blocks.AIR : Blocks.BEDROCK).getDefaultState(); }

    private static void put(World world, BlockPos pos, IBlockState state) {
        if (!world.getBlockState(pos).equals(state)) require(world.setBlockState(pos, state, 2), "Could not prepare " + pos);
    }

    private static String id(IBlockState state) { return String.valueOf(state.getBlock().getRegistryName()); }

    private static Block block(String id) {
        ResourceLocation key = new ResourceLocation(id);
        Block block = ForgeRegistries.BLOCKS.getValue(key);
        require(block != null && key.equals(block.getRegistryName()), "Missing registered fixture support: " + id);
        return block;
    }

    private static String hex(byte[] bytes) throws Exception {
        StringBuilder out = new StringBuilder(64);
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) out.append(String.format("%02x", b & 255));
        return out.toString();
    }

    private static final class Lane {
        final String name, support, block;
        final int dim, cx, cz;
        final EnumFacing.Axis axis;
        final BlockPos pos;

        Lane(JsonObject row) {
            name = row.get("id").getAsString();
            support = row.get("support").getAsString();
            block = row.get("block").getAsString();
            dim = row.get("dimension").getAsInt();
            axis = row.get("axis").isJsonNull() ? null : EnumFacing.Axis.byName(row.get("axis").getAsString());
            JsonArray xyz = row.getAsJsonArray("pos");
            pos = new BlockPos(xyz.get(0).getAsInt(), xyz.get(1).getAsInt(), xyz.get(2).getAsInt());
            cx = pos.getX() >> 4;
            cz = pos.getZ() >> 4;
        }

        boolean positive() { return !AIR.equals(block); }
    }
}
