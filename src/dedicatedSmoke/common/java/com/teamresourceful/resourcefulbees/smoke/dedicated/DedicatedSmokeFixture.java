package com.teamresourceful.resourcefulbees.smoke.dedicated;

import com.google.common.hash.Hashing;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeTraitData;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.FlowHiveDisplay;
import com.teamresourceful.resourcefulbees.data.LegacyBeeIngredients;
import com.teamresourceful.resourcefulbees.data.WorldResourceView;
import com.teamresourceful.resourcefulbees.flowhive.FlowHiveRecipes;
import com.teamresourceful.resourcefulbees.hive.HiveDisplay;
import com.teamresourceful.resourcefulbees.proxy.CommonProxy;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.launchwrapper.LaunchClassLoader;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.relauncher.Side;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** Same server-only trait, flower-tag and flow display oracles as the integrated TCP fixture. */
final class DedicatedSmokeFixture {
    static final String WORLD = "RBDedicatedSmoke", GUEST = "RBDedicatedGuest", HOST = "127.0.0.1";
    static final String READY = "server-ready.txt", LOGIN = "client-login.txt";
    static final String SERVER_RESULT = "server-result.txt", CLIENT_RESULT = "client-result.txt", PROBE_RESULT = "probe-result.txt";
    static final long TIMEOUT_NANOS = TimeUnit.MINUTES.toNanos(6);
    static final ResourceLocation QUARTZ_TAG = new ResourceLocation("c", "storage_blocks/quartz");
    private static final String FFD_VERSION = "1.7.1", FFD_FILE_ID = "9983436";
    // Keep the unmapped release hash in sync with build.gradle verifyFfdMapping.
    private static final String FFD_ORIGINAL_SHA256 = "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76";
    private static final ResourceLocation FLOW = PortContent.id("flowhive/honey");
    private static final ResourceLocation HIVE = new ResourceLocation("rbdedicated", "000_hive_output");
    private static final ResourceLocation QUARTZ = PortContent.id("nether_quartz_bee");
    private static final ResourceLocation POPPY = new ResourceLocation("minecraft", "poppy");
    private static final ResourceLocation ORCHID = new ResourceLocation("minecraft", "blue_orchid");
    private static final Phase INITIAL = new Phase("initial", POPPY, ORCHID, 431, 5);
    private static final Phase RELOADED = new Phase("reloaded", ORCHID, POPPY, 723, 7);

    private DedicatedSmokeFixture() {}

    static Path state() { return Paths.get(System.getProperty("rb.dedicatedSmoke.state")); }

    static Path runDir() { return Paths.get(System.getProperty("rb.dedicatedSmoke.runDir")); }

    static String jvm() { return ManagementFactory.getRuntimeMXBean().getName(); }

    static Path pack(Path world) { return world.resolve("datapacks/rbdedicated"); }

    static void install(Path world) throws IOException {
        Path pack = pack(world);
        write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"Dedicated login smoke\",\"min_format\":101,\"max_format\":101}}");
        writePhase(pack, INITIAL);
    }

    static void replace(Path world) throws IOException {
        Path pack = pack(world);
        Files.delete(trait(pack, INITIAL));
        writePhase(pack, RELOADED);
    }

    private static void writePhase(Path pack, Phase phase) throws IOException {
        write(trait(pack, phase), "{}");
        write(pack.resolve("data/resourcefulbees/recipe/flowhive/honey.json"),
                "{\"type\":\"resourcefulbees:flow_hive\",\"bees\":\"resourcefulbees:coal_bee\","
                        + "\"fluid\":{\"id\":\"minecraft:water\",\"amount\":" + phase.amount + "}}");
        write(pack.resolve("data/c/tags/block/storage_blocks/quartz.json"), "{\"values\":[\"" + phase.flower + "\"]}");
        write(pack.resolve("data/rbdedicated/recipe/000_hive_output.json"),
                "{\"type\":\"resourcefulbees:hive\",\"bees\":\"resourcefulbees:coal_bee\","
                        + "\"apiaryCombs\":{\"resourcefulbees:t3\":{\"id\":\"minecraft:lapis_lazuli\",\"count\":"
                        + phase.hiveCount + "}}}");
    }

    private static Path trait(Path pack, Phase phase) {
        return pack.resolve("data/rbdedicated/resourcefulbees/traits/" + phase.marker.getResourcePath() + ".json");
    }

    static void checkServer(boolean reloaded) throws IOException {
        Phase phase = phase(reloaded);
        require(hasPhase(BeeTraitRuntime.current(false), reloaded)
                        && water(FlowHiveRecipes.output(PortContent.COAL_BEE), phase.amount),
                "Dedicated world did not apply its " + phase.marker + " trait/recipe");
        require(BeeTraitRuntime.current(true) == null, "Dedicated process acquired a client resource snapshot");
    }

    static boolean hasPhase(BeeTraitData data, boolean reloaded) {
        return data != null && data.traitIds().contains(phase(reloaded).marker)
                && !data.traitIds().contains(phase(!reloaded).marker);
    }

    static void checkClient(boolean reloaded) throws IOException {
        Phase phase = phase(reloaded);
        checkView(LegacyBeeIngredients.flowerBlockIds(BeeContent.definition(QUARTZ).flowers()),
                BeeTraitRuntime.clientFlowHives(), BeeTraitRuntime.clientHives(), phase);
    }

    static void checkPacket(byte[] bytes, boolean reloaded) throws Exception {
        Method decode = WorldResourceView.class.getDeclaredMethod("decode", byte[].class);
        decode.setAccessible(true);
        WorldResourceView view = (WorldResourceView) decode.invoke(null, bytes);
        // Inspect the decoded dedicated packet without invoking or emulating the client proxy.
        require(hasPhase(field(view, "traits", BeeTraitData.class), reloaded), "Wrong server-only trait in the login packet");
        @SuppressWarnings("unchecked") Map<ResourceLocation, Set<ResourceLocation>> tags = field(view, "flowerTags", Map.class);
        @SuppressWarnings("unchecked") List<FlowHiveDisplay> flows = field(view, "flowHives", List.class);
        @SuppressWarnings("unchecked") List<HiveDisplay> hives = field(view, "hives", List.class);
        checkView(tags.getOrDefault(QUARTZ_TAG, Collections.emptySet()), flows, hives, phase(reloaded));
    }

    private static void checkView(Set<ResourceLocation> flowers, List<FlowHiveDisplay> flows,
                                  List<HiveDisplay> hives, Phase phase) throws IOException {
        require(flowers.contains(phase.flower) && !flowers.contains(phase.absent), "Wrong resolved quartz flower tag for " + phase.marker);
        FlowHiveDisplay flow = flows.stream().filter(row -> FLOW.equals(row.id)).findFirst()
                .orElseThrow(() -> new IOException("Missing flow hive row " + FLOW));
        require(flow.bees.equals(Collections.singleton(PortContent.COAL_BEE)) && water(flow.output(), phase.amount),
                "Wrong flow hive row for " + phase.marker);
        HiveDisplay hive = hives.stream().filter(row -> HIVE.equals(row.recipe)).findFirst()
                .orElseThrow(() -> new IOException("Missing apiary row " + HIVE));
        ItemStack stack = hive.output();
        require(hive.bee.equals(PortContent.COAL_BEE) && hive.apiary && hive.tier == 3
                        && stack.getItem() == Items.DYE && stack.getMetadata() == 4 && stack.getCount() == phase.hiveCount,
                "Wrong apiary item for " + phase.marker + ": " + stack);
    }

    static void checkOfflineClient() throws IOException {
        FlowHiveDisplay flow = BeeTraitRuntime.clientFlowHives().stream().filter(row -> FLOW.equals(row.id)).findFirst()
                .orElseThrow(() -> new IOException("Missing bundled flow hive row"));
        require(BeeTraitRuntime.current(true) == null && BeeTraitRuntime.current(false) == null
                        && LegacyBeeIngredients.flowerBlockIds(BeeContent.definition(QUARTZ).flowers())
                                .equals(Collections.singleton(new ResourceLocation("minecraft", "quartz_block")))
                        && flow.bees.contains(PortContent.COAL_BEE) && flow.output().amount == 250
                        && flow.output().getFluid() != FluidRegistry.WATER
                        && BeeTraitRuntime.clientHives().stream().noneMatch(row -> HIVE.equals(row.recipe)),
                "Guest did not use its isolated bundled data");
    }

    static void checkFfd() throws IOException {
        String mode = System.getProperty("rb.dedicatedSmoke.mode", "dev-mapped");
        boolean stock = "stock-srg".equals(mode);
        require(stock || "dev-mapped".equals(mode), "Unknown dedicated smoke runtime: " + mode);
        String ffdFile = "farmers-future-delight-" + FFD_FILE_ID + (stock ? ".jar" : "-dev.jar");
        String sha256 = loadedHash("farmers_future_delight", FFD_VERSION, ffdFile);
        require(stock == FFD_ORIGINAL_SHA256.equals(sha256), "Wrong FFD mapping for " + mode + ": " + sha256);
        FMLLog.log.info("[dedicated smoke] Loaded FFD {} from {} (SHA-256 {})",
                FFD_VERSION, runDir().resolve("mods").resolve(ffdFile), sha256);
        if (stock) {
            String forge = ForgeVersion.getVersion();
            require("14.23.5.2859".equals(forge), "Expected stock Forge 2859, got " + forge);
            String release = loadedHash("resourcefulbees", null, "resourcefulbees-port.jar");
            require(release.equals(System.getProperty("rb.dedicatedSmoke.releaseSha256")),
                    "The loaded Resourceful Bees release does not match the authorized runner input");
            FMLLog.log.info("[dedicated smoke] Stock SRG inputs: Forge {}, Resourceful Bees SHA-256 {}, FFD SHA-256 {}",
                    forge, release, sha256);
        }
    }

    private static String loadedHash(String id, String version, String file) throws IOException {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null, "FML did not load " + id);
        Path staged = runDir().resolve("mods").resolve(file);
        File source = mod.getSource().getCanonicalFile();
        require(staged.equals(source.toPath()) && (version == null || version.equals(mod.getVersion())),
                "Expected " + id + " " + version + " from " + staged + ", loaded " + mod.getVersion() + " from " + source);
        return com.google.common.io.Files.asByteSource(source).hash(Hashing.sha256()).toString();
    }

    static void checkDedicatedClasses() throws Exception {
        Side side = FMLCommonHandler.instance().getSide();
        CommonProxy proxy = ResourcefulBees.proxy;
        require(side == Side.SERVER && proxy != null && proxy.getClass() == CommonProxy.class,
                "Expected physical SERVER and CommonProxy, got " + side + "/" + proxy);
        // FG3 uses a merged development JAR. FML can define non-stripped vanilla inner classes
        // and Forge event types on SERVER. Check the actual client entry point and mod-side client
        // code, not every client-namespaced class or every entry in the JAR.
        Field cache = LaunchClassLoader.class.getDeclaredField("cachedClasses");
        cache.setAccessible(true);
        Map<?, ?> classes = (Map<?, ?>) cache.get(Launch.classLoader);
        Set<String> unexpected = classes.keySet().stream().map(Object::toString)
                .filter(name -> name.equals("net.minecraft.client.Minecraft")
                        || name.equals("net.minecraft.client.main.Main")
                        || name.startsWith("xy177.farmersfuturedelight.client.")
                        || name.startsWith("com.teamresourceful.resourcefulbees.client.")
                        || name.startsWith("com.teamresourceful.resourcefulbees.proxy.ClientProxy")
                        || name.startsWith("com.teamresourceful.resourcefulbees.smoke.dedicated.DedicatedLoginClient"))
                .collect(Collectors.toSet());
        require(unexpected.isEmpty(), "Client runtime/mod classes defined in dedicated LaunchWrapper: " + unexpected);
    }

    static void require(boolean ok, String message) throws IOException {
        if (!ok) throw new IOException(message);
    }

    static boolean passed(Path file) throws IOException {
        return Files.isRegularFile(file) && "PASS".equals(read(file));
    }

    static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).trim();
    }

    static void write(Path path, String text) throws IOException {
        Files.createDirectories(path.getParent());
        Path tmp = path.resolveSibling(path.getFileName() + ".tmp");
        Files.write(tmp, (text + "\n").getBytes(StandardCharsets.UTF_8));
        Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private static boolean water(FluidStack stack, int amount) {
        return stack != null && stack.getFluid() == FluidRegistry.WATER && stack.amount == amount;
    }

    private static Phase phase(boolean reloaded) { return reloaded ? RELOADED : INITIAL; }

    private static <T> T field(Object object, String name, Class<T> type) throws ReflectiveOperationException {
        Field field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return type.cast(field.get(object));
    }

    private static final class Phase {
        final ResourceLocation marker, flower, absent;
        final int amount, hiveCount;

        Phase(String marker, ResourceLocation flower, ResourceLocation absent, int amount, int hiveCount) {
            this.marker = new ResourceLocation("rbdedicated", marker);
            this.flower = flower;
            this.absent = absent;
            this.amount = amount;
            this.hiveCount = hiveCount;
        }
    }
}
