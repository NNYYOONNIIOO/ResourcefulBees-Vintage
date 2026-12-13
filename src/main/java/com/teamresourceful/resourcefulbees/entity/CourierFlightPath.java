package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.ai.EntityMoveHelper;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.Path;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;

import javax.annotation.Nullable;

/** Courier path searches use the bee planner without a force-loading vanilla ChunkCache. */
final class CourierFlightPath {
    private final BeeFlightPathFinder pathFinder;
    private final EntityResourcefulBee bee;
    private final LoadedBlocks blocks;

    CourierFlightPath(EntityResourcefulBee bee, WorldServer world) {
        this.bee = bee;
        blocks = new LoadedBlocks(world);
        BeeFlightNodeProcessor processor = new BeeFlightNodeProcessor();
        processor.setCanEnterDoors(false);
        processor.setCanOpenDoors(false);
        pathFinder = new BeeFlightPathFinder(processor);
    }

    boolean moveTo(BlockPos target) {
        if (blocks.chunk(target) == null) return false;
        // Keep the real goal even outside the search range; the planner returns its
        // best reachable partial path for the courier's next leg.
        Path path = pathFinder.findPath(blocks, bee, target, bee.getNavigator().getPathSearchRange());
        return path != null && bee.getNavigator().setPath(path, 1.2D);
    }

    /** Keep moving where the legacy navigator ends a path near but not at its exact destination. */
    boolean moveIfClear(BlockPos target) { return moveIfClear(new Vec3d(target).addVector(.5, .5, .5)); }

    boolean moveIfClear(Vec3d target) {
        Vec3d offset = target.subtract(bee.getPositionVector());
        double distance = offset.lengthVector();
        if (distance > 8) return false;
        int steps = Math.max(1, (int) Math.ceil(distance * 5));
        AxisAlignedBB bounds = bee.getEntityBoundingBox().shrink(1.0E-7D);
        for (int i = 1; i <= steps; ++i) {
            if (!blocks.clear(bounds.offset(offset.scale((double) i / steps)))) return false;
        }
        bee.getNavigator().clearPath();
        // The FFD helper adds horizontal thrust even for a vertical waypoint. Steer this short,
        // collision-checked segment by setting the flight vector, rather than flying into a side wall.
        bee.getMoveHelper().action = EntityMoveHelper.Action.WAIT;
        Vec3d motion = offset.scale(distance <= .28D ? 1D : .28D / distance);
        bee.motionX = motion.x;
        bee.motionY = motion.y;
        bee.motionZ = motion.z;
        if (motion.x * motion.x + motion.z * motion.z > .001D) {
            bee.rotationYaw = (float) (MathHelper.atan2(motion.z, motion.x) * (180D / Math.PI)) - 90F;
        }
        return true;
    }

    private static final class LoadedBlocks implements IBlockAccess {
        private final WorldServer world;
        LoadedBlocks(WorldServer world) { this.world = world; }
        @Nullable Chunk chunk(BlockPos pos) {
            return world.isOutsideBuildHeight(pos) ? null : world.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4);
        }
        boolean clear(AxisAlignedBB bounds) {
            BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
            for (int x = MathHelper.floor(bounds.minX); x <= MathHelper.floor(bounds.maxX); ++x) {
                for (int z = MathHelper.floor(bounds.minZ); z <= MathHelper.floor(bounds.maxZ); ++z) {
                    for (int y = MathHelper.floor(bounds.minY) - 1; y <= MathHelper.floor(bounds.maxY); ++y) {
                        at.setPos(x, y, z);
                        IBlockState state = getBlockState(at);
                        AxisAlignedBB collision = state.getCollisionBoundingBox(this, at);
                        if (collision != Block.NULL_AABB && collision.offset(at).intersects(bounds)) return false;
                    }
                }
            }
            return true;
        }
        @Override public IBlockState getBlockState(BlockPos pos) {
            Chunk chunk = chunk(pos);
            return chunk == null ? Blocks.BEDROCK.getDefaultState() : chunk.getBlockState(pos);
        }
        @Override @Nullable public TileEntity getTileEntity(BlockPos pos) {
            Chunk chunk = chunk(pos);
            return chunk == null ? null : chunk.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
        }
        @Override public boolean isAirBlock(BlockPos pos) {
            IBlockState state = getBlockState(pos);
            return state.getBlock().isAir(state, this, pos);
        }
        @Override public Biome getBiome(BlockPos pos) {
            Chunk chunk = chunk(pos);
            return chunk == null ? Biomes.PLAINS : chunk.getBiome(pos, world.getBiomeProvider());
        }
        @Override public int getCombinedLight(BlockPos pos, int minimum) {
            Chunk chunk = chunk(pos);
            if (chunk == null) return minimum << 4;
            int sky = world.provider.hasSkyLight() ? chunk.getLightFor(EnumSkyBlock.SKY, pos) : 0;
            return sky << 20 | Math.max(minimum, chunk.getLightFor(EnumSkyBlock.BLOCK, pos)) << 4;
        }
        @Override public int getStrongPower(BlockPos pos, EnumFacing side) { return getBlockState(pos).getStrongPower(this, pos, side); }
        @Override public WorldType getWorldType() { return world.getWorldType(); }
        @Override public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean defaultValue) {
            return chunk(pos) == null ? defaultValue : getBlockState(pos).isSideSolid(this, pos, side);
        }
    }
}
