package local.rb112.honeyfluid;

import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.command.CommandReload;
import net.minecraft.init.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.RegionFileCache;
import net.minecraft.world.storage.ThreadedFileIOBase;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fluids.BlockFluidClassic;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Mod(modid = HoneyFluidMutationProbe.MOD, name = "RB Honey Fluid Mutation Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = HoneyFluidMutationProbe.MOD, value = Side.CLIENT)
public final class HoneyFluidMutationProbe {
    static final String MOD = "rbhoneyfluidmutationsmoke";
    private static final boolean ENABLED = Boolean.getBoolean("resourcefulbees.smoke.honeyFluidMutation");
    private static final String WORLD = "RBHoneyFluidMutation", MARKER = ".rb-honey-fluid-mutation";
    private static final String RESULT = "honey-fluid-mutation.tsv", PACK = "rb-honey-fluid-mutation";
    private static final String NAMESPACE = "rbfluidmutation";
    private static final String[] RECIPES = {"rainbow_source_to_honey_flow", "rainbow_flow_to_honey_source",
            "honey_source_to_rainbow_flow", "honey_flow_to_rainbow_source"};
    private static final String[] INPUTS = {"rainbow_honey_fluid_source", "rainbow_honey_fluid_flowing",
            "honey_fluid_source", "honey_fluid_flowing"};
    private static final String[] OUTPUTS = {INPUTS[3], INPUTS[2], INPUTS[1], INPUTS[0]};
    private static String header = "";
    private static boolean launched, scheduled, finished;
    private static long deadline;
    private static volatile String observed;
    private static volatile Throwable error;

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        Path dir = mc.mcDataDir.toPath();
        try {
            if (!launched) {
                if (!(mc.currentScreen instanceof GuiMainMenu) || !Files.isRegularFile(dir.resolve(MARKER))) return;
                launched = true;
                String nonce = new String(Files.readAllBytes(dir.resolve(MARKER)), StandardCharsets.UTF_8).trim();
                require(nonce.matches("[a-f0-9]{32}") && !FMLLaunchHandler.isDeobfuscatedEnvironment()
                        && "14.23.5.2859".equals(ForgeVersion.getVersion()), "Expected leased stock SRG Forge 2859");
                checkMod("resourcefulbees", "resourcefulbees-port.jar", null);
                checkMod("farmers_future_delight", "farmers-future-delight-9983436.jar", "1.7.1");
                require(Files.notExists(dir.resolve("saves").resolve(WORLD)), "Expected a fresh save in the leased slot");
                header = "rb-honey-fluid-mutation-v1\nruntime\tsrg\tintegrated-local\tsurvival\t" + nonce + '\n';
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
                mc.gameSettings.renderDistanceChunks = 4;
                mc.gameSettings.pauseOnLostFocus = false;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9983436L, GameType.SURVIVAL,
                        false, false, WorldType.FLAT));
                return;
            }
            if (error != null) throw new IllegalStateException("Server observation failed", error);
            if (observed != null) {
                finish(mc, observed + "OBSERVED: native reload, mutation and Anvil checkpoint\n");
                return;
            }
            require(System.nanoTime() < deadline, "Timed out waiting for " + (scheduled ? "server checkpoint" : "integrated player"));
            if (scheduled || mc.player == null || mc.world == null || mc.currentScreen != null || mc.player.ticksExisted < 20) return;
            MinecraftServer server = mc.getIntegratedServer();
            require(server != null && mc.player.connection.getNetworkManager().isLocalChannel()
                    && mc.playerController.getCurrentGameType() == GameType.SURVIVAL, "Expected local integrated survival");
            scheduled = true;
            server.addScheduledTask(() -> {
                try { observed = verify(server, dir); }
                catch (Throwable failure) { error = failure; }
            });
        } catch (Exception failure) {
            FMLLog.log.error("[honey fluid mutation] witness failed", failure);
            finish(mc, "FAIL: " + (error == null ? failure : error) + '\n');
        }
    }

    private static String verify(MinecraftServer server, Path output) throws Exception {
        WorldServer world = server.getWorld(0);
        World view = world;
        require(server.isCallingFromMinecraftThread() && world != null && !view.isRemote
                && server.getCommandManager().getCommands().get("reload") instanceof CommandReload,
                "Expected live overworld and the native reload dispatcher");
        Path save = view.getSaveHandler().getWorldDirectory().toPath();
        Path pack = save.resolve("datapacks").resolve(PACK);
        require(Files.notExists(pack), "Fixture world pack already exists");
        Map<ResourceLocation, MutationRecipes.Recipe> before = MutationRecipes.all();
        require(before.containsKey(new ResourceLocation("resourcefulbees", "mutations/coal")), "Bundled mutation snapshot unavailable");
        for (String name : RECIPES) require(!before.containsKey(id(name)), "Fixture recipe loaded before /reload: " + name);
        writeNew(pack.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"RB honey fluid mutation witness\",\"min_format\":101,\"max_format\":101}}\n");
        for (int i = 0; i < RECIPES.length; i++) {
            String json = "{\"type\":\"resourcefulbees:mutation\",\"mutations\":[{\"input\":" + fluid(INPUTS[i])
                    + ",\"outputs\":[" + fluid(OUTPUTS[i]) + "]}]}\n";
            writeNew(pack.resolve("data").resolve(NAMESPACE).resolve("recipe").resolve(RECIPES[i] + ".json"), json);
        }
        long tick = view.getTotalWorldTime();
        require(server.getCommandManager().executeCommand(server, "/reload") == 1, "Native /reload failed or was canceled");
        Map<ResourceLocation, MutationRecipes.Recipe> current = MutationRecipes.all();
        require(current != before && current.keySet().containsAll(before.keySet()) && current.size() == before.size() + RECIPES.length,
                "World pack did not publish a new mutation snapshot");
        for (String name : RECIPES) {
            MutationRecipes.Recipe recipe = current.get(id(name));
            require(recipe != null && recipe.active(), "Unbound production world recipe: " + name);
        }
        StringBuilder proof = new StringBuilder("reload\t/reload\t0\t4\t").append(tick).append('\n');
        Block rainbow = honey("rainbow_honey"), honey = honey("honey");
        require(rainbow != honey, "Registry resolved both honey varieties to the same block");
        view.getChunkFromBlockCoords(new BlockPos(3, 85, 3));
        Sample[] samples = {
                new Sample("rainbow-source", 0, 3, 3, level(rainbow, 5), level(rainbow, 0)),
                new Sample("rainbow-flowing", 1, 11, 3, level(rainbow, 0), level(rainbow, 6)),
                new Sample("honey-source", 2, 3, 8, level(honey, 0), Blocks.AIR.getDefaultState()),
                new Sample("honey-flowing", 3, 11, 8, level(honey, 4), Blocks.AIR.getDefaultState()),
                new Sample("different-honey", 0, 3, 13, level(honey, 0), level(honey, 3))
        };
        for (Sample sample : samples) sample.observe(world, current, proof, tick);

        // The same server callback forces a real Anvil save and waits for the native region writer.
        // Copy its chunk stream and level registry now: a later shutdown save may legitimately advance the flows.
        world.saveAllChunks(true, null);
        ThreadedFileIOBase.getThreadedIOInstance().waitForFinish();
        require(tick == view.getTotalWorldTime() && Files.isRegularFile(save.resolve("region/r.0.0.mca")),
                "The checkpoint escaped the pre-flow world tick or lacks a real region");
        try (DataInputStream persisted = RegionFileCache.getChunkInputStream(save.toFile(), 0, 0)) {
            require(persisted != null, "Missing flushed Anvil chunk (0,0)");
            Files.copy(persisted, output.resolve("honey-fluid-mutation-chunk.nbt"));
        }
        Files.copy(save.resolve("level.dat"), output.resolve("honey-fluid-mutation-level.dat"));
        proof.append("checkpoint\t0\t0\t").append(tick).append('\n');
        FMLLog.log.info("[honey fluid mutation] /reload published {} recipes; five actions and Anvil saved at tick {}", RECIPES.length, tick);
        return proof.toString();
    }

    private static final class Sample {
        final String name;
        final int recipe;
        final BlockPos origin;
        final IBlockState near, far;

        Sample(String name, int recipe, int x, int z, IBlockState near, IBlockState far) {
            this.name = name;
            this.recipe = recipe;
            this.origin = new BlockPos(x, 86, z);
            this.near = near;
            this.far = far;
        }

        void observe(WorldServer world, Map<ResourceLocation, MutationRecipes.Recipe> current, StringBuilder proof, long tick) {
            World view = world;
            BlockPos one = origin.down(), two = origin.down(2);
            view.setBlockState(origin.down(3), Blocks.STONE.getDefaultState(), 2);
            for (BlockPos cell : new BlockPos[]{one, two}) {
                for (BlockPos side : new BlockPos[]{cell.north(), cell.south(), cell.east(), cell.west()}) {
                    view.setBlockState(side, Blocks.STONE.getDefaultState(), 2);
                }
            }
            view.setBlockState(one, near, 2);
            view.setBlockState(two, far, 2);
            require(view.isBlockLoaded(one) && view.isBlockLoaded(two) && view.getBlockState(one).equals(near)
                    && view.getBlockState(two).equals(far), "Incorrect fixture state for " + name);
            ResourceLocation key = id(RECIPES[recipe]);
            String before = state(view, one) + '\t' + state(view, two);
            boolean changed = current.get(key).apply(world, origin);
            require(view.getTotalWorldTime() == tick, "Mutation sampled across ticks: " + name);
            String row = "sample\t" + name + '\t' + key + '\t' + origin.getX() + ',' + origin.getY() + ',' + origin.getZ()
                    + '\t' + tick + '\t' + before + '\t' + changed + '\t' + state(view, one) + '\t' + state(view, two);
            proof.append(row).append('\n');
            FMLLog.log.info("[honey fluid mutation] {}", row);
        }
    }

    private static IBlockState level(Block block, int level) { return block.getStateFromMeta(level); }
    private static ResourceLocation id(String name) { return new ResourceLocation(NAMESPACE, name); }
    private static String fluid(String stem) { return "{\"type\":\"fluid\",\"fluid\":\"resourcefulbees:" + stem + "\"}"; }
    private static Block honey(String stem) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", stem + "_fluid_block");
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        require(block instanceof BlockFluidClassic && id.equals(block.getRegistryName()), "Unexpected registry value for " + id);
        return block;
    }
    private static String state(World world, BlockPos pos) {
        IBlockState state = world.getBlockState(pos);
        Block block = state.getBlock();
        return block.getRegistryName() + "@" + block.getMetaFromState(state);
    }
    private static void checkMod(String id, String jar, String version) {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && mod.getSource().getName().equals(jar) && (version == null || version.equals(mod.getVersion())),
                "Unexpected installed mod " + id);
    }
    private static void writeNew(Path path, String data) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, data.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }
    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException(reason);
    }
    private static void finish(Minecraft mc, String body) {
        finished = true;
        try { writeNew(mc.mcDataDir.toPath().resolve(RESULT), header + body); }
        catch (IOException failure) { FMLLog.log.error("[honey fluid mutation] cannot save witness", failure); }
        finally { mc.shutdown(); }
    }
}
