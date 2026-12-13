package local.rb112.r80;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipes;
import com.teamresourceful.resourcefulbees.flowhive.FlowHiveRecipes;
import com.teamresourceful.resourcefulbees.generator.HoneyGeneratorRecipes;
import com.teamresourceful.resourcefulbees.hive.HiveRecipes;
import com.teamresourceful.resourcefulbees.item.ItemPollen;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import com.teamresourceful.resourcefulbees.solidification.SolidificationRecipes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.storage.loot.LootTable;
import net.minecraft.world.storage.loot.LootTableList;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static local.rb112.r80.R80Consumers.tuple;

@Mod(modid = R80Probe.MOD, name = "RB R80 Machine Reload Witness", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
@Mod.EventBusSubscriber(modid = R80Probe.MOD, value = Side.CLIENT)
public final class R80Probe {
    static final String MOD = "rbr80machinereloadsmoke";
    private static final String KEY = "rb.r80MachineReload.", RUN = System.getProperty(KEY + "run", "");
    private static final String WORLD = "rb112-r80-machine-reload", MARKER = ".rb-r80-machine-reload";
    private static final long SEED = 80011202L;
    private static final int WINDOW = 105;
    private static final String[] LANES = {"solidification", "generation", "breeding", "flow", "hive", "mutation"};
    private static final String[] CASES = {"selected", "masked"}, STAGES = {"baseline", "accepted", "retained"};
    private enum Phase { MENU, JOIN, MEASURE, STOP, DONE }
    private static Phase phase = Phase.MENU;
    private static final JsonObject TRACE = new JsonObject();
    private static final JsonArray WITNESSES = new JsonArray(), RELOADS = new JsonArray();
    private static Path profile;
    private static long deadline;
    private static volatile IntegratedServer server;
    private static volatile UUID owner;
    private static volatile Throwable failure;
    private static volatile boolean measured, stopArmed;
    private static volatile int saves;
    // World-owned state: only the integrated server thread mutates it.
    private static Run run;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean(KEY + "enabled") || event.phase != TickEvent.Phase.END || phase == Phase.DONE) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (phase == Phase.STOP) {
                if (server != null && !server.isServerStopped()) return;
                if (mc.world != null || mc.getIntegratedServer() != null) mc.loadWorld(null);
                mc.displayGuiScreen(new GuiMainMenu());
                boolean detached = mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning();
                require(detached, "client did not detach");
                TRACE.add("close", tuple(saves, detached));
                finish(mc);
                return;
            }
            if (phase == Phase.MENU) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                profile = checkedProfile(mc);
                require("14.23.5.2859".equals(ForgeVersion.getVersion()), "wrong Forge");
                checkMod("resourcefulbees", "resourcefulbees-port.jar", null);
                checkMod("farmers_future_delight", "farmers-future-delight-9983436.jar", "1.7.1");
                checkMod(MOD, "rb-r80-machine-reload-srg.jar", null);
                TRACE.addProperty("schema", "rb-r80-machine-reload/v1");
                TRACE.addProperty("run", RUN);
                TRACE.addProperty("world", WORLD);
                TRACE.addProperty("seed", SEED);
                TRACE.addProperty("forge", ForgeVersion.getVersion());
                TRACE.addProperty("ffd", Loader.instance().getIndexedModList().get("farmers_future_delight").getVersion());
                TRACE.add("stages", WITNESSES);
                TRACE.add("reloads", RELOADS);
                mc.gameSettings.pauseOnLostFocus = false;
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(210);
                phase = Phase.JOIN;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT));
                return;
            }
            require(System.nanoTime() < deadline, "timeout in " + phase);
            if (failure != null || measured) { stop(mc); return; }
            if (phase == Phase.JOIN && mc.player != null && mc.world != null && mc.player.ticksExisted > 20) {
                server = mc.getIntegratedServer();
                require(server != null && mc.getConnection() != null && mc.getConnection().getNetworkManager().isLocalChannel()
                        && !mc.player.isCreative() && !mc.player.isSpectator(), "not an integrated survival client");
                TRACE.addProperty("transport", "integrated-local");
                TRACE.addProperty("player", mc.player.getUniqueID().toString());
                phase = Phase.MEASURE;
                owner = mc.player.getUniqueID();
            }
        } catch (Throwable error) {
            failure = error;
            FMLLog.log.error("R80 machine reload: " + phase, error);
            if (profile == null) phase = Phase.DONE; // Never stop an unowned game.
            else if (phase != Phase.STOP) stop(mc);
            else if (server == null || server.isServerStopped()) finish(mc);
        }
    }

    @SubscribeEvent public static void worldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || owner == null || event.world.isRemote || event.world != server.getWorld(0)
                || failure != null || measured) return;
        try {
            WorldServer world = (WorldServer) event.world;
            if (run == null) run = new Run(world, server.getPlayerList().getPlayerByUUID(owner));
            else measured = run.tick();
        } catch (Throwable error) {
            FMLLog.log.error("R80 native machine witness", error);
            failure = error;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void impact(ProjectileImpactEvent.Throwable event) {
        if (run == null || event.getThrowable().world != run.world || failure != null || measured) return;
        for (R80Consumers lane : run.consumers) lane.impact(event);
    }

    @SubscribeEvent public static void saved(WorldEvent.Save event) {
        if (stopArmed && server != null && event.getWorld() == server.getWorld(0)) saves++;
    }

    private static void stop(Minecraft mc) {
        phase = Phase.STOP;
        if (server == null) server = mc.getIntegratedServer();
        if (server == null) { finish(mc); return; }
        mc.displayGuiScreen(null);
        server.addScheduledTask(() -> { stopArmed = true; server.initiateShutdown(); });
    }

    private static void finish(Minecraft mc) {
        phase = Phase.DONE;
        try {
            boolean complete = failure == null && measured && saves > 0;
            TRACE.addProperty("status", complete ? "COMPLETE" : "FAIL");
            if (!complete) TRACE.addProperty("error", failure == null ? "missing stop/save witness" : failure.toString());
            Files.write(profile.resolve("r80-machine-reload-trace.json"), (new GsonBuilder().setPrettyPrinting().create().toJson(TRACE) + "\n")
                    .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (Exception error) { FMLLog.log.error("Could not preserve R80 evidence", error); }
        mc.shutdown();
    }

    private static Path checkedProfile(Minecraft mc) throws Exception {
        Path path = mc.mcDataDir.toPath().toRealPath();
        String expected = System.getProperty(KEY + "profile", "");
        require(!FMLLaunchHandler.isDeobfuscatedEnvironment() && RUN.matches("[0-9a-f]{32}") && !expected.isEmpty()
                && path.equals(Paths.get(expected).toRealPath()) && "client".equals(path.getFileName().toString())
                && "rb-active-instance".equals(path.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(path.resolve(MARKER)), StandardCharsets.US_ASCII)), "wrong R80 runtime lease");
        Path saved = path.resolve("saves").resolve(WORLD);
        require(Files.isRegularFile(saved.resolve("datapacks/00-r80-baseline.zip")) && !Files.exists(saved.resolve("level.dat")),
                "expected the staged lower pack in a fresh world");
        return path;
    }

    private static void checkMod(String id, String file, String version) throws Exception {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && (version == null || version.equals(mod.getVersion()))
                && mod.getSource().toPath().toRealPath().equals(profile.resolve("mods").resolve(file).toRealPath()), "wrong loaded mod: " + id);
    }

    private static ResourceLocation id(String lane, String which) { return new ResourceLocation("rb_r80", lane + "/" + which); }

    private static final class Snapshot {
        final Object[] refs = {SolidificationRecipes.current(), HoneyGeneratorRecipes.current(), BreederRecipes.active(),
                FlowHiveRecipes.all(), HiveRecipes.current(), MutationRecipes.all()};
        final JsonObject ids = new JsonObject();
        Snapshot(boolean maskedPresent) {
            for (String lane : LANES) {
                boolean a = contains(lane, id(lane, "selected")), b = contains(lane, id(lane, "masked"));
                ids.add(lane, tuple(a, b));
                require(a && b == maskedPresent, "incorrect published IDs for " + lane + ": " + ids.get(lane));
            }
            require(MutationRecipes.get(id("mutation", "zzz_invalid")) == null, "invalid canary became live");
        }
        private static boolean contains(String lane, ResourceLocation id) {
            switch (lane) {
                case "solidification": return SolidificationRecipes.current().ids().contains(id);
                case "generation": return HoneyGeneratorRecipes.current().ids().contains(id);
                case "breeding": return BreederRecipes.active().all().stream().anyMatch(rule -> rule.id.equals(id));
                case "flow": return FlowHiveRecipes.all().stream().anyMatch(rule -> rule.id.equals(id));
                case "hive": return HiveRecipes.current().ids().contains(id);
                case "mutation": return MutationRecipes.all().containsKey(id);
                default: throw new IllegalArgumentException(lane);
            }
        }
        JsonArray same(Snapshot before, boolean expected) {
            JsonArray result = new JsonArray();
            for (int i = 0; i < refs.length; i++) {
                boolean same = refs[i] == before.refs[i];
                result.add(same);
                require(same == expected, "wrong publication/retention for " + LANES[i]);
            }
            return result;
        }
    }

    private static final class Run {
        final WorldServer world;
        final EntityPlayerMP player;
        final BlockPos anchor;
        final Path packs;
        final ItemStack[] pollen = new ItemStack[CASES.length];
        R80Consumers[] consumers;
        Snapshot snapshot;
        int stage;
        long start, last;

        Run(WorldServer world, EntityPlayerMP player) {
            this.world = world;
            this.player = player;
            require(player != null && player.world == world && world.isCallingFromMinecraftThread() && world.getSeed() == SEED,
                    "missing native world or server player");
            world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
            world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
            world.getWorldInfo().setRaining(false);
            world.setRainStrength(0F);
            world.setWorldTime(6000);
            anchor = new BlockPos(player.posX, 72, player.posZ);
            packs = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks");
            require(Files.isRegularFile(packs.resolve("00-r80-baseline.zip")), "baseline pack was not in the active save");
            snapshot = new Snapshot(true);
            for (int i = 0; i < CASES.length; i++) {
                MutationRecipes.Recipe recipe = MutationRecipes.get(id("mutation", CASES[i]));
                require(recipe != null && recipe.active(), "missing starting pollen recipe " + CASES[i]);
                pollen[i] = ItemPollen.create(recipe);
            }
            start();
        }

        boolean tick() throws Exception {
            long now = world.getTotalWorldTime();
            require(now == last + 1 && player.world == world, "non-consecutive server ticks or player moved worlds");
            last = now;
            if (now - start < WINDOW) return false;
            JsonObject row = new JsonObject();
            row.addProperty("name", STAGES[stage]);
            row.addProperty("start_tick", start);
            row.addProperty("end_tick", now);
            row.add("ids", snapshot.ids);
            for (int i = 0; i < CASES.length; i++) row.add(CASES[i], consumers[i].measure());
            WITNESSES.add(row);
            if (stage == STAGES.length - 1) return true;
            stage++;
            reload(stage == 1);
            start();
            return false;
        }

        private void start() {
            start = last = world.getTotalWorldTime();
            consumers = new R80Consumers[CASES.length];
            for (int i = 0; i < CASES.length; i++) {
                consumers[i] = new R80Consumers(world, anchor.add(0, 10 * stage, i == 0 ? -5 : 5), i == 1, pollen[i]);
            }
        }

        private void reload(boolean accepted) throws Exception {
            String file = accepted ? "10-r80-conditional.zip" : "20-r80-invalid.zip";
            try (InputStream in = R80Probe.class.getResourceAsStream(file)) {
                require(in != null, "missing frozen fixture " + file);
                Files.copy(in, packs.resolve(file));  // A new file, never replace a prior pack.
            }
            LootTable before = world.getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON);
            ReloadSender sender = new ReloadSender(world, server);
            int count = server.getCommandManager().executeCommand(sender, "/reload");
            boolean refreshed = before != world.getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON);
            require(refreshed == accepted, "wrong native vanilla reload result: " + sender.diagnostic);
            require(accepted ? count == 1 && sender.diagnostic.isEmpty()
                    : sender.diagnostic.contains("rb_r80:mutation/zzz_invalid")
                      && sender.diagnostic.contains("Unsupported condition rb_r80:unsupported_test_condition"),
                    "wrong native condition diagnostic: " + sender.diagnostic);
            Snapshot candidate = new Snapshot(false);
            JsonObject row = new JsonObject();
            row.addProperty("name", accepted ? "accepted" : "rejected");
            row.addProperty("tick", world.getTotalWorldTime());
            row.addProperty("command_count", count);
            row.addProperty("vanilla_loot_refreshed", refreshed);
            row.addProperty("diagnostic", sender.diagnostic);
            row.add("same_refs", candidate.same(snapshot, !accepted));
            RELOADS.add(row);
            snapshot = candidate;
        }
    }

    /** Stock command dispatcher owns execution; sender only records production's response. */
    private static final class ReloadSender implements ICommandSender {
        final WorldServer world;
        final MinecraftServer server;
        String diagnostic = "";
        ReloadSender(WorldServer world, MinecraftServer server) { this.world = world; this.server = server; }
        @Override public String getName() { return "R80RecipeWitness"; }
        @Override public boolean canUseCommand(int level, String command) { return server.canUseCommand(level, command); }
        @Override public World getEntityWorld() { return world; }
        @Override public MinecraftServer getServer() { return server; }
        @Override public void sendMessage(ITextComponent message) {
            String text = message.getUnformattedText();
            if (text.startsWith("Resourceful Bees kept the previous server resources: ")) diagnostic = text;
            server.sendMessage(message);
        }
    }

    static void require(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException("R80: " + detail);
    }
}
