package com.teamresourceful.resourcefulbees.entity;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathNavigateFlying;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.block.BlockBeehive;
import xy177.farmersfuturedelight.common.tile.TileEntityBeehive;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

/** Drives the actual goal callbacks and FFD hive storage, without a game or selector tick. */
public class BeeReturnGoalTest {
    private static final BlockPos ORIGIN = new BlockPos(0, 64, 0);
    private static final BlockPos HOME = ORIGIN.east(6);
    private static BeeDefinition definition;
    private static IBlockState hiveState;
    private boolean previousManualMode;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        definition = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "coal_bee"));
        hiveState = ffdHiveState();
    }

    private static IBlockState ffdHiveState() throws ReflectiveOperationException {
        // As in FfdBeekeeperRuntimeTest, mapped bytecode still passes a literal SRG string to Forge reflection.
        // Install the one mapping the FFD creative tab needs, then restore both remapper tables.
        FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
        Field classes = FMLDeobfuscatingRemapper.class.getDeclaredField("classNameBiMap");
        Field fields = FMLDeobfuscatingRemapper.class.getDeclaredField("fieldNameMaps");
        classes.setAccessible(true);
        fields.setAccessible(true);
        Map<?, ?> savedClasses = (Map<?, ?>) classes.get(remapper);
        Map<?, ?> savedFields = (Map<?, ?>) fields.get(remapper);
        String tabs = "net/minecraft/creativetab/CreativeTabs";
        Map<Object, Object> fieldNames = new HashMap<>();
        if (savedFields != null) fieldNames.putAll(savedFields);
        fieldNames.put(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex"));
        try {
            if (savedClasses == null || savedClasses.isEmpty()) classes.set(remapper, ImmutableBiMap.of(tabs, tabs));
            fields.set(remapper, fieldNames);
            return new BlockBeehive(false).getDefaultState().withProperty(BlockBeehive.FACING, EnumFacing.NORTH);
        } finally {
            fields.set(remapper, savedFields);
            classes.set(remapper, savedClasses);
        }
    }

    @Before public void rememberMode() { previousManualMode = BeeConfig.manualMode; }
    @After public void restoreMode() { BeeConfig.manualMode = previousManualMode; }

    @Test public void discoveryIsSeparateAndDefaultOnly() {
        for (boolean manual : new boolean[]{false, true}) {
            Fixture f = new Fixture(manual);
            f.world.addHive(ORIGIN.east(3), true);
            f.world.addHive(HOME, false);
            f.world.addHive(ORIGIN.east(21), false);
            assertEquals(0, f.locate.getMutexBits());
            assertEquals(0, f.enter.getMutexBits());
            assertEquals(1, f.travel.getMutexBits());
            assertFalse(f.travel.shouldExecute());
            assertNull(f.bee.getHivePos());
            assertEquals(!manual, f.locate.shouldExecute());
            if (!manual) {
                f.locate.startExecuting();
                assertEquals(HOME, f.bee.getHivePos());
                assertFalse(f.locate.shouldContinueExecuting());
            }
        }
    }

    @Test public void aFullAssignedHiveIsStillTheTargetUntilAdmission() {
        for (boolean manual : new boolean[]{false, true}) {
            Fixture f = new Fixture(manual);
            f.world.addHive(ORIGIN.east(3), false);
            f.world.addHive(HOME, true);
            BlockPos reassigned = HOME.east(4);
            f.world.addHive(reassigned, false);
            f.bee.setHivePos(HOME);
            assertFalse(f.enter.shouldExecute());
            f.startTravel();
            f.advance(2);
            assertEquals(HOME, f.bee.getHivePos());
            assertEquals(entranceTarget(HOME), f.nav.target);
            f.bee.setHivePos(reassigned); // The Dipper writes this same address; no separate target cache.
            f.advance(2);
            assertEquals(1, f.nav.requests); // Existing path is allowed to finish.
            f.nav.getPath().incrementPathIndex();
            f.advance(2);
            assertEquals(2, f.nav.requests);
            assertEquals(entranceTarget(reassigned), f.nav.target);
        }
    }

    @Test public void closeFullHiveClearsAddressWithoutStartingLocateCooldown() {
        for (boolean manual : new boolean[]{false, true}) {
            Fixture f = new Fixture(manual);
            TileEntityBeehive full = f.world.addHive(HOME, true);
            f.world.addHive(HOME.south(3), false);
            f.bee.setHivePos(HOME);
            f.bee.setPosition(HOME.getX() - 0.5D, 64, 0.5D);
            assertFalse(f.travel.shouldExecute());
            assertFalse(f.enter.shouldExecute());
            assertNull(f.bee.getHivePos());
            assertEquals(3, full.getOccupantCount());
            assertTrue(f.bee.isEntityAlive());
            assertEquals(!manual, f.locate.shouldExecute());
        }
    }

    @Test public void entryUsesStrictBlockDistanceAndActuallyStoresTheBee() {
        for (boolean manual : new boolean[]{false, true}) {
            Fixture f = new Fixture(manual);
            BlockPos above = ORIGIN.up(2);
            TileEntityBeehive hive = f.world.addHive(above, false);
            f.bee.setHivePos(above);
            f.bee.setPosition(0.5D, 64.75D, 0.5D);
            assertFalse(f.enter.shouldExecute()); // Donor block Y is 64 here, not the legacy getPosition() Y=65.
            assertTrue(f.travel.shouldExecute());
            f.bee.setPosition(0.5D, 65.0D, 0.5D);
            assertFalse(f.travel.shouldExecute());
            f.admit(hive);
        }
    }

    @Test public void update1201DropsOnlyDefaultAndItsDelayGatesOnlyDiscovery() {
        for (boolean manual : new boolean[]{false, true}) {
            Fixture f = new Fixture(manual);
            TileEntityBeehive hive = f.world.addHive(HOME, false);
            f.bee.setHivePos(HOME);
            f.startTravel();
            f.advance(2400); // Ages 3..2402: exactly 1200 permitted goal updates.
            Path existing = f.nav.getPath();
            assertNotNull(existing);
            assertEquals(1, f.nav.requests);
            assertEquals(HOME, f.bee.getHivePos());
            f.advance(1);
            assertEquals(HOME, f.bee.getHivePos()); // The off-parity age does not expire the trip.
            f.advance(1); // The next permitted update is 1201.
            assertSame(existing, f.nav.getPath()); // No eager reset of a running path inside the timeout branch.
            assertEquals(manual ? HOME : null, f.bee.getHivePos());
            assertEquals(manual, f.travel.shouldContinueExecuting());
            if (manual) {
                existing.incrementPathIndex();
                f.advance(10);
                assertEquals(1, f.nav.requests); // No restart even once the previous path is done.
                f.bee.setPosition(HOME.getX() - 0.5D, 64, 0.5D);
                f.admit(hive);
            } else {
                int droppedAt = f.bee.ticksExisted;
                assertFalse(f.locate.shouldExecute());
                f.travel.resetTask();
                assertTrue(f.nav.noPath());
                f.bee.setHivePos(HOME);
                f.bee.setPosition(HOME.getX() - 0.5D, 64, 0.5D);
                assertTrue(f.enter.shouldExecute()); // A new close order is not subject to the locator delay.
                f.bee.setHivePos(null);
                f.bee.ticksExisted = droppedAt + 199;
                assertFalse(f.locate.shouldExecute());
                f.bee.ticksExisted++;
                assertTrue(f.locate.shouldExecute());
                f.locate.startExecuting();
                assertEquals(HOME, f.bee.getHivePos()); // The failed target was not blacklisted.
            }
        }
    }

    @Test public void rejectedDirectPathUsesTheSameModeOverrideAsTimeout() {
        for (boolean manual : new boolean[]{false, true}) {
            Fixture f = new Fixture(manual);
            f.world.addHive(HOME, false);
            f.bee.setHivePos(HOME);
            f.nav.acceptPath = false;
            f.startTravel();
            f.advance(2);
            assertEquals(1, f.nav.requests);
            assertEquals(manual ? HOME : null, f.bee.getHivePos());
        }
    }

    @Test public void fortyEightBlockCutoffIsADirectDropInBothModes() {
        for (boolean manual : new boolean[]{false, true}) {
            Fixture f = new Fixture(manual);
            BlockPos far = ORIGIN.east(48);
            f.world.addHive(far, false);
            f.bee.setHivePos(far);
            f.startTravel();
            f.advance(2);
            assertNull(f.bee.getHivePos());
            assertEquals(0, f.nav.requests);
        }
    }

    @Test public void sixtyOneMatchingPathsDropEvenAManualOrder() {
        for (boolean manual : new boolean[]{false, true}) {
            Fixture f = new Fixture(manual);
            f.world.addHive(HOME, false);
            f.bee.setHivePos(HOME);
            f.startTravel();
            f.advance(2);
            for (int i = 0; i < 60; ++i) {
                f.nav.getPath().incrementPathIndex();
                f.advance(2);
                assertEquals(HOME, f.bee.getHivePos());
            }
            f.nav.getPath().incrementPathIndex();
            f.advance(2);
            assertEquals(62, f.nav.requests);
            assertNull(f.bee.getHivePos());
        }
    }

    private static Vec3d entranceTarget(BlockPos home) {
        return new Vec3d(home.getX() + 0.5D, home.getY() + 0.25D, home.getZ() - 0.5D);
    }

    private static final class Fixture {
        final TestWorld world = new TestWorld();
        final TestBee bee;
        final RecordingNavigator nav;
        final BeeReturnGoal travel;
        final BeeReturnGoal.LocateHive locate;
        final BeeReturnGoal.EnterAssignedHive enter;

        Fixture(boolean manual) {
            BeeConfig.manualMode = manual;
            bee = new TestBee(world);
            bee.setEntityId(20);
            bee.ticksExisted = 2;
            bee.setPosition(0.5D, 64, 0.5D);
            bee.setHasNectar(true);
            nav = (RecordingNavigator) bee.getNavigator();
            travel = new BeeReturnGoal(bee);
            locate = travel.new LocateHive();
            enter = travel.new EnterAssignedHive();
        }

        void startTravel() { assertTrue(travel.shouldExecute()); travel.startExecuting(); }

        void advance(int livingTicks) {
            for (int i = 0; i < livingTicks; ++i) {
                ++bee.ticksExisted;
                travel.updateTask();
            }
        }

        void admit(TileEntityBeehive hive) {
            assertTrue(enter.shouldExecute());
            enter.startExecuting();
            assertFalse(enter.shouldContinueExecuting());
            assertTrue(bee.isDead);
            assertEquals(1, hive.getOccupantCount());
        }
    }

    private static final class TestBee extends EntityResourcefulBee {
        TestBee(World world) { super(world, definition); }

        @Override protected PathNavigate createNavigator(World world) { return new RecordingNavigator(this, world); }

        // The isolated fixture has no Forge entity-registry entry; keep the normal NBT body and supply its ID.
        @Override public boolean writeToNBTAtomically(NBTTagCompound tag) {
            if (isDead) return false;
            tag.setString("id", "test:return_goal_bee");
            writeToNBT(tag);
            return true;
        }
    }

    private static final class RecordingNavigator extends PathNavigateFlying {
        boolean acceptPath = true;
        Vec3d target;
        int requests;

        RecordingNavigator(TestBee bee, World world) { super(bee, world); }

        @Override public boolean tryMoveToXYZ(double x, double y, double z, double speed) {
            target = new Vec3d(x, y, z);
            ++requests;
            if (acceptPath) currentPath = new Path(new PathPoint[]{new PathPoint((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z))});
            return acceptPath;
        }
    }

    private static final class TestWorld extends World {
        private final Map<Long, Chunk> chunks = new HashMap<>();

        TestWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "hive-return"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
            chunkProvider = createChunkProvider();
        }

        TileEntityBeehive addHive(BlockPos pos, boolean full) {
            TileEntityBeehive hive = new TileEntityBeehive();
            hive.setWorld(this);
            hive.setPos(pos);
            int x = pos.getX() >> 4, z = pos.getZ() >> 4;
            chunks.computeIfAbsent(key(x, z), k -> new Chunk(this, x, z)).getTileEntityMap().put(pos, hive);
            chunks.computeIfAbsent(key(x, z - 1), k -> new Chunk(this, x, z - 1)); // North entrance can be in the adjacent chunk.
            if (full) for (int i = 0; i < 3; ++i) assertTrue(hive.tryEnterHive(new TestBee(this), false));
            return hive;
        }

        @Override public IBlockState getBlockState(BlockPos pos) { return getTileEntity(pos) == null ? Blocks.AIR.getDefaultState() : hiveState; }
        @Override public TileEntity getTileEntity(BlockPos pos) {
            Chunk chunk = getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4);
            return chunk == null ? null : chunk.getTileEntityMap().get(pos);
        }
        @Override public void updateComparatorOutputLevel(BlockPos pos, Block block) { /* No block updates. */ }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return getLoadedChunk(x, z) != null; }
        private Chunk getLoadedChunk(int x, int z) { return chunks.get(key(x, z)); }
        @Override protected IChunkProvider createChunkProvider() {
            return new IChunkProvider() {
                @Override public Chunk getLoadedChunk(int x, int z) { return TestWorld.this.getLoadedChunk(x, z); }
                @Override public Chunk provideChunk(int x, int z) {
                    Chunk chunk = getLoadedChunk(x, z);
                    if (chunk == null) throw new AssertionError("Hive logic must not load a chunk: " + x + ", " + z);
                    return chunk;
                }
                @Override public boolean tick() { return false; }
                @Override public String makeString() { return "loaded test chunks"; }
                @Override public boolean isChunkGeneratedAt(int x, int z) { return getLoadedChunk(x, z) != null; }
            };
        }

        private static long key(int x, int z) { return ((long) x << 32) | (z & 0xffffffffL); }
    }
}
