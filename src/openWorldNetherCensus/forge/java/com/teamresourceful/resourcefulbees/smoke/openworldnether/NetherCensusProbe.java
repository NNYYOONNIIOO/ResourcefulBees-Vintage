package com.teamresourceful.resourcefulbees.smoke.openworldnether;

import com.google.common.io.ByteStreams;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.smoke.openworldnether.launch.NetherCensusAgent;
import com.teamresourceful.resourcefulbees.smoke.openworldnether.launch.ProviderRequestAgent;
import com.teamresourceful.resourcefulbees.worldgen.NaturalBeeNests;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldServerMulti;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource;

import java.io.File;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.net.Proxy;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Paths;
import java.security.CodeSource;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static com.teamresourceful.resourcefulbees.smoke.openworldnether.CensusPlan.*;

/** One native dedicated-server bootstrap, a zero-load scout, then a fixed native Nether census. */
public final class NetherCensusProbe {
    private static final String WORLD = "open-world-nether-census";
    private static final String WITNESS = "nether-census.witness.json", ROWS = "nether-census.rows.json";
    private static final String TAG = "[nether census]";

    public static void main(String[] unused) {
        new Thread(SidedThreadGroups.SERVER, NetherCensusProbe::run, "Server thread").start();
    }

    private static void run() {
        String id = System.getProperty("rb.netherCensus.id", ""), status = "FAIL";
        String protocolSha = System.getProperty("rb.netherCensus.expectedProtocolSha", "");
        JsonObject proof = record("witness", id, protocolSha);
        proof.addProperty("jvm", ManagementFactory.getRuntimeMXBean().getName() + "@" + ManagementFactory.getRuntimeMXBean().getStartTime());
        try {
            require(UUID.fromString(id).toString().equals(id), "Use the shared-slot census launcher");
            require(FMLCommonHandler.instance().getEffectiveSide() == Side.SERVER
                            && Thread.currentThread().getThreadGroup() == SidedThreadGroups.SERVER,
                    "Expected a logical SERVER thread");
            require(absent(WORLD) && absent("eula.txt") && absent("server.properties") && absent("saves"), "Existing world/server profile");
            byte[] protocol = Files.readAllBytes(Paths.get("nether-census.protocol.json"));
            JsonObject contract = validateProtocol(protocol, protocolSha);
            status = collect(id, protocolSha, contract, proof);
        } catch (Throwable failure) {
            Unavailable unavailable = null;
            for (Throwable cause = failure; cause != null && cause.getCause() != cause; cause = cause.getCause()) {
                if (cause instanceof Unavailable) { unavailable = (Unavailable) cause; break; }
            }
            if (unavailable != null) {
                status = "UNAVAILABLE";
                proof.addProperty("reason", unavailable.reason);
            }
            proof.addProperty("error", (unavailable == null ? failure : unavailable).toString());
            FMLLog.log.error(TAG + " " + status, failure);
        }
        try {
            proof.addProperty("status", status);
            writeNew(WITNESS, proof);
            FMLLog.log.info("{} COMPLETE {} {}", TAG, id, status);
        } catch (Exception failure) {
            status = "FAIL";
            FMLLog.log.error(TAG + " cannot write fresh witness", failure);
        }
        FMLCommonHandler.instance().exitJava("FAIL".equals(status) ? 1 : 0, false);
    }

    private static String collect(String id, String protocolSha, JsonObject contract, JsonObject proof) throws Exception {
        long seed = contract.get("world_seed").getAsLong();
        JsonObject rules = contract.getAsJsonObject("nests");
        proof.addProperty("world_seed", seed);
        Bootstrap.register();
        File here = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "rb-nether-census");
        DedicatedServer server = new DedicatedServer(here, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(here, "nether-census-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("No regular dedicated server loop"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(here, "nether-census-bootstrap.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        checkIdentity(proof);

        String frozen;
        JsonObject rows;
        try (NetherCensusTrace trace = new NetherCensusTrace()) {
            try (FrozenScout stage = new FrozenScout(server, fml)) {
                require(fml.handleServerAboutToStart(server) && absent(WORLD), "World appeared before native construction");
                AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, true, server.getDataFixer());
                WorldSettings settings = new WorldSettings(seed, GameType.SURVIVAL, true, false, WorldType.DEFAULT);
                require(!settings.isBonusChestEnabled(), "Unexpected bonus chest");
                WorldServer over = new WorldServer(server, save, new WorldInfo(settings, WORLD), 0, new Profiler());
                stage.load(over, false);
                if (!absent(WORLD, "DIM-1") || !absent(WORLD, "data", "ffd_nether_generation.dat")) {
                    throw unavailable("preloaded_or_requested", "Nether files existed before the native AUTO engine selection");
                }
                WorldServer nether = new WorldServerMulti(server, save, -1, over, new Profiler());
                stage.load(nether, true);
                require(fml.handleServerStarting(server), "Forge rejected pre-tick Normal world");
                fml.handleServerStarted();
                checkProvider();
                zero(trace, over, nether, proof, "before_scout");
                ChunkProviderServer provider = nether.getChunkProvider();
                NetherBiomeSource attached = stage.source(seed, proof);
                require(Files.isRegularFile(Paths.get(WORLD, "data", "ffd_nether_generation.dat"), LinkOption.NOFOLLOW_LINKS),
                        "Missing native AUTO engine marker");
                JsonObject raw = stage.sample(attached, id, rules);
                // The shared scout helper writes the pilot header. Its rows just came from this real world's source.
                require(PROTOCOL_SHA.equals(raw.get("protocol_sha256").getAsString()), "Unexpected shared scout header");
                raw.addProperty("protocol_sha256", protocolSha);
                zero(trace, over, nether, proof, "after_scout");
                require(provider == nether.getChunkProvider() && attached == stage.source(seed, proof), "Live provider/source changed during scout");

                CensusPlan plan = new CensusPlan(id, protocolSha, raw, rules);
                proof.addProperty("frame_chunks", raw.getAsJsonArray("frame").size());
                proof.addProperty("xyz_queries", raw.get("xyz_queries").getAsInt());
                frozen = writeNew(PLAN, plan.json);
                proof.addProperty("plan_sha256", frozen);
                verifyPlan(frozen);
                zero(trace, over, nether, proof, "frozen_before_requests");
                FMLLog.log.info("{} FROZEN {} {} targets={} requests={}", TAG, id, frozen, plan.targets.size(), plan.requests.size());
                if (plan.targets.isEmpty()) throw unavailable("short_frame", "Frame too short; no requests or replacement draw");
                trace.begin(nether, attached, plan);
                try {
                    for (Cell cell : plan.requests) {
                        proof.add("last_direct_request", cell.json());
                        trace.request(cell);
                    }
                } finally {
                    proof.add("provider_budget", trace.budgetSnapshot());
                }
                proof.add("before_read", trace.snapshot());
                rows = trace.collect(id, frozen);
                proof.add("after_read", trace.snapshot());
                require(proof.get("before_read").equals(proof.get("after_read")), "Provider or population changed during census reads");
                require(provider == nether.getChunkProvider() && attached == stage.source(seed, proof), "Live provider/source changed during census");
                JsonObject finalWorlds = worldCounters(over, nether);
                JsonElement netherLoaded = finalWorlds.remove("nether_loaded");
                if (!isZero(finalWorlds)) throw unavailable("incomplete_native_coverage", "Unexpected player/tick/Overworld load during census");
                finalWorlds.add("nether_loaded", netherLoaded);
                proof.add("after_census_worlds", finalWorlds);
            }
            proof.add("shutdown", trace.snapshot());
            require(proof.get("after_read").equals(proof.get("shutdown")), "Provider or population changed during no-save shutdown");
        }
        verifyPlan(frozen);
        proof.addProperty("rows_sha256", writeNew(ROWS, rows));
        return "OBSERVED";
    }

    private static void checkIdentity(JsonObject proof) throws Exception {
        FrozenScout.runtimeIdentity(proof);
        Class<?> rb = NaturalBeeNests.class;
        CodeSource origin = rb.getProtectionDomain().getCodeSource();
        File staged = new File("mods", "resourcefulbees-port.jar").getCanonicalFile();
        require(StagedJarOrigin.matches(origin == null ? null : origin.getLocation(), rb.getName(), staged),
                "RB generator is not from the staged release");
        String entrySha;
        try (ZipFile jar = new ZipFile(staged)) {
            ZipEntry entry = jar.getEntry(rb.getName().replace('.', '/') + ".class");
            require(entry != null && !entry.isDirectory(), "Missing staged RB generator entry");
            try (InputStream stream = jar.getInputStream(entry)) {
                entrySha = sha(ByteStreams.toByteArray(stream));
            }
        }
        proof.addProperty("rb_jar_entry_sha256", entrySha);
        require(entrySha.equals(System.getProperty("rb.netherCensus.expectedRbClassSha")), "Wrong staged RB generator entry SHA: " + entrySha);
        String input = System.getProperty(NetherCensusAgent.RB_INPUT, "");
        proof.addProperty("rb_trace_input_sha256", input);
        require(input.matches("[a-f0-9]{64}") && rb.getClassLoader() == NetherCensusTrace.class.getClassLoader(),
                "Native RB placement trace not attached in the FML loader: " + input);
        require(rb.getDeclaredField(NetherCensusAgent.RB_ATTACHMENT_PREFIX + input).isSynthetic(),
                "Missing native RB placement trace on the actual defined class");
        FMLLog.log.info("{} RB_TRACE {} input_sha256={} jar_entry_sha256={}",
                TAG, proof.get("run_id").getAsString(), input, entrySha);
    }

    private static void checkProvider() {
        require(ProviderRequestAgent.READY_VALUE.equals(System.getProperty(ProviderRequestAgent.READY))
                        && NetherCensusAgent.PROVIDER_ABI.equals(System.getProperty(NetherCensusAgent.PROVIDER_MARK))
                        && ProviderRequests.class.getClassLoader() == ChunkProviderServer.class.getClassLoader()
                        && NetherCensusTrace.class.getClassLoader() == ChunkProviderServer.class.getClassLoader(),
                "Native provider observers not attached to the actual SRG class");
    }

    private static JsonObject worldCounters(WorldServer over, WorldServer nether) {
        JsonObject row = new JsonObject();
        for (WorldServer world : new WorldServer[]{over, nether}) {
            String prefix = world == over ? "overworld_" : "nether_";
            row.addProperty(prefix + "loaded", world.getChunkProvider().getLoadedChunkCount());
            row.addProperty(prefix + "world_time", world.getWorldTime());
            row.addProperty(prefix + "total_time", world.getTotalWorldTime());
            row.addProperty(prefix + "players", world.playerEntities.size());
        }
        return row;
    }

    private static void zero(NetherCensusTrace trace, WorldServer over, WorldServer nether, JsonObject proof, String phase) {
        JsonObject row = trace.snapshot();
        for (Map.Entry<String, JsonElement> counter : worldCounters(over, nether).entrySet()) row.add(counter.getKey(), counter.getValue());
        proof.add(phase, row);
        if (!isZero(row)) throw unavailable("preloaded_or_requested", phase + ": " + row);
    }

    private static boolean isZero(JsonObject row) {
        for (Map.Entry<String, JsonElement> counter : row.entrySet()) if (counter.getValue().getAsLong() != 0) return false;
        return true;
    }

    private static boolean absent(String first, String... rest) {
        return Files.notExists(Paths.get(first, rest), LinkOption.NOFOLLOW_LINKS);
    }

    static Unavailable unavailable(String reason, String message) { return new Unavailable(reason, message); }
    static final class Unavailable extends IllegalStateException {
        final String reason;
        Unavailable(String reason, String message) { super(message); this.reason = reason; }
    }
    private NetherCensusProbe() {}
}
