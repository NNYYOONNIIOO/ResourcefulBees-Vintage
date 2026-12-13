package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathNavigateFlying;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.tile.TileEntityBeehive;

import static org.junit.Assert.*;

public class BeeWanderHiveBearingTest {
    private static final BlockPos VIEW_REQUEST = new BlockPos(2, 64, 4);
    private static final int KNOWN_NEXT_DRAW = 2106563691; // Signed near/far horizontal witness, entity RNG seed 0.
    private static BeeDefinition coal;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        coal = BeeDefinition.load(BundledDefaults.load(false, false), PortContent.COAL_BEE);
        assertNotNull(coal);
    }

    @Test public void insideRadiusKeepsViewDirectionAcrossLegacyHalfBlockBoundary() {
        BlockPos hive = new BlockPos(21, 58, 0); // 21^2 + 6^2 = 477, strictly inside radius.
        assertEquals(VIEW_REQUEST, request(64.25D, hive, new TileResourcefulNest()));
        assertEquals("same feet block must keep view bearing for a valid near hive",
                VIEW_REQUEST, request(64.75D, hive, new TileResourcefulNest()));
    }

    @Test public void exactlyRadiusUsesHiveDirectionAcrossLegacyHalfBlockBoundary() {
        BlockPos hive = new BlockPos(18, 76, 4); // 18^2 + 12^2 + 4^2 = 484, exactly radius.
        BlockPos atLowerY = request(64.25D, hive, new TileResourcefulNest());
        assertNotEquals("at 22 blocks the donor uses the hive bearing, not the view", VIEW_REQUEST, atLowerY);
        assertEquals("same feet block must keep hive bearing at exactly 22 blocks",
                atLowerY, request(64.75D, hive, new TileResourcefulNest()));
    }

    @Test public void missingAndInvalidHiveStillUseViewDirection() {
        BlockPos hive = new BlockPos(18, 76, 4);
        assertEquals(VIEW_REQUEST, request(64.75D, hive, null));
        TileResourcefulNest invalid = new TileResourcefulNest();
        invalid.invalidate();
        assertEquals(VIEW_REQUEST, request(64.75D, hive, invalid));
    }

    @Test public void signedHorizontalFfdCasesKeepBothDestinationAndNextDraw() {
        assertEquals(VIEW_REQUEST, request(64.25D, new BlockPos(21, 64, 0), new TileEntityBeehive()));
        assertEquals(new BlockPos(4, 64, -3), request(64.25D, new BlockPos(22, 64, 0), new TileEntityBeehive()));
    }

    private static BlockPos request(double y, BlockPos hive, TileEntity tile) {
        MemoryWorld world = new MemoryWorld(hive, tile);
        EntityResourcefulBee bee = new EntityResourcefulBee(world, coal) {
            @Override protected PathNavigate createNavigator(World w) { return new RecordingNavigator(this, w); }
        };
        bee.setLocationAndAngles(0.5D, y, 0.5D, 0F, 0F);
        bee.setHivePos(hive);
        assertEquals(64, new BlockPos(bee.posX, bee.posY, bee.posZ).getY());
        assertEquals(y < 64.5D ? 64 : 65, bee.getPosition().getY());
        bee.getRNG().setSeed(0L);
        BeeWanderGoal goal = new BeeWanderGoal(bee);
        assertTrue("same first availability roll as the historical wander witness", goal.shouldExecute());
        goal.startExecuting();
        RecordingNavigator nav = (RecordingNavigator) bee.getNavigator();
        assertEquals("one production path request", 1, nav.requests);
        if (tile instanceof TileEntityBeehive) assertEquals(KNOWN_NEXT_DRAW, bee.getRNG().nextInt(Integer.MAX_VALUE));
        return nav.target;
    }

    private static final class RecordingNavigator extends PathNavigateFlying {
        BlockPos target;
        int requests;

        RecordingNavigator(EntityResourcefulBee bee, World world) { super(bee, world); }

        @Override public Path getPathToPos(BlockPos pos) {
            target = pos;
            requests++;
            return null; // Same observation boundary as the dual-runtime destination witness.
        }
    }

    private static final class MemoryWorld extends World {
        private final BlockPos hive;
        private final TileEntity tile;

        MemoryWorld(BlockPos hive, TileEntity tile) {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "wander-bearing"),
                    new WorldProviderSurface(), new Profiler(), false);
            this.hive = hive;
            this.tile = tile;
            provider.setWorld(this);
            if (tile != null) {
                tile.setWorld(this);
                tile.setPos(hive);
            }
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            return pos.getY() == 63 && Math.abs(pos.getX()) <= 16 && Math.abs(pos.getZ()) <= 16
                    ? Blocks.STONE.getDefaultState() : Blocks.AIR.getDefaultState();
        }

        @Override public TileEntity getTileEntity(BlockPos pos) { return hive.equals(pos) ? tile : null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
        @Override protected IChunkProvider createChunkProvider() { return null; }
    }
}
