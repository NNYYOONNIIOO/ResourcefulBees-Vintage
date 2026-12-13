package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.block.Block;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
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
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** Drives World.setBlockState and both real flight navigators without launching Forge. */
public class BeeFlightWorldUpdatesTest {
    private static final BlockPos START = new BlockPos(0, 80, 0);
    private static final BlockPos TARGET = START.east(8);
    private static final BlockPos HAZARD = START.east(4).south();
    private static BeeDefinition definition;

    @BeforeClass public static void bootstrap() throws IOException {
        Bootstrap.register();
        definition = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "diamond_bee"));
    }

    @Test public void blockCenterIncludesUpdateThatLegacyCornerMisses() {
        checkBoundary(START.east(2), true, false);
    }

    @Test public void blockCenterExcludesUpdateThatLegacyCornerAccepts() {
        checkBoundary(START.east(6), false, true);
    }

    @Test public void rejectsExactBoundaryAndFarAwayUpdates() {
        FlightWorld world = new FlightWorld();
        EntityBee bee = track(world, new EntityResourcefulBee(world, definition) {});
        Path path = plan(bee);
        path.setCurrentPathIndex(path.getCurrentPathLength() - 2);
        bee.setPosition(1.0D, START.getY() + 1.0D, 1.0D);
        world.place(START.east(6), Blocks.STONE);
        world.place(START.south(28), Blocks.STONE);
        assertSame(path, bee.getNavigator().getPath());
        assertFalse(bee.getNavigator().canUpdatePathOnTimeout());
    }

    @Test public void ignoresBlockWritesWithoutTheNotificationFlag() {
        FlightWorld world = new FlightWorld();
        EntityBee bee = track(world, new EntityResourcefulBee(world, definition) {});
        Path path = plan(bee);
        int searches = world.searches();
        assertTrue(world.setBlockState(HAZARD, Blocks.MAGMA.getDefaultState(), 16));
        assertSame(path, bee.getNavigator().getPath());
        assertFalse(bee.getNavigator().canUpdatePathOnTimeout());
        assertEquals(searches, world.searches());
    }

    @Test public void idleFinishedAndRemovedBeesAreIneligible() {
        FlightWorld world = new FlightWorld();
        EntityBee bee = track(world, new EntityResourcefulBee(world, definition) {});
        PathNavigate nav = bee.getNavigator();
        world.place(START.east(4).north(), Blocks.STONE);
        assertNull(nav.getPath());
        assertFalse(nav.canUpdatePathOnTimeout());

        Path done = plan(bee);
        done.setCurrentPathIndex(done.getCurrentPathLength());
        world.place(START.east(3).north(), Blocks.STONE);
        assertSame(done, nav.getPath());
        assertFalse(nav.canUpdatePathOnTimeout());

        nav.clearPath();
        Path active = plan(bee);
        int searches = world.searches();
        world.onEntityRemoved(bee);
        world.place(START.east(2).north(), Blocks.STONE);
        assertSame(active, nav.getPath());
        assertEquals(searches, world.searches());
        world.onEntityAdded(bee);
        world.place(START.east(5).north(), Blocks.STONE);
        assertNotSame(active, nav.getPath());
        assertEquals(searches + 1, world.searches());
    }

    @Test public void comparesCollisionVolumeIncludingMultipartStates() {
        FlightWorld world = new FlightWorld();
        BlockPos stairs = START.east(3).south();
        IBlockState state = Blocks.OAK_STAIRS.getDefaultState().withProperty(BlockStairs.FACING, EnumFacing.EAST);
        world.place(stairs, state);
        world.place(HAZARD, Blocks.STONE);
        EntityBee bee = track(world, new EntityResourcefulBee(world, definition) {});
        PathNavigate nav = bee.getNavigator();
        Path path = plan(bee);
        world.place(HAZARD, Blocks.MAGMA); // Changes the hazard type but keeps the full collision cube.
        world.place(START.east(6).south(), Blocks.FIRE); // Both air and fire have empty collision.
        world.place(HAZARD, new SplitCube());
        assertSame(path, nav.getPath());
        assertFalse(nav.canUpdatePathOnTimeout());

        world.place(stairs, state.withProperty(BlockStairs.FACING, EnumFacing.WEST));
        assertNotSame(path, nav.getPath());
        assertFalse(nav.canUpdatePathOnTimeout());
    }

    @Test public void dispatchesOneDelayedSearchAndInstallsARealHazardDetour() {
        FlightWorld world = new FlightWorld();
        EntityBee bee = track(world, new EntityResourcefulBee(world, definition) {});
        PathNavigate nav = bee.getNavigator();
        Path initial = plan(bee);
        int searches = world.searches();
        world.place(START.east(4).north(3), Blocks.STONE);
        Path clear = nav.getPath();
        assertNotSame(initial, clear);
        assertEquals(searches + 1, world.searches());
        assertTrue("Clear route: " + nodes(clear), nodes(clear).contains(HAZARD.north()));

        world.setTotalWorldTime(101L);
        world.place(HAZARD, Blocks.MAGMA);
        world.place(START.east(5).south(3), Blocks.STONE);
        assertTrue(nav.canUpdatePathOnTimeout());
        assertSame(clear, nav.getPath());
        assertEquals(searches + 1, world.searches());

        world.setTotalWorldTime(120L);
        world.place(START.east(6).south(3), Blocks.STONE);
        nav.onUpdateNavigation();
        assertTrue(nav.canUpdatePathOnTimeout());
        assertSame(clear, nav.getPath());
        assertEquals(searches + 1, world.searches());

        world.setTotalWorldTime(121L);
        // A notification after the deadline must not consume the already queued search.
        world.place(START.east(3).north(3), Blocks.STONE);
        assertTrue(nav.canUpdatePathOnTimeout());
        assertSame(clear, nav.getPath());
        assertEquals(searches + 1, world.searches());
        nav.onUpdateNavigation();
        Path detour = nav.getPath();
        assertFalse(nav.canUpdatePathOnTimeout());
        assertNotSame(clear, detour);
        assertTrue(nodes(detour).contains(TARGET));
        assertFalse("Detour: " + nodes(detour), nodes(detour).contains(HAZARD.north()));
        assertTrue("Detour: " + nodes(detour), nodes(detour).stream()
                .anyMatch(node -> node.getZ() != START.getZ() || node.getY() != START.getY()));
        assertEquals(searches + 2, world.searches());
        world.setTotalWorldTime(142L);
        nav.onUpdateNavigation();
        assertSame(detour, nav.getPath());
        assertEquals(searches + 2, world.searches());
        world.place(HAZARD, Blocks.AIR);
        Path restored = nav.getPath();
        assertNotSame(detour, restored);
        assertEquals(nodes(clear), nodes(restored));
        assertEquals(searches + 3, world.searches());
    }

    private static void checkBoundary(BlockPos pos, boolean rbReplanned, boolean ffdReplanned) {
        FlightWorld world = new FlightWorld();
        EntityBee rb = track(world, new EntityResourcefulBee(world, definition) {});
        EntityBee another = track(world, new EntityResourcefulBee(world, definition) {});
        EntityBee ffd = track(world, new EntityBee(world));
        Path rbPath = plan(rb), otherPath = plan(another), ffdPath = plan(ffd);
        rbPath.setCurrentPathIndex(rbPath.getCurrentPathLength() - 2);
        otherPath.setCurrentPathIndex(otherPath.getCurrentPathLength() - 2);
        ffdPath.setCurrentPathIndex(ffdPath.getCurrentPathLength() - 2);
        world.place(pos, Blocks.STONE);
        assertEquals(rbReplanned, rbPath != rb.getNavigator().getPath());
        assertEquals(rbReplanned, otherPath != another.getNavigator().getPath());
        assertEquals(ffdReplanned, ffdPath != ffd.getNavigator().getPath());
        assertFalse(rb.getNavigator().canUpdatePathOnTimeout());
        assertFalse(another.getNavigator().canUpdatePathOnTimeout());
        assertFalse(ffd.getNavigator().canUpdatePathOnTimeout());
    }

    private static EntityBee track(FlightWorld world, EntityBee bee) {
        bee.setPosition(START.getX() + 0.5D, START.getY(), START.getZ() + 0.5D);
        world.onEntityAdded(bee);
        return bee;
    }

    private static Path plan(EntityBee bee) {
        PathNavigate nav = bee.getNavigator();
        Path path = nav.getPathToPos(TARGET);
        assertNotNull(path);
        assertTrue(nodes(path).contains(TARGET));
        assertTrue(nav.setPath(path, 1.0D));
        return path;
    }

    private static List<BlockPos> nodes(Path path) {
        List<BlockPos> result = new ArrayList<>();
        for (int i = 0; i < path.getCurrentPathLength(); i++) {
            PathPoint point = path.getPathPointFromIndex(i);
            result.add(new BlockPos(point.x, point.y, point.z));
        }
        return result;
    }

    private static final class SplitCube extends Block {
        SplitCube() { super(Material.ROCK); }

        @Override public void addCollisionBoxToList(IBlockState state, World world, BlockPos pos, AxisAlignedBB query,
                                                     List<AxisAlignedBB> boxes, Entity entity, boolean actualState) {
            addCollisionBoxToList(pos, query, boxes, new AxisAlignedBB(0, 0, 0, 0.5D, 1, 1));
            addCollisionBoxToList(pos, query, boxes, new AxisAlignedBB(0.5D, 0, 0, 1, 1, 1));
        }
    }

    private static final class SearchProfiler extends Profiler {
        int searches;

        @Override public void startSection(String name) {
            if ("pathfind".equals(name)) ++searches;
        }
    }

    private static final class FlightWorld extends World {
        private final Map<BlockPos, IBlockState> blocks = new HashMap<>();
        private final Map<Long, Chunk> chunks = new HashMap<>();

        FlightWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "flight updates"),
                    new WorldProviderSurface(), new SearchProfiler(), false);
            provider.setWorld(this);
            setTotalWorldTime(100L);
        }

        int searches() { return ((SearchProfiler) profiler).searches; }
        void place(BlockPos pos, Block block) { place(pos, block.getDefaultState()); }
        void place(BlockPos pos, IBlockState state) { assertTrue(setBlockState(pos, state, 2 | 16)); }

        @Override public IBlockState getBlockState(BlockPos pos) {
            return blocks.getOrDefault(pos, (pos.getY() < START.getY() - 2 ? Blocks.STONE : Blocks.AIR).getDefaultState());
        }

        @Override public Chunk getChunkFromChunkCoords(int x, int z) {
            return chunks.computeIfAbsent(ChunkPos.asLong(x, z), key -> new Chunk(this, x, z) {
                @Override public IBlockState getBlockState(BlockPos pos) { return FlightWorld.this.getBlockState(pos); }
                @Override public boolean isPopulated() { return true; }
                @Override public IBlockState setBlockState(BlockPos pos, IBlockState state) {
                    IBlockState old = getBlockState(pos);
                    blocks.put(pos, state);
                    return old == state ? null : old;
                }
            });
        }

        @Override public boolean checkLight(BlockPos pos) { return false; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
