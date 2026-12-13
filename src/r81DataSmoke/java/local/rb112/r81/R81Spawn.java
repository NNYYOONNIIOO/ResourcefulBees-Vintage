package local.rb112.r81;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.LoaderState;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Native spawn-list witness; the launcher owns packs, command execution, and receipts. */
@Mod.EventBusSubscriber(modid = "rbr81datasmoke", value = Side.CLIENT)
public final class R81Spawn {
    private static final String KEY = "rb.r81Data.", WORLD = "rb112-r81-data";
    private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final ResourceLocation ENDER = new ResourceLocation("resourcefulbees", "ender_bee");
    private static Run run; // Only the integrated server thread reads or writes this.

    private R81Spawn() {}

    @SubscribeEvent
    public static void firstChunk(ChunkEvent.Load event) {
        if (!Boolean.getBoolean(KEY + "enabled") || !(event.getWorld() instanceof WorldServer)) return;
        WorldServer world = (WorldServer) event.getWorld();
        if (!(world.getMinecraftServer() instanceof IntegratedServer) || world.provider.getDimension() != 0
                || !Loader.instance().isInState(LoaderState.SERVER_ABOUT_TO_START)) return;
        if ((run != null && run.world == world) || !ownsObservation(world.getMinecraftServer())) return;
        Run started = new Run(world);
        run = started;
        try {
            MinecraftServer server = requireServerThread(world);
            require(server.getTickCounter() == 0, "First Overworld chunk was not loaded at startup");
            Chunk chunk = event.getChunk();
            require(world.getChunkProvider().getLoadedChunk(chunk.x, chunk.z) == chunk,
                    "Forge load event did not expose the native loaded chunk");
            BlockPos center = new BlockPos((chunk.x << 4) + 8, 64, (chunk.z << 4) + 8);
            JsonObject sample = read(world, center, true, null).table;
            sample.addProperty("event", "ChunkEvent.Load");
            sample.addProperty("forge_state", LoaderState.SERVER_ABOUT_TO_START.name());
            sample.addProperty("tick", server.getTickCounter());
            started.firstChunk = sample;
        } catch (RuntimeException invalid) {
            // Let the launcher record the error on its baseline observation, not inside chunk loading.
            started.firstChunkFailure = invalid;
        }
    }

    public static JsonObject observe(WorldServer world, String stage) throws Exception {
        Run active = run;
        require(active != null && active.world == world && active.thread == Thread.currentThread(),
                "Missing startup chunk observation from the same integrated server thread and world");
        MinecraftServer server = requireServerThread(world);
        require(ownsObservation(server) && server.getWorld(0) == world && server.getTickCounter() > 0
                        && Loader.instance().isInState(LoaderState.SERVER_STARTED),
                "Spawn observation requires the leased, started Overworld");
        if (active.firstChunkFailure != null) throw new IllegalStateException("R81 first Overworld chunk", active.firstChunkFailure);
        require(active.firstChunk != null, "Missing populated startup sample");
        require(stage != null && stage.equals(active.next), "Unexpected R81 spawn stage " + stage + "; expected " + active.next);

        boolean baseline = "baseline".equals(stage);
        if (baseline) active.site = world.getSpawnPoint();
        Sample sample = read(world, active.site, baseline, active.baseline);
        if (!baseline) {
            require(siteControl(sample.table).equals(active.siteControl), "The raw biome pool or the observation site changed on reload");
            require(!sample.table.get("forge").toString().equals(active.baselineRows), "The live spawn pool did not change on reload");
        }
        JsonObject result = new JsonObject();
        result.addProperty("server_thread", true);
        result.addProperty("tick", server.getTickCounter());
        result.add("site", sample.table);
        switch (stage) {
            case "baseline":
                active.baseline = sample;
                active.siteControl = siteControl(sample.table);
                active.baselineRows = sample.table.get("forge").toString();
                active.next = "accepted";
                result.add("first_chunk", active.firstChunk);
                break;
            case "accepted":
                active.accepted = sample.table.toString(); // Freeze rows independently of the caller's JSON.
                active.next = "retained";
                result.addProperty("changed", true);
                break;
            case "retained":
                require(sample.table.toString().equals(active.accepted), "Rejected candidate changed the accepted native table: "
                        + active.accepted + " -> " + sample.table);
                active.next = null;
                result.addProperty("same_as_accepted", true);
                break;
            default:
                throw new IllegalArgumentException("Unknown R81 spawn stage " + stage);
        }
        return result;
    }

    private static Sample read(WorldServer world, BlockPos pos, boolean baseline, Sample prior) {
        require(world.isBlockLoaded(pos), "Spawn witness refused to load a chunk at " + pos);
        EnumCreatureType category = EnumCreatureType.valueOf("RESOURCEFULBEES_BEE");
        Biome biome = world.getBiome(pos);
        ResourceLocation biomeId = biome.getRegistryName();
        require(biomeId != null && ForgeRegistries.BIOMES.getValue(biomeId) == biome, "Unregistered native biome at " + pos);

        // The same provider and Forge hook WorldServer uses for natural selection, without advancing its RNG.
        List<Biome.SpawnListEntry> source = world.getChunkProvider().getPossibleCreatures(category, pos);
        Map<ResourceLocation, Biome.SpawnListEntry> raw = byId(source);
        JsonArray nativeRows = rows(raw, false);
        require(!raw.containsKey(ENDER) && nativeRows.equals(rows(byId(biome.getSpawnableList(category)), false)),
                "Unexpected raw biome pool for " + biomeId + ": " + nativeRows);
        List<Biome.SpawnListEntry> live = ForgeEventFactory.getPotentialSpawns(world, category, pos, source);
        require(live != null, "Forge cancelled the native spawn list at " + pos);
        Map<ResourceLocation, Biome.SpawnListEntry> candidates = byId(live);
        JsonArray forgeRows = rows(candidates, false);
        String where = biomeId + " at " + pos + ": " + forgeRows;
        require(rows(raw, true).equals(rows(candidates, true)), "Native defaults other than the canaries changed: " + where);

        Biome.SpawnListEntry ender = candidates.get(ENDER), coal = candidates.get(COAL);
        require(baseline ? row(ender, 41, 2, 4) && row(coal, 53, 2, 2) : row(ender, 67, 3, 3) && coal == null,
                (baseline ? "Wrong baseline rows for " : "Wrong accepted/retained rows for ") + where);
        require(world.canCreatureTypeSpawnHere(category, ender, pos)
                        && (coal == null || world.canCreatureTypeSpawnHere(category, coal, pos)),
                "WorldServer did not admit the current canary rows: " + where);
        if (prior != null) {
            require(!world.canCreatureTypeSpawnHere(category, prior.ender, pos)
                            && !world.canCreatureTypeSpawnHere(category, prior.coal, pos),
                    "WorldServer still admits a superseded baseline row: " + where);
        }
        require(nativeRows.equals(rows(byId(world.getChunkProvider().getPossibleCreatures(category, pos)), false))
                        && nativeRows.equals(rows(byId(biome.getSpawnableList(category)), false)),
                "Forge queries mutated the raw native biome pool: " + where);

        JsonArray xyz = new JsonArray();
        xyz.add(pos.getX());
        xyz.add(pos.getY());
        xyz.add(pos.getZ());
        JsonObject table = new JsonObject();
        table.add("pos", xyz);
        table.addProperty("biome", biomeId.toString());
        table.add("native", nativeRows);
        table.add("forge", forgeRows);
        return new Sample(table, ender, coal);
    }

    private static Map<ResourceLocation, Biome.SpawnListEntry> byId(List<Biome.SpawnListEntry> entries) {
        Map<ResourceLocation, Biome.SpawnListEntry> result = new LinkedHashMap<>();
        for (Biome.SpawnListEntry entry : entries) {
            ResourceLocation id = EntityList.getKey(entry.entityClass);
            require(id != null && EntityResourcefulBee.class.isAssignableFrom(entry.entityClass)
                            && ForgeRegistries.ENTITIES.containsKey(id)
                            && ForgeRegistries.ENTITIES.getValue(id).getEntityClass() == entry.entityClass
                            && result.put(id, entry) == null,
                    "Foreign, unregistered or duplicate native spawn row: " + entry);
        }
        return result;
    }

    private static JsonArray rows(Map<ResourceLocation, Biome.SpawnListEntry> entries, boolean omitCanaries) {
        JsonArray rows = new JsonArray();
        entries.forEach((id, entry) -> {
            if (omitCanaries && (COAL.equals(id) || ENDER.equals(id))) return;
            JsonArray row = new JsonArray();
            row.add(id.toString());
            row.add(entry.itemWeight);
            row.add(entry.minGroupCount);
            row.add(entry.maxGroupCount);
            rows.add(row);
        });
        return rows;
    }

    private static boolean row(Biome.SpawnListEntry entry, int weight, int min, int max) {
        return entry != null && entry.itemWeight == weight && entry.minGroupCount == min && entry.maxGroupCount == max;
    }

    private static String siteControl(JsonObject table) {
        return table.get("pos") + " " + table.get("biome") + " " + table.get("native");
    }

    private static boolean ownsObservation(MinecraftServer server) {
        if (!Boolean.getBoolean(KEY + "enabled") || FMLLaunchHandler.isDeobfuscatedEnvironment()
                || !(server instanceof IntegratedServer) || !WORLD.equals(server.getFolderName())) return false;
        String nonce = System.getProperty(KEY + "run", ""), expected = System.getProperty(KEY + "profile", "");
        if (!nonce.matches("[0-9a-f]{32}") || expected.isEmpty()) return false;
        try {
            Path profile = server.getDataDirectory().toPath().toRealPath();
            if (!profile.equals(Paths.get(expected).toRealPath())
                    || !profile.endsWith(Paths.get("rb-active-instance", "client"))) return false;
            Path marker = profile.resolve(".rb-r81-data");
            if (!marker.toRealPath().equals(marker) || Files.size(marker) != 33
                    || !(nonce + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII))) return false;
            Path packs = server.getActiveAnvilConverter().getFile(WORLD, "datapacks").toPath().toRealPath();
            return packs.equals(profile.resolve("saves").resolve(WORLD).resolve("datapacks"));
        } catch (IOException | InvalidPathException invalid) {
            return false;
        }
    }

    private static MinecraftServer requireServerThread(WorldServer world) {
        MinecraftServer server = world.getMinecraftServer();
        require(!world.isRemote && world.provider.getDimension() == 0 && server instanceof IntegratedServer
                        && server.isCallingFromMinecraftThread() && world.isCallingFromMinecraftThread(),
                "R81 spawn reads must run on the integrated Overworld server thread");
        return server;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static final class Run {
        final WorldServer world;
        final Thread thread = Thread.currentThread();
        String next = "baseline";
        JsonObject firstChunk;
        RuntimeException firstChunkFailure;
        BlockPos site;
        Sample baseline;
        String siteControl, baselineRows, accepted;

        Run(WorldServer world) { this.world = world; }
    }

    private static final class Sample {
        final JsonObject table;
        final Biome.SpawnListEntry ender, coal;

        Sample(JsonObject table, Biome.SpawnListEntry ender, Biome.SpawnListEntry coal) {
            this.table = table;
            this.ender = ender;
            this.coal = coal;
        }
    }
}
