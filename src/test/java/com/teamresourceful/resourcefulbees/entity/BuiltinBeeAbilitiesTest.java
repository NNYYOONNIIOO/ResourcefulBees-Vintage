package com.teamresourceful.resourcefulbees.entity;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.MoverType;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.ai.EntityAITasks.EntityAITaskEntry;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigateFlying;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.potion.PotionEffect;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

public class BuiltinBeeAbilitiesTest {
    private static final BlockPos ORIGIN = new BlockPos(0, 64, 0);
    private static BundledDefaults defaults;

    @BeforeClass public static void loadDefinitions() throws Exception {
        Bootstrap.register();
        defaults = BundledDefaults.load(true, true);
    }

    @Test public void flightNeighborsUseDonorOrderAndAllowPositiveSideCosts() {
        FlightWorld world = new FlightWorld(false);
        List<BlockPos> options = flightOptions(world);
        assertEquals(Arrays.asList(ORIGIN.south(), ORIGIN.west(), ORIGIN.east(), ORIGIN.north(), ORIGIN.up()),
                options.subList(0, 5));
        assertEquals(Arrays.asList(ORIGIN.south().up(), ORIGIN.west().up(), ORIGIN.east().up(), ORIGIN.north().up()),
                options.subList(5, 9));
        assertTrue(options.contains(ORIGIN.east().south().up()));
    }

    @Test public void flightDiagonalsRequireTheirOpenFacesAndEdges() {
        FlightWorld world = new FlightWorld(false);
        BlockPos openCorner = ORIGIN.add(-1, 1, 1), blockedCorner = ORIGIN.add(1, 1, 1);
        world.blocks.put(ORIGIN.east().up(), Blocks.STONE.getDefaultState());
        assertTrue(flightOptions(world).contains(openCorner));
        assertFalse(flightOptions(world).contains(blockedCorner));
        world.blocks.clear();
        world.blocks.put(ORIGIN.east(), Blocks.STONE.getDefaultState());
        List<BlockPos> options = flightOptions(world);
        assertFalse(options.contains(ORIGIN.east().up()));
        assertFalse(options.contains(blockedCorner));
        assertTrue(options.contains(openCorner));
    }

    private static List<BlockPos> flightOptions(FlightWorld world) {
        TestBee bee = new TestBee(world, "coal_bee");
        BeeFlightNodeProcessor processor = new BeeFlightNodeProcessor();
        processor.init(world, bee);
        try {
            PathPoint[] nodes = new PathPoint[32];
            int count = processor.findPathOptions(nodes, processor.getStart(), new PathPoint(6, ORIGIN.getY(), 0),
                    Float.POSITIVE_INFINITY);
            List<BlockPos> result = new ArrayList<>();
            for (int i = 0; i < count; ++i) result.add(new BlockPos(nodes[i].x, nodes[i].y, nodes[i].z));
            return result;
        } finally {
            processor.postProcess();
        }
    }

    @Test public void serverMoveGoalGatesOnTheCurrentClingyProfile() {
        FlightWorld world = new FlightWorld(false);
        TestBee abbee = new TestBee(world, "abbee_bee");
        EntityAITaskEntry clingy = abbee.entry(BeeClingyGoal.class);
        assertNotNull(clingy);
        assertEquals(8, clingy.priority);
        assertEquals(1, clingy.action.getMutexBits());
        assertTrue(abbee.entry(BeeReturnGoal.class).priority < clingy.priority);
        assertTrue(abbee.entry(BeePollinationGoal.class).priority < clingy.priority);
        assertTrue(abbee.entry(BeeWanderGoal.class).priority > clingy.priority);
        assertNull(new TestBee(new FlightWorld(true), "abbee_bee").entry(BeeClingyGoal.class));
        new TestPlayer(world, 7D);
        assertTrue(abbee.clingy().shouldExecute());
        assertFalse(new TestBee(world, "coal_bee").clingy().shouldExecute());
        assertFalse(new TestBee(world, "starry_bee").clingy().shouldExecute());
    }

    @Test public void choosesNearestEligiblePlayerAndUsesStrictStartAndStopBands() {
        FlightWorld world = new FlightWorld(false);
        TestBee abbee = new TestBee(world, "abbee_bee");
        BeeClingyGoal goal = abbee.clingy();
        TestPlayer eligible = new TestPlayer(world, 7D);
        new TestPlayer(world, 4D).capabilities.isCreativeMode = true;
        new TestPlayer(world, 4D).spectator = true;
        new TestPlayer(world, 4D).setDead();
        new TestPlayer(world, 4D).addPotionEffect(new PotionEffect(BeekeeperContent.RESOLVE, 100));
        TestPlayer near = new TestPlayer(world, 3D);
        assertFalse("A player exactly at the start threshold blocks a farther eligible player", goal.shouldExecute());
        near.at(12D);
        assertTrue(goal.shouldExecute());
        goal.startExecuting();
        goal.updateTask();
        assertDestination(abbee, eligible);
        eligible.at(2.25D);
        assertTrue("Between stop and start, an active follow continues", goal.shouldContinueExecuting());
        eligible.at(2D);
        assertFalse(goal.shouldContinueExecuting());
        goal.resetTask();
        assertTrue(abbee.getNavigator().noPath());
        eligible.at(12D);
        assertFalse("Acquisition is strictly inside 12 blocks", goal.shouldExecute());
        eligible.at(11D);
        assertTrue(goal.shouldExecute());
        goal.startExecuting();
        eligible.at(12D);
        assertTrue("An existing target is retained at exactly 12 blocks", goal.shouldContinueExecuting());
        eligible.at(12.125D);
        assertFalse(goal.shouldContinueExecuting());
    }

    @Test public void flyingNavigationRepathsToTheSamePlayerAfterTwentyServerTicks() {
        FlightWorld world = new FlightWorld(false);
        TestBee abbee = new TestBee(world, "abbee_bee");
        assertTrue(abbee.getNavigator() instanceof PathNavigateFlying);
        BeeClingyGoal goal = abbee.clingy();
        TestPlayer first = new TestPlayer(world, 6D);
        TestPlayer second = new TestPlayer(world, 8D);
        assertTrue(goal.shouldExecute());
        goal.startExecuting();
        goal.updateTask();
        assertDestination(abbee, first);
        Path original = abbee.getNavigator().getPath();
        first.at(10D);
        second.at(4D);
        for (int tick = 1; tick < 20; tick++) {
            assertTrue(goal.shouldContinueExecuting());
            goal.updateTask();
            assertSame("No replacement path before tick 20", original, abbee.getNavigator().getPath());
        }
        goal.updateTask();
        assertNotSame(original, abbee.getNavigator().getPath());
        assertDestination(abbee, first);
    }

    @Test public void followsTheFlyingPathAroundASolidObstruction() {
        FlightWorld world = new FlightWorld(false);
        TestBee abbee = new TestBee(world, "abbee_bee");
        TestPlayer player = new TestPlayer(world, 7D);
        BlockPos obstruction = ORIGIN.east(3);
        for (int height = 0; height <= 3; height++) {
            for (int side = -1; side <= 1; side++) {
                world.blocks.put(obstruction.up(height).south(side), Blocks.STONE.getDefaultState());
            }
        }
        BeeClingyGoal goal = abbee.clingy();
        assertTrue(goal.shouldExecute());
        goal.startExecuting();
        goal.updateTask();
        assertDestination(abbee, player);
        Path path = abbee.getNavigator().getPath();
        boolean detours = false;
        for (int i = 0; i < path.getCurrentPathLength(); i++) {
            PathPoint node = path.getPathPointFromIndex(i);
            assertSame(Blocks.AIR, world.getBlockState(new BlockPos(node.x, node.y, node.z)).getBlock());
            detours |= node.z != ORIGIN.getZ() || node.y > ORIGIN.getY() + 3;
        }
        assertTrue("The flight path must navigate around the obstacle", detours);
        abbee.getNavigator().onUpdateNavigation();
        assertTrue(abbee.getMoveHelper().isUpdating());
        assertEquals(1D, abbee.getMoveHelper().getSpeed(), 0D);
    }

    @Test public void losesAPlayerOnResolveOrDimensionTransferAndDoesNotBindThem() {
        FlightWorld world = new FlightWorld(false);
        TestBee abbee = new TestBee(world, "abbee_bee");
        BeeClingyGoal goal = abbee.clingy();
        TestPlayer first = new TestPlayer(world, 5D);
        TestPlayer second = new TestPlayer(world, 7D);
        assertTrue(goal.shouldExecute());
        goal.startExecuting();
        goal.updateTask();
        assertDestination(abbee, first);
        first.addPotionEffect(new PotionEffect(BeekeeperContent.RESOLVE, 100));
        assertFalse(goal.shouldContinueExecuting());
        goal.resetTask();
        assertTrue(abbee.getNavigator().noPath());
        first.removePotionEffect(BeekeeperContent.RESOLVE);
        assertTrue(goal.shouldExecute());
        goal.startExecuting();
        goal.updateTask();
        assertDestination(abbee, first);
        // The same live EntityPlayer instance can now be in another World. Keep coordinates close on purpose.
        first.setWorld(new FlightWorld(false));
        assertTrue(first.isEntityAlive());
        assertFalse(goal.shouldContinueExecuting());
        goal.resetTask();
        assertTrue(abbee.getNavigator().noPath());
        assertTrue(goal.shouldExecute());
        goal.startExecuting();
        goal.updateTask();
        assertDestination(abbee, second);
        assertNull("A follow target is not an attack target", abbee.getAttackTarget());
        assertFalse("Following does not leash the bee", abbee.getLeashed());
    }

    @Test public void eligiblePollinationPreemptsClingyInTheRealTaskSelector() {
        FlightWorld world = new FlightWorld(false);
        TestBee abbee = new TestBee(world, "abbee_bee");
        abbee.setEntityId(10_000); // This fixture checks that age 5 is an off-phase tick.
        TestPlayer player = new TestPlayer(world, 7D);
        EntityAITaskEntry clingy = abbee.entry(BeeClingyGoal.class);
        abbee.setPollinationCooldown(100);
        abbee.tickGoals(1);
        assertTrue(clingy.using);
        assertDestination(abbee, player);
        Path following = abbee.getNavigator().getPath();

        BlockPos bed = ORIGIN.south(5);
        world.blocks.put(bed, Blocks.BED.getDefaultState());
        // A blocking bed can have multiple useful approach sides; this test is about task ownership.
        Path expectedPollination = new TestBee(world, "abbee_bee").getNavigator().getPathToPos(bed);
        assertNotNull(expectedPollination);
        abbee.setFlowerPos(bed);
        abbee.setPollinationCooldown(0);
        abbee.getRNG().setSeed(0L); // First nextFloat is above the pollination goal's 0.7 threshold.
        abbee.tickGoals(3);
        assertTrue(abbee.isPollinating());
        assertFalse(clingy.using);
        Path actual = abbee.getNavigator().getPath();
        assertNotNull("Clingy cleanup must not clear the higher-priority pollination path", actual);
        assertNotSame(following, actual);
        assertTrue("The remaining path must be the route to the assigned flower", expectedPollination.isSamePath(actual));

        world.blocks.remove(bed);
        abbee.tickGoals(1);
        assertTrue("The skipped pollination tick must not validate the flower early", abbee.isPollinating());
        assertFalse(clingy.using);
        abbee.tickGoals(3);
        assertFalse(abbee.isPollinating());
        assertTrue(clingy.using);
        assertDestination(abbee, player);
    }

    @Test public void wanderCleanupKeepsTheNewFlightGoalPath() {
        FlightWorld world = new FlightWorld(false);
        TestBee abbee = new TestBee(world, "abbee_bee");
        BeeWanderGoal wander = (BeeWanderGoal) abbee.entry(BeeWanderGoal.class).action;
        abbee.getRNG().setSeed(0L);
        wander.startExecuting();
        Path old = abbee.getNavigator().getPath();
        assertNotNull("Wander must own a real flight path", old);
        assertTrue(abbee.getNavigator().tryMoveToXYZ(.5D, ORIGIN.getY() + 1D, -6.5D, 1.2D));
        Path replacement = abbee.getNavigator().getPath();
        assertNotSame(old, replacement);
        wander.resetTask();
        assertSame(replacement, abbee.getNavigator().getPath());
    }

    @Test public void actualWebCollisionSlowsAnOrdinaryBeeButNotStarryOnEitherSide() {
        for (boolean remote : new boolean[]{false, true}) {
            FlightWorld world = new FlightWorld(remote);
            TestBee starry = new TestBee(world, "starry_bee");
            TestBee coal = new TestBee(world, "coal_bee");
            IBlockState web = Blocks.WEB.getDefaultState();
            world.blocks.put(ORIGIN, web);
            Blocks.WEB.onEntityCollidedWithBlock(world, ORIGIN, web, starry);
            Blocks.WEB.onEntityCollidedWithBlock(world, ORIGIN, web, coal);
            assertFalse(starry.stuckInWeb());
            assertTrue(coal.stuckInWeb());
            starry.move(MoverType.SELF, 1D, 0, 0);
            coal.move(MoverType.SELF, 1D, 0, 0);
            assertEquals(1.5D, starry.posX, 1E-6);
            assertEquals(.75D, coal.posX, 1E-6);
        }
    }

    private static void assertDestination(TestBee bee, TestPlayer player) {
        Path path = bee.getNavigator().getPath();
        assertNotNull("The resourceful-bee navigator did not find a path", path);
        PathPoint end = path.getFinalPathPoint();
        assertEquals(player.getPosition(), new BlockPos(end.x, end.y, end.z));
    }

    private static final class TestBee extends EntityResourcefulBee {
        TestBee(World world, String name) {
            super(world, BeeDefinition.load(defaults, new ResourceLocation("resourcefulbees", name)));
            setPosition(.5D, ORIGIN.getY(), .5D);
        }

        EntityAITaskEntry entry(Class<? extends EntityAIBase> type) {
            return tasks.taskEntries.stream().filter(entry -> type.isInstance(entry.action)).findFirst().orElse(null);
        }

        BeeClingyGoal clingy() { return (BeeClingyGoal) entry(BeeClingyGoal.class).action; }
        void tickGoals(int count) {
            for (int i = 0; i < count; i++) {
                ++ticksExisted;
                tasks.onUpdateTasks();
            }
        }
        boolean stuckInWeb() { return isInWeb; }
    }

    private static final class TestPlayer extends EntityPlayer {
        private boolean spectator;

        TestPlayer(World world, double distance) {
            super(world, new GameProfile(UUID.randomUUID(), "Flight test"));
            at(distance);
            world.playerEntities.add(this);
        }

        void at(double distance) { setPosition(.5D + distance, ORIGIN.getY(), .5D); }
        @Override public boolean isSpectator() { return spectator; }
        @Override public boolean isCreative() { return capabilities.isCreativeMode; }
    }

    /** Supplies blocks to the real Forge ChunkCache, bee flight search and vanilla collision code; no server is launched. */
    private static final class FlightWorld extends World {
        final Map<BlockPos, IBlockState> blocks = new HashMap<>();
        private final Map<Long, Chunk> chunks = new HashMap<>();

        FlightWorld(boolean remote) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "bee flight"),
                    new WorldProviderSurface(), new Profiler(), remote);
            provider.setWorld(this);
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            return blocks.getOrDefault(pos, pos.getY() < ORIGIN.getY() ? Blocks.STONE.getDefaultState() : Blocks.AIR.getDefaultState());
        }

        @Override public Chunk getChunkFromChunkCoords(int x, int z) {
            return chunks.computeIfAbsent(ChunkPos.asLong(x, z), key -> new Chunk(this, x, z) {
                @Override public IBlockState getBlockState(BlockPos pos) { return FlightWorld.this.getBlockState(pos); }
            });
        }

        @Override public boolean isDaytime() { return true; }
        @Override public BlockPos getSpawnPoint() { return ORIGIN; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
