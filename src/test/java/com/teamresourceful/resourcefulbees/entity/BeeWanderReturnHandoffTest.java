package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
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
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

/** Real default MOVE goals on a dry floor, with 26.3's common selection phase at age 4. */
public class BeeWanderReturnHandoffTest {
    private static final BlockPos HOME = new BlockPos(-8, 64, 0);
    private static BeeDefinition coal;
    private boolean oldManualMode;

    @BeforeClass public static void bootstrap() throws IOException {
        Bootstrap.register();
        coal = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "coal_bee"));
    }

    @Before public void defaultMode() {
        oldManualMode = BeeConfig.manualMode;
        BeeConfig.manualMode = false;
    }

    @After public void restoreMode() { BeeConfig.manualMode = oldManualMode; }

    @Test public void takingMoveForReturnFinishesTheActiveWanderRouteFirst() {
        Flight flight = new Flight(0L); // First idle roll succeeds and samples the real wander destination.
        flight.opening();
        Path wandering = flight.nav.getPath();
        assertTrue(flight.running(BeeWanderGoal.class));
        assertNotNull(wandering);
        assertFalse(wandering.isFinished());
        assertNotEquals(HOME.north(), endpoint(wandering));
        int searches = flight.world.searches();
        int index = wandering.getCurrentPathIndex();

        flight.orderHome();
        assertTrue(flight.running(BeeReturnGoal.class));
        assertFalse(flight.running(BeeWanderGoal.class));
        assertSame("return cannot replace a live wander route yet", wandering, flight.nav.getPath());
        assertEquals(index, wandering.getCurrentPathIndex());
        assertEquals(searches, flight.world.searches());

        // Advance the actual follower and controller; do not mark the Path done in the fixture.
        flight.move();
        while (!wandering.isFinished() && flight.bee.ticksExisted < 180) flight.tick();
        assertTrue("the inherited route must actually finish", wandering.isFinished());
        assertTrue(flight.bee.posZ > 1.0D); // It flew towards the wander route, away from the nest's entrance.
        assertSame(wandering, flight.nav.getPath());
        assertEquals(searches, flight.world.searches());
        while (flight.nav.noPath() && flight.bee.ticksExisted < 185) flight.tick();
        assertFalse(flight.nav.noPath());
        assertEquals(HOME.north(), endpoint(flight.nav.getPath()));
        assertEquals(searches + 1, flight.world.searches());
    }

    @Test public void takingMoveForReturnWithNoWanderRouteStartsHomeImmediately() {
        Flight flight = new Flight(1L); // The opening idle rolls fail, so there is no route to keep.
        flight.opening();
        assertFalse(flight.running(BeeWanderGoal.class));
        assertTrue(flight.nav.noPath());
        assertEquals(0, flight.world.searches());

        flight.orderHome();
        assertTrue(flight.running(BeeReturnGoal.class));
        assertFalse(flight.nav.noPath());
        assertEquals(HOME.north(), endpoint(flight.nav.getPath()));
        assertEquals(1, flight.world.searches());
    }

    @Test public void interruptedGroundPassSubmitsItsSelectedWanderTarget() throws ReflectiveOperationException {
        Flight flight = new Flight(1L);
        BeeWanderWorkerGoal worker = new BeeWanderWorkerGoal(flight.bee);
        setWorkerState(worker, "samples", 9);
        setWorkerState(worker, "groundPass", true);
        setWorkerState(worker, "best", new BlockPos(2, 64, 2));

        worker.resetTask();

        assertEquals("the fallback target must reach production pathfinding", 1, flight.world.searches());
        assertNotNull(flight.nav.getPath());
    }

    private static void setWorkerState(BeeWanderWorkerGoal worker, String name, Object value)
            throws ReflectiveOperationException {
        Field field = BeeWanderWorkerGoal.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(worker, value);
    }

    private static BlockPos endpoint(Path path) {
        PathPoint last = path.getFinalPathPoint();
        return new BlockPos(last.x, last.y, last.z);
    }

    private static final class Flight {
        final FlightWorld world = new FlightWorld();
        final EntityResourcefulBee bee = new EntityResourcefulBee(world, coal) {};
        final PathNavigate nav = bee.getNavigator();

        Flight(long seed) {
            bee.setEntityId(100000);
            bee.setLocationAndAngles(0.5D, 64.0D, 0.5D, 0F, 0F);
            bee.prevRotationYawHead = bee.rotationYawHead = 0F;
            bee.setHasNectar(true); // A bee carrying nectar can wander before there is a nest address.
            bee.getRNG().setSeed(seed);
        }

        void opening() { for (int i = 0; i < 3; ++i) tick(); }

        void orderHome() {
            assertEquals(3, bee.ticksExisted);
            bee.setHivePos(world.addNest()); // The existing address-write used by the Dipper.
            select();
        }

        void tick() { select(); move(); }

        void select() {
            world.setTotalWorldTime(++bee.ticksExisted);
            bee.tasks.onUpdateTasks();
        }

        void move() {
            nav.onUpdateNavigation();
            bee.getMoveHelper().onUpdateMoveHelper();
            bee.travel(bee.moveStrafing, bee.moveVertical, bee.moveForward);
        }

        boolean running(Class<?> goal) {
            for (EntityAITasks.EntityAITaskEntry entry : bee.tasks.taskEntries) {
                if (entry.using && goal.isInstance(entry.action)) return true;
            }
            return false;
        }
    }

    private static final class FlightWorld extends World {
        private final Map<Long, Chunk> chunks = new HashMap<>();
        private IBlockState nestState;
        private TileEntity nest;

        FlightWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "wander-return"),
                    new WorldProviderSurface(), new SearchProfiler(), false);
            provider.setWorld(this);
            chunkProvider = createChunkProvider();
        }

        int searches() { return ((SearchProfiler) profiler).searches; }

        BlockPos addNest() {
            BlockResourcefulNest block = new BlockResourcefulNest(NestMaterial.OAK, HiveTier.ONE);
            nestState = block.getDefaultState(); // North entrance, on the opposite side of the starting bee.
            nest = block.createTileEntity(this, nestState);
            nest.setWorld(this);
            nest.setPos(HOME);
            getChunkFromBlockCoords(HOME).getTileEntityMap().put(HOME, nest);
            return HOME;
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            if (nestState != null && HOME.equals(pos)) return nestState;
            return (pos.getY() < 64 ? Blocks.STONE : Blocks.AIR).getDefaultState();
        }

        @Override public TileEntity getTileEntity(BlockPos pos) { return HOME.equals(pos) ? nest : null; }

        @Override public Chunk getChunkFromChunkCoords(int x, int z) {
            return chunks.computeIfAbsent(ChunkPos.asLong(x, z), key -> new Chunk(this, x, z) {
                @Override public IBlockState getBlockState(BlockPos pos) { return FlightWorld.this.getBlockState(pos); }
            });
        }

        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }

        @Override protected IChunkProvider createChunkProvider() {
            return new IChunkProvider() {
                @Override public Chunk getLoadedChunk(int x, int z) { return chunks.get(ChunkPos.asLong(x, z)); }
                @Override public Chunk provideChunk(int x, int z) { return getChunkFromChunkCoords(x, z); }
                @Override public boolean tick() { return false; }
                @Override public String makeString() { return "wander-return test chunks"; }
                @Override public boolean isChunkGeneratedAt(int x, int z) { return true; }
            };
        }
    }

    private static final class SearchProfiler extends Profiler {
        int searches;

        @Override public void startSection(String name) { if ("pathfind".equals(name)) ++searches; }
    }
}
