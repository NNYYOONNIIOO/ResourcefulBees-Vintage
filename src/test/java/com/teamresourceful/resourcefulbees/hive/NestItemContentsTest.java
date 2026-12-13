package com.teamresourceful.resourcefulbees.hive;

import com.google.common.base.Predicate;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.HiveTools;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.advancements.PlayerAdvancements;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.LaunchClassLoader;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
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
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.annotation.Nullable;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

public class NestItemContentsTest {
    private static LaunchClassLoader isolated;
    private static Class<?> checks;

    @BeforeClass public static void bootstrap() throws Throwable {
        // The mapped Forge JAR needs per-event listener lists for tryHarvestBlock.
        isolated = new LaunchClassLoader(((URLClassLoader) NestItemContentsTest.class.getClassLoader()).getURLs());
        isolated.registerTransformer("net.minecraftforge.fml.common.asm.transformers.EventSubscriptionTransformer");
        checks = isolated.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void close() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void silkTouchDoesNotCarryTheNextCombHarvest() throws Throwable { run("silkTouch"); }
    @Test public void creativeCarryUsesTheHoneyLevelAndNotTheQueue() throws Throwable { run("creativeCarry"); }
    @Test public void creativeBreakDoesNotDropABeeFreeLevelZeroNest() throws Throwable { run("creativeLevelZero"); }
    @Test public void ordinaryDropsAndEmptySilkTouchDropsStayPlain() throws Throwable { run("plainDrops"); }
    @Test public void creativeCarryKeepsOccupantsEvenAtZeroHoney() throws Throwable { run("creativeOccupant"); }
    @Test public void theNextNectarDeliveryRecalculatesFromTheNewQueue() throws Throwable { run("nectarDelivery"); }
    @Test public void aReadyResidentStaysAtTheFirstNightTick() throws Throwable { run("overworldDusk"); }
    @Test public void aReadyResidentWaitsUntilTheFirstMorningTickOfTheNextDay() throws Throwable { run("overworldDawn"); }
    @Test public void rainFadeKeepsTheSameResidentAndDeliversOnceAfterTheExitClears() throws Throwable { run("overworldRainFade"); }
    @Test public void aReadyResidentCanDeliverInTheNether() throws Throwable { run("netherNectar"); }
    @Test public void aReadyResidentCanDeliverInTheEnd() throws Throwable { run("endNectar"); }
    @Test public void upgradingAPlacedNestRecalculatesFromTheNewQueue() throws Throwable { run("upgradePlaced"); }
    @Test public void aWorldSaveStillKeepsTheCombQueueAndSmokeFlag() throws Throwable { run("worldSave"); }
    @Test public void eachUntargetedRoamingBeeChoosesANearbyPlayerAtFinalHarvest() throws Throwable { run("roamingBees"); }
    @Test public void emergencyHarvestReleaseDoesNotAssignTheHarvesterAsATarget() throws Throwable { run("emergencyHarvest"); }
    @Test public void smokeOrNoResidentsSuppressHarvestAnger() throws Throwable { run("suppressHarvestAnger"); }
    @Test public void scrapingDefersAngerAndReleaseUntilTheLastComb() throws Throwable { run("finalScrape"); }

    private static void run(String method) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(method).invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final BlockPos SITE = new BlockPos(8, 70, 8);
        private static final BlockPos DESTINATION = SITE.east(3);

        public static void register() throws Exception {
            Bootstrap.register();
            Field defaults = ResourcefulBees.class.getDeclaredField("bundledDefaults");
            defaults.setAccessible(true);
            BundledDefaults catalog = BundledDefaults.load();
            defaults.set(null, catalog);
            PortContent.loadCombVariations(catalog);
            BeeContent.load(catalog);
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
            PortContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            PortContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            HiveTools.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            GameRegistry.registerTileEntity(TileResourcefulNest.class, PortContent.id("tiered_beehive"));
            PortConfig.allowShears = true;
            DimensionManager.init();
        }

        public static void silkTouch() {
            for (HiveTier tier : HiveTier.values()) {
                try (Fixture game = new Fixture()) {
                    NBTTagList residents = game.fill(tier, tier.maxCombs() - 1, true, true);
                    assertEquals(5, game.comparator(SITE));
                    ItemStack packed = game.breakNest(SITE, GameType.SURVIVAL, true);
                    NBTTagCompound itemContents = packed.getSubCompound("BlockEntityTag");
                    TileResourcefulNest placed = game.place(packed);
                    assertEquals("Full comparator signal survives movement for " + tier, 5, game.comparator(DESTINATION));
                    assertEquals(5, placed.getUpdatePacket().getNbtCompound().getInteger("HoneyLevel"));
                    assertEquals(residents, list(save(placed), "Bees"));
                    TileResourcefulNest reloaded = game.reload(DESTINATION);
                    assertEquals("Full comparator signal survives tile reload for " + tier, 5, game.comparator(DESTINATION));
                    assertEquals(residents, list(save(reloaded), "Bees"));
                    boolean carriedSmoke = reloaded.isSedated();

                    // Isolate the harvest from emergency release; smoke is reapplied at the new site.
                    reloaded.smokeHive();
                    ItemStack shears = new ItemStack(Items.SHEARS);
                    game.activate(shears);
                    assertEquals("A relocated " + tier + " must not yield its old pending combs", 0, game.world.spawned.size());
                    assertEquals(1, shears.getItemDamage());
                    assertEquals(0, game.comparator(DESTINATION));
                    assertFalse("The original site's smoke must not travel with the item", carriedSmoke);
                    assertNotNull(itemContents);
                    assertEquals(new HashSet<>(Arrays.asList("Bees", "CarriedHoneyLevel")), itemContents.getKeySet());
                    assertEquals(0, reloaded.getUpdatePacket().getNbtCompound().getInteger("HoneyLevel"));
                    assertEquals(residents, list(save(reloaded), "Bees"));
                }
            }
        }

        public static void creativeCarry() {
            try (Fixture game = new Fixture()) {
                game.fill(HiveTier.TWO, 4, false, false);
                assertEquals(2, game.comparator(SITE));
                TileResourcefulNest placed = game.place(game.breakNest(SITE, GameType.CREATIVE, false));
                assertEquals(2, game.comparator(DESTINATION));
                assertEquals("Creative drops also omit the queue", 0, list(save(placed), "Honeycombs").tagCount());
                assertEquals(0, list(save(placed), "Bees").tagCount());
                // There is nothing in the tile's queues now; the remaining honey level alone qualifies.
                ItemStack packedAgain = game.breakNest(DESTINATION, GameType.CREATIVE, false);
                game.place(packedAgain);
                assertEquals(2, game.comparator(DESTINATION));
            }
        }

        public static void creativeLevelZero() {
            try (Fixture game = new Fixture()) {
                game.fill(HiveTier.FOUR, 1, false, false);
                assertEquals(0, game.comparator(SITE));
                game.remove(SITE, GameType.CREATIVE, false);
                assertTrue("A hidden comb is not honey level or an occupant", game.world.spawned.isEmpty());
            }
        }

        public static void plainDrops() {
            try (Fixture game = new Fixture()) {
                game.fill(HiveTier.ONE, 4, false, false);
                ItemStack ordinary = game.breakNest(SITE, GameType.SURVIVAL, false);
                assertFalse(ordinary.hasTagCompound());
                game.fill(HiveTier.ONE, 0, false, false);
                ItemStack emptySilkTouch = game.breakNest(SITE, GameType.SURVIVAL, true);
                assertTrue(ItemStack.areItemStacksEqual(ordinary, emptySilkTouch));
                game.place(ordinary);
                assertEquals(0, game.comparator(DESTINATION));
            }
        }

        public static void creativeOccupant() {
            try (Fixture game = new Fixture()) {
                NBTTagList residents = game.fill(HiveTier.ONE, 0, true, false);
                TileResourcefulNest placed = game.place(game.breakNest(SITE, GameType.CREATIVE, false));
                assertEquals(0, game.comparator(DESTINATION));
                assertEquals(residents, list(save(placed), "Bees"));
            }
        }

        public static void nectarDelivery() {
            try (Fixture game = new Fixture()) {
                NBTTagList residents = game.fill(HiveTier.ONE, 3, true, false);
                TileResourcefulNest placed = game.place(game.breakNest(SITE, GameType.SURVIVAL, true));
                assertEquals(3, game.comparator(DESTINATION));
                NBTTagCompound readyToRelease = save(placed);
                NBTTagCompound resident = list(readyToRelease, "Bees").getCompoundTagAt(0);
                resident.setInteger("TicksInHive", resident.getInteger("MinOccupationTicks") + 1);
                placed.readFromNBT(readyToRelease);

                placed.update();
                assertEquals(1, game.world.spawned.size());
                assertTrue(game.world.spawned.get(0) instanceof EntityResourcefulBee);
                assertEquals(residents.getCompoundTagAt(0).getCompoundTag("EntityData").getUniqueId("UUID"),
                        game.world.spawned.get(0).getUniqueID());
                NBTTagCompound after = save(placed);
                assertEquals(0, list(after, "Bees").tagCount());
                NBTTagList combs = list(after, "Honeycombs");
                assertEquals("Only the newly delivered comb should be in the queue", 1, combs.tagCount());
                assertSame(PortContent.coalComb(), new ItemStack(combs.getCompoundTagAt(0)).getItem());
                assertEquals(1, game.comparator(DESTINATION));
            }
        }

        public static void upgradePlaced() {
            try (Fixture game = new Fixture()) {
                NBTTagList residents = game.fill(HiveTier.ONE, 3, true, false);
                game.place(game.breakNest(SITE, GameType.SURVIVAL, true));
                assertEquals(3, game.comparator(DESTINATION));
                game.activate(new ItemStack(PortContent.upgradeFor(HiveTier.TWO)));
                IBlockState state = game.world.getBlockState(DESTINATION);
                assertSame(PortContent.nest(NestMaterial.OAK, HiveTier.TWO), state.getBlock());
                NBTTagCompound upgraded = save(game.world.getTileEntity(DESTINATION));
                assertEquals(residents, list(upgraded, "Bees"));
                assertEquals(0, list(upgraded, "Honeycombs").tagCount());
                assertEquals(0, game.comparator(DESTINATION));
            }
        }

        public static void worldSave() {
            try (Fixture game = new Fixture()) {
                NBTTagList residents = game.fill(HiveTier.ONE, 3, true, true);
                NBTTagCompound before = save(game.world.getTileEntity(SITE));
                TileResourcefulNest loaded = game.reload(SITE);
                assertEquals(5, game.comparator(SITE));
                assertEquals(residents, list(save(loaded), "Bees"));
                assertEquals(3, list(save(loaded), "Honeycombs").tagCount());
                assertEquals(before, save(loaded));
                assertTrue(loaded.isSedated());
            }
        }

        public static void roamingBees() {
            try (Fixture game = new Fixture()) {
                game.fill(HiveTier.ONE, 4, true, false, false);
                EntityPlayerMP bystander = game.observePlayer("Nearby", SITE.south(2));
                EntityPlayerMP outsidePlayer = game.observePlayer("FarAway", SITE.south(12));
                EntityResourcefulBee first = game.observeBee(SITE.east(2));
                EntityResourcefulBee alreadyTargeting = game.observeBee(SITE.east(3));
                alreadyTargeting.setBeeAttacker(outsidePlayer, 500);
                assertSame(outsidePlayer, alreadyTargeting.getAttackTarget());
                EntityResourcefulBee second = game.observeBee(SITE.north(2));
                EntityResourcefulBee outsideBee = game.observeBee(SITE.east(12));
                // After four comb position draws (three doubles each), seed 2 picks indices 1 then 0.
                game.world.rand.setSeed(2L);
                ItemStack shears = new ItemStack(Items.SHEARS);
                assertTrue(game.activate(SITE, shears));
                assertSame("The harvester is not automatically the target", bystander, first.getAttackTarget());
                assertSame(game.player, second.getAttackTarget());
                assertSame(outsidePlayer, alreadyTargeting.getAttackTarget());
                assertNull(outsideBee.getAttackTarget());
                assertEquals(1, shears.getItemDamage());
                assertEquals(4, game.world.spawned.stream().filter(EntityItem.class::isInstance).count());
                assertEquals(0, game.comparator(SITE));
            }
        }

        public static void emergencyHarvest() {
            try (Fixture game = new Fixture()) {
                game.fill(HiveTier.ONE, 4, false, false);
                TileResourcefulNest nest = (TileResourcefulNest) game.world.getTileEntity(SITE);
                EntityResourcefulBee resident = game.newCoalBee(SITE.west(2));
                resident.setHasNectar(true);
                assertTrue(nest.tryEnter(resident));
                assertTrue(resident.isDead);
                assertEquals(1, list(save(nest), "Bees").tagCount());
                game.world.setBlockState(SITE.west(), Blocks.STONE.getDefaultState(), 3);
                assertTrue(game.activate(SITE, new ItemStack(Items.SHEARS)));
                EntityResourcefulBee released = (EntityResourcefulBee) game.world.spawned.stream()
                        .filter(EntityResourcefulBee.class::isInstance).findFirst().orElseThrow(AssertionError::new);
                assertEquals(resident.getUniqueID(), released.getUniqueID());
                assertTrue("The harvester is in the old direct-targeting range", released.getDistanceSq(game.player) <= 16.0D);
                assertNull("Emergency harvest releases a resident without assigning it a target", released.getAttackTarget());
                assertNull(released.getAngerTarget());
                assertTrue("An emergency exit does not deliver the resident's nectar", released.hasNectar());
                assertEquals(0, list(save(nest), "Bees").tagCount());
            }
        }

        public static void suppressHarvestAnger() {
            for (boolean smoked : new boolean[] { false, true }) {
                try (Fixture game = new Fixture()) {
                    // Unsmoked empty nest vs a smoked nest with residents.
                    NBTTagList residents = game.fill(HiveTier.ONE, 4, smoked, false, smoked);
                    EntityResourcefulBee roaming = game.observeBee(SITE.east(2));
                    assertTrue(game.activate(SITE, new ItemStack(Items.SHEARS)));
                    assertNull(roaming.getAttackTarget());
                    assertEquals(residents, list(save(game.world.getTileEntity(SITE)), "Bees"));
                    assertEquals(0, game.comparator(SITE));
                    assertEquals(4, game.world.spawned.size());
                }
            }
        }

        public static void finalScrape() {
            try (Fixture game = new Fixture()) {
                NBTTagList residents = game.fill(HiveTier.ONE, 2, true, true, false);
                EntityResourcefulBee roaming = game.observeBee(SITE.east(2));
                ItemStack scraper = new ItemStack(HiveTools.scraper());
                assertFalse(game.activate(SITE, scraper));
                assertNull(roaming.getAttackTarget());
                assertEquals(residents, list(save(game.world.getTileEntity(SITE)), "Bees"));
                assertEquals(5, game.comparator(SITE));
                assertTrue(game.activate(SITE, scraper));
                assertSame(game.player, roaming.getAttackTarget());
                assertEquals(0, list(save(game.world.getTileEntity(SITE)), "Bees").tagCount());
                assertEquals(0, game.comparator(SITE));
                assertEquals(2, game.world.spawned.stream().filter(EntityItem.class::isInstance).count());
            }
        }

        public static void overworldDusk() {
            try (Fixture game = new Fixture()) {
                UUID resident = game.readyCoalBee();
                game.world.setWorldTime(12542);
                game.world.calculateInitialSkylight();
                game.assertWaiting(resident);
                game.world.setWorldTime(12541); // A /time change can cross the boundary in either direction.
                game.world.calculateInitialSkylight();
                game.assertDelivered(resident);
            }
        }

        public static void overworldDawn() {
            try (Fixture game = new Fixture()) {
                UUID resident = game.readyCoalBee();
                game.world.setWorldTime(24000 + 23459);
                game.world.calculateInitialSkylight();
                game.assertWaiting(resident);
                game.world.setWorldTime(24000 + 23460);
                game.world.calculateInitialSkylight();
                game.assertDelivered(resident);
            }
        }

        public static void overworldRainFade() {
            try (Fixture game = new Fixture()) {
                UUID resident = game.readyCoalBee();
                game.world.setWorldTime(6000);
                game.world.setRainStrength(0.01F);
                game.world.calculateInitialSkylight();
                game.assertWaiting(resident);
                NBTTagList before = list(save(game.world.getTileEntity(SITE)), "Bees");
                assertEquals(before, list(save(game.reload(SITE)), "Bees"));

                game.world.setRainStrength(1.0F);
                game.world.setThunderStrength(1.0F);
                game.world.calculateInitialSkylight();
                game.assertWaiting(resident);
                game.world.setThunderStrength(0.0F);
                game.world.setRainStrength(0.0F);
                game.world.calculateInitialSkylight();

                game.world.setBlockState(SITE.west(), Blocks.STONE.getDefaultState(), 3);
                game.assertWaiting(resident);
                game.world.setBlockState(SITE.west(), Blocks.AIR.getDefaultState(), 3);
                game.assertDelivered(resident);
            }
        }

        public static void netherNectar() { fixedSkyNectar(-1); }
        public static void endNectar() { fixedSkyNectar(1); }

        private static void fixedSkyNectar(int dimension) {
            try (Fixture game = new Fixture(dimension)) {
                UUID resident = game.readyCoalBee();
                game.world.setWorldTime(18000);
                game.world.calculateInitialSkylight();
                game.assertDelivered(resident);
            }
        }

        private static NBTTagCompound save(TileEntity tile) { return tile.writeToNBT(new NBTTagCompound()); }

        private static NBTTagList list(NBTTagCompound tag, String name) {
            return tag.getTagList(name, Constants.NBT.TAG_COMPOUND);
        }

        private static final class Fixture implements AutoCloseable {
            final MemoryServer server = new MemoryServer();
            final MemoryWorld world;
            final EntityPlayerMP player;

            Fixture() { this(0); }

            Fixture(int dimension) {
                world = new MemoryWorld(server, dimension);
                player = new EntityPlayerMP(server, world, new GameProfile(new UUID(0, 84), "HiveItemContents"),
                        new PlayerInteractionManager(world)) {
                    @Override public void addStat(StatBase stat, int amount) {}
                };
                new NetHandlerPlayServer(server, new NetworkManager(EnumPacketDirection.SERVERBOUND), player) {
                    @Override public void sendPacket(Packet<?> packet) {} // No live connection.
                };
                player.interactionManager.initializeGameType(GameType.SURVIVAL);
                observeAt(player, SITE.east());
                world.setBlockState(DESTINATION.down(), Blocks.STONE.getDefaultState(), 3);
            }

            void observeAt(Entity entity, BlockPos pos) {
                entity.setPosition(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
                world.observed.add(entity);
            }

            EntityPlayerMP observePlayer(String name, BlockPos pos) {
                EntityPlayerMP nearby = new EntityPlayerMP(server, world, new GameProfile(UUID.randomUUID(), name),
                        new PlayerInteractionManager(world));
                observeAt(nearby, pos);
                return nearby;
            }

            EntityResourcefulBee newCoalBee(BlockPos pos) {
                EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.id("coal_bee"), world);
                assertNotNull(bee);
                bee.setPosition(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
                return bee;
            }

            EntityResourcefulBee observeBee(BlockPos pos) {
                EntityResourcefulBee bee = newCoalBee(pos);
                world.observed.add(bee);
                return bee;
            }

            NBTTagList fill(HiveTier tier, int combCount, boolean occupied, boolean scraped) {
                return fill(tier, combCount, occupied, scraped, occupied);
            }

            NBTTagList fill(HiveTier tier, int combCount, boolean occupied, boolean scraped, boolean smoked) {
                BlockResourcefulNest block = PortContent.nest(NestMaterial.OAK, tier);
                world.setBlockState(SITE, block.getDefaultState().withProperty(BlockHorizontal.FACING, EnumFacing.WEST), 3);
                TileEntity nest = world.getTileEntity(SITE);
                NBTTagCompound data = save(nest);
                NBTTagList combs = new NBTTagList();
                for (int i = 0; i < combCount; i++) combs.appendTag(new ItemStack(PortContent.coalComb()).writeToNBT(new NBTTagCompound()));
                data.setTag("Honeycombs", combs);
                if (scraped) data.setBoolean("ScrapeInProgress", true);
                NBTTagList bees = new NBTTagList();
                if (occupied) {
                    NBTTagCompound bee = new NBTTagCompound();
                    bee.setString("id", "resourcefulbees:coal_bee");
                    bee.setUniqueId("UUID", new UUID(0, 840 + tier.number()));
                    bee.setString("CustomName", "R84 Resident");
                    bee.setBoolean("HasNectar", true);
                    NBTTagCompound occupant = new HiveOccupant(bee, tier.minimumOccupation(600, true)).write();
                    occupant.setInteger("TicksInHive", 42);
                    bees.appendTag(occupant);
                }
                data.setBoolean("smoked", smoked);
                data.setTag("Bees", bees);
                nest.readFromNBT(data);
                return bees;
            }

            UUID readyCoalBee() {
                fill(HiveTier.ONE, 0, false, false);
                TileResourcefulNest nest = (TileResourcefulNest) world.getTileEntity(SITE);
                EntityResourcefulBee bee = newCoalBee(SITE.west(2));
                bee.setHasNectar(true);
                assertTrue(nest.tryEnter(bee));
                NBTTagCompound stored = save(nest);
                NBTTagCompound occupant = list(stored, "Bees").getCompoundTagAt(0);
                occupant.setInteger("TicksInHive", occupant.getInteger("MinOccupationTicks") + 1);
                nest.readFromNBT(stored);
                return bee.getUniqueID();
            }

            void assertWaiting(UUID id) {
                TileResourcefulNest nest = (TileResourcefulNest) world.getTileEntity(SITE);
                nest.update();
                assertTrue("Bee must not leave yet", world.spawned.isEmpty());
                NBTTagCompound tag = save(nest);
                assertEquals(0, list(tag, "Honeycombs").tagCount());
                NBTTagList bees = list(tag, "Bees");
                assertEquals(1, bees.tagCount());
                NBTTagCompound entity = bees.getCompoundTagAt(0).getCompoundTag("EntityData");
                assertEquals(id, entity.getUniqueId("UUID"));
                assertTrue(entity.getBoolean("HasNectar"));
            }

            void assertDelivered(UUID id) {
                TileResourcefulNest nest = (TileResourcefulNest) world.getTileEntity(SITE);
                nest.update();
                nest.update(); // An already delivered resident must not duplicate its output.
                assertEquals(1, world.spawned.size());
                EntityResourcefulBee released = (EntityResourcefulBee) world.spawned.get(0);
                assertEquals(id, released.getUniqueID());
                assertFalse(released.hasNectar());
                NBTTagCompound tag = save(nest);
                assertEquals(0, list(tag, "Bees").tagCount());
                NBTTagList combs = list(tag, "Honeycombs");
                assertEquals(1, combs.tagCount());
                assertSame(PortContent.coalComb(), new ItemStack(combs.getCompoundTagAt(0)).getItem());
            }

            void remove(BlockPos pos, GameType mode, boolean silk) {
                player.interactionManager.setGameType(mode);
                ItemStack tool = new ItemStack(Items.DIAMOND_AXE);
                if (silk) tool.addEnchantment(Enchantments.SILK_TOUCH, 1);
                player.setHeldItem(EnumHand.MAIN_HAND, tool);
                assertTrue(player.interactionManager.tryHarvestBlock(pos));
                assertTrue(world.isAirBlock(pos));
                assertNull(world.getTileEntity(pos));
            }

            ItemStack breakNest(BlockPos pos, GameType mode, boolean silk) {
                Block block = world.getBlockState(pos).getBlock();
                remove(pos, mode, silk);
                assertEquals("A retained nest yields one item and no released bee", 1, world.spawned.size());
                Entity entity = world.spawned.remove(0);
                assertTrue(entity instanceof EntityItem);
                ItemStack drop = ((EntityItem) entity).getItem();
                assertSame(block, ((ItemBlock) drop.getItem()).getBlock());
                assertEquals(1, drop.getCount());
                return new ItemStack(drop.writeToNBT(new NBTTagCompound()));
            }

            TileResourcefulNest place(ItemStack stack) {
                player.interactionManager.setGameType(GameType.SURVIVAL);
                player.setHeldItem(EnumHand.MAIN_HAND, stack);
                assertEquals(EnumActionResult.SUCCESS, stack.getItem().onItemUse(player, world, DESTINATION.down(),
                        EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 1F, 0.5F));
                assertTrue(stack.isEmpty());
                assertEquals(player.getHorizontalFacing().getOpposite(),
                        world.getBlockState(DESTINATION).getValue(BlockHorizontal.FACING));
                return (TileResourcefulNest) world.getTileEntity(DESTINATION);
            }

            TileResourcefulNest reload(BlockPos pos) {
                TileEntity saved = world.getTileEntity(pos);
                TileEntity restored = TileEntity.create(world, save(saved));
                assertNotSame(saved, restored);
                assertTrue(restored instanceof TileResourcefulNest);
                world.setTileEntity(pos, restored);
                return (TileResourcefulNest) restored;
            }

            void activate(ItemStack held) { assertTrue(activate(DESTINATION, held)); }

            boolean activate(BlockPos pos, ItemStack held) {
                player.setHeldItem(EnumHand.MAIN_HAND, held);
                IBlockState state = world.getBlockState(pos);
                return state.getBlock().onBlockActivated(world, pos, state, player,
                        EnumHand.MAIN_HAND, EnumFacing.NORTH, 0.5F, 0.5F, 0.5F);
            }

            int comparator(BlockPos pos) { return world.getBlockState(pos).getComparatorInputOverride(world, pos); }

            @Override public void close() { DimensionManager.setWorld(world.provider.getDimension(), null, server); }
        }

        private static final class MemoryWorld extends WorldServer {
            private final Map<BlockPos, IBlockState> states = new HashMap<>();
            private final Map<BlockPos, TileEntity> tiles = new HashMap<>();
            final List<Entity> spawned = new ArrayList<>();
            final List<Entity> observed = new ArrayList<>();

            MemoryWorld(MemoryServer server, int dimension) {
                super(server, new SaveHandlerMP(), new WorldInfo(new WorldSettings(84L, GameType.SURVIVAL, false,
                        false, WorldType.FLAT), "hive-item-contents"), dimension, new Profiler());
            }

            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
            @Override public boolean isBlockLoaded(BlockPos pos, boolean allowEmpty) { return true; }
            @Override public void markChunkDirty(BlockPos pos, TileEntity tile) {}
            @Override public File getChunkSaveLocation() { return new File(System.getProperty("java.home"), "lib/rt.jar"); }
            @Override public BlockPos getTopSolidOrLiquidBlock(BlockPos pos) { return pos; }
            @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
            @Override public TileEntity getTileEntity(BlockPos pos) { return tiles.get(pos); }
            @Override public void setTileEntity(BlockPos pos, @Nullable TileEntity tile) {
                assertNotNull(tile);
                tile.setWorld(this);
                tile.setPos(pos);
                TileEntity old = tiles.put(pos.toImmutable(), tile);
                if (old != null) old.invalidate();
            }
            @Override public void removeTileEntity(BlockPos pos) {
                TileEntity old = tiles.remove(pos);
                if (old != null) old.invalidate();
            }
            @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
                IBlockState old = getBlockState(pos);
                if (old == state) return false;
                states.put(pos.toImmutable(), state);
                if (old.getBlock() != state.getBlock()) old.getBlock().breakBlock(this, pos, old);
                if (state.getBlock().hasTileEntity(state) && !tiles.containsKey(pos)) {
                    setTileEntity(pos, state.getBlock().createTileEntity(this, state));
                }
                return true;
            }
            @Override public void playEvent(EntityPlayer player, int type, BlockPos pos, int data) {}
            @Override public void playSound(EntityPlayer player, double x, double y, double z, SoundEvent sound,
                                            SoundCategory category, float volume, float pitch) {}
            @Override public <T extends Entity> List<T> getEntitiesWithinAABB(Class<? extends T> type, AxisAlignedBB area,
                                                                                @Nullable Predicate<? super T> predicate) {
                List<T> matching = new ArrayList<>();
                for (List<Entity> entities : Arrays.asList(observed, spawned)) {
                    for (Entity entity : entities) {
                        if (!entity.isDead && type.isInstance(entity) && entity.getEntityBoundingBox().intersects(area)) {
                            T candidate = type.cast(entity);
                            if (predicate == null || predicate.apply(candidate)) matching.add(candidate);
                        }
                    }
                }
                return matching;
            }
            @Override public boolean spawnEntity(Entity entity) { return spawned.add(entity); }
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
}
