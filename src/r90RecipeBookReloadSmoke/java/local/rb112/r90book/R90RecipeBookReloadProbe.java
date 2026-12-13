package local.rb112.r90book;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.minecraft.block.BlockWorkbench;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.gui.inventory.GuiCrafting;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.gui.recipebook.GhostRecipe;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.storage.loot.LootTableList;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** One disposable integrated world; the existing private host owns launch, lease and receipt. */
@Mod(modid = R90RecipeBookReloadProbe.MOD, name = "RB R90 Native Recipe Book Reload Probe", version = "1",
        clientSideOnly = true, dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
@Mod.EventBusSubscriber(modid = R90RecipeBookReloadProbe.MOD, value = Side.CLIENT)
public final class R90RecipeBookReloadProbe {
    static final String MOD = "rbr90recipebookreloadsmoke";
    private static final String KEY = "rb.r90RecipeBookReload.";
    private static final String WORLD = "rb112-r90-recipe-book-reload", TRACE = "r90-recipe-book-reload-trace.json";
    private static final long SEED = 90011202L;
    private static final String BASELINE = "00-r90-book-a.zip", REPLACE = "10-r90-book-b.zip",
            INVALID = "15-r90-book-invalid.zip", EMPTY = "20-r90-book-empty.zip";
    private static final ResourceLocation TARGET = new ResourceLocation(MOD, "tag_square"), TAG = new ResourceLocation("c:chains");
    private static final String INGREDIENT = "com.teamresourceful.resourcefulbees.data.CraftingItemTagIngredient";
    private enum Step { JOIN, OPEN, A_READY, A_MISS, A_GHOST, B_APPLIED, B_MISS, B_GHOST, B_HELD, REJECTED, EMPTIED, STOP, DONE }
    private static Run run;
    private static boolean attempted;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean(KEY + "enabled") || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (!attempted && mc.currentScreen instanceof GuiMainMenu) {
                attempted = true;
                run = new Run(mc);
                run.launch();
            } else if (run != null) run.tick();
        } catch (Exception | AssertionError error) {
            if (run == null) FMLLog.log.error("Refusing to start R90 book probe", error);
            else run.fail(error);
        }
    }

    @SubscribeEvent public static void drawn(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (run == null || run.ui == null || event.getGui() != run.ui.screen
                || run.step.ordinal() < Step.A_READY.ordinal() || run.step.ordinal() >= Step.STOP.ordinal()) return;
        try {
            run.frame();
        } catch (Exception | AssertionError error) {
            run.fail(error);
        }
    }

    @SubscribeEvent public static void reinitialized(GuiScreenEvent.InitGuiEvent.Post event) {
        if (run != null && run.ui != null && event.getGui() == run.ui.screen && run.step.ordinal() < Step.STOP.ordinal()) {
            run.fail(new IllegalStateException("native GUI reinitialized during observation"));
        }
    }

    private static final class Run {
        final Minecraft mc;
        final Path profile, packs;
        final boolean bench;
        final IRecipe recipe;
        final Field clientData = NativeBook.portField("data.BeeTraitRuntime", "clientData");
        final Field craftingTags = NativeBook.portField("data.WorldResourceView", "craftingTags");
        final Field resourceConnection = NativeBook.portField("proxy.ClientProxy", "worldResourceConnection");
        final JsonObject trace = new JsonObject();
        final JsonArray rows = new JsonArray(), reloads = new JsonArray();
        Step step = Step.JOIN;
        long deadline = deadline(200);
        IntegratedServer server;
        UUID owner;
        NetworkManager connection;
        NativeBook ui;
        Container serverWindow; // Used only on the integrated server thread.
        Object view;
        GhostRecipe.GhostIngredient heldGhost;
        int viewToken, tick, frame, heldRevision, commandFinishedAt;
        Future<JsonObject> task;
        Throwable error;
        boolean capturedApply, closing;

        Run(Minecraft mc) throws Exception {
            this.mc = mc;
            String nonce = System.getProperty(KEY + "run", ""), mode = System.getProperty(KEY + "mode", "");
            bench = "workbench".equals(mode);
            require(bench || "inventory".equals(mode), "specify workbench or inventory");
            profile = ownedProfile(mc, nonce);
            packs = profile.resolve("saves").resolve(WORLD).resolve("datapacks");
            require(packs.toRealPath().equals(packs) && packs.getParent().toRealPath().equals(packs.getParent()), "redirected pack/world");
            try (Stream<Path> entries = Files.list(packs.getParent()); Stream<Path> staged = Files.list(packs)) {
                require(entries.count() == 1 && staged.count() == 1 && Files.isRegularFile(packs.resolve(BASELINE))
                        && packs.resolve(BASELINE).toRealPath().equals(packs.resolve(BASELINE)), "not a fresh baseline world");
            }
            require("14.23.5.2859".equals(ForgeVersion.getVersion()) && "1.8.0_202".equals(System.getProperty("java.version"))
                    && "64".equals(System.getProperty("sun.arch.data.model")), "expected Forge 2859 / Java 8u202 x64");
            ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
            require(ffd != null && "1.7.1".equals(ffd.getVersion()) && ffd.getSource().toPath().toRealPath().equals(
                    profile.resolve("mods/farmers-future-delight-9983436.jar")), "expected the staged official FFD file");
            recipe = ForgeRegistries.RECIPES.getValue(TARGET);
            require(recipe != null && !recipe.isDynamic() && recipe.canFit(2, 2) && !recipe.canFit(1, 2) && !recipe.canFit(2, 1)
                    && recipe.getIngredients().size() == 4 && "minecraft:clock@0x1".equals(NativeBook.stack(recipe.getRecipeOutput())),
                    "missing or changed fixed 2x2 recipe");
            for (Ingredient ingredient : recipe.getIngredients()) require(INGREDIENT.equals(ingredient.getClass().getName()), "not an R90 tag slot");
            require(clientData.get(null) == null, "unexpected client view before login");
            JsonArray cold = members();
            require(!cold.toString().contains("minecraft:flint@") && !cold.toString().contains("minecraft:feather@"), "A/B already in client fallback");
            trace.add("cold_members", cold);
            trace.addProperty("schema", "rb-r90-recipe-book-reload/v1");
            trace.addProperty("run", nonce);
            trace.addProperty("mode", mode);
            trace.addProperty("recipe", recipe.getRegistryName().toString());
            trace.addProperty("world", WORLD);
            trace.addProperty("seed", SEED);
            trace.addProperty("forge", ForgeVersion.getVersion());
            trace.addProperty("ffd", ffd.getVersion());
            trace.add("rows", rows);
            trace.add("reloads", reloads);
        }

        void launch() {
            mc.gameSettings.pauseOnLostFocus = false;
            mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT));
        }

        void tick() throws Exception {
            if (step == Step.DONE) return;
            require(System.nanoTime() < deadline, "timed out at " + step);
            ++tick;
            if (step == Step.STOP) {
                if (!closing) {
                    closing = true;
                    if (mc.world != null) mc.displayGuiScreen(null);
                    if (server != null) server.addScheduledTask(server::initiateShutdown);
                }
                if (server != null && !server.isServerStopped()) return;
                if (mc.world != null) mc.world.sendQuittingDisconnectingPacket();
                mc.loadWorld(null);
                mc.displayGuiScreen(new GuiMainMenu());
                finish();
            } else if (step == Step.JOIN) {
                if (mc.player == null || mc.world == null || mc.player.ticksExisted < 20 || mc.getConnection() == null) return;
                server = mc.getIntegratedServer();
                connection = mc.getConnection().getNetworkManager();
                require(server != null && connection.isLocalChannel() && !mc.player.isCreative() && !mc.player.isSpectator(),
                        "not a real integrated survival login");
                view = installedView();
                if (view == null) return;
                require(!mc.player.getRecipeBook().isUnlocked(recipe), "target was already unlocked before server grant");
                checkView(view, Items.FLINT);
                viewToken = 1;
                owner = mc.player.getUniqueID();
                trace.addProperty("transport", connection.isLocalChannel() ? "integrated-local" : "other");
                trace.addProperty("player", owner.toString());
                task = server.callFromMainThread(() -> {
                    EntityPlayerMP player = player();
                    require(player.inventory.isEmpty() && !player.getRecipeBook().isUnlocked(recipe), "not a clean server player");
                    player.getServerWorld().getGameRules().setOrCreateGameRule("doMobSpawning", "false");
                    // Real RecipeBookServer grant, including the vanilla client notification. No client-side unlock.
                    player.unlockRecipes(Collections.singletonList(recipe));
                    require(player.getRecipeBook().isUnlocked(recipe), "native server grant did not unlock target");
                    putBag(player, Items.FLINT);
                    if (bench) {
                        BlockPos pos = new BlockPos(player).east();
                        require(player.getServerWorld().setBlockState(pos, Blocks.CRAFTING_TABLE.getDefaultState()), "table placement failed");
                        player.displayGui(new BlockWorkbench.InterfaceCraftingTable(player.getServerWorld(), pos));
                    }
                    serverWindow = player.openContainer;
                    NativeBook.grid(serverWindow, bench);
                    return null;
                });
                step = Step.OPEN;
            } else if (step == Step.OPEN) {
                if (!taskDone() || !mc.player.getRecipeBook().isUnlocked(recipe) || !NativeBook.hasOnly(mc.player, Items.FLINT)) return;
                if (bench && !(mc.currentScreen instanceof GuiCrafting)) return; // Native OpenWindow, not a locally forged table.
                if (!bench) mc.displayGuiScreen(new GuiInventory(mc.player));
                ui = new NativeBook(mc, (GuiContainer) mc.currentScreen, recipe, bench);
                step = Step.A_READY;
            } else {
                require(mc.getConnection() != null && mc.getConnection().getNetworkManager() == connection
                        && connection.isChannelOpen() && owner.equals(mc.player.getUniqueID())
                        && ForgeRegistries.RECIPES.getValue(TARGET) == recipe, "changed player, connection or recipe identity");
                ui.stillOpen(mc);
            }
        }

        /** Called only after a real render of this exact screen; an empty-ingredient draw crash cannot count. */
        void frame() throws Exception {
            ++frame;
            ui.stillOpen(mc);
            Object current = installedView();
            require(current != null, "client view disconnected");
            if (step == Step.B_APPLIED || step == Step.EMPTIED) {
                holdBag(Items.FEATHER);
                if (!capturedApply && current != view) {
                    boolean replacement = step == Step.B_APPLIED;
                    checkView(current, replacement ? Items.FEATHER : null);
                    view = current;
                    ++viewToken;
                    // Capture the very first drawn frame on the new view, even if the server command
                    // is still returning. Do not proceed until both the frame and command are verified.
                    sample(replacement ? "b_applied" : "empty_applied", replacement, null);
                    capturedApply = true;
                } else if (!capturedApply) holdGhost();
                require(current == view, "more than one view installed for a reload");
                if (!taskDone() || !capturedApply) return;
            } else {
                require(current == view, "unsolicited view change");
                if (step == Step.REJECTED) {
                    holdBag(Items.FEATHER);
                    holdGhost();
                }
                if (!taskDone()) return;
            }
            switch (step) {
                case A_READY:
                    if (!bagReady(Items.FLINT)) return;
                    sample("a_ready", true, null);
                    changeBag(Items.FEATHER);
                    step = Step.A_MISS;
                    break;
                case A_MISS:
                case B_MISS:
                    if (!bagReady(step == Step.A_MISS ? Items.FEATHER : Items.FLINT)) return;
                    ui.requestGhost(mc);
                    step = step == Step.A_MISS ? Step.A_GHOST : Step.B_GHOST;
                    break;
                case A_GHOST:
                    if (!bagReady(Items.FEATHER) || ui.ghost.getRecipe() == null) return;
                    sample("a_ghost", false, Items.FLINT);
                    reload(REPLACE, Items.FEATHER, Items.FEATHER, true);
                    step = Step.B_APPLIED;
                    break;
                case B_APPLIED:
                    changeBag(Items.FLINT);
                    step = Step.B_MISS;
                    break;
                case B_GHOST:
                    if (!bagReady(Items.FLINT) || ui.ghost.getRecipe() == null) return;
                    sample("b_a_only_ghost", false, Items.FEATHER);
                    heldGhost = ui.ghost.get(1);
                    changeBag(Items.FEATHER);
                    step = Step.B_HELD;
                    break;
                case B_HELD:
                    if (!bagReady(Items.FEATHER)) return;
                    holdGhost();
                    sample("b_held_ghost", true, Items.FEATHER);
                    reload(INVALID, Items.FEATHER, Items.FEATHER, false);
                    step = Step.REJECTED;
                    break;
                case REJECTED:
                    if (tick - commandFinishedAt < 40) return;
                    sample("b_retained", true, Items.FEATHER);
                    reload(EMPTY, Items.FEATHER, null, true);
                    step = Step.EMPTIED;
                    break;
                case EMPTIED:
                    stop();
                    break;
                default: throw new IllegalStateException("unexpected frame at " + step);
            }
        }

        void sample(String name, boolean craftable, Item ghostItem) throws Exception {
            JsonObject row = ui.observe();
            row.addProperty("name", name);
            row.addProperty("view", viewToken);
            row.addProperty("frame", frame);
            row.addProperty("tick", tick);
            row.addProperty("inventory_revision", mc.player.inventory.getTimesChanged());
            row.addProperty("inventory", NativeBook.stack(mc.player.inventory.getStackInSlot(0)));
            row.addProperty("window", ui.window);
            row.addProperty("grid", ui.size);
            row.addProperty("unlocked", mc.player.getRecipeBook().isUnlocked(recipe));
            row.addProperty("visible", ui.book.isVisible());
            row.addProperty("filtering", mc.player.getRecipeBook().isFilteringCraftable());
            row.add("members", members());
            rows.add(row); // Keep the native row even if assertions below fail.
            JsonArray icons = new JsonArray();
            if (ghostItem != null) {
                icons.add(NativeBook.stack(recipe.getRecipeOutput()));
                for (int i = 0; i < 4; i++) icons.add(NativeBook.stack(new ItemStack(ghostItem)));
            }
            require(row.get("craftable").getAsBoolean() == craftable && row.get("listed").getAsBoolean() == craftable
                    && row.get("ghost_recipe").equals(ghostItem == null ? JsonNull.INSTANCE : trace.get("recipe"))
                    && icons.equals(row.get("ghost_icons")), "native book/ghost mismatch at " + name);
        }

        void reload(String pack, Item held, Item expected, boolean accepted) {
            heldRevision = mc.player.inventory.getTimesChanged();
            capturedApply = false;
            heldGhost = ui.ghost.get(1);
            final int window = ui.window;
            task = server.callFromMainThread(() -> {
                EntityPlayerMP player = player();
                require(player.openContainer == serverWindow && serverWindow.windowId == window
                        && NativeBook.emptyGrid(serverWindow, bench) && NativeBook.hasOnly(player, held)
                        && player.getRecipeBook().isUnlocked(recipe), "server preparation changed before /reload");
                require(packs.toRealPath().equals(packs), "pack directory redirected");
                if (EMPTY.equals(pack)) Files.delete(packs.resolve(INVALID)); // Only the negative pack this run put here.
                try (InputStream input = R90RecipeBookReloadProbe.class.getResourceAsStream("packs/" + pack)) {
                    require(input != null, "missing embedded pack " + pack);
                    Files.copy(input, packs.resolve(pack));
                }
                // Same native command entry as the R89/R90 reload lane; no RB publish, decode, or resend calls.
                Object loot = server.getWorld(0).getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON);
                int count = server.getCommandManager().executeCommand(server, "/reload");
                boolean refreshed = loot != server.getWorld(0).getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON);
                JsonArray live = members();
                require(refreshed == accepted && (!accepted || count == 1) && live.equals(expectedMembers(expected)),
                        "incorrect native reload outcome for " + pack + ": " + count + ", " + refreshed + ", " + live);
                JsonObject row = new JsonObject();
                row.addProperty("pack", pack);
                row.addProperty("command_count", count);
                row.addProperty("vanilla_loot_refreshed", refreshed);
                row.add("server_members", live);
                return row;
            });
        }

        boolean taskDone() throws Exception {
            if (task == null) return true;
            if (!task.isDone()) return false;
            JsonObject result = task.get();
            task = null;
            if (result != null) {
                reloads.add(result);
                commandFinishedAt = tick;
            }
            return true;
        }

        void changeBag(Item item) {
            task = server.callFromMainThread(() -> { putBag(player(), item); return null; });
        }

        boolean bagReady(Item item) throws IllegalAccessException {
            return NativeBook.hasOnly(mc.player, item) && ui.inventorySettled(mc);
        }

        void holdBag(Item item) throws IllegalAccessException {
            require(bagReady(item) && mc.player.inventory.getTimesChanged() == heldRevision, "inventory dirtied during reload");
        }

        void holdGhost() {
            require(ui.ghost.getRecipe() == recipe && ui.ghost.size() == 5 && ui.ghost.get(1) == heldGhost,
                    "previous ghost removed or rebuilt before a successful apply");
        }

        EntityPlayerMP player() {
            EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(owner);
            require(player != null && !player.isCreative() && !player.isSpectator(), "integrated survival player missing");
            return player;
        }

        Object installedView() throws IllegalAccessException {
            return resourceConnection.get(null) == connection ? clientData.get(null) : null;
        }

        void checkView(Object snapshot, Item expected) throws ReflectiveOperationException {
            Object tags = craftingTags.get(snapshot);
            require(tags != null && Boolean.TRUE.equals(tags.getClass().getMethod("contains", ResourceLocation.class).invoke(tags, TAG)),
                    "current PLAY view has no c:chains key (empty is not missing)");
            require(members().equals(expectedMembers(expected)), "unexpected client tag ingredient matches");
        }

        JsonArray members() {
            JsonArray common = null;
            for (Ingredient ingredient : recipe.getIngredients()) {
                JsonArray slot = new JsonArray();
                for (ItemStack stack : ingredient.getMatchingStacks()) slot.add(NativeBook.stack(stack));
                require(common == null || common.equals(slot), "four R90 tag slots disagree");
                common = slot;
            }
            return common;
        }

        void fail(Throwable failure) {
            FMLLog.log.error("R90 native book " + step, failure);
            error = failure;
            if (step == Step.STOP) finish();
            else stop();
        }

        void stop() {
            step = Step.STOP;
            deadline = deadline(35);
            if (server == null) server = mc.getIntegratedServer();
        }

        void finish() {
            step = Step.DONE;
            boolean detached = mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning()
                    && connection != null && !connection.isChannelOpen();
            trace.addProperty("detached", detached);
            trace.addProperty("status", error == null && detached && rows.size() == 7 ? "COMPLETE" : "FAIL");
            if (error != null) trace.addProperty("error", error.toString());
            try {
                require(profile.equals(profile.toRealPath()), "profile redirected before trace");
                Files.write(profile.resolve(TRACE), (new GsonBuilder().serializeNulls().create().toJson(trace) + "\n")
                        .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            } catch (IOException | RuntimeException failure) {
                FMLLog.log.error("Could not write R90 book probe trace", failure);
            }
            mc.shutdown();
        }
    }

    private static Path ownedProfile(Minecraft mc, String nonce) throws IOException {
        Path actual = mc.mcDataDir.toPath().toRealPath();
        Path declared = Paths.get(System.getProperty(KEY + "profile", ""));
        Path canonical = Paths.get("D:/codex/2026-12-01/qi-wa/work/forge-validation/run/rb-active-instance/client");
        require(!FMLLaunchHandler.isDeobfuscatedEnvironment() && declared.equals(canonical) && actual.equals(canonical)
                && nonce.matches("[0-9a-f]{32}"), "not the authorized stock profile");
        Path marker = actual.resolve(".rb-r90-recipe-book-reload");
        require(marker.toRealPath().equals(marker) && Files.size(marker) == 33
                && (nonce + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII))
                && !Files.exists(actual.resolve(TRACE), java.nio.file.LinkOption.NOFOLLOW_LINKS), "missing lease or old trace");
        return actual;
    }

    private static void putBag(EntityPlayerMP player, Item item) {
        player.inventory.setInventorySlotContents(0, new ItemStack(item, 4));
        player.inventory.markDirty();
    }

    private static JsonArray expectedMembers(Item expected) {
        JsonArray value = new JsonArray();
        if (expected != null) value.add(NativeBook.stack(new ItemStack(expected)));
        return value;
    }

    private static long deadline(int secs) { return System.nanoTime() + TimeUnit.SECONDS.toNanos(secs); }

    static void require(boolean condition, String why) {
        if (!condition) throw new IllegalStateException(why);
    }
}
