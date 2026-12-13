package com.teamresourceful.resourcefulbees.enchantment;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.advancements.PlayerAdvancements;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemPickaxe;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.LaunchClassLoader;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.server.management.PlayerList;
import net.minecraft.stats.StatBase;
import net.minecraft.stats.StatisticsManagerServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.Test;
import xy177.farmersfuturedelight.common.block.BlockNetherNylium;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class HiveBreakNestedHarvestTest {
    @Test public void onlyTheMappedFfdWarpedStemConverts() throws Throwable {
        runIsolated("verifyFfdSourceMapping", new Class<?>[0]);
    }

    @Test public void bothNativeHarvestsCanConvert() throws Throwable { run(0, false); }

    @Test public void theNeighborsLevelOneMissDoesNotUseTheOuterLevelTen() throws Throwable { run(1, false); }

    @Test public void cancelingTheNestedHarvestLeavesTheOuterSnapshotUsable() throws Throwable { run(0, true); }

    @Test public void shovelCannotTriggerHiveBreakOnCrimsonNylium() throws Throwable {
        runIsolated("verifyFfdNylium", new Class<?>[] {boolean.class, String.class}, false, "shovel");
    }

    @Test public void axeCannotTriggerHiveBreakOnWarpedNylium() throws Throwable {
        runIsolated("verifyFfdNylium", new Class<?>[] {boolean.class, String.class}, true, "axe");
    }

    @Test public void woodenPickCanTriggerHiveBreakOnBothNyliumsEvenOnItsLastUse() throws Throwable {
        runIsolated("verifyFfdNylium", new Class<?>[] {boolean.class, String.class}, false, "pickaxe");
        runIsolated("verifyFfdNylium", new Class<?>[] {boolean.class, String.class}, true, "pickaxe");
    }

    @Test public void silkTouchStillRetainsFfdNyliumWithoutAnAPickORoll() throws Throwable {
        runIsolated("verifyFfdNylium", new Class<?>[] {boolean.class, String.class}, true, "silk");
    }

    private void run(int neighborRoll, boolean cancelNeighbor) throws Throwable {
        runIsolated("run", new Class<?>[] {int.class, boolean.class}, neighborRoll, cancelNeighbor);
    }

    private void runIsolated(String check, Class<?>[] parameters, Object... args) throws Throwable {
        // The mapped JAR omits FML's generated cancelable methods and per-event listener lists.
        // Run the stock event transformer in an isolated class loader without launching Minecraft.
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        URLClassLoader testLoader = (URLClassLoader) getClass().getClassLoader();
        try (LaunchClassLoader isolated = new LaunchClassLoader(testLoader.getURLs())) {
            thread.setContextClassLoader(isolated);
            isolated.registerTransformer("net.minecraftforge.fml.common.asm.transformers.EventSubscriptionTransformer");
            isolated.loadClass(Checks.class.getName()).getMethod(check, parameters).invoke(null, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final BlockPos OUTER = new BlockPos(8, 64, 8);
        private static final BlockPos NEIGHBOR = OUTER.east();

        public static void verifyFfdSourceMapping() {
            Bootstrap.register();
            Block stem = new Block(Material.WOOD).setRegistryName(new ResourceLocation("farmers_future_delight", "warped_stem"));
            Block hyphae = new Block(Material.WOOD).setRegistryName(new ResourceLocation("farmers_future_delight", "warped_hyphae"));
            assertEquals(NestMaterial.WARPED, HiveBreakConversions.target(stem.getDefaultState()));
            assertNull(HiveBreakConversions.target(hyphae.getDefaultState()));
        }

        public static void run(int neighborRoll, boolean cancelNeighbor) throws Exception {
            inWorld((server, world) -> verifyHarvest(server, world, neighborRoll, cancelNeighbor));
        }

        public static void verifyFfdNylium(boolean warped, String toolKind) throws Exception {
            inWorld((server, world) -> {
                Block block = createFfdNylium(warped);
                ForgeRegistries.BLOCKS.register(block);
                ForgeRegistries.ITEMS.register(new ItemBlock(block).setRegistryName(block.getRegistryName()));
                IBlockState state = block.getDefaultState();
                world.blocks.put(OUTER, state);

                EntityPlayerMP player = newPlayer(server, world);
                boolean shouldConvert = "pickaxe".equals(toolKind);
                boolean silk = "silk".equals(toolKind);
                Item item = "axe".equals(toolKind) ? Items.DIAMOND_AXE
                        : "shovel".equals(toolKind) ? Items.DIAMOND_SHOVEL : Items.WOODEN_PICKAXE;
                ItemStack tool = new ItemStack(item);
                if (shouldConvert) tool.setItemDamage(tool.getMaxDamage());
                tool.addEnchantment(silk ? Enchantments.SILK_TOUCH
                        : ForgeRegistries.ENCHANTMENTS.getValue(HiveBreakEnchantment.ID), silk ? 1 : 10);
                player.setHeldItem(EnumHand.MAIN_HAND, tool);

                // The mapped Forge drop path accepts even the wrong tools for FFD nylium.
                // Set the world RNG at the actual event; assert it is untouched if there should be no roll.
                int id = forgeBusId();
                BlockEvent.BreakEvent.class.newInstance().getListenerList().register(id, EventPriority.LOWEST,
                        event -> HiveBreakHandler.captureTool((BlockEvent.BreakEvent) event));
                long seed = seedForRoll(9);
                List<Long> nextRandomValues = new ArrayList<>();
                BlockEvent.HarvestDropsEvent.class.newInstance().getListenerList().register(id, EventPriority.LOWEST, event -> {
                    BlockEvent.HarvestDropsEvent harvest = (BlockEvent.HarvestDropsEvent) event;
                    assertSame(player, harvest.getHarvester());
                    assertEquals(OUTER, harvest.getPos());
                    assertSame(state, harvest.getState());
                    assertEquals(silk, harvest.isSilkTouching());
                    world.rand.setSeed(seed);
                    HiveBreakHandler.replaceAfterHarvest(harvest);
                    nextRandomValues.add(world.rand.nextLong());
                });

                assertTrue(player.interactionManager.tryHarvestBlock(OUTER));
                assertEquals("ordinary FFD loot", Collections.singletonList(
                        (silk ? block.getRegistryName().getResourcePath() : "netherrack") + ":1"), world.drops);
                NestMaterial material = warped ? NestMaterial.WARPED_NYLIUM : NestMaterial.CRIMSON_NYLIUM;
                assertSame("only a qualifying A-Pick-O tool can leave a nest",
                        shouldConvert ? PortContent.nest(material, HiveTier.ONE) : Blocks.AIR, world.getBlockState(OUTER).getBlock());
                Random expectedRandom = new Random(seed);
                if (shouldConvert) {
                    assertEquals(9, expectedRandom.nextInt(100));
                    assertEquals(EnumFacing.Plane.HORIZONTAL.random(expectedRandom),
                            world.getBlockState(OUTER).getValue(BlockHorizontal.FACING));
                    assertTrue("the last-use pick must be consumed", player.getHeldItemMainhand().isEmpty());
                } else {
                    assertEquals(1, player.getHeldItemMainhand().getItemDamage());
                }
                assertEquals("ineligible tools must not roll", Collections.singletonList(expectedRandom.nextLong()), nextRandomValues);
            });
        }

        private static Block createFfdNylium(boolean warped) throws ReflectiveOperationException {
            // Without the FML tweaker, supply the mapped name of FFD's literal SRG creative-tab field.
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
            Field classes = FMLDeobfuscatingRemapper.class.getDeclaredField("classNameBiMap");
            Field fields = FMLDeobfuscatingRemapper.class.getDeclaredField("fieldNameMaps");
            Field methods = FMLDeobfuscatingRemapper.class.getDeclaredField("methodNameMaps");
            classes.setAccessible(true);
            fields.setAccessible(true);
            methods.setAccessible(true);
            Object oldClasses = classes.get(remapper), oldFields = fields.get(remapper), oldMethods = methods.get(remapper);
            try {
                classes.set(remapper, ImmutableBiMap.of(tabs, tabs));
                fields.set(remapper, ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
                methods.set(remapper, ImmutableMap.of());
                return new BlockNetherNylium(warped);
            } finally {
                classes.set(remapper, oldClasses);
                fields.set(remapper, oldFields);
                methods.set(remapper, oldMethods);
            }
        }

        @FunctionalInterface
        private interface WorldCheck {
            void check(MemoryServer server, MemoryWorld world) throws Exception;
        }

        private static void inWorld(WorldCheck check) throws Exception {
            Bootstrap.register();
            HiveBreakEnchantment.register(new RegistryEvent.Register<>(GameData.ENCHANTMENTS, ForgeRegistries.ENCHANTMENTS));
            Field defaults = ResourcefulBees.class.getDeclaredField("bundledDefaults");
            defaults.setAccessible(true);
            defaults.set(null, BundledDefaults.load());
            PortContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            DimensionManager.init();
            MemoryServer server = new MemoryServer();
            MemoryWorld world = new MemoryWorld(server);
            try {
                check.check(server, world);
            } finally {
                DimensionManager.setWorld(0, null, server);
            }
        }

        private static EntityPlayerMP newPlayer(MemoryServer server, MemoryWorld world) {
            EntityPlayerMP player = new EntityPlayerMP(server, world, new GameProfile(new UUID(0, 1), "NestedHarvest"),
                    new PlayerInteractionManager(world)) {
                @Override public void addStat(StatBase stat, int amount) {}
            };
            new NetHandlerPlayServer(server, new NetworkManager(EnumPacketDirection.SERVERBOUND), player) {
                @Override public void sendPacket(Packet<?> packet) {} // No live connection.
            };
            player.interactionManager.initializeGameType(GameType.SURVIVAL);
            return player;
        }

        private static int forgeBusId() throws ReflectiveOperationException {
            Field bus = EventBus.class.getDeclaredField("busID");
            bus.setAccessible(true);
            return bus.getInt(MinecraftForge.EVENT_BUS);
        }

        private static long seedForRoll(int roll) {
            long seed = 0;
            while (new Random(seed).nextInt(100) != roll) seed++;
            return seed;
        }

        private static void verifyHarvest(MemoryServer server, MemoryWorld world, int neighborRoll, boolean cancelNeighbor) throws Exception {
            List<String> order = new ArrayList<>();
            EntityPlayerMP player = newPlayer(server, world);
            IBlockState netherrack = Blocks.NETHERRACK.getDefaultState();
            IBlockState grass = Blocks.GRASS.getDefaultState();
            world.blocks.put(OUTER, netherrack);
            world.blocks.put(NEIGHBOR, grass);

            Enchantment enchantment = ForgeRegistries.ENCHANTMENTS.getValue(HiveBreakEnchantment.ID);
            ItemStack innerTool = new ItemStack(Items.DIAMOND_PICKAXE);
            innerTool.addEnchantment(enchantment, 1);
            Item tool = new ItemPickaxe(Item.ToolMaterial.DIAMOND) {
                @Override public boolean onBlockDestroyed(ItemStack stack, World level, IBlockState state, BlockPos pos, EntityLivingBase miner) {
                    assertSame(player, miner);
                    assertEquals(OUTER, pos);
                    order.add("tool callback");
                    player.setHeldItem(EnumHand.MAIN_HAND, innerTool);
                    try {
                        assertEquals(!cancelNeighbor, player.interactionManager.tryHarvestBlock(NEIGHBOR));
                    } finally {
                        player.setHeldItem(EnumHand.MAIN_HAND, stack);
                    }
                    return super.onBlockDestroyed(stack, level, state, pos, miner);
                }
            }.setRegistryName(new ResourceLocation("rb_test", "nested_pickaxe"));
            ForgeRegistries.ITEMS.register(tool);
            ItemStack outerTool = new ItemStack(tool);
            outerTool.addEnchantment(enchantment, 10);
            player.setHeldItem(EnumHand.MAIN_HAND, outerTool);

            int id = forgeBusId();
            BlockEvent.BreakEvent breakType = BlockEvent.BreakEvent.class.newInstance();
            assertTrue("The stock Forge event transformer is required", breakType.isCancelable());
            breakType.getListenerList().register(id, EventPriority.HIGHEST, event -> {
                BlockEvent.BreakEvent breaking = (BlockEvent.BreakEvent) event;
                boolean inner = breaking.getPos().equals(NEIGHBOR);
                assertSame(inner ? innerTool : outerTool, breaking.getPlayer().getHeldItemMainhand());
                order.add(inner ? "neighbor break" : "outer break");
                if (inner && cancelNeighbor) breaking.setCanceled(true);
            });
            breakType.getListenerList().register(id, EventPriority.LOWEST, event -> HiveBreakHandler.captureTool((BlockEvent.BreakEvent) event));
            installHarvestListener(world, player, order, id, neighborRoll);

            assertTrue(player.interactionManager.tryHarvestBlock(OUTER));
            assertEquals(cancelNeighbor ? Arrays.asList("outer break", "tool callback", "neighbor break", "outer drops")
                    : Arrays.asList("outer break", "tool callback", "neighbor break", "neighbor drops", "outer drops"), order);
            assertEquals(cancelNeighbor ? Arrays.asList("netherrack:1") : Arrays.asList("dirt:1", "netherrack:1"), world.drops);
            assertEquals(1, outerTool.getItemDamage());
            assertEquals(cancelNeighbor ? 0 : 1, innerTool.getItemDamage());
            IBlockState expectedNeighbor = grass;
            if (!cancelNeighbor) {
                expectedNeighbor = neighborRoll == 0 ? PortContent.nest(NestMaterial.GRASS, HiveTier.ONE).getDefaultState()
                        : Blocks.AIR.getDefaultState();
            }
            assertSame(expectedNeighbor.getBlock(), world.getBlockState(NEIGHBOR).getBlock());
            assertSame("The outer harvest must keep its level X snapshot", PortContent.nest(NestMaterial.NETHERRACK, HiveTier.ONE),
                    world.getBlockState(OUTER).getBlock());
        }

        private static void installHarvestListener(MemoryWorld world, EntityPlayerMP player, List<String> order,
                                                   int busId, int neighborRoll) throws Exception {
            BlockEvent.HarvestDropsEvent.class.newInstance().getListenerList().register(busId, EventPriority.LOWEST, event -> {
                BlockEvent.HarvestDropsEvent harvest = (BlockEvent.HarvestDropsEvent) event;
                boolean inner = harvest.getPos().equals(NEIGHBOR);
                assertSame(player, harvest.getHarvester());
                assertTrue(world.isAirBlock(harvest.getPos()));
                order.add(inner ? "neighbor drops" : "outer drops");
                int roll = inner ? neighborRoll : 9;
                world.rand.setSeed(seedForRoll(roll));
                HiveBreakHandler.replaceAfterHarvest(harvest);
            });
        }
    }

    private static final class MemoryWorld extends WorldServer {
        final Map<BlockPos, IBlockState> blocks = new HashMap<>();
        final List<String> drops = new ArrayList<>();

        MemoryWorld(MemoryServer server) {
            super(server, new SaveHandlerMP(), new WorldInfo(new WorldSettings(0, GameType.SURVIVAL, false, false,
                    WorldType.FLAT), "nested-harvest-unit"), 0, new Profiler());
        }

        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override public File getChunkSaveLocation() {
            // Forge probes <chunk-save>/data. Point it at a regular file so the fixture has no save directory.
            return new File(System.getProperty("java.home"), "lib/rt.jar");
        }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override public BlockPos getTopSolidOrLiquidBlock(BlockPos pos) { return pos; }
        @Override public IBlockState getBlockState(BlockPos pos) { return blocks.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public TileEntity getTileEntity(BlockPos pos) { return null; }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) { return blocks.put(pos.toImmutable(), state) != state; }
        @Override public void playEvent(EntityPlayer player, int type, BlockPos pos, int data) {}
        @Override public boolean spawnEntity(Entity entity) {
            ItemStack item = ((EntityItem) entity).getItem();
            return drops.add(item.getItem().getRegistryName().getResourcePath() + ":" + item.getCount());
        }
    }

    private static final class MemoryServer extends MinecraftServer {
        MemoryServer() {
            super(new File("."), Proxy.NO_PROXY, new DataFixer(0), null, null, null, null);
            setPlayerList(new PlayerList(this) {
                @Override public StatisticsManagerServer getPlayerStatsFile(EntityPlayer player) { return null; }
                @Override public PlayerAdvancements getPlayerAdvancements(EntityPlayerMP player) { return null; }
            });
        }

        @Override public boolean init() { throw new AssertionError("Do not start Minecraft in this test"); }
        @Override public boolean canStructuresSpawn() { return false; }
        @Override public GameType getGameType() { return GameType.SURVIVAL; }
        @Override public EnumDifficulty getDifficulty() { return EnumDifficulty.NORMAL; }
        @Override public boolean isHardcore() { return false; }
        @Override public int getOpPermissionLevel() { return 0; }
        @Override public boolean shouldBroadcastRconToOps() { return false; }
        @Override public boolean shouldBroadcastConsoleToOps() { return false; }
        @Override public boolean isDedicatedServer() { return false; }
        @Override public boolean shouldUseNativeTransport() { return false; }
        @Override public boolean isCommandBlockEnabled() { return false; }
        @Override public String shareToLAN(GameType mode, boolean commands) { throw new AssertionError("No network in JUnit"); }
    }
}
