package com.teamresourceful.resourcefulbees.trade;

import com.google.common.base.Predicate;
import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathNavigateGround;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.registry.FFDSounds;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.*;

public class BeekeeperHarvestGoalTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;

    @BeforeClass public static void init() throws Throwable {
        URLClassLoader testLoader = (URLClassLoader) BeekeeperHarvestGoalTest.class.getClassLoader();
        isolated = new URLClassLoader(testLoader.getURLs(), null);
        checks = Class.forName(BeekeeperHarvestGoalTest.class.getName() + "$Checks", true, isolated);
        run(null, "bootstrap");
    }

    @AfterClass public static void close() throws IOException {
        if (isolated != null) isolated.close();
    }

    @Test public void installsOneWalkAndLookGoalBeforeFfdRoutinePriority() throws Throwable {
        runCheck("installsOneWalkAndLookGoalBeforeFfdRoutinePriority");
    }

    @Test public void scrapesOneQueuedStackAndKeepsBeesAfterTheLastComb() throws Throwable {
        runCheck("scrapesOneQueuedStackAndKeepsBeesAfterTheLastComb");
    }

    @Test public void exactTwoBlockDistanceWalksWithoutScraping() throws Throwable {
        runCheck("exactTwoBlockDistanceWalksWithoutScraping");
    }

    @Test public void startConsumesTheFixedDurationDrawAndTimesOutAfterTick200() throws Throwable {
        runCheck("startConsumesTheFixedDurationDrawAndTimesOutAfterTick200");
    }

    @Test public void cooldownStartsOnSuccessfulScrapeAndIncludesBothBounds() throws Throwable {
        runCheck("cooldownStartsOnSuccessfulScrapeAndIncludesBothBounds");
    }

    @Test public void reloadScrapesOnlyTheRemainingCombBeforeTheOldDeadline() throws Throwable {
        runCheck("reloadScrapesOnlyTheRemainingCombBeforeTheOldDeadline");
    }

    @Test public void requiresWorkTimeConfirmedSiteAndTheBeekeeperProfession() throws Throwable {
        runCheck("requiresWorkTimeConfirmedSiteAndTheBeekeeperProfession");
    }

    private static void runCheck(String name) throws Throwable {
        run(checks.getConstructor().newInstance(), name);
    }

    private static void run(Object instance, String name) throws Throwable {
        try {
            checks.getMethod(name).invoke(instance);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }

    public static final class Checks {
        private static final BlockPos SITE = new BlockPos(0, 64, 0);
        private final TestWorld world;
        private final TestVillager villager;
        private BeekeeperHarvestGoal goal;

        public static void bootstrap() throws ReflectiveOperationException {
            Bootstrap.register();
            GameRegistry.registerTileEntity(TileResourcefulNest.class, PortContent.id("tiered_beehive"));
            ForgeRegistries.VILLAGER_PROFESSIONS.register(new VillagerProfession(BeekeeperProfession.ID.toString(), "", ""));
            // FFD passes the original SRG strings to Forge reflection in a mapped test JVM.
            String type = "net/minecraft/entity/passive/EntityVillager";
            setRemapperField("classNameBiMap", ImmutableBiMap.of(type, type));
            setRemapperField("fieldNameMaps", ImmutableMap.of(type, ImmutableMap.of(
                    "field_70963_i:null", "buyingList", "field_175563_bv:null", "careerId", "field_175562_bw:null", "careerLevel")));
            setRemapperField("methodNameMaps", ImmutableMap.of(type, ImmutableMap.of("func_175554_cu()V", "populateBuyingList")));
        }

        private static void setRemapperField(String name, Object value) throws ReflectiveOperationException {
            Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(FMLDeobfuscatingRemapper.INSTANCE, value);
        }

        public Checks() {
            FFDConfig.modernVillagerSystem = true;
            world = new TestWorld();
            villager = new TestVillager(world);
            goal = new BeekeeperHarvestGoal(villager, () -> world.confirmedSite);
            villager.setPosition(1.5D, 64.5D, 0.5D);
        }

        public void installsOneWalkAndLookGoalBeforeFfdRoutinePriority() {
            BeekeeperHarvestGoal.install(villager);
            BeekeeperHarvestGoal.install(villager);
            int installed = 0;
            for (EntityAITasks.EntityAITaskEntry entry : villager.tasks.taskEntries) {
                if (!(entry.action instanceof BeekeeperHarvestGoal)) continue;
                installed++;
                assertEquals(4, entry.priority);
                assertEquals(3, entry.action.getMutexBits());
            }
            assertEquals(1, installed);
        }

        public void scrapesOneQueuedStackAndKeepsBeesAfterTheLastComb() {
            world.fill(true, new ItemStack(Items.APPLE, 3), new ItemStack(Items.IRON_INGOT, 2));
            assertFalse(world.nest.canEnter());
            assertEquals(Integer.valueOf(0), world.state.getValue(BlockResourcefulNest.HONEY_LEVEL));
            assertEquals(5, world.nest.honeyLevel());
            start();
            goal.updateTask();
            assertFalse(goal.shouldContinueExecuting());
            assertEquals(1, world.sounds);
            assertEquals(1, world.drops.size());
            assertSame(Items.APPLE, world.drops.get(0).getItem());
            assertEquals(3, world.drops.get(0).getCount());
            assertEquals(5, world.nest.honeyLevel());
            goal.resetTask();

            world.tick += 100;
            start();
            goal.updateTask();
            assertEquals(2, world.sounds);
            assertEquals(2, world.drops.size());
            assertSame(Items.IRON_INGOT, world.drops.get(1).getItem());
            assertEquals(2, world.drops.get(1).getCount());
            assertEquals(0, world.nest.honeyLevel());
            assertFalse("Both occupants remain after a no-player scrape", world.nest.canEnter());
        }

        public void exactTwoBlockDistanceWalksWithoutScraping() {
            world.fill(false, new ItemStack(Items.APPLE), new ItemStack(Items.GOLD_INGOT),
                    new ItemStack(Items.IRON_INGOT), new ItemStack(Items.DIAMOND));
            TestNavigator navigator = (TestNavigator) villager.getNavigator();
            navigator.candidate = new Path(new PathPoint[]{new PathPoint(1, 64, 0)});
            villager.setPosition(2.5D, 64.5D, 0.5D);
            start();
            goal.updateTask();
            assertEquals(4.0D, villager.getDistanceSqToCenter(SITE), 0.0D);
            assertSame(navigator.candidate, navigator.getPath());
            assertEquals(0.5D, navigator.speed, 0.0D);
            assertEquals(0, world.sounds);
            assertTrue(goal.shouldContinueExecuting());

            villager.setPosition(2.49D, 64.5D, 0.5D);
            goal.updateTask();
            assertEquals(1, world.sounds);
            Path otherPath = new Path(new PathPoint[]{new PathPoint(3, 64, 0)});
            navigator.setPath(otherPath, 0.6D);
            goal.resetTask();
            assertSame(otherPath, navigator.getPath());
        }

        public void startConsumesTheFixedDurationDrawAndTimesOutAfterTick200() {
            world.fill(true, new ItemStack(Items.APPLE));
            world.rand.setSeed(7L);
            Random expected = new Random(7L);
            expected.nextInt(1);
            start();
            assertEquals(expected.nextInt(), world.rand.nextInt());
            world.tick += 200;
            assertTrue(goal.shouldContinueExecuting());
            world.tick++;
            assertFalse(goal.shouldContinueExecuting());
            assertEquals(0, world.sounds);
        }

        public void cooldownStartsOnSuccessfulScrapeAndIncludesBothBounds() {
            assertCooldown(40, 157L, true);
            assertCooldown(100, 39L, true);
            assertCooldown(100, 39L, false);
        }

        public void reloadScrapesOnlyTheRemainingCombBeforeTheOldDeadline() {
            ItemStack remaining = new ItemStack(Items.IRON_INGOT, 2);
            world.fill(true, new ItemStack(Items.APPLE, 3), remaining);
            world.tick = 27000L;
            world.dayTime = 27000L;
            villager.getEntityData().setLong(FFDVillagerRestocking.LAST_WORKED_TAG, world.tick);
            start();
            goal.updateTask();
            assertEquals(1, world.drops.size());
            assertSame(Items.APPLE, world.drops.get(0).getItem());
            goal.resetTask();
            world.tick++;
            assertFalse("The writer is still in its harvest cooldown", goal.shouldExecute());

            TestWorld reader = new TestWorld();
            reader.tick = world.tick;
            reader.dayTime = world.dayTime + 1;
            reader.nest.readFromNBT(world.nest.writeToNBT(new NBTTagCompound()));
            TestVillager restored = new TestVillager(reader);
            restored.readFromNBT(villager.writeToNBT(new NBTTagCompound()));
            assertEquals(villager.getUniqueID(), restored.getUniqueID());
            BeekeeperHarvestGoal loadedGoal = new BeekeeperHarvestGoal(restored, () -> reader.confirmedSite);
            assertTrue("The recreated goal has no persisted harvest deadline", loadedGoal.shouldExecute());
            loadedGoal.startExecuting();
            loadedGoal.updateTask();
            assertEquals(1, reader.sounds);
            assertEquals(1, reader.drops.size());
            assertTrue(ItemStack.areItemStacksEqual(remaining, reader.drops.get(0)));
            assertEquals(0, reader.nest.honeyLevel());
            assertFalse(reader.nest.canEnter());
            assertEquals(27000L, restored.getEntityData().getLong(FFDVillagerRestocking.LAST_WORKED_TAG));
            loadedGoal.resetTask();
            reader.tick += 100;
            assertFalse("The consumed first and second combs must both stay gone", loadedGoal.shouldExecute());
        }

        public void requiresWorkTimeConfirmedSiteAndTheBeekeeperProfession() {
            world.fill(true, new ItemStack(Items.APPLE));
            world.confirmedSite = null;
            assertFalse(goal.shouldExecute());
            world.confirmedSite = SITE;
            world.dayTime = 1000L;
            assertFalse(goal.shouldExecute());
            world.dayTime = 3000L;
            world.fill(false, new ItemStack(Items.APPLE));
            assertFalse(goal.shouldExecute());
            world.fill(true, new ItemStack(Items.APPLE));
            FFDConfig.modernVillagerSystem = false;
            assertFalse(goal.shouldExecute());
            FFDConfig.modernVillagerSystem = true;
            VillagerProfession beekeeper = villager.profession;
            villager.profession = new VillagerProfession("minecraft:librarian", "", "");
            assertFalse(goal.shouldExecute());
            villager.profession = beekeeper;
            start();
            world.state = Blocks.CHEST.getDefaultState();
            assertFalse(goal.shouldContinueExecuting());
            goal.resetTask();
            assertFalse(goal.shouldExecute());
            assertEquals(0, world.sounds);
        }

        private void assertCooldown(int delay, long seed, boolean tileDrops) {
            ItemStack base = new ItemStack(Items.APPLE, 3);
            world.fill(true, base, new ItemStack(Items.IRON_INGOT));
            world.drops.clear();
            world.getGameRules().setOrCreateGameRule("doTileDrops", Boolean.toString(tileDrops));
            goal = new BeekeeperHarvestGoal(villager, () -> SITE);
            world.rand.setSeed(seed);
            long villagerSeed = 17L;
            villager.getRNG().setSeed(villagerSeed);

            Random expected = afterBaseDrop(seed);
            assertTrue("An extra Resolve roll here would win", afterBaseDrop(seed).nextDouble() < 0.20D);
            assertEquals("Fixture seed must hit the inclusive cooldown bound", delay, 40 + expected.nextInt(61));
            start();
            world.tick += 7; // The cooldown starts at the scrape, not when work begins.
            goal.updateTask();
            assertEquals("A null-player harvest emits only the base stack if drops are enabled", tileDrops ? 1 : 0, world.drops.size());
            if (tileDrops) assertTrue(ItemStack.areItemStacksEqual(base, world.drops.get(0)));
            assertEquals("World RNG advances for duration, three drop offsets, then cooldown, never Resolve",
                    expected.nextLong(), world.rand.nextLong());
            assertEquals("The cooldown does not draw from the villager's RNG",
                    new Random(villagerSeed).nextLong(), villager.getRNG().nextLong());

            goal.resetTask();
            world.tick += delay - 1;
            assertFalse("Still cooling down on the tick before the bound", goal.shouldExecute());
            world.tick++;
            assertTrue("Eligible again at the inclusive bound", goal.shouldExecute());
        }

        private static Random afterBaseDrop(long seed) {
            Random random = new Random(seed);
            random.nextInt(1); // Behavior.tryStart draws even for a fixed 200-tick duration.
            for (int i = 0; i < 3; i++) random.nextDouble(); // 26.3 Block.popResource, before the drop gate.
            return random;
        }

        private void start() {
            assertTrue(goal.shouldExecute());
            goal.startExecuting();
        }

        private static final class TestVillager extends EntityVillager {
            VillagerProfession profession = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(BeekeeperProfession.ID);

            TestVillager(World world) {
                super(world);
                setProfession(profession);
            }
            @Override public VillagerProfession getProfessionForge() {
                return profession == null ? super.getProfessionForge() : profession;
            }
            @Override protected PathNavigate createNavigator(World world) { return new TestNavigator(this, world); }
        }

        private static final class TestNavigator extends PathNavigateGround {
            Path candidate;
            Path active;
            double speed;

            TestNavigator(EntityVillager villager, World world) { super(villager, world); }
            @Override public Path getPathToPos(BlockPos pos) { return candidate; }
            @Override public Path getPath() { return active; }
            @Override public boolean noPath() { return active == null; }
            @Override public void clearPath() { active = null; }
            @Override public boolean setPath(Path path, double speed) {
                this.speed = speed;
                active = path;
                return true;
            }
        }

        private static final class TestWorld extends World {
            final TileResourcefulNest nest = new TileResourcefulNest();
            final List<ItemStack> drops = new ArrayList<>();
            IBlockState state = new BlockResourcefulNest(NestMaterial.OAK, HiveTier.ONE).getDefaultState();
            BlockPos confirmedSite = SITE;
            long tick = 20L;
            long dayTime = 3000L;
            int sounds;

            TestWorld() {
                super(null, new WorldInfo(new WorldSettings(7L, GameType.SURVIVAL, false, false, WorldType.FLAT), "harvest"),
                        new WorldProviderSurface(), new Profiler(), false);
                provider.setWorld(this);
                nest.setWorld(this);
            }

            void fill(boolean scraping, ItemStack... items) {
                NBTTagCompound tag = new NBTTagCompound();
                NBTTagList combs = new NBTTagList();
                for (ItemStack item : items) combs.appendTag(item.writeToNBT(new NBTTagCompound()));
                tag.setTag("Honeycombs", combs);
                tag.setBoolean("ScrapeInProgress", scraping);
                NBTTagList occupants = new NBTTagList();
                for (int i = 0; i < HiveTier.ONE.maxBees(); i++) {
                    NBTTagCompound bee = new NBTTagCompound();
                    bee.setString("id", "minecraft:bee");
                    NBTTagCompound occupant = new NBTTagCompound();
                    occupant.setTag("EntityData", bee);
                    occupant.setInteger("MinOccupationTicks", 600);
                    occupants.appendTag(occupant);
                }
                tag.setTag("Bees", occupants);
                nest.readFromNBT(tag);
                nest.setPos(SITE);
            }

            @Override public long getWorldTime() { return dayTime; }
            @Override public long getTotalWorldTime() { return tick; }
            @Override public IBlockState getBlockState(BlockPos pos) { return SITE.equals(pos) ? state : Blocks.AIR.getDefaultState(); }
            @Override public TileEntity getTileEntity(BlockPos pos) { return SITE.equals(pos) ? nest : null; }
            @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
            @Override public <T extends Entity> List<T> getEntitiesWithinAABB(Class<? extends T> kind, AxisAlignedBB area,
                                                                               Predicate<? super T> filter) {
                return Collections.emptyList();
            }
            @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
            @Override public void updateComparatorOutputLevel(BlockPos pos, Block block) { }
            @Override public boolean spawnEntity(Entity entity) {
                assertTrue("Only the harvested item can spawn", entity instanceof EntityItem);
                drops.add(((EntityItem) entity).getItem().copy());
                return true;
            }
            @Override public void playSound(EntityPlayer player, BlockPos pos, SoundEvent sound, SoundCategory category,
                                            float volume, float pitch) {
                assertNull(player);
                assertEquals(SITE, pos);
                assertSame(FFDSounds.BEEHIVE_SHEAR, sound);
                assertSame(SoundCategory.BLOCKS, category);
                assertEquals(1.0F, volume, 0.0F);
                assertEquals(1.0F, pitch, 0.0F);
                sounds++;
            }
        }
    }
}
