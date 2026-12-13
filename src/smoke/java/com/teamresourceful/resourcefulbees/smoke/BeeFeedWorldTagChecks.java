package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.beepedia.BeepediaContent;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.network.FMLNetworkEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

/** Opt-in, world-local item tag exercise. Never installs a tag into config or the mod JAR. */
public final class BeeFeedWorldTagChecks {
    static final String MODE = "resourcefulbees.smoke.beeFeedWorldTags";
    private static final String PACKED = "BeeFeedWorldTags-Packed", CLEAN = "BeeFeedWorldTags-Clean";
    private static final String LOWER = "10-feed-lower.zip", UPPER = "20-feed-replace.zip";
    private static final String BARRIER = "[bee feed world tags] world packet barrier ";
    private static final ResourceLocation CUSTOM = PortContent.id("beepedia_world_feed_bee");
    private static final ResourceLocation SKELETON = PortContent.id("skeleton_bee");
    private static final String NONE = "<no tooltip>", DANDELION = "minecraft:yellow_flower@0", POPPY = "minecraft:red_flower@0",
            ORCHID = "minecraft:red_flower@1", TULIP = "minecraft:red_flower@5", SUNFLOWER = "minecraft:double_plant@0",
            APPLE = "minecraft:apple@0", NUGGET = "minecraft:gold_nugget@0", CLAY = "minecraft:clay_ball@0";
    private static final Set<String> LOWER_FOOD = set(ORCHID, APPLE), UPPER_FOOD = set(TULIP, NUGGET);
    private static final Set<String> DEFAULT_FLOWERS = set(DANDELION, POPPY, ORCHID, TULIP, SUNFLOWER);
    private static final Set<String> REPLACED_FLOWERS = set(CLAY, SUNFLOWER);

    private enum Round { LOGIN, REPLACE, WITHDRAW, REAPPLY, CLEAN_LOGIN }

    // The server publishes a round after checking both bees. Only the client acknowledges it,
    // after it has received the channel barrier and rendered all the round's tooltips.
    private volatile Round published, acknowledged;
    private final Queue<String> mismatches = new ConcurrentLinkedQueue<>();
    private Path profile, packs;
    private long deadline;
    private EntityResourcefulBee customBee, skeletonBee; // Server thread, retained across each reload.
    private String barrier; // Client thread (vanilla chat packet handler).
    private BeepediaBookChecks.BreedingFoodPage book;
    private final Deque<Hover> hovers = new ArrayDeque<>();
    private MinecraftServer leaving;
    private Future<?> shutdown;
    private volatile NetworkManager leavingConnection;
    private volatile boolean disconnected;

    void launch(Minecraft client) throws IOException {
        Path root = client.mcDataDir.toPath().toRealPath();
        require(root.equals(Paths.get("").toRealPath()) && Files.isRegularFile(root.resolve("fixture-input/" + LOWER))
                && Files.isRegularFile(root.resolve("fixture-input/" + UPPER)), "stage a fresh private profile with the world-feed release runner");
        Path saves = root.resolve("saves");
        require(!Files.exists(saves.resolve(PACKED)) && !Files.exists(saves.resolve(CLEAN)), "refusing to use an existing save");
        Files.createDirectories(saves);
        Path packedSave = Files.createDirectory(saves.resolve(PACKED));
        profile = root;
        deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(4);
        packs = Files.createDirectory(packedSave.resolve("datapacks"));
        install(LOWER); // Must be available at world start, not just after the first /reload.
        launchWorld(client, PACKED);
    }

    private static void launchWorld(Minecraft client, String name) {
        client.launchIntegratedServer(name, name,
                new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT).enableCommands());
    }

    void tick(WorldServer world, EntityPlayerMP player) throws IOException {
        Path save = world.getSaveHandler().getWorldDirectory().toPath().toRealPath();
        boolean clean = save.equals(profile.resolve("saves").resolve(CLEAN));
        require(clean || save.equals(packs.getParent()), "unexpected smoke save " + save);
        Round next;
        if (published == null || (clean && published == Round.REAPPLY)) {
            customBee = spawn(world, player, CUSTOM, 2);
            skeletonBee = spawn(world, player, SKELETON, 4);
            BeepediaBookChecks.give(player, BeepediaContent.CREATIVE);
            next = clean ? Round.CLEAN_LOGIN : Round.LOGIN;
        } else {
            if (published != acknowledged) return;
            switch (published) {
                case LOGIN:
                    install(UPPER);
                    next = Round.REPLACE;
                    break;
                case REPLACE:
                    Files.delete(packs.resolve(UPPER));
                    Files.delete(packs.resolve(LOWER));
                    next = Round.WITHDRAW;
                    break;
                case WITHDRAW:
                    install(UPPER);
                    next = Round.REAPPLY;
                    break;
                default: return;
            }
            require(world.getMinecraftServer().getCommandManager().executeCommand(player, "/reload") == 1,
                    "world pack /reload was not accepted for " + next);
        }
        require(world.getEntityByID(customBee.getEntityId()) == customBee && world.getEntityByID(skeletonBee.getEntityId()) == skeletonBee,
                "the probes must remain live, registered world entities during the reloads");
        boolean overridden = next == Round.REPLACE || next == Round.REAPPLY;
        checkEntity(next, "custom", customBee, next == Round.LOGIN ? LOWER_FOOD : overridden ? UPPER_FOOD : set());
        checkEntity(next, "skeleton", skeletonBee, overridden ? REPLACED_FLOWERS : DEFAULT_FLOWERS);
        if (next == Round.LOGIN) checkNativeFungi(world, player);
        published = next;
        // Ordered behind the login or reload resource packet on this same player connection.
        player.sendMessage(new TextComponentString(BARRIER + next.name()));
    }

    private static EntityResourcefulBee spawn(WorldServer world, EntityPlayerMP player, ResourceLocation id, int dx) {
        Entity entity = EntityList.createEntityByIDFromName(id, world);
        require(entity instanceof EntityResourcefulBee && id.equals(EntityList.getKey(entity)), "missing registered bee " + id);
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        bee.setPosition(player.posX + dx, player.posY + .25, player.posZ);
        bee.setNoAI(true);
        bee.setNoGravity(true);
        require(world.spawnEntity(bee), "could not spawn " + id);
        return bee;
    }

    private void checkEntity(Round round, String bee, EntityResourcefulBee entity, Set<String> expected) {
        // Construct actual legacy stacks independently of the production tag/alias resolver.
        Set<String> accepted = Arrays.asList(new ItemStack(Blocks.YELLOW_FLOWER), new ItemStack(Blocks.RED_FLOWER, 1, 0),
                new ItemStack(Blocks.RED_FLOWER, 1, 1), new ItemStack(Blocks.RED_FLOWER, 1, 5),
                new ItemStack(Blocks.DOUBLE_PLANT, 1, 0), new ItemStack(Items.APPLE), new ItemStack(Items.GOLD_NUGGET),
                new ItemStack(Items.CLAY_BALL)).stream().filter(entity::isBreedingItem)
                .map(BeeFeedWorldTagChecks::key).collect(Collectors.toCollection(LinkedHashSet::new));
        compare(round + " server " + bee, expected, accepted, set(), true);
    }

    private void checkNativeFungi(WorldServer world, EntityPlayerMP player) {
        ItemStack crimson = nativeFungus("crimson_fungus"), warped = nativeFungus("warped_fungus");
        for (ItemStack own : Arrays.asList(crimson, warped)) {
            String species = own.getItem().getRegistryName().getResourcePath() + "_bee";
            EntityResourcefulBee bee = spawn(world, player, PortContent.id(species), 6);
            try {
                Set<String> accepted = Arrays.asList(crimson, warped).stream().filter(bee::isBreedingItem)
                        .map(BeeFeedWorldTagChecks::key).collect(Collectors.toCollection(LinkedHashSet::new));
                compare("LOGIN server " + species, set(key(own)), accepted, set(), true);
            } finally { bee.setDead(); }
        }
    }

    private static ItemStack nativeFungus(String path) {
        ResourceLocation id = new ResourceLocation("farmers_future_delight", path);
        Item item = ForgeRegistries.ITEMS.getValue(id);
        require(item != null && item != Items.AIR && id.equals(item.getRegistryName()), "missing actual FFD item " + id);
        return new ItemStack(item);
    }

    @SubscribeEvent public void chat(ClientChatReceivedEvent event) {
        String text = event.getMessage().getUnformattedText();
        if (text.startsWith(BARRIER)) {
            barrier = text.substring(BARRIER.length());
            event.setCanceled(true);
        }
    }

    @SubscribeEvent public void disconnected(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        if (event.getManager() == leavingConnection) disconnected = true;
    }

    boolean observe(Minecraft client) throws Exception {
        if (profile == null) return false;
        require(System.nanoTime() - deadline < 0, "world-feed smoke timed out: published=" + published + ", acknowledged="
                + acknowledged + ", barrier=" + barrier + ", tooltip=" + (hovers.isEmpty() ? "none" : hovers.peek().name)
                + ", leaving=" + (leaving != null) + ", disconnected=" + disconnected);
        if (leaving != null) return finishLeaving(client);
        Round round = published;
        if (round == null || round == acknowledged || !round.name().equals(barrier) || client.player == null) return false;
        if (book == null) {
            book = BeepediaBookChecks.BreedingFoodPage.openCreative(client);
            if (book == null) return false; // Wait for the server's real inventory update.
        }
        book.requireOpen(client);
        if (hovers.isEmpty()) prepareHovers(round);
        Hover hover = hovers.peek();
        if (hover.age == 0) hover.navigate.run();
        if (hover.age++ % 5 == 0) {
            String png = hover.age == 1 ? "world-feed-" + hover.name + ".png" : null;
            ItemStack tooltip = book.hoverFood(client, png);
            require(tooltip.isEmpty() || tooltip.getCount() == 1, "unexpected Food tooltip count: " + tooltip);
            hover.seen.add(key(tooltip));
        }
        if (hover.age < hover.ticks) return false;
        compare("client " + hover.name, hover.required, hover.seen, hover.forbidden, hover.exact);
        hovers.remove();
        if (hovers.isEmpty()) {
            acknowledged = round;
            if (round == Round.REAPPLY || round == Round.CLEAN_LOGIN) beginLeaving(client);
        }
        return false;
    }

    private void prepareHovers(Round round) {
        switch (round) {
            case LOGIN:
                hovers.add(exact("login-custom", () -> book.select(CUSTOM, false), LOWER_FOOD));
                break;
            case REPLACE:
                hovers.add(exact("replace-held-custom", () -> { }, LOWER_FOOD));
                hovers.add(exact("replace-reentered-custom", book::reenter, UPPER_FOOD));
                // The vanilla flowers tag has one nested small_flowers plus at most 14 direct entries.
                // Observe a whole projected cycle, including the retained sunflower and no removed small flower.
                hovers.add(new Hover("replace-skeleton", () -> book.select(SKELETON, true), 320, REPLACED_FLOWERS,
                        set(DANDELION, POPPY, ORCHID, TULIP, NONE), false));
                break;
            case WITHDRAW:
                hovers.add(new Hover("withdraw-reentered-skeleton", book::reenter, 45, set(DANDELION, POPPY), set(CLAY, NONE), false));
                hovers.add(exact("withdraw-custom", () -> book.select(CUSTOM, false), set(NONE)));
                break;
            case REAPPLY:
                hovers.add(exact("reapply-custom", book::reenter, UPPER_FOOD));
                break;
            case CLEAN_LOGIN:
                hovers.add(exact("clean-login-custom", () -> book.select(CUSTOM, false), set(NONE)));
                hovers.add(new Hover("clean-login-skeleton", () -> book.select(SKELETON, true), 45,
                        set(DANDELION, POPPY), set(CLAY, NONE), false));
                break;
        }
    }

    private void beginLeaving(Minecraft client) {
        leaving = client.getIntegratedServer();
        require(leaving != null && client.getConnection() != null, "lost integrated connection before the cleanup check");
        client.displayGuiScreen(null);
        book = null;
        disconnected = false;
        leavingConnection = client.getConnection().getNetworkManager();
        // Stop on the server thread before closing the owner channel (see JeiWorldProbe).
        shutdown = leaving.addScheduledTask(leaving::initiateShutdown);
    }

    private boolean finishLeaving(Minecraft client) throws Exception {
        if (!shutdown.isDone()) return false;
        shutdown.get();
        if (!leaving.isServerStopped()) return false;
        if (client.world != null || client.getIntegratedServer() != null) client.loadWorld(null);
        if (!(client.currentScreen instanceof GuiMainMenu)) client.displayGuiScreen(new GuiMainMenu());
        if (!disconnected) return false;
        require(client.world == null && client.getConnection() == null && !client.isIntegratedServerRunning(), "world did not detach");
        cleanupPacks();
        FMLLog.log.info("[bee feed world tags] disconnected {} and removed all fixture packs", acknowledged);
        leaving = null;
        leavingConnection = null;
        if (acknowledged == Round.REAPPLY) {
            launchWorld(client, CLEAN);
            return false;
        }
        require(mismatches.isEmpty(), mismatches.size() + " world-feed mismatches; first: " + mismatches.peek());
        FMLLog.log.info("[bee feed world tags] PASS: both real bees and Beepedia Food observed login, reload, withdrawal and clean rejoin");
        return true;
    }

    void abort(Minecraft client) throws IOException {
        if (profile == null) return;
        // CoalSmokeMod stops driving the scenario before calling this failure cleanup.
        if (client.world != null || client.getIntegratedServer() != null) client.loadWorld(null);
        cleanupPacks();
    }

    private void install(String name) throws IOException {
        Files.copy(profile.resolve("fixture-input").resolve(name), packs.resolve(name));
    }

    private void cleanupPacks() throws IOException {
        if (packs != null) {
            Files.deleteIfExists(packs.resolve(UPPER));
            Files.deleteIfExists(packs.resolve(LOWER));
        }
    }

    private void compare(String name, Set<String> required, Set<String> actual, Set<String> forbidden, boolean exact) {
        // Accumulate semantic mismatches so an unfixed server does not hide failures on the real client.
        boolean ok = (exact ? actual.equals(required) : actual.containsAll(required)) && Collections.disjoint(actual, forbidden);
        String result = name + ": expected " + (exact ? "exactly " : "at least ") + required
                + (forbidden.isEmpty() ? "" : ", excluding " + forbidden) + "; observed " + actual;
        if (!ok) mismatches.add(result);
        FMLLog.log.info("[bee feed world tags] {} {}", ok ? "OK" : "MISMATCH", result);
    }

    private static Set<String> set(String... items) { return new LinkedHashSet<>(Arrays.asList(items)); }
    private static String key(ItemStack item) {
        return item.isEmpty() ? NONE : item.getItem().getRegistryName() + "@" + item.getMetadata();
    }

    private static Hover exact(String name, Runnable navigate, Set<String> expected) {
        return new Hover(name, navigate, 45, expected, set(), true);
    }

    private static final class Hover {
        final String name;
        final Runnable navigate;
        final int ticks;
        final Set<String> required, forbidden, seen = new LinkedHashSet<>();
        final boolean exact;
        int age;

        Hover(String name, Runnable navigate, int ticks, Set<String> required, Set<String> forbidden, boolean exact) {
            this.name = name;
            this.navigate = navigate;
            this.ticks = ticks;
            this.required = required;
            this.forbidden = forbidden;
            this.exact = exact;
        }
    }
}
