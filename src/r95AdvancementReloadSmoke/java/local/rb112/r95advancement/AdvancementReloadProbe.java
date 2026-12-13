package local.rb112.r95advancement;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.CriterionProgress;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.multiplayer.ClientAdvancementManager;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.ContainerPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketRecipeBook;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.stats.RecipeBook;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.storage.loot.LootTableList;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;

@Mod(modid = AdvancementReloadProbe.MOD, name = "RB Advancement Reload Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = AdvancementReloadProbe.MOD, value = Side.CLIENT)
public final class AdvancementReloadProbe {
    static final String MOD = "rbr95advancementreloadsmoke";
    private static final String KEY = "rb.r95AdvancementReload.", WORLD = "rb112-r95-advancement-reload";
    private static final String TRACE = "r95-advancement-reload-trace.json";
    private static final String EMPTY_PACK = "10-r95-adv-empty.zip", REPLACE_PACK = "20-r95-adv-replace.zip";
    private static final ResourceLocation[] TAGS = ids("c:honeycombs", "resourcefulbees:beehives");
    private static final ResourceLocation[] REMOVED = ids("farmers_future_delight:honeycomb", "resourcefulbees:nest/oak/1");
    private static final ResourceLocation[] MATCH = ids("resourcefulbees:coal_honeycomb", "farmers_future_delight:bee_nest");
    private static final ResourceLocation OTHER = id("minecraft:feather");
    private static final ResourceLocation[] ADV = ids("resourcefulbees:resourcefulbees/honeycomb",
            "resourcefulbees:resourcefulbees/obtain_bee_nest", "resourcefulbees:recipes/misc/honey_pot",
            "resourcefulbees:recipes/tools/honey_dipper");
    private static final String[] CRITERIA = {"has_honeycomb", "has_nest", "has_honeycomb", "has_honeycomb"};
    private static final ResourceLocation[] BOOK = ids("resourcefulbees:honey_pot", "resourcefulbees:honey_dipper");
    private static final int QUIET_SERVER_TICKS = 20, SETTLED_CLIENT_TICKS = 8;
    private enum Phase { BASELINE, EMPTY_RELOAD, EMPTY_PICKUPS, REPLACE_RELOAD, REMOVED, UNRELATED, COMB, NEST }
    private static volatile Run run;
    private static boolean attempted;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean(KEY + "enabled") || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (!attempted && mc.currentScreen instanceof GuiMainMenu) {
                attempted = true;
                run = new Run(mc);
                mc.gameSettings.pauseOnLostFocus = false;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(95011202L, GameType.SURVIVAL, false, false, WorldType.FLAT));
            } else if (run != null) run.tick();
        } catch (Exception | AssertionError failure) {
            FMLLog.log.error("R95 advancement reload probe failed", failure);
            if (run != null) run.fail(failure);
        }
    }

    @SubscribeEvent public static void serverTick(TickEvent.ServerTickEvent event) {
        Run r = run;
        if (r == null || r.stopping || r.serverFailure != null || r.trial == null || event.phase != TickEvent.Phase.END) return;
        try {
            r.trial.tick();
        } catch (Exception | AssertionError failure) {
            r.serverFailure = failure;
        }
    }

    @SubscribeEvent public static void picked(PlayerEvent.ItemPickupEvent event) {
        Run r = run;
        if (event.player.world.isRemote || r == null || r.stopping || r.trial == null || r.trial.player != event.player) return;
        for (Drop witness : r.trial.drops) {
            if (witness.entity != event.getOriginalEntity()) continue;
            ItemStack picked = event.getStack();
            if (witness.tick >= 0 || picked.getCount() != 1 || !witness.id.equals(picked.getItem().getRegistryName()))
                r.serverFailure = new IllegalStateException("Incorrect native pickup: " + witness.id);
            witness.tick = r.trial.world.getTotalWorldTime();
            return;
        }
    }

    private static final class Run {
        final Minecraft mc;
        final Path profile;
        final String mode;
        final Phase[] phases;
        final IRecipe[] recipes = new IRecipe[BOOK.length];
        final PacketTap tap = new PacketTap();
        final Field clientProgress = ReflectionHelper.findField(ClientAdvancementManager.class, "advancementToProgress", "field_192803_d");
        final JsonObject trace = new JsonObject();
        final JsonArray rows = new JsonArray();
        long deadline = deadline(210);
        IntegratedServer server;
        NetworkManager connection;
        Future<?> tapReady, trialReady;
        Trial trial; // Assigned and read only on the server thread.
        volatile Throwable serverFailure;
        volatile Sample sample;
        volatile int accepted;
        volatile boolean stopping;
        int settled;
        boolean done;
        Throwable failure;

        Run(Minecraft mc) throws Exception {
            this.mc = mc;
            String nonce = System.getProperty(KEY + "run", "");
            mode = System.getProperty(KEY + "mode", "");
            if ("frozen".equals(mode)) phases = Phase.values();
            else if ("changed-slot".equals(mode)) phases = new Phase[]{Phase.BASELINE, Phase.EMPTY_RELOAD, Phase.EMPTY_PICKUPS,
                    Phase.REPLACE_RELOAD, Phase.UNRELATED, Phase.COMB, Phase.NEST};
            else if ("legacy-scan".equals(mode)) phases = new Phase[]{Phase.BASELINE, Phase.EMPTY_RELOAD, Phase.EMPTY_PICKUPS,
                    Phase.REPLACE_RELOAD, Phase.UNRELATED};
            else throw new IllegalStateException("Unknown mode: " + mode);
            Path canonical = Paths.get("D:/codex/2026-12-01/qi-wa/work/forge-validation/run/rb-active-instance/client");
            profile = mc.mcDataDir.toPath().toRealPath();
            Path marker = profile.resolve(".rb-r95-advancement-reload");
            require(profile.equals(canonical) && profile.equals(Paths.get(System.getProperty(KEY + "profile", "")))
                            && nonce.matches("[0-9a-f]{32}") && !FMLLaunchHandler.isDeobfuscatedEnvironment()
                            && marker.toRealPath().equals(marker) && Files.size(marker) == 33
                            && (nonce + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII))
                            && Files.notExists(profile.resolve("saves").resolve(WORLD)) && Files.notExists(profile.resolve(TRACE)),
                    "Not a fresh, authorized stock client profile");
            ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
            require(ForgeVersion.getVersion().equals("14.23.5.2859") && ffd != null && "1.7.1".equals(ffd.getVersion())
                            && ffd.getSource().toPath().toRealPath().equals(profile.resolve("mods/farmers-future-delight-9983436.jar")),
                    "Expected Forge 2859 and the staged official FFD 1.7.1/9983436");
            for (int i = 0; i < BOOK.length; i++) {
                recipes[i] = ForgeRegistries.RECIPES.getValue(BOOK[i]);
                require(recipes[i] != null && BOOK[i].equals(recipes[i].getRegistryName()) && !recipes[i].isDynamic(), "Missing recipe " + BOOK[i]);
            }
            trace.addProperty("schema", "rb-r95-advancement-reload/v1");
            trace.addProperty("run", nonce);
            trace.addProperty("mode", mode);
            trace.addProperty("forge", ForgeVersion.getVersion());
            trace.addProperty("ffd", ffd.getVersion());
            trace.add("rows", rows);
        }

        void tick() throws Exception {
            if (done) return;
            require(System.nanoTime() < deadline, "Timeout at checkpoint " + accepted + (stopping ? " during shutdown" : ""));
            if (stopping) {
                if (server != null && !server.isServerStopped()) return;
                if (mc.world != null) mc.world.sendQuittingDisconnectingPacket();
                mc.loadWorld(null);
                finish();
                return;
            }
            if (serverFailure != null) throw new IllegalStateException("Server checkpoint " + accepted, serverFailure);
            if (tapReady == null) {
                if (mc.player == null || mc.world == null || mc.player.ticksExisted < 20 || mc.getConnection() == null) return;
                server = mc.getIntegratedServer();
                connection = mc.getConnection().getNetworkManager();
                require(server != null && connection.isLocalChannel(), "Not an integrated PLAY connection");
                tapReady = connection.channel().eventLoop().submit(() -> connection.channel().pipeline().addBefore("packet_handler", MOD, tap));
                trace.addProperty("transport", "integrated-local");
                trace.addProperty("player", mc.player.getUniqueID().toString());
            } else if (trialReady == null && tapReady.isDone()) {
                tapReady.get();
                require(bookMask(mc.player.getRecipeBook(), recipes) == 0 && clientMask() == 0, "Client was not initially locked");
                UUID owner = mc.player.getUniqueID();
                trialReady = server.callFromMainThread(() -> { trial = new Trial(this, owner); return null; });
            } else if (trialReady != null && trialReady.isDone()) {
                trialReady.get();
                require(mc.player != null && mc.getConnection() != null && mc.getConnection().getNetworkManager() == connection
                                && !mc.player.isCreative() && !mc.player.isSpectator() && mc.player.openContainer == mc.player.inventoryContainer,
                        "Client replaced the survival player, menu or PLAY connection");
                Sample s = sample;
                if (s == null || s.index != accepted) return;
                int gameplay = clientMask(), book = bookMask(mc.player.getRecipeBook(), recipes);
                int expectedGameplay = s.progress & 3, expectedBook = s.progress >> 2, expectedAdds = expectedBook == 0 ? 0 : 1;
                int pot = tap.adds.get(0), dipper = tap.adds.get(1), other = tap.other.get();
                require((gameplay & ~expectedGameplay) == 0 && (book & ~expectedBook) == 0
                                && pot <= expectedAdds && dipper <= expectedAdds && other == 0, "Unexpected client grant or recipe packet at " + phases[accepted]);
                // Native window-0 slot state fences pickup delivery; give the unchanged reload rows real client ticks too.
                boolean ready = gameplay == expectedGameplay && book == expectedBook && pot == expectedAdds && dipper == expectedAdds
                        && Arrays.equals(bag(mc.player.inventory), s.bag);
                settled = ready ? settled + 1 : 0;
                if (settled < SETTLED_CLIENT_TICKS) return;
                s.row.addProperty("client_gameplay", gameplay);
                s.row.addProperty("client_book", book);
                s.row.addProperty("pot_add", pot);
                s.row.addProperty("dipper_add", dipper);
                s.row.addProperty("other_book_packets", other);
                s.row.addProperty("settled_client_ticks", settled);
                rows.add(s.row);
                settled = 0;
                if (++accepted == phases.length) stop();
            }
        }

        @SuppressWarnings("unchecked") int clientMask() throws IllegalAccessException {
            ClientAdvancementManager manager = mc.getConnection().getAdvancementManager();
            Map<Advancement, AdvancementProgress> progress = (Map<Advancement, AdvancementProgress>) clientProgress.get(manager);
            int result = 0;
            for (int i = 0; i < 2; i++) {
                AdvancementProgress value = progress.get(manager.getAdvancementList().getAdvancement(ADV[i]));
                if (value != null && value.isDone()) result |= 1 << i;
            }
            return result;
        }

        void fail(Throwable thrown) {
            if (done) return;
            failure = thrown;
            if (stopping) finish(); else stop();
        }

        void stop() {
            stopping = true;
            deadline = deadline(35);
            if (server == null) server = mc.getIntegratedServer();
            if (mc.world != null) mc.displayGuiScreen(null);
            if (server != null) server.addScheduledTask(server::initiateShutdown);
        }

        void finish() {
            done = true;
            boolean detached = mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning()
                    && connection != null && !connection.isChannelOpen();
            trace.addProperty("detached", detached);
            trace.addProperty("status", failure != null || !detached || accepted != phases.length ? "FAIL"
                    : "legacy-scan".equals(mode) ? "LEGACY_SCAN_OBSERVED" : "COMPLETE");
            if (failure != null) trace.addProperty("error", failure.toString());
            try {
                require(profile.equals(profile.toRealPath()), "Profile redirected");
                Files.write(profile.resolve(TRACE), (trace + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            } catch (Exception error) {
                FMLLog.log.error("Could not write advancement reload trace", error);
            } finally {
                mc.shutdown();
            }
        }
    }

    /** Server thread only. The native menu/ticks/pickup own all advancement and recipe changes. */
    private static final class Trial {
        final Run r;
        final EntityPlayerMP player;
        final WorldServer world;
        final ContainerPlayer menu;
        final Path packs;
        final Method activeTags, containsTag, tagStacks;
        final List<Drop> drops = new ArrayList<>();
        int index = -1, tagStage, previousProgress, commandCount;
        long started;
        ItemStack[] before;
        Object publishedTags;

        Trial(Run r, UUID owner) throws Exception {
            this.r = r;
            player = r.server.getPlayerList().getPlayerByUUID(owner);
            require(player != null && r.server.getPlayerList().getPlayers().size() == 1 && player.inventory.isEmpty(), "Not a fresh single player");
            world = player.getServerWorld();
            require(player.inventoryContainer instanceof ContainerPlayer, "Not the vanilla player container");
            menu = (ContainerPlayer) player.inventoryContainer;
            verifyMenu();
            Path directory = world.getSaveHandler().getWorldDirectory().toPath().toRealPath();
            require(directory.equals(r.profile.resolve("saves").resolve(WORLD)), "Unexpected save directory");
            packs = directory.resolve("datapacks");
            Files.createDirectories(packs);
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            Class<?> tags = Class.forName("com.teamresourceful.resourcefulbees.data.RecipeItemTags");
            activeTags = tags.getDeclaredMethod("active");
            activeTags.setAccessible(true);
            containsTag = tags.getMethod("contains", ResourceLocation.class);
            tagStacks = tags.getMethod("displayStacks", ResourceLocation.class);
            publishedTags = activeTags.invoke(null);
            readTags(publishedTags);
        }

        void tick() throws Exception {
            if (index < r.accepted && r.accepted < r.phases.length) {
                index = r.accepted;
                begin(r.phases[index]);
                return;
            }
            if (index < 0 || (r.sample != null && r.sample.index == index)) return;
            long last = started;
            for (Drop drop : drops) {
                if (drop.tick < 0 || !drop.entity.isDead) return;
                last = Math.max(last, drop.tick);
            }
            long elapsed = world.getTotalWorldTime() - last;
            if (elapsed < QUIET_SERVER_TICKS) return;
            verifyMenu();
            require(activeTags.invoke(null) == publishedTags, "Unexpected tag publication outside /reload");
            Phase phase = r.phases[index];
            int expected = phase == Phase.NEST || (phase == Phase.UNRELATED && "legacy-scan".equals(r.mode)) ? 15 : phase == Phase.COMB ? 13 : 0;
            previousProgress = checkProgress(expected, phase.name());
            JsonObject row = new JsonObject();
            row.addProperty("phase", phase.name());
            row.addProperty("server_progress", previousProgress);
            row.addProperty("server_book", bookMask(player.getRecipeBook(), r.recipes));
            row.add("tag_sizes", readTags(publishedTags));
            row.addProperty("reload_count", commandCount);
            row.addProperty("settled_server_ticks", elapsed);
            row.add("pickups", observeSlots());
            r.sample = new Sample(index, previousProgress, bag(player.inventory), row);
        }

        void begin(Phase phase) throws Exception {
            verifyMenu();
            checkProgress(previousProgress, "before " + phase);
            before = new ItemStack[player.inventory.getSizeInventory()];
            for (int i = 0; i < before.length; i++) before[i] = player.inventory.getStackInSlot(i).copy();
            drops.clear();
            commandCount = 0;
            switch (phase) {
                case EMPTY_RELOAD: reload(EMPTY_PACK, 1); break;
                case REPLACE_RELOAD: reload(REPLACE_PACK, 2); break;
                case EMPTY_PICKUPS:
                    if (!"frozen".equals(r.mode)) { spawn(MATCH[0]); spawn(MATCH[1]); }
                    // Fall through: sample both removed baseline families under the explicit empty set as well.
                case REMOVED: spawn(REMOVED[0]); spawn(REMOVED[1]); break;
                case UNRELATED: spawn(OTHER); break;
                case COMB: spawn(MATCH[0]); break;
                case NEST: spawn(MATCH[1]); break;
                default: break;
            }
            started = world.getTotalWorldTime();
        }

        void verifyMenu() {
            require(player.interactionManager.getGameType() == GameType.SURVIVAL && player.openContainer == menu && menu.windowId == 0
                            && menu.craftMatrix.isEmpty() && menu.craftResult.isEmpty() && player.inventory.getItemStack().isEmpty(),
                    "Expected unchanged survival window 0, empty grid and empty cursor");
            for (int i = 0; i < menu.inventorySlots.size(); i++)
                require(ItemStack.areItemStacksEqual(menu.getSlot(i).getStack(), menu.inventoryItemStacks.get(i)), "Window 0 slot not warm: " + i);
        }

        int checkProgress(int expected, String at) {
            int result = 0;
            for (int i = 0; i < ADV.length; i++) {
                // Look up the live native definitions; /reload replaces the advancement manager's entries.
                Advancement advancement = world.getAdvancementManager().getAdvancement(ADV[i]);
                require(advancement != null, "Missing advancement " + ADV[i]);
                AdvancementProgress progress = player.getAdvancements().getProgress(advancement);
                CriterionProgress criterion = progress.getCriterionProgress(CRITERIA[i]);
                require(criterion != null && criterion.isObtained() == progress.isDone(), "Not completed by the inventory branch: " + ADV[i]);
                if (i >= 2) {
                    CriterionProgress alternate = progress.getCriterionProgress("has_the_recipe");
                    require(alternate != null && (progress.isDone() || !alternate.isObtained()), "Incorrect recipe branch: " + ADV[i]);
                }
                if (progress.isDone()) result |= 1 << i;
            }
            int book = bookMask(player.getRecipeBook(), r.recipes);
            require(result == expected && book == (expected >> 2), at + ": expected progress " + expected + ", saw " + result + "; book=" + book);
            return result;
        }

        void reload(String pack, int stage) throws Exception {
            require(packs.equals(packs.toRealPath()), "Pack directory redirected");
            try (InputStream input = AdvancementReloadProbe.class.getResourceAsStream("packs/" + pack)) {
                require(input != null, "Missing sidecar pack " + pack);
                Files.copy(input, packs.resolve(pack));
            }
            Object loot = world.getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON);
            commandCount = r.server.getCommandManager().executeCommand(r.server, "/reload");
            Object candidate = activeTags.invoke(null);
            require(commandCount == 1 && publishedTags != candidate
                            && loot != world.getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON),
                    "Native /reload did not apply both tag and vanilla data: " + pack);
            tagStage = stage;
            readTags(candidate);
            publishedTags = candidate;
        }

        JsonArray readTags(Object snapshot) throws Exception {
            JsonArray sizes = new JsonArray();
            for (int i = 0; i < TAGS.length; i++) {
                require((Boolean) containsTag.invoke(snapshot, TAGS[i]), "Empty cannot be missing: " + TAGS[i]);
                List<?> stacks = (List<?>) tagStacks.invoke(snapshot, TAGS[i]);
                Set<ResourceLocation> members = new HashSet<>();
                for (Object stack : stacks) members.add(((ItemStack) stack).getItem().getRegistryName());
                require(tagStage == 0 ? members.contains(REMOVED[i]) && members.contains(MATCH[i]) && !members.contains(OTHER)
                                : tagStage == 1 ? stacks.isEmpty() : stacks.size() == 1 && members.contains(MATCH[i]),
                        "Wrong live members of " + TAGS[i] + " after stage " + tagStage + ": " + members);
                sizes.add(stacks.size());
            }
            return sizes;
        }

        void spawn(ResourceLocation id) {
            Item item = ForgeRegistries.ITEMS.getValue(id);
            require(item != null && id.equals(item.getRegistryName()), "Missing registered item " + id);
            EntityItem entity = new EntityItem(world, player.posX, player.posY + 0.05, player.posZ, new ItemStack(item));
            entity.motionX = entity.motionY = entity.motionZ = 0;
            entity.setNoPickupDelay();
            drops.add(new Drop(id, entity));
            require(world.spawnEntity(entity), "Could not spawn " + id);
        }

        JsonArray observeSlots() {
            Set<ResourceLocation> incremented = new HashSet<>();
            for (int i = 0; i < before.length; i++) {
                ItemStack old = before[i], now = player.inventory.getStackInSlot(i);
                if (ItemStack.areItemStacksEqual(old, now)) continue;
                require(i < player.inventory.mainInventory.size() && !now.isEmpty() && now.getCount() == old.getCount() + 1
                                && (old.isEmpty() || ItemStack.areItemsEqual(old, now) && ItemStack.areItemStackTagsEqual(old, now))
                                && incremented.add(now.getItem().getRegistryName()), "Unexpected player slot delta at " + i);
            }
            JsonArray proof = new JsonArray();
            for (Drop drop : drops) {
                require(incremented.remove(drop.id), "Pickup not reflected in one unique real player slot: " + drop.id);
                JsonObject row = new JsonObject();
                row.addProperty("item", drop.id.toString());
                row.addProperty("entity", drop.entity.getUniqueID().toString());
                proof.add(row);
            }
            require(incremented.isEmpty(), "Inventory changed apart from the named pickups: " + incremented);
            return proof;
        }
    }

    private static final class Drop {
        final ResourceLocation id;
        final EntityItem entity;
        long tick = -1;
        Drop(ResourceLocation id, EntityItem entity) { this.id = id; this.entity = entity; }
    }

    private static final class Sample {
        final int index, progress;
        final String[] bag;
        final JsonObject row;
        Sample(int index, int progress, String[] bag, JsonObject row) {
            this.index = index; this.progress = progress; this.bag = bag; this.row = row;
        }
    }

    private static final class PacketTap extends ChannelInboundHandlerAdapter {
        final AtomicIntegerArray adds = new AtomicIntegerArray(BOOK.length);
        final AtomicInteger other = new AtomicInteger();
        @Override public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
            if (message instanceof SPacketRecipeBook) {
                SPacketRecipeBook packet = (SPacketRecipeBook) message;
                for (IRecipe recipe : packet.getRecipes()) for (int i = 0; i < BOOK.length; i++) {
                    if (!BOOK[i].equals(recipe.getRegistryName())) continue;
                    if (packet.getState() == SPacketRecipeBook.State.ADD) adds.incrementAndGet(i);
                    else other.incrementAndGet();
                }
            }
            super.channelRead(context, message);
        }
    }

    private static int bookMask(RecipeBook book, IRecipe[] recipes) {
        int result = 0;
        for (int i = 0; i < recipes.length; i++) if (book.isUnlocked(recipes[i])) result |= 1 << i;
        return result;
    }

    private static String[] bag(InventoryPlayer inventory) {
        String[] result = new String[inventory.getSizeInventory()];
        for (int i = 0; i < result.length; i++) {
            ItemStack stack = inventory.getStackInSlot(i);
            result[i] = stack.isEmpty() ? "" : stack.getItem().getRegistryName() + "@" + stack.getMetadata() + "x" + stack.getCount();
        }
        return result;
    }

    private static ResourceLocation id(String name) { return new ResourceLocation(name); }
    private static ResourceLocation[] ids(String... names) {
        return Arrays.stream(names).map(AdvancementReloadProbe::id).toArray(ResourceLocation[]::new);
    }
    private static long deadline(int seconds) { return System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds); }
    private static void require(boolean condition, String why) { if (!condition) throw new IllegalStateException(why); }
}
