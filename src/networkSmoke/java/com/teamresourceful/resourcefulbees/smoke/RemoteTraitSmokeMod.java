package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipes;
import com.teamresourceful.resourcefulbees.breeder.ResolvedIngredient;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeDisplay;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeRecipes;
import com.teamresourceful.resourcefulbees.data.BeeTraitData;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.FlowHiveDisplay;
import com.teamresourceful.resourcefulbees.data.LegacyBeeIngredients;
import com.teamresourceful.resourcefulbees.data.LegacyFluidIds;
import com.teamresourceful.resourcefulbees.data.LegacyItemIds;
import com.teamresourceful.resourcefulbees.data.MachineDisplays;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.flowhive.FlowHiveRecipes;
import com.teamresourceful.resourcefulbees.hive.HiveDisplay;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionType;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionView;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.RuleView;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockFlower;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.multiplayer.GuiConnecting;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Two independent game JVMs; the host exposes only a loopback TCP endpoint, never LAN discovery. */
@Mod(modid = "rbnetwork_smoke", name = "Resourceful Bees TCP World Resource Smoke", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
public final class RemoteTraitSmokeMod {
    private static final String WORLD = "RBNetworkSmoke", HOST = "RBNetHost", GUEST = "RBNetGuest";
    private static final String PACK = "datapacks/rbnetwork";
    private static final ResourceLocation FLOW = PortContent.id("flowhive/honey");
    private static final ResourceLocation HIVE = new ResourceLocation("rbnet", "000_guest_bee_output");
    private static final ResourceLocation SOLID = new ResourceLocation("rbnet", "guest_solid");
    private static final ResourceLocation FUEL = new ResourceLocation("rbnet", "guest_fuel");
    private static final ResourceLocation CENTRIFUGE_LOGIN = new ResourceLocation("rbnet", "guest_centrifuge_login");
    private static final ResourceLocation CENTRIFUGE_RELOAD = new ResourceLocation("rbnet", "guest_centrifuge_reloaded");
    private static final ResourceLocation COAL_CENTRIFUGE = PortContent.id("centrifuge/honeycombs/coal_comb_centrifuge");
    private static final ResourceLocation BREEDING_LOGIN = new ResourceLocation("rbnet", "guest_breeding_login");
    private static final ResourceLocation BREEDING_RELOAD = new ResourceLocation("rbnet", "guest_breeding_reloaded");
    private static final ResourceLocation BUNDLED_NETHERITE = PortContent.id("breeder/wither_bee_diamond_bee_netherite_bee");
    private static final ResourceLocation BUNDLED_DRAGON = PortContent.id("breeder/wither_bee_ender_bee_dragon_bee");
    private static final ResourceLocation COAL_MUTATION = PortContent.id("mutations/coal");
    private static final ResourceLocation ENTITY_TAG = new ResourceLocation("rbnet", "flowers");
    private static final ResourceLocation QUARTZ = PortContent.id("nether_quartz_bee");
    private static final ResourceLocation QUARTZ_BLOCK = new ResourceLocation("minecraft", "quartz_block");
    private static final ResourceLocation SKELETON = PortContent.id("skeleton_bee");
    private static final ResourceLocation POPPY = new ResourceLocation("minecraft", "poppy");
    private static final ResourceLocation ORCHID = new ResourceLocation("minecraft", "blue_orchid");
    private static final int LOGIN_MB = 431, RELOAD_MB = 723;
    private static final ResourceLocation INITIAL = new ResourceLocation("rbnet", "initial");
    private static final ResourceLocation RELOADED = new ResourceLocation("rbnet", "reloaded");
    private final String role = System.getProperty("resourcefulbees.smoke.networkRole", "host");
    private final boolean host = "host".equals(role);
    private final Path shared = Paths.get(System.getProperty("resourcefulbees.smoke.networkState"));
    private final DipperChatScenario dipperChat = DipperChatScenario.ID.equals(System.getProperty("resourcefulbees.smoke.networkScenario"))
            ? new DipperChatScenario(shared) : null;
    private final long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(4);
    private final AtomicReference<String> verdict = new AtomicReference<>();
    private volatile boolean started;
    // Client side fields are only touched by ClientTickEvent; server side fields only by WorldTickEvent.
    private boolean connected, loginSeen, leaving;
    private boolean listening, reloaded;
    private EntityResourcefulBee foodBee;

    @Mod.EventHandler public void init(FMLInitializationEvent event) { MinecraftForge.EVENT_BUS.register(this); }

    @SubscribeEvent public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft client = Minecraft.getMinecraft();
        if (verdict.get() == null && System.nanoTime() - deadline >= 0) {
            fail(new IOException("Timed out waiting for " + role + (dipperChat != null && !host ? dipperChat.progress() : "")));
        }
        String result = verdict.get();
        if (result != null) {
            try { write(shared.resolve(role + "-result.txt"), result + "\n"); }
            catch (IOException invalid) { FMLLog.log.error("[network smoke] Could not write " + role + " result", invalid); }
            MinecraftForge.EVENT_BUS.unregister(this);
            client.shutdown();
            return;
        }
        try {
            if (!started && client.currentScreen instanceof GuiMainMenu) {
                client.gameSettings.pauseOnLostFocus = false;
                client.gameSettings.renderDistanceChunks = 3;
                client.gameSettings.limitFramerate = 30;
                Files.createDirectories(shared);
                if (dipperChat != null) dipperChat.checkLocale(client, host);
                started = true;
                if (host) launchHost(client);
            }
            if (!started) return;
            if (client.world != null && client.currentScreen instanceof GuiIngameMenu) client.displayGuiScreen(null);
            if (!host) tickGuest(client);
        } catch (Exception invalid) { fail(invalid); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void chat(ClientChatReceivedEvent event) {
        if (dipperChat == null || host || !connected || verdict.get() != null) return;
        try { dipperChat.chat(Minecraft.getMinecraft(), event); }
        catch (Exception invalid) { fail(invalid); }
    }

    private void launchHost(Minecraft client) throws IOException {
        if (dipperChat != null) {
            client.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT));
            return;
        }
        Path pack = Paths.get("saves", WORLD, PACK);
        write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"TCP smoke\",\"min_format\":101,\"max_format\":101}}");
        write(trait(pack, INITIAL), "{}");
        writeDisplayFixture(pack, POPPY, LOGIN_MB);
        client.launchIntegratedServer(WORLD, WORLD,
                new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT).enableCommands());
    }

    @SubscribeEvent public void worldTick(TickEvent.WorldTickEvent event) {
        if (!host || !started || verdict.get() != null || event.phase != TickEvent.Phase.END
                || !(event.world instanceof WorldServer) || event.world.provider.getDimension() != 0
                || !WORLD.equals(event.world.getWorldInfo().getWorldName())) return;
        WorldServer world = (WorldServer) event.world;
        MinecraftServer server = world.getMinecraftServer();
        EntityPlayerMP owner = server.getPlayerList().getPlayerByUsername(HOST);
        if (owner == null) return;
        try {
            if (!listening) {
                require(owner.connection.netManager.isLocalChannel(), "Host is not on the integrated connection");
                if (dipperChat == null) {
                    require(hasOnly(BeeTraitRuntime.current(false), INITIAL, RELOADED)
                            && water(FlowHiveRecipes.output(PortContent.COAL_BEE), LOGIN_MB), "Host startup pack was not applied");
                    checkServerCentrifuge(true);
                    checkBreeding(BreederRecipes.active().displays(), true);
                    foodBee = skeleton(world);
                    foodBee.setNoAI(true);
                    foodBee.setNoGravity(true);
                    foodBee.setPosition(owner.posX + 2, owner.posY, owner.posZ);
                    require(world.spawnEntity(foodBee), "Could not spawn the Skeleton Bee");
                    checkServerFood(owner, true);
                }
                InetAddress loopback = InetAddress.getByName("127.0.0.1");
                int port;
                try (ServerSocket reservation = new ServerSocket(0, 1, loopback)) { port = reservation.getLocalPort(); }
                // Tests never touch a real player account or bind to a non-loopback interface.
                server.setOnlineMode(false);
                server.getNetworkSystem().addLanEndpoint(loopback, port);
                write(shared.resolve("loopback-port.txt"), Integer.toString(port));
                listening = true;
                return;
            }
            if (dipperChat != null) {
                if (dipperChat.tickServer(world, server.getPlayerList().getPlayerByUsername(GUEST))) {
                    FMLLog.log.info("[dipper chat] PASS: integrated English host observed the TCP guest's three confirmed assignments and logout");
                    verdict.compareAndSet(null, "PASS");
                }
                return;
            }
            if (!reloaded && Files.isRegularFile(shared.resolve("guest-login.txt"))) {
                EntityPlayerMP guest = server.getPlayerList().getPlayerByUsername(GUEST);
                require(guest != null && !guest.connection.netManager.isLocalChannel(), "Guest is not using an independent TCP connection");
                SocketAddress address = guest.connection.netManager.getRemoteAddress();
                require(address instanceof InetSocketAddress && ((InetSocketAddress) address).getAddress().isLoopbackAddress(),
                        "Guest did not arrive from loopback");
                Path pack = world.getSaveHandler().getWorldDirectory().toPath().resolve(PACK);
                Files.delete(trait(pack, INITIAL));
                write(trait(pack, RELOADED), "{}");
                writeDisplayFixture(pack, ORCHID, RELOAD_MB);
                require(server.getCommandManager().executeCommand(owner, "/reload") == 1
                        && hasOnly(BeeTraitRuntime.current(false), RELOADED, INITIAL)
                        && water(FlowHiveRecipes.output(PortContent.COAL_BEE), RELOAD_MB), "Host could not reload its world pack");
                checkServerCentrifuge(false);
                checkBreeding(BreederRecipes.active().displays(), false);
                checkServerFood(owner, false);
                reloaded = true;
            }
            if (reloaded && Files.isRegularFile(shared.resolve("guest-cleared.txt"))) {
                FMLLog.log.info("[network smoke] PASS: TCP guest received login and reload views for natural bee food, tags, hives, Centrifuge, Bee Breeding and Mutations, then restored bundled views on quit");
                verdict.compareAndSet(null, "PASS");
            }
        } catch (Exception invalid) { fail(invalid); }
    }

    private void tickGuest(Minecraft client) throws IOException {
        require(!client.isIntegratedServerRunning() && (dipperChat != null || BeeTraitRuntime.current(false) == null),
                "Guest unexpectedly has an in-process server");
        if (!connected && dipperChat == null) checkBundledDisplays();
        if (!connected && Files.isRegularFile(shared.resolve("loopback-port.txt"))) {
            int port = Integer.parseInt(new String(Files.readAllBytes(shared.resolve("loopback-port.txt")), StandardCharsets.UTF_8).trim());
            require(port > 0 && port <= 65535, "Invalid loopback port");
            connected = true;
            client.displayGuiScreen(new GuiConnecting(new GuiMainMenu(), client, "127.0.0.1", port));
            return;
        }
        if (!connected) return;
        if (!leaving && client.currentScreen instanceof GuiDisconnected) throw new IOException("Guest TCP login disconnected before the test finished");
        if (dipperChat != null) {
            if (leaving && client.world == null) {
                FMLLog.log.info("[dipper chat] PASS: independent zh_cn TCP guest observed six decoded system messages");
                verdict.compareAndSet(null, "PASS");
            } else if (!leaving && client.world != null && client.player != null && client.getConnection() != null
                    && dipperChat.tickGuest(client)) {
                disconnectGuest(client);
            }
            return;
        }
        BeeTraitData data = BeeTraitRuntime.current(true);
        if (leaving) {
            if (client.world == null && data == null) {
                checkBundledDisplays();
                write(shared.resolve("guest-cleared.txt"), "PASS\n");
                FMLLog.log.info("[network smoke] PASS: independent client observed server-only login, reload and disconnect snapshots");
                verdict.compareAndSet(null, "PASS");
            }
        } else if (client.world != null && client.player != null) {
            require(client.getConnection() != null && !client.getConnection().getNetworkManager().isLocalChannel(),
                    "Guest channel is not TCP");
            if (!loginSeen && hasOnly(data, INITIAL, RELOADED)) {
                checkDisplays(POPPY, ORCHID, LOGIN_MB);
                checkGuestFood(client.world, true);
                write(shared.resolve("guest-login.txt"), "PASS\n");
                loginSeen = true;
            } else if (loginSeen && hasOnly(data, RELOADED, INITIAL)) {
                checkDisplays(ORCHID, POPPY, RELOAD_MB);
                checkGuestFood(client.world, false);
                disconnectGuest(client);
            }
        }
    }

    private void disconnectGuest(Minecraft client) {
        leaving = true;
        client.world.sendQuittingDisconnectingPacket();
        client.loadWorld(null);
        client.displayGuiScreen(new GuiMainMenu());
    }

    private static void writeDisplayFixture(Path pack, ResourceLocation flower, int amount) throws IOException {
        boolean login = amount == LOGIN_MB;
        write(pack.resolve("data/rbnet/tags/fluid/machine.json"), "{\"values\":[\"minecraft:" + (login ? "water" : "lava") + "\"]}");
        write(pack.resolve("data/rbnet/recipe/guest_solid.json"), "{\"type\":\"resourcefulbees:solidification\","
                + "\"fluid\":{\"ingredient\":\"#rbnet:machine\",\"amount\":" + amount + "},\"result\":{\"id\":\"minecraft:emerald\",\"count\":"
                + (login ? 2 : 3) + "}}");
        write(pack.resolve("data/rbnet/recipe/guest_fuel.json"), "{\"type\":\"resourcefulbees:honey_gen\","
                + "\"honey\":\"#rbnet:machine\",\"energyFillRate\":" + (login ? 43 : 79) + ",\"honeyDrainRate\":" + (login ? 5 : 13) + "}");
        write(pack.resolve("data/rbnet/tags/entity_type/flowers.json"), "{\"values\":[\"minecraft:"
                + (amount == LOGIN_MB ? "pig" : "cow") + "\"]}");
        write(pack.resolve("data/resourcefulbees/recipe/flowhive/honey.json"),
                "{\"type\":\"resourcefulbees:flow_hive\",\"bees\":\"resourcefulbees:coal_bee\","
                        + "\"fluid\":{\"id\":\"minecraft:water\",\"amount\":" + amount + "}}");
        write(pack.resolve("data/c/tags/block/storage_blocks/quartz.json"), "{\"values\":[\"" + flower + "\"]}");
        write(pack.resolve("data/minecraft/tags/item/flowers.json"), login
                ? "{\"replace\":true,\"values\":[\"minecraft:charcoal\",\"minecraft:blue_orchid\"]}"
                : "{\"replace\":true,\"values\":[]}");
        write(pack.resolve("data/rbnet/recipe/000_guest_bee_output.json"),
                "{\"type\":\"resourcefulbees:hive\",\"bees\":\"resourcefulbees:coal_bee\","
                        + "\"apiaryCombs\":{\"resourcefulbees:t3\":{\"id\":\"minecraft:lapis_lazuli\",\"count\":"
                        + (amount == LOGIN_MB ? 5 : 7) + "}}}");
        write(packRecipe(pack, COAL_MUTATION), "{\"type\":\"resourcefulbees:mutation\","
                + "\"pollenBaseColor\":\"#161616\",\"pollenTopColor\":\"#383838\",\"mutations\":[{"
                + "\"input\":{\"type\":\"entity\",\"chance\":" + (login ? 0.25 : 0.625)
                + ",\"entity\":{\"type\":\"minecraft:" + (login ? "sheep" : "guardian") + "\"}},\"outputs\":["
                + (login ? mutationOutput(Blocks.LAPIS_BLOCK, 3, 0.5) + "," + mutationOutput(Blocks.DIAMOND_BLOCK, 9, 0.25)
                        : mutationOutput(Blocks.REDSTONE_BLOCK, 5, 0.75) + "," + mutationOutput(Blocks.MELON_BLOCK, 3, 0.5))
                + "]}]}");
        writeCentrifugeFixture(pack, login);
        writeBreedingFixture(pack, login);
    }

    private static void writeBreedingFixture(Path pack, boolean login) throws IOException {
        String type = "{\"type\":\"resourcefulbees:breeder\",";
        String tags = "data/rbnet/tags/item/";
        if (login) {
            Path base = pack.resolveSibling("00_breeding_feed"); // Neither layer exists in the guest JVM.
            write(base.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"Breeding feed defaults\",\"min_format\":101,\"max_format\":101}}");
            write(base.resolve(tags + "breeding_feed.json"), "{\"values\":[\"#rbnet:breeding_members\"]}");
            write(base.resolve(tags + "breeding_members.json"), "{\"values\":[\"minecraft:coal\",\"minecraft:charcoal\"]}");
            String mask = type + "\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}]}";
            write(packRecipe(pack, BUNDLED_NETHERITE), mask);
            write(packRecipe(pack, BUNDLED_DRAGON), mask);
        } else Files.delete(packRecipe(pack, BREEDING_LOGIN));
        write(pack.resolve(tags + "breeding_members.json"), login ? "{\"remove\":[\"minecraft:coal\"],\"values\":[]}"
                : "{\"replace\":true,\"values\":[\"minecraft:blue_orchid\"]}");
        String child = breedingChild(login).toString();
        write(packRecipe(pack, login ? BREEDING_LOGIN : BREEDING_RELOAD), type
                + "\"parent1\":{" + breedingParent(PortContent.COAL_BEE, firstBreedingDisplay(login))
                + ",\"feedItems\":\"#rbnet:breeding_feed\",\"feedAmount\":" + (login ? 3 : 5)
                + ",\"returnItem\":{\"id\":\"minecraft:glass_bottle\",\"count\":12}},"
                + "\"parent2\":{" + breedingParent(FFDEntities.BEE_ID, secondBreedingDisplay(login))
                + ",\"feedItems\":\"minecraft:stick\",\"feedAmount\":2},"
                + "\"outputs\":[{\"child\":{\"id\":\"resourcefulbees:bee_jar\",\"count\":7,\"components\":{\"resourcefulbees:jar_bee\":{"
                + "\"entity_type\":\"" + child + "\",\"insertion_game_time\":0,\"display_name\":{\"translate\":\"entity_type.resourcefulbees."
                + (login ? "netherite_bee" : "dragon_bee") + "\"},\"color\":" + (login ? -10139840 : -14540254) + "}}},"
                + "\"entity\":\"" + breedingChildDisplay(login) + "\",\"weight\":" + (login ? 1 : 5) + ",\"chance\":" + (login ? 0.5 : 0.125)
                + "},{\"child\":{\"id\":\"minecraft:" + (login ? "clock" : "compass") + "\"},\"weight\":3,\"chance\":" + (login ? 0.625 : 0.75) + "}]}");
    }

    private static String breedingParent(ResourceLocation species, ResourceLocation display) {
        return "\"parent\":{\"neoforge:ingredient_type\":\"resourcefulbees:bee_jar\",\"id\":\"" + species
                + "\"}" + (display == null ? "" : ",\"displayEntity\":\"" + display + "\"");
    }

    private static String mutationOutput(Block block, double weight, double chance) {
        return "{\"type\":\"block\",\"chance\":" + chance + ",\"weight\":" + weight
                + ",\"block\":{\"id\":\"" + block.getRegistryName() + "\"}}";
    }

    private static void writeCentrifugeFixture(Path pack, boolean login) throws IOException {
        String type = "{\"type\":\"resourcefulbees:centrifuge\",";
        if (login) {
            // Only the host has this input tag and a winning file masking the bundled row.
            write(packRecipe(pack, COAL_CENTRIFUGE), type + "\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}]}");
            write(pack.resolve("data/rbnet/tags/item/centrifuge_inputs.json"), "{\"values\":[\"minecraft:blaze_rod\"]}");
        } else Files.delete(packRecipe(pack, CENTRIFUGE_LOGIN));
        String alternatives = login
                ? "{\"item\":{\"id\":\"minecraft:clay_ball\",\"count\":2},\"weight\":2},"
                    + "{\"item\":{\"id\":\"minecraft:ghast_tear\",\"count\":4},\"weight\":6}"
                : "{\"item\":{\"id\":\"minecraft:feather\",\"count\":5},\"weight\":6},"
                    + "{\"item\":{\"id\":\"minecraft:spider_eye\",\"count\":6},\"weight\":4}";
        write(packRecipe(pack, login ? CENTRIFUGE_LOGIN : CENTRIFUGE_RELOAD), type
                + "\"ingredient\":\"#rbnet:centrifuge_inputs\",\"inputAmount\":" + (login ? 3 : 7)
                + ",\"itemOutputs\":[{\"chance\":" + (login ? 0.4 : 0.7) + ",\"pool\":[" + alternatives + "]}],"
                + "\"fluidOutputs\":[{\"chance\":" + (login ? 0.65 : 0.35) + ",\"pool\":[{\"fluid\":{\"id\":\"minecraft:"
                + (login ? "water" : "lava") + "\",\"amount\":" + (login ? 617 : 349)
                + "},\"weight\":" + (login ? 5 : 9) + "}]}]}");
    }

    private static void checkServerCentrifuge(boolean login) throws IOException {
        Set<ResourceLocation> ids = CentrifugeRecipes.current().ids();
        require(ids.contains(login ? CENTRIFUGE_LOGIN : CENTRIFUGE_RELOAD)
                        && !ids.contains(login ? CENTRIFUGE_RELOAD : CENTRIFUGE_LOGIN) && !ids.contains(COAL_CENTRIFUGE),
                "Host did not publish the expected Centrifuge pack phase");
    }

    private static EntityResourcefulBee skeleton(World world) throws IOException {
        Entity bee = EntityList.createEntityByIDFromName(SKELETON, world);
        require(bee instanceof EntityResourcefulBee && SKELETON.equals(EntityList.getKey(bee)), "Missing Skeleton Bee");
        return (EntityResourcefulBee) bee;
    }

    private void checkServerFood(EntityPlayerMP owner, boolean login) throws IOException {
        require(foodBee.isEntityAlive() && foodBee.world.getEntityByID(foodBee.getEntityId()) == foodBee,
                "Reload must preserve the live Skeleton Bee");
        GameType previous = owner.interactionManager.getGameType();
        ItemStack held = owner.getHeldItemMainhand();
        try {
            owner.setGameType(GameType.SURVIVAL);
            owner.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.COAL, 3, 1));
            require(foodBee.processInteract(owner, EnumHand.MAIN_HAND) == login
                            && owner.getHeldItemMainhand().getCount() == (login ? 2 : 3),
                    "Wrong survival feeding result or item consumption");
            owner.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.COAL, 3, 0));
            require(!foodBee.processInteract(owner, EnumHand.MAIN_HAND) && owner.getHeldItemMainhand().getCount() == 3,
                    "Ordinary coal incorrectly matched charcoal");
            NBTTagCompound nbt = new NBTTagCompound();
            foodBee.writeEntityToNBT(nbt);
            require(nbt.getInteger("FeedCount") == 1 && !foodBee.isInLove(),
                    "Wrong feed progress after acceptance/rejection: " + nbt.getInteger("FeedCount"));
            FMLLog.log.info("[network smoke] Natural food {} server: charcoal accepted={}, feed count=1", login ? "login" : "reload", login);
        } finally {
            owner.setGameType(previous);
            owner.setHeldItem(EnumHand.MAIN_HAND, held);
        }
    }

    private static void checkGuestFood(World world, boolean login) throws IOException {
        List<ItemStack> display = LegacyBeeIngredients.feedDisplayItems(BeeContent.definition(SKELETON).feedItems());
        ItemStack charcoal = new ItemStack(Items.COAL, 1, 1), orchid = new ItemStack(Blocks.RED_FLOWER, 1, 1);
        require(login ? display.size() == 2 && ItemStack.areItemStacksEqual(charcoal, display.get(0))
                && ItemStack.areItemStacksEqual(orchid, display.get(1)) : display.isEmpty(), "Wrong guest food examples/order: " + display);
        EntityResourcefulBee bee = skeleton(world);
        require(bee.world.isRemote && bee.isBreedingItem(charcoal) == login && bee.isBreedingItem(orchid) == login
                        && !bee.isBreedingItem(new ItemStack(Items.COAL)) && !bee.isBreedingItem(new ItemStack(Blocks.YELLOW_FLOWER)),
                "Guest predicted natural feeding from the wrong world tags");
        FMLLog.log.info("[network smoke] Natural food {} guest: {} item examples; no in-process server", login ? "login" : "reload", display.size());
    }

    private static void checkDisplays(ResourceLocation flower, ResourceLocation absent, int amount) throws IOException {
        Set<ResourceLocation> quartz = LegacyBeeIngredients.flowerBlockIds(BeeContent.definition(QUARTZ).flowers());
        require(quartz.size() == 2 && quartz.contains(QUARTZ_BLOCK) && quartz.contains(flower) && !quartz.contains(absent),
                "Client did not apply the expected block tag snapshot");
        require(BeeTraitRuntime.clientEntityTypeTag(ENTITY_TAG).equals(java.util.Collections.singleton(
                        new ResourceLocation("minecraft", amount == LOGIN_MB ? "pig" : "cow"))),
                "Client did not apply the expected entity flower tag snapshot");
        FlowHiveDisplay flow = clientFlow();
        require(flow.bees.size() == 1 && flow.bees.contains(PortContent.COAL_BEE) && water(flow.output(), amount),
                "Client did not apply the exact server flow hive display");
        HiveDisplay hive = BeeTraitRuntime.clientHives().stream().filter(row -> HIVE.equals(row.recipe)).findFirst()
                .orElseThrow(() -> new IOException("Missing synchronized hive output"));
        ItemStack stack = hive.output();
        require(hive.bee.equals(PortContent.COAL_BEE) && hive.apiary && hive.tier == 3
                        && stack.getItem() == Items.DYE && stack.getMetadata() == 4 && stack.getCount() == (amount == LOGIN_MB ? 5 : 7),
                "Incorrect tiered item view from network: " + stack);
        MachineDisplays.Solidification solid = BeeTraitRuntime.clientSolidifications().stream().filter(row -> SOLID.equals(row.id))
                .findFirst().orElseThrow(() -> new IOException("Missing synchronized solidification"));
        MachineDisplays.HoneyFuel fuel = BeeTraitRuntime.clientHoneyFuels().stream().filter(row -> FUEL.equals(row.id))
                .findFirst().orElseThrow(() -> new IOException("Missing synchronized generator fuel"));
        boolean login = amount == LOGIN_MB;
        require(solid.fluids.equals(java.util.Collections.singleton(login ? FluidRegistry.WATER : FluidRegistry.LAVA))
                        && solid.amount == amount && solid.result().getItem() == Items.EMERALD && solid.result().getCount() == (login ? 2 : 3),
                "Incorrect solidification row from network");
        require(fuel.fluids.equals(solid.fluids) && fuel.energy == (login ? 43 : 79) && fuel.drain == (login ? 5 : 13),
                "Incorrect honey fuel row from network");
        checkMutation(login);
        checkCentrifuge(login);
        // The guest has no local world recipes or tag files for these two rows.
        checkBreeding(BeeTraitRuntime.clientBreeding(), login);
    }

    private static void checkBreeding(List<BreederDisplay> rows, boolean login) throws IOException {
        ResourceLocation id = login ? BREEDING_LOGIN : BREEDING_RELOAD;
        ResourceLocation stale = login ? BREEDING_RELOAD : BREEDING_LOGIN;
        require(rows.stream().filter(row -> id.equals(row.recipe)).count() == 2
                        && rows.stream().noneMatch(row -> stale.equals(row.recipe)
                                || BUNDLED_NETHERITE.equals(row.recipe) || BUNDLED_DRAGON.equals(row.recipe)),
                "Bee Breeding snapshot did not replace both child rows or retained masked rows: " + id);
        ResourceLocation species = breedingChild(login);
        BreederDisplay primary = breedingRow(rows, id, species);
        BreederDisplay other = breedingRow(rows, id, null);
        require(previewJar(primary.child(), species) && ItemBeeJar.tint(primary.child()) == (login ? 0x654740 : 0x222222)
                        && ItemStack.areItemStacksEqual(other.child(), new ItemStack(login ? Items.CLOCK : Items.COMPASS)),
                "Bee Breeding snapshot did not preserve the exact child species, color or count");
        require(breedingChildDisplay(login).equals(primary.childDisplayEntity) && other.childDisplayEntity == null,
                "Bee Breeding snapshot did not preserve independent and absent child visual declarations");
        require(primary.weight == (login ? 1 : 5) && primary.totalWeight == (login ? 4 : 8)
                        && primary.selectionShare() == (login ? 0.25 : 0.625) && primary.chance == (login ? 0.5 : 0.125)
                        && other.weight == 3 && other.totalWeight == primary.totalWeight
                        && other.selectionShare() == (login ? 0.75 : 0.375) && other.chance == (login ? 0.625 : 0.75),
                "Bee Breeding selection shares or independent second rolls differ from the host recipe");
        ItemStack feed = login ? new ItemStack(Items.COAL, 3, 1)
                : new ItemStack(Blocks.RED_FLOWER, 5, BlockFlower.EnumFlowerType.BLUE_ORCHID.getMeta());
        for (BreederDisplay row : Arrays.asList(primary, other)) {
            checkBreedingParent(row.first.jar, PortContent.COAL_BEE);
            checkBreedingParent(row.second.jar, FFDEntities.BEE_ID);
            require(firstBreedingDisplay(login).equals(row.first.displayEntity)
                            && Objects.equals(secondBreedingDisplay(login), row.second.displayEntity),
                    "Bee Breeding snapshot lost independent, missing or unresolved parent visual declarations");
            require(resolvedStack(row.first.feed, feed) && resolvedStack(row.second.feed, new ItemStack(Items.STICK, 2))
                            && ItemStack.areItemStacksEqual(row.first.returnItem(), new ItemStack(Items.GLASS_BOTTLE, feed.getCount()))
                            && row.second.returnItem().isEmpty(),
                    "Bee Breeding feed tag, exact consumption or return amounts were not preserved");
            require(row.extra.jarMatch == ResolvedIngredient.JarMatch.ANY_JAR
                            && resolvedStack(row.extra, new ItemStack(BeeContainers.jar())),
                    "Bee Breeding default extra slot did not remain a single ordinary Bee Jar");
        }
    }

    private static boolean resolvedStack(ResolvedIngredient ingredient, ItemStack expected) {
        List<ItemStack> stacks = ingredient.stacks();
        return ingredient.amount == expected.getCount() && stacks.size() == 1 && ItemStack.areItemStacksEqual(stacks.get(0), expected);
    }

    private static void checkBreedingParent(ResolvedIngredient jar, ResourceLocation species) throws IOException {
        List<ItemStack> stacks = jar.stacks();
        require(jar.amount == 1 && jar.jarMatch == ResolvedIngredient.JarMatch.EXACT_CAPTURE
                        && jar.capturedBees.equals(Collections.singletonList(species))
                        && stacks.size() == 1 && previewJar(stacks.get(0), species),
                "Bee Breeding exact captured-parent rule or uncaptured preview was lost: " + species);
    }

    private static boolean previewJar(ItemStack stack, ResourceLocation species) {
        return ForgeRegistries.ENTITIES.containsKey(species) && stack.getItem() == BeeContainers.jar() && stack.getCount() == 1
                && species.equals(ItemBeeJar.species(stack)) && !ItemBeeJar.hasCapturedBee(stack);
    }

    private static BreederDisplay breedingRow(List<BreederDisplay> rows, ResourceLocation recipe, ResourceLocation species) throws IOException {
        return rows.stream().filter(row -> recipe.equals(row.recipe) && Objects.equals(species, row.childBee)).findFirst()
                .orElseThrow(() -> new IOException("Missing Bee Breeding row " + recipe + " / " + species));
    }

    private static ResourceLocation breedingChild(boolean login) { return PortContent.id(login ? "netherite_bee" : "dragon_bee"); }

    private static ResourceLocation breedingChildDisplay(boolean login) {
        return PortContent.id(login ? "courier_bee" : "red_mushroom_bee");
    }

    private static ResourceLocation firstBreedingDisplay(boolean login) {
        return login ? PortContent.id("nether_quartz_bee") : new ResourceLocation("rbnet", "unknown_bee");
    }

    private static ResourceLocation secondBreedingDisplay(boolean login) { return login ? null : PortContent.id("diamond_bee"); }

    private static void checkBundledBreeding() throws IOException {
        List<BreederDisplay> rows = BeeTraitRuntime.clientBreeding();
        require(rows.stream().noneMatch(row -> BREEDING_LOGIN.equals(row.recipe) || BREEDING_RELOAD.equals(row.recipe)),
                "Server-only Bee Breeding rows leaked into the offline guest");
        for (boolean netherite : new boolean[]{true, false}) {
            ResourceLocation species = breedingChild(netherite);
            ResourceLocation id = netherite ? BUNDLED_NETHERITE : BUNDLED_DRAGON;
            BreederDisplay row = breedingRow(rows, id, species);
            require(previewJar(row.child(), species) && species.equals(row.childDisplayEntity)
                            && PortContent.id("wither_bee").equals(row.first.displayEntity) && row.first.feed.amount == 12 && row.weight == 10
                            && row.totalWeight == 10 && row.chance == (netherite ? 1 : 0.25),
                    "Offline guest did not restore bundled Bee Breeding display " + id);
        }
    }

    private static void checkCentrifuge(boolean login) throws IOException {
        List<CentrifugeDisplay> rows = BeeTraitRuntime.clientCentrifuges();
        ResourceLocation id = login ? CENTRIFUGE_LOGIN : CENTRIFUGE_RELOAD;
        ResourceLocation absent = login ? CENTRIFUGE_RELOAD : CENTRIFUGE_LOGIN;
        require(rows.stream().filter(row -> id.equals(row.id())).count() == 1
                        && rows.stream().noneMatch(row -> absent.equals(row.id()) || COAL_CENTRIFUGE.equals(row.id())),
                "TCP Centrifuge snapshot did not replace rows or leaked the masked bundled recipe: " + id);
        CentrifugeDisplay row = findCentrifuge(rows, id);
        List<ItemStack> inputs = row.inputs();
        require(inputs.size() == 1 && ItemStack.areItemStacksEqual(inputs.get(0), new ItemStack(Items.BLAZE_ROD, login ? 3 : 7))
                        && row.itemPools().size() == 1 && row.fluidPools().size() == 1,
                "TCP Centrifuge input tag/count or pool grouping differs from the host");
        CentrifugeDisplay.Pool<ItemStack> item = row.itemPools().get(0);
        List<ItemStack> outcomes = item.stacks();
        ItemStack first = login ? new ItemStack(Items.CLAY_BALL, 2) : new ItemStack(Items.FEATHER, 5);
        ItemStack second = login ? new ItemStack(Items.GHAST_TEAR, 4) : new ItemStack(Items.SPIDER_EYE, 6);
        require(outcomes.size() == 2 && ItemStack.areItemStacksEqual(outcomes.get(0), first)
                        && ItemStack.areItemStacksEqual(outcomes.get(1), second)
                        && item.chance() == (login ? 0.4 : 0.7)
                        && item.weights().equals(login ? Arrays.asList(2.0, 6.0) : Arrays.asList(6.0, 4.0))
                        && item.weightOf(first) == (login ? 0.25 : 0.6) && item.weightOf(second) == (login ? 0.75 : 0.4),
                "TCP Centrifuge item alternatives, raw weights or independent chance were lost");
        CentrifugeDisplay.Pool<FluidStack> fluid = row.fluidPools().get(0);
        List<FluidStack> fluids = fluid.stacks();
        require(fluids.size() == 1 && fluidMatches(fluids.get(0), login ? FluidRegistry.WATER : FluidRegistry.LAVA, login ? 617 : 349)
                        && fluid.chance() == (login ? 0.65 : 0.35) && fluid.weights().equals(Collections.singletonList(login ? 5.0 : 9.0)),
                "TCP Centrifuge fluid outcome, raw weight or independent chance was lost");
    }

    private static void checkMutation(boolean login) throws IOException {
        RuleView coal = coalMutation();
        ResourceLocation input = new ResourceLocation("minecraft", login ? "sheep" : "guardian");
        require(coal.input.type == ActionType.ENTITY && coal.input.displayBinding != null && input.equals(coal.input.registryId())
                        && coal.input.chance == (login ? 0.25 : 0.625) && coal.totalWeight == (login ? 12 : 8),
                "Guest did not bind the world Coal mutation target, input roll or original total weight");
        checkMutationOutput(coal.outputs.get(0), login ? Blocks.LAPIS_BLOCK : Blocks.REDSTONE_BLOCK,
                login ? 3 : 5, login ? 0.5 : 0.75);
        checkMutationOutput(coal.outputs.get(1), login ? Blocks.DIAMOND_BLOCK : Blocks.MELON_BLOCK,
                login ? 9 : 3, login ? 0.25 : 0.5);
    }

    private static RuleView coalMutation() throws IOException {
        List<RuleView> rules = BeeTraitRuntime.clientMutations().get(COAL_MUTATION);
        require(rules != null && rules.size() == 1 && rules.get(0).outputs.size() == 2,
                "Expected one Coal mutation rule with two ordered outcomes");
        return rules.get(0);
    }

    private static void checkMutationOutput(ActionView output, Block expected, double weight, double chance) throws IOException {
        require(output.type == ActionType.BLOCK && expected.getDefaultState().equals(output.state)
                        && expected.getRegistryName().equals(output.registryId()) && output.weight == weight && output.chance == chance,
                "Incorrect bound Coal mutation output, weight or second roll: " + expected.getRegistryName());
    }

    private static void checkBundledDisplays() throws IOException {
        RuleView coal = coalMutation();
        require(coal.input.type == ActionType.BLOCK && Blocks.STONE.getDefaultState().equals(coal.input.state)
                        && coal.input.exactState && coal.input.chance == 0.75 && coal.totalWeight == 100,
                "Guest did not restore the bundled Coal mutation input");
        checkMutationOutput(coal.outputs.get(0), Blocks.COAL_ORE, 50, 1);
        checkMutationOutput(coal.outputs.get(1), Blocks.COBBLESTONE, 50, 1);
        FlowHiveDisplay flow = clientFlow();
        require(flow.bees.contains(PortContent.COAL_BEE) && flow.output().amount == 250
                        && flow.output().getFluid() != FluidRegistry.WATER
                        && LegacyBeeIngredients.flowerBlockIds(BeeContent.definition(QUARTZ).flowers()).equals(Collections.singleton(QUARTZ_BLOCK)),
                "Offline guest did not use its original bundled displays");
        require(BeeTraitRuntime.clientHives().stream().noneMatch(row -> HIVE.equals(row.recipe)), "Server hive output leaked after disconnect");
        require(BeeTraitRuntime.clientEntityTypeTag(ENTITY_TAG).isEmpty(), "Server entity type tag leaked after disconnect");
        require(!BeeTraitRuntime.clientSolidifications().isEmpty() && !BeeTraitRuntime.clientHoneyFuels().isEmpty()
                        && BeeTraitRuntime.clientSolidifications().stream().noneMatch(row -> SOLID.equals(row.id))
                        && BeeTraitRuntime.clientHoneyFuels().stream().noneMatch(row -> FUEL.equals(row.id)),
                "Machine view was not restored after disconnect");
        List<CentrifugeDisplay> rows = BeeTraitRuntime.clientCentrifuges();
        require(rows.stream().noneMatch(row -> CENTRIFUGE_LOGIN.equals(row.id()) || CENTRIFUGE_RELOAD.equals(row.id())),
                "Server-only Centrifuge rows leaked into the offline guest");
        CentrifugeDisplay bundled = findCentrifuge(rows, COAL_CENTRIFUGE);
        Fluid honey = LegacyFluidIds.resolve(PortContent.id("honey_fluid_source"));
        List<ItemStack> inputs = bundled.inputs();
        require(inputs.size() == 1
                        && ItemStack.areItemStacksEqual(inputs.get(0), LegacyItemIds.requireItem(PortContent.id("coal_honeycomb")))
                        && bundled.itemPools().size() == 2 && bundled.itemPools().get(0).chance() == 0.5
                        && bundled.fluidPools().size() == 1 && bundled.fluidPools().get(0).stacks().stream()
                                .anyMatch(stack -> fluidMatches(stack, honey, 100)),
                "Offline guest did not restore the original Coal Comb Centrifuge row");
        checkBundledBreeding();
        List<ItemStack> food = LegacyBeeIngredients.feedDisplayItems(BeeContent.definition(SKELETON).feedItems());
        require(!food.isEmpty() && ItemStack.areItemStacksEqual(new ItemStack(Blocks.YELLOW_FLOWER), food.get(0))
                        && food.stream().noneMatch(s -> s.getItem() == Items.COAL), "Guest did not restore bundled food");
        FMLLog.log.debug("[network smoke] Natural food offline guest: {} bundled flower examples", food.size());
    }

    private static CentrifugeDisplay findCentrifuge(List<CentrifugeDisplay> rows, ResourceLocation id) throws IOException {
        return rows.stream().filter(row -> id.equals(row.id())).findFirst()
                .orElseThrow(() -> new IOException("Missing Centrifuge row " + id));
    }

    private static FlowHiveDisplay clientFlow() throws IOException {
        return BeeTraitRuntime.clientFlowHives().stream().filter(flow -> FLOW.equals(flow.id)).findFirst()
                .orElseThrow(() -> new IOException("Missing flow hive row " + FLOW));
    }

    private static boolean water(FluidStack stack, int amount) {
        return fluidMatches(stack, FluidRegistry.WATER, amount);
    }

    private static boolean fluidMatches(FluidStack stack, Fluid fluid, int amount) {
        return stack != null && stack.getFluid() == fluid && stack.amount == amount;
    }

    private static boolean hasOnly(BeeTraitData data, ResourceLocation present, ResourceLocation absent) {
        return data != null && data.traitIds().contains(present) && !data.traitIds().contains(absent);
    }

    private static Path packRecipe(Path pack, ResourceLocation id) {
        return pack.resolve("data/" + id.getResourceDomain() + "/recipe/" + id.getResourcePath() + ".json");
    }

    private static Path trait(Path pack, ResourceLocation id) {
        return pack.resolve("data/" + id.getResourceDomain() + "/resourcefulbees/traits/" + id.getResourcePath() + ".json");
    }

    private void fail(Exception invalid) {
        if (verdict.compareAndSet(null, "FAIL: " + invalid.getMessage())) FMLLog.log.error("[network smoke] " + role, invalid);
    }

    static void require(boolean condition, String message) throws IOException {
        if (!condition) throw new IOException(message);
    }

    static void write(Path path, String text) throws IOException {
        Files.createDirectories(path.getParent());
        Path temp = path.resolveSibling(path.getFileName() + ".tmp");
        Files.write(temp, text.getBytes(StandardCharsets.UTF_8));
        Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
