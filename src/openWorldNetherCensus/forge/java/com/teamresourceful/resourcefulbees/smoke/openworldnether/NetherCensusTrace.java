package com.teamresourceful.resourcefulbees.smoke.openworldnether;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.block.state.IBlockState;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.terraingen.PopulateChunkEvent;
import net.minecraftforge.event.world.ChunkDataEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiome;
import xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.teamresourceful.resourcefulbees.smoke.openworldnether.CensusPlan.*;
import static com.teamresourceful.resourcefulbees.smoke.openworldnether.NetherCensusProbe.unavailable;

/** One server-thread ledger, active only after the plan is flushed. No block/BE lookups through World. */
public final class NetherCensusTrace implements AutoCloseable {
    private static final int MAX_NATIVE_COORDS = 8192, MAX_WORK_ENTRIES = 2_000_000, MAX_RESIDENT_HITS = 192_000_000;
    private static volatile NetherCensusTrace active;
    private final Thread serverThread = Thread.currentThread();
    private final AtomicInteger loads = new AtomicInteger(), disk = new AtomicInteger(), populations = new AtomicInteger();
    private final Long2ObjectMap<Marks> marks = new Long2ObjectOpenHashMap<>();
    private final Deque<Marks> generating = new ArrayDeque<>();
    private WorldServer world;
    private ChunkProviderServer provider;
    private NetherBiomeSource source;
    private CensusPlan plan;
    private int sequence, workEntries, residentHits, direct;
    private boolean reading;
    private Cell nextDirect;

    NetherCensusTrace() { MinecraftForge.EVENT_BUS.register(this); }

    void begin(WorldServer nether, NetherBiomeSource source, CensusPlan frozen) {
        require(active == null && ProviderRequests.count() == 0, "Census observer activated after a provider request");
        this.world = nether;
        this.provider = nether.getChunkProvider();
        this.source = source;
        this.plan = frozen;
        active = this;
    }

    @SubscribeEvent public void chunkLoad(ChunkEvent.Load event) {
        loads.incrementAndGet();
        if (active != this) return;
        check(event.getWorld() == world, "Unexpected chunk load outside the census Nether");
        Chunk chunk = event.getChunk();
        Marks m = mark(chunk.x, chunk.z);
        check(m.chunk == null && !chunk.isTerrainPopulated() && !chunk.wasTicked(), "Prepopulated/repeated chunk load " + m.cell);
        m.chunk = chunk;
        m.load = ++sequence;
    }

    @SubscribeEvent public void diskLoad(ChunkDataEvent.Load event) {
        disk.incrementAndGet();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void pre(PopulateChunkEvent.Pre event) {
        populations.incrementAndGet();
        population(event, true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void post(PopulateChunkEvent.Post event) { population(event, false); }

    private void population(PopulateChunkEvent event, boolean pre) {
        if (active != this) return;
        check(event.getWorld() == world && event.getGenerator() == provider.chunkGenerator, "Unexpected population source");
        Marks m = mark(event.getChunkX(), event.getChunkZ());
        check(m.load > 0 && (pre ? m.pre == 0 : m.pre > 0 && m.post == 0), "Unexpected FFD Pre/Post at " + m.cell);
        if (pre) m.pre = ++sequence;
        else m.post = ++sequence;
    }

    JsonObject snapshot() {
        JsonObject row = new JsonObject();
        row.addProperty("provider_entries", ProviderRequests.count());
        row.addProperty("chunk_load_events", loads.get());
        row.addProperty("disk_load_events", disk.get());
        row.addProperty("population_events", populations.get());
        return row;
    }

    JsonObject budgetSnapshot() {
        JsonObject budget = new JsonObject();
        budget.addProperty("work_entries", workEntries);
        budget.addProperty("resident_hits", residentHits);
        budget.addProperty("coordinates", marks.size());
        budget.addProperty("started_direct_requests", direct);
        return budget;
    }

    void request(Cell cell) {
        require(nextDirect == null && !reading && active == this && plan.requests.get(direct) == cell,
                "Out-of-order direct provider request");
        nextDirect = cell;
        Chunk returned = provider.provideChunk(cell.x, cell.z);
        Marks m = marks.get(cell.key());
        check(nextDirect == null && m != null && m.chunk == returned && m.direct == direct,
                "Provider did not return the observed live chunk " + cell);
        check(disk.get() == 0 && generating.isEmpty(), "Anvil-loaded chunk or incomplete RB generator at " + cell);
    }

    // App-loader ASM agent never resolves these types; native hooks resolve them through LaunchClassLoader.
    public static void requested(ChunkProviderServer caller, int x, int z, int kind, Runnable callback) {
        NetherCensusTrace trace = active;
        if (trace == null) return;
        if (caller != trace.provider || trace.reading || Thread.currentThread() != trace.serverThread) {
            throw unavailable("incomplete_native_coverage", "Provider entry outside native request phase at " + x + "," + z);
        }
        Marks m = trace.mark(x, z);
        Cell direct = trace.nextDirect;
        // chunkExists is a pure map membership check. getLoadedChunk would clear unloadQueued.
        // The native null-callback path returns an already loaded chunk without disk I/O or generation.
        if (canBeResidentHit(kind, callback, direct != null, m.load > 0) && caller.chunkExists(x, z)) {
            m.residentHits[kind]++;
            if (++trace.residentHits > MAX_RESIDENT_HITS) throw unavailable("native_budget", "Too many resident provider hits");
        } else {
            m.workEntries[kind]++;
            if (++trace.workEntries > MAX_WORK_ENTRIES) throw unavailable("native_budget", "Too many frontier/direct/callback provider entries");
        }
        if (direct != null) {
            trace.check(kind == 0 && direct.key() == m.cell.key() && m.direct == 0, "Wrong first entry for planned request " + direct);
            m.direct = ++trace.direct;
            trace.nextDirect = null;
        }
    }

    static boolean canBeResidentHit(int kind, Runnable callback, boolean direct, boolean freshLoadSeen) {
        return kind != 3 && callback == null && !direct && freshLoadSeen;
    }

    public static void rbEnter(World caller, int x, int z, IChunkGenerator generator, IChunkProvider provider) {
        NetherCensusTrace trace = active;
        if (trace == null) return;
        trace.check(caller == trace.world && generator == trace.provider.chunkGenerator && provider == trace.provider,
                "NaturalBeeNests invoked by a different world/generator/provider");
        Marks m = trace.mark(x, z);
        boolean registry = false;
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if ("net.minecraftforge.fml.common.registry.GameRegistry".equals(frame.getClassName())
                    && "generateWorld".equals(frame.getMethodName())) { registry = true; break; }
        }
        trace.check(registry && m.post > 0 && m.rb == 0, "Missing FFD Post or native Forge GameRegistry frame at " + m.cell);
        m.rb = ++trace.sequence;
        trace.generating.push(m);
    }

    public static void rbReturn(World caller, int x, int z) {
        NetherCensusTrace trace = active;
        if (trace == null) return;
        Marks m = trace.generating.peek();
        trace.check(caller == trace.world && m != null && m.cell.key() == Cell.key(x, z) && m.done == 0,
                "Unmatched native NaturalBeeNests return at " + x + "," + z);
        m.done = ++trace.sequence;
        trace.generating.pop();
    }

    public static void rbSeeded(World caller, BlockPos at) {
        NetherCensusTrace trace = active;
        if (trace == null) return;
        Marks m = trace.generating.peek();
        if (caller != trace.world || m == null || m.cell.key() != Cell.key(at.getX() >> 4, at.getZ() >> 4)
                || m.chunk == null || at.getY() < 10 || at.getY() >= 245) {
            throw unavailable("unattributable", "Unexpected native successful placement at " + at);
        }
        trace.check(Thread.currentThread() == trace.serverThread, "Placement on another thread");
        IBlockState state = m.chunk.getBlockState(at);
        TileResourcefulNest tile = existingTile(m.chunk, at);
        NBTTagCompound nbt = tile.writeToNBT(new NBTTagCompound());
        BlockPos pos = at.toImmutable();
        JsonObject initial = trace.describe(pos, state, nbt);
        initial.addProperty("placement_seq", ++trace.sequence);
        if (m.placements.put(pos, new Placement(state, tile, nbt, initial)) != null) {
            throw unavailable("unattributable", "Repeated native successful placement at " + at);
        }
    }

    JsonObject collect(String id, String planSha) {
        check(direct == plan.requests.size() && generating.isEmpty() && disk.get() == 0, "Incomplete request/Forge generator ledger");
        check(ProviderRequests.count() == workEntries + residentHits, "Budget ledger disagrees with frozen provider counter");
        reading = true;
        int beforeRead = ProviderRequests.count();
        Map<Long, Chunk> loaded = new HashMap<>();
        for (Chunk chunk : provider.getLoadedChunks()) loaded.put(Cell.key(chunk.x, chunk.z), chunk);
        int loadedRequests = 0;
        for (Cell cell : plan.requests) {
            Marks m = marks.get(cell.key());
            check(m != null && loaded.get(cell.key()) == m.chunk && m.chunk != null && !m.chunk.wasTicked() && m.direct > 0,
                    "Missing/changed/ticked request halo chunk " + cell);
            loadedRequests++;
        }
        JsonArray rows = new JsonArray();
        for (Cell cell : plan.targets) rows.add(census(marks.get(cell.key())));
        List<Marks> ordered = new ArrayList<>(marks.values());
        ordered.sort((a, b) -> PROVIDER_ORDER.compare(a.cell, b.cell));
        JsonArray inside = new JsonArray(), outside = new JsonArray();
        int accountedLoaded = 0;
        for (Marks m : ordered) {
            long key = m.cell.key();
            Chunk live = loaded.get(key);
            check(live == m.chunk && (live == null) == (m.load == 0), "Unknown or vanished native chunk " + m.cell);
            if (live != null) {
                check(!live.wasTicked() && m.workEntries[2] > 0, "Ticked or unwitnessed native load " + m.cell);
                accountedLoaded++;
            }
            JsonObject dependency = new JsonObject();
            dependency.add("chunk", m.cell.json());
            dependency.add("work_entries", coords(m.workEntries));
            dependency.add("resident_hits", coords(m.residentHits));
            dependency.addProperty("loaded", live != null);
            dependency.addProperty("load_seq", m.load);
            (plan.requestKeys.contains(key) ? inside : outside).add(dependency);
        }
        check(beforeRead == ProviderRequests.count() && accountedLoaded == loaded.size()
                        && loaded.size() == loads.get() && loaded.size() == provider.getLoadedChunkCount(),
                "Provider entries or loaded chunk set changed or unaccounted during census");
        JsonObject result = record("rows", id, plan.protocolSha);
        result.addProperty("plan_sha256", planSha);
        result.addProperty("native_requests", workEntries + residentHits);
        result.addProperty("direct_requests", direct);
        result.addProperty("loaded_request_chunks", loadedRequests);
        result.addProperty("loaded_chunks", loaded.size());
        result.addProperty("last_event_seq", sequence);
        result.add("provider_entry_order", names("provide", "load", "load_callback", "disk_lookup"));
        result.add("native_in_plan", inside);
        result.add("native_outside_plan", outside);
        result.add("rows", rows);
        return result;
    }

    private JsonObject census(Marks m) {
        Chunk chunk = m.chunk; // Already proven to be present in the provider's loaded map.
        check(0 < m.load && m.load < m.pre && m.pre < m.post && m.post < m.rb && m.rb < m.done
                        && chunk.isTerrainPopulated() && !chunk.wasTicked() && chunk.getBlockStorageArray().length * 16 >= HEIGHT,
                "Missing first FFD population, completed native RB generator, unticked/full-height chunk at " + m.cell);
        JsonObject row = new JsonObject();
        row.add("chunk", m.cell.json());
        row.addProperty("terrain_populated", chunk.isTerrainPopulated());
        row.addProperty("was_ticked", chunk.wasTicked());
        row.addProperty("load_seq", m.load);
        row.addProperty("ffd_pre_seq", m.pre);
        row.addProperty("ffd_post_seq", m.post);
        row.addProperty("rb_enter_seq", m.rb);
        row.addProperty("rb_return_seq", m.done);
        row.addProperty("examined_positions", HEIGHT * 256);
        JsonArray nests = new JsonArray(), overwritten = new JsonArray();
        row.add("nests", nests);
        row.add("transient_placements", overwritten);
        Map<BlockPos, Placement> remaining = new HashMap<>(m.placements);
        for (int y = 0; y < HEIGHT; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    IBlockState state = chunk.getBlockState(x, y, z);
                    if (!(state.getBlock() instanceof BlockResourcefulNest)) continue;
                    BlockPos at = new BlockPos((m.cell.x << 4) + x, y, (m.cell.z << 4) + z);
                    Placement p = remaining.remove(at);
                    // Nether has no RB village templates. Do not guess structure identity from a block ID or empty BE.
                    if (p == null) throw unavailable("unattributable", "No native placement witness for extant nest at " + at);
                    TileResourcefulNest tile = existingTile(chunk, at);
                    if (tile != p.tile || !p.state.equals(state) || !p.nbt.equals(tile.writeToNBT(new NBTTagCompound()))) {
                        throw unavailable("unattributable", "Native placement/initial BE no longer matches the extant nest at " + at);
                    }
                    nests.add(p.initial);
                }
            }
        }
        remaining.values().stream().sorted((a, b) -> Integer.compare(a.initial.get("placement_seq").getAsInt(),
                b.initial.get("placement_seq").getAsInt())).forEach(p -> overwritten.add(p.initial));
        return row;
    }

    private JsonObject describe(BlockPos at, IBlockState state, NBTTagCompound nbt) {
        ResourceLocation blockId = state.getBlock().getRegistryName();
        if (!(state.getBlock() instanceof BlockResourcefulNest) || ((BlockResourcefulNest) state.getBlock()).tier() != HiveTier.ONE
                || blockId == null || ForgeRegistries.BLOCKS.getValue(blockId) != state.getBlock()) {
            throw unavailable("unattributable", "Missing registered tier-one placement at " + at);
        }
        FFDVerticalBiome ffd = source.get(at.getX(), at.getY(), at.getZ());
        Biome legacy = NetherBiomeSource.legacy(ffd);
        check(ffd != null && ffd.registryName() != null && legacy.getRegistryName() != null,
                "Unknown landing biome at " + at);
        JsonObject row = new JsonObject();
        row.add("pos", coords(at.getX(), at.getY(), at.getZ()));
        row.addProperty("block", blockId.toString());
        row.addProperty("ffd_biome", ffd.registryName().toString());
        row.addProperty("biome", legacy.getRegistryName().toString());
        row.addProperty("attribution", "traced_natural");
        row.addProperty("facing", state.getValue(BlockResourcefulNest.FACING).getName());
        row.add("occupants", occupants(at, nbt));
        return row;
    }

    private static JsonArray occupants(BlockPos at, NBTTagCompound nbt) {
        NBTTagList bees = nbt.getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        if (bees.tagCount() < 1 || bees.tagCount() > 2 || !nbt.hasKey("Honeycombs", Constants.NBT.TAG_LIST)
                || ((NBTTagList) nbt.getTag("Honeycombs")).tagCount() != 0 || nbt.getBoolean("smoked") || nbt.getBoolean("ScrapeInProgress")) {
            throw unavailable("unattributable", "Missing or invalid initial occupant payload at " + at);
        }
        JsonArray result = new JsonArray();
        for (int i = 0; i < bees.tagCount(); i++) {
            NBTTagCompound occupant = bees.getCompoundTagAt(i), entity = occupant.getCompoundTag("EntityData");
            ResourceLocation species = new ResourceLocation(entity.getString("id"));
            int elapsed = occupant.getInteger("TicksInHive"), min = occupant.getInteger("MinOccupationTicks");
            if (!"resourcefulbees".equals(species.getResourceDomain()) || !species.toString().equals(entity.getString("id"))
                    || entity.getKeySet().size() != 1 || !ForgeRegistries.ENTITIES.containsKey(species) || !BeeContent.isDefined(species)
                    || !occupant.hasKey("TicksInHive", Constants.NBT.TAG_INT) || !occupant.hasKey("MinOccupationTicks", Constants.NBT.TAG_INT)) {
                throw unavailable("unattributable", "Invalid registered initial occupant at " + at + ": " + occupant);
            }
            int duration = BeeContent.definition(species).hiveTime();
            if (elapsed < 0 || elapsed >= duration || min != HiveTier.ONE.minimumOccupation(duration, true)) {
                throw unavailable("unattributable", "Initial occupant timing mismatch at " + at + ": " + occupant);
            }
            JsonObject row = new JsonObject();
            row.addProperty("species", species.toString());
            row.addProperty("hive_time", duration);
            row.addProperty("ticks_in_hive", elapsed);
            row.addProperty("min_occupation_ticks", min);
            result.add(row);
        }
        return result;
    }

    private static TileResourcefulNest existingTile(Chunk chunk, BlockPos at) {
        TileEntity tile = chunk.getTileEntityMap().get(at); // No initialization/fallback into the world provider.
        if (!(tile instanceof TileResourcefulNest) || tile.isInvalid() || !at.equals(tile.getPos())) {
            throw unavailable("unattributable", "Missing live nest BE at " + at);
        }
        return (TileResourcefulNest) tile;
    }

    private Marks mark(int x, int z) {
        long key = Cell.key(x, z);
        Marks mark = marks.get(key);
        if (mark == null) {
            if (marks.size() >= MAX_NATIVE_COORDS) throw unavailable("native_budget", "Too many native request coordinates");
            marks.put(key, mark = new Marks(new Cell(x, z)));
        }
        return mark;
    }

    private void check(boolean condition, String message) {
        if (!condition || Thread.currentThread() != serverThread) throw unavailable("incomplete_native_coverage", message);
    }

    private static JsonArray names(String... names) {
        JsonArray row = new JsonArray();
        for (String name : names) row.add(name);
        return row;
    }

    @Override public void close() {
        if (active == this) active = null;
        MinecraftForge.EVENT_BUS.unregister(this);
    }

    private static final class Marks {
        final Cell cell;
        final int[] workEntries = new int[4], residentHits = new int[4];
        final Map<BlockPos, Placement> placements = new HashMap<>();
        Chunk chunk;
        int load, pre, post, rb, done, direct;
        Marks(Cell cell) { this.cell = cell; }
    }

    private static final class Placement {
        final IBlockState state;
        final TileResourcefulNest tile;
        final NBTTagCompound nbt;
        final JsonObject initial;
        Placement(IBlockState state, TileResourcefulNest tile, NBTTagCompound nbt, JsonObject initial) {
            this.state = state; this.tile = tile; this.nbt = nbt; this.initial = initial;
        }
    }
}
