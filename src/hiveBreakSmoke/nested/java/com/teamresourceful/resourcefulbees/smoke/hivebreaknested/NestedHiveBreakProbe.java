package com.teamresourceful.resourcefulbees.smoke.hivebreaknested;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import net.minecraft.block.state.IBlockState;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerDestroyItemEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/** Forge posts every event, including the last-use pick callback; no test item or production calls. */
public final class NestedHiveBreakProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final String WORLD = "hive-break-nested-world";
    private static final String PORT = "resourcefulbees-port.jar";
    private static final String FFD = "farmers-future-delight-9983436.jar";
    private static final String NETHER_NEST = "resourcefulbees:nest/netherrack/1";
    private static final String GRASS_NEST = "resourcefulbees:nest/grass/1";
    private static final String NETHER_LOOT = "minecraft:netherrack@0x1";
    private static final String DIRT_LOOT = "minecraft:dirt@0x1";
    private static final int OUTER_ROLL = 9;

    public static void main(String[] args) {
        new Thread(SidedThreadGroups.SERVER, NestedHiveBreakProbe::run, "Server thread").start();
    }

    private static void run() {
        String mode = System.getProperty("rb.hiveBreakNested.mode", "");
        String id = System.getProperty("rb.hiveBreakNested.id", "");
        JsonObject proof = new JsonObject();
        proof.addProperty("mode", mode);
        proof.addProperty("run_id", id);
        proof.addProperty("jvm", ManagementFactory.getRuntimeMXBean().getName());
        int exit = 1;
        try {
            require(id.matches("[0-9a-f]{32}") && ("fixed".equals(mode) || "pre-fix".equals(mode)), "Use the private nested harvest runner");
            require("1.8".equals(System.getProperty("java.specification.version")) && FML.getEffectiveSide() == Side.SERVER,
                    "Expected Java 8 logical server");
            require(noDedicatedFiles() && Files.notExists(Paths.get(WORLD)), "Expected a fresh profile");
            inWorld("pre-fix".equals(mode), proof);
            require(noDedicatedFiles(), "Normal dedicated startup files appeared");
            exit = 0;
        } catch (Throwable failure) {
            proof.addProperty("error", failure.toString());
            FMLLog.log.error("[hive break nested] FAIL", failure);
        }
        try {
            proof.addProperty("status", exit == 0 ? "PASS" : "FAIL");
            Files.write(Paths.get("hive-break-nested.json"), (new GsonBuilder().setPrettyPrinting().create().toJson(proof) + "\n")
                    .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (Exception failure) {
            FMLLog.log.error("[hive break nested] Cannot write witness", failure);
            exit = 1;
        }
        FML.exitJava(exit, false);
    }

    // Same private headless FML/Anvil setup as the Bee Box standing release probe.
    private static void inWorld(boolean old, JsonObject proof) {
        Bootstrap.register();
        File here = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, WORLD);
        DedicatedServer server = new DedicatedServer(here, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(here, "hive-break-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Do not start a normal dedicated server"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(here, "hive-break-nested-fixture.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        server.setCanSpawnAnimals(true);
        FML.onServerStart(server);
        FML.onServerStarted();
        require("14.23.5.2859".equals(ForgeVersion.getVersion()), "Wrong Forge version");
        ModContainer port = checkSource("resourcefulbees", PORT, null);
        checkSource("farmers_future_delight", FFD, "1.7.1");
        proof.addProperty("forge", ForgeVersion.getVersion());
        proof.addProperty("port", PORT);
        proof.addProperty("ffd", "1.7.1:9983436");
        require(FML.handleServerAboutToStart(server), "Forge rejected headless setup");
        WorldSettings flat = new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, false, server.getDataFixer());
        WorldServer world = (WorldServer) new WorldServer(server, save, new WorldInfo(flat, WORLD), 0, new Profiler()).init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(FML.handleServerStarting(server), "Forge rejected world start");
        FML.handleServerStarted();
        try {
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) world.getChunkProvider().provideChunk(x, z);
            require(world.getGameRules().getBoolean("doTileDrops"), "The witness requires ordinary survival drops");
            EntityPlayerMP player = new EntityPlayerMP(server, world, new GameProfile(new UUID(0, 1), "RBNestedPick"),
                    new PlayerInteractionManager(world));
            new NetHandlerPlayServer(server, new NetworkManager(EnumPacketDirection.SERVERBOUND), player);
            player.setGameType(GameType.SURVIVAL);
            Enchantment apicko = ForgeRegistries.ENCHANTMENTS.getValue(new ResourceLocation("resourcefulbees", "hive_break"));
            require(apicko != null && apicko.getMaxLevel() == 10, "Missing registered A-Pick-O");
            JsonArray cases = new JsonArray();
            proof.add("cases", cases);
            observe(new Trial(world, player, apicko, "neighbor-converts", new BlockPos(8, 64, 5), 0, false), port, old, cases);
            observe(new Trial(world, player, apicko, "neighbor-misses", new BlockPos(8, 64, 8), 1, false), port, old, cases);
            observe(new Trial(world, player, apicko, "neighbor-canceled", new BlockPos(8, 64, 11), 0, true), port, old, cases);
        } finally {
            FML.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            FML.handleServerStopped();
        }
    }

    private static void observe(Trial trial, ModContainer owner, boolean old, JsonArray cases) {
        ModContainer previous = Loader.instance().activeModContainer();
        Loader.instance().setActiveModContainer(owner); // Only attributes this witness to a loaded mod for EventBus registration.
        try {
            MinecraftForge.EVENT_BUS.register(trial);
        } finally {
            Loader.instance().setActiveModContainer(previous);
        }
        try {
            trial.harvest(old, cases);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(trial);
        }
    }

    public static final class Trial {
        private final WorldServer world;
        private final EntityPlayerMP player;
        private final Enchantment apicko;
        private final String lane;
        private final BlockPos outer, neighbor;
        private final int neighborRoll;
        private final boolean cancel;
        private final ItemStack outerPick = new ItemStack(Items.DIAMOND_PICKAXE);
        private final ItemStack neighborPick = new ItemStack(Items.DIAMOND_PICKAXE);
        private final List<String> order = new ArrayList<>(), eventDrops = new ArrayList<>();
        private boolean inNeighbor, neighborHarvested;

        Trial(WorldServer world, EntityPlayerMP player, Enchantment apicko, String lane,
              BlockPos outer, int neighborRoll, boolean cancel) {
            this.world = world;
            this.player = player;
            this.apicko = apicko;
            this.lane = lane;
            this.outer = outer;
            this.neighbor = outer.east();
            this.neighborRoll = neighborRoll;
            this.cancel = cancel;
            outerPick.addEnchantment(apicko, 10);
            outerPick.setItemDamage(outerPick.getMaxDamage()); // Native 1.12 break check is damage > maxDamage.
            neighborPick.addEnchantment(apicko, 1);
        }

        private void harvest(boolean old, JsonArray cases) {
            require(world.setBlockState(outer, Blocks.NETHERRACK.getDefaultState())
                    && world.setBlockState(neighbor, Blocks.GRASS.getDefaultState()), lane + ": cannot place trial blocks");
            player.setPosition(outer.getX() + .5D, outer.getY(), outer.getZ() + 2.5D);
            player.setHeldItem(EnumHand.MAIN_HAND, outerPick);
            Set<Entity> before = Collections.newSetFromMap(new IdentityHashMap<>());
            before.addAll(world.loadedEntityList);
            boolean removed = player.interactionManager.tryHarvestBlock(outer);
            List<String> drops = new ArrayList<>();
            for (Entity entity : world.loadedEntityList) {
                if (!before.contains(entity)) {
                    require(entity instanceof EntityItem && !entity.isDead, lane + ": unexpected spawned entity " + entity);
                    drops.add(item(((EntityItem) entity).getItem()));
                }
            }
            String outerBlock = block(outer), neighborBlock = block(neighbor);
            boolean outerBroken = outerPick.isEmpty() && player.getHeldItemMainhand().isEmpty();
            int neighborDamage = neighborPick.getItemDamage();
            JsonObject row = new JsonObject();
            row.addProperty("lane", lane);
            row.addProperty("outer_removed", removed);
            row.addProperty("outer_broken", outerBroken);
            row.addProperty("neighbor_harvested", neighborHarvested);
            row.addProperty("neighbor_damage", neighborDamage);
            row.addProperty("outer_block", outerBlock);
            row.addProperty("neighbor_block", neighborBlock);
            row.add("order", array(order));
            row.add("event_drops", array(eventDrops));
            row.add("spawned_drops", array(drops));
            cases.add(row);
            List<String> expectedOrder = cancel ? Arrays.asList("outer-break", "destroy-item", "neighbor-break", "outer-drops")
                    : Arrays.asList("outer-break", "destroy-item", "neighbor-break", "neighbor-drops", "outer-drops");
            List<String> expectedLoot = cancel ? Collections.singletonList(NETHER_LOOT) : Arrays.asList(DIRT_LOOT, NETHER_LOOT);
            String expectedNeighbor = cancel ? "minecraft:grass" : neighborRoll == 0 ? GRASS_NEST : "minecraft:air";
            require(order.equals(expectedOrder) && removed && outerBroken && neighborHarvested != cancel
                    && neighborDamage == (cancel ? 0 : 1), lane + ": wrong native ordering/wear: " + row);
            require(eventDrops.equals(expectedLoot) && drops.equals(expectedLoot), lane + ": ordinary loot changed: " + row);
            require(neighborBlock.equals(expectedNeighbor), lane + ": neighbor did not respect its own level/cancellation: " + row);
            require(outerBlock.equals(old ? "minecraft:air" : NETHER_NEST), lane + ": outer snapshot outcome differs: " + row);
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
        public void atBreak(BlockEvent.BreakEvent event) {
            if (event.getWorld() != world || event.getPlayer() != player) return;
            boolean inner = inNeighbor;
            require(event.getPos().equals(inner ? neighbor : outer) && !event.isCanceled()
                    && event.getState().getBlock() == (inner ? Blocks.GRASS : Blocks.NETHERRACK)
                    && player.getHeldItemMainhand() == (inner ? neighborPick : outerPick)
                    && level(player.getHeldItemMainhand()) == (inner ? 1 : 10), lane + ": wrong source, tool or cancellation");
            order.add(inner ? "neighbor-break" : "outer-break");
            if (inner && cancel) event.setCanceled(true);
        }

        @SubscribeEvent
        public void atDestroyedTool(PlayerDestroyItemEvent event) {
            if (event.getEntityPlayer() != player) return;
            require(!inNeighbor && order.equals(Collections.singletonList("outer-break"))
                    && event.getHand() == EnumHand.MAIN_HAND && event.getOriginal().getItem() == Items.DIAMOND_PICKAXE
                    && level(event.getOriginal()) == 10 && event.getOriginal().getItemDamage() == event.getOriginal().getMaxDamage()
                    && player.getHeldItemMainhand().isEmpty() && world.getBlockState(outer).getBlock() == Blocks.NETHERRACK,
                    lane + ": not the actual outer pre-removal tool-destroy event");
            order.add("destroy-item");
            player.setHeldItem(EnumHand.MAIN_HAND, neighborPick);
            inNeighbor = true;
            try {
                neighborHarvested = player.interactionManager.tryHarvestBlock(neighbor);
            } finally {
                inNeighbor = false;
                player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
            }
            require(world.getBlockState(outer).getBlock() == Blocks.NETHERRACK, lane + ": outer removed before nested return");
        }

        @SubscribeEvent(priority = EventPriority.LOW)
        public void atDrops(BlockEvent.HarvestDropsEvent event) {
            if (event.getWorld() != world || !(event.getPos().equals(outer) || event.getPos().equals(neighbor))) return;
            BlockPos pos = inNeighbor ? neighbor : outer;
            require(event.getPos().equals(pos) && event.getHarvester() == player && world.isAirBlock(pos)
                    && event.getState().getBlock() == (inNeighbor ? Blocks.GRASS : Blocks.NETHERRACK)
                    && event.getDropChance() == 1.0F && event.getFortuneLevel() == 0 && !event.isSilkTouching(),
                    lane + ": wrong native drops event");
            order.add(inNeighbor ? "neighbor-drops" : "outer-drops");
            event.getDrops().forEach(stack -> eventDrops.add(item(stack)));
            // Keep Forge's ordinary drops. Seed only the following production LOWEST listener's draw.
            int roll = inNeighbor ? neighborRoll : OUTER_ROLL;
            long seed = 0;
            while (new Random(seed).nextInt(100) != roll) seed++;
            world.rand.setSeed(seed);
        }

        private int level(ItemStack pick) { return EnchantmentHelper.getEnchantmentLevel(apicko, pick); }
        private String block(BlockPos pos) { return String.valueOf(world.getBlockState(pos).getBlock().getRegistryName()); }
    }

    private static JsonArray array(List<String> items) {
        JsonArray array = new JsonArray();
        items.forEach(array::add);
        return array;
    }

    private static String item(ItemStack stack) {
        require(!stack.hasTagCompound(), "Unexpected tagged harvest drop " + stack);
        return stack.getItem().getRegistryName() + "@" + stack.getMetadata() + "x" + stack.getCount();
    }

    private static ModContainer checkSource(String id, String jar, String version) {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && jar.equals(mod.getSource().getName()) && mod.getSource().getParentFile().getName().equals("mods")
                && (version == null || version.equals(mod.getVersion())), "Wrong loaded " + id);
        return mod;
    }

    private static boolean noDedicatedFiles() {
        return !Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties"));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
