package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;

/** Separate current for actual RB liquid blocks. Does not set wetness, clear falls, or change travel. */
public final class HoneyCurrentHooks {
    private static final double MOTION_SCALE = 0.0115D;
    private static final double BOX_MARGIN = 0.001D;
    private static final double LEGACY_WATER_INSET = (double) 0.4F;
    private static final double REST_SPEED = 0.003D;
    private static final double MIN_IMPULSE = REST_SPEED * 1.5D;
    private static final double SHALLOW_DEPTH = 0.4D;
    private static final int FULL_HONEY_AMOUNT = 8;

    private HoneyCurrentHooks() {}

    public static void applyHoneyCurrent(World world, AxisAlignedBB query, Material material, Entity entity) {
        if (material != Material.WATER) return;
        AxisAlignedBB body = entity.getEntityBoundingBox();
        AxisAlignedBB box = body.shrink(BOX_MARGIN);
        // 1.12 shrinks the normal living-entity water query vertically. For current only,
        // sample the 26.3-style box, not the shaved volume. Ignore probe volumes such as isOverWater().
        if (!query.equals(body) && !query.equals(box)
                && !query.equals(body.grow(0, -LEGACY_WATER_INSET, 0).shrink(BOX_MARGIN))) return;

        int minX = MathHelper.floor(box.minX), maxX = MathHelper.ceil(box.maxX) - 1;
        int minY = MathHelper.floor(box.minY), maxY = MathHelper.ceil(box.maxY) - 1;
        int minZ = MathHelper.floor(box.minZ), maxZ = MathHelper.ceil(box.maxZ) - 1;
        boolean singleCellItem = entity instanceof EntityItem && minX == maxX && minY == maxY && minZ == maxZ;
        Map<BlockHoneyLiquid, Current> currents = null;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    pos.setPos(x, y, z);
                    IBlockState state = world.getBlockState(pos);
                    if (!(state.getBlock() instanceof BlockHoneyLiquid)) continue;
                    BlockHoneyLiquid honey = (BlockHoneyLiquid) state.getBlock();
                    if (!honey.pushesEntities()) continue;
                    double top = y + (double) honey.surfaceHeight(state, world, pos);
                    if (top < box.minY) continue;
                    if (currents == null) {
                        // Forge already verified the query chunks. Flow vectors also look
                        // sideways into neighboring blocks; do not generate a neighbor.
                        if (!entity.isPushedByWater() || !world.isAreaLoaded(
                                new BlockPos(minX - 1, minY, minZ - 1), new BlockPos(maxX + 1, maxY, maxZ + 1))) return;
                        currents = new LinkedHashMap<>();
                    }
                    Vec3d flow = singleCellItem ? itemLayerFlow(world, pos, state, honey) : null;
                    if (flow == null) flow = honey.getFlowVector(world, pos);
                    // Each registered honey block backs both still and flowing states of one type.
                    currents.computeIfAbsent(honey, unused -> new Current()).add(flow, top - body.minY);
                }
            }
        }
        if (currents != null) for (Current current : currents.values()) current.apply(entity);
    }

    /** Correct only the level gradient next to a fed, thin honey cell in an otherwise open layer. */
    @Nullable
    private static Vec3d itemLayerFlow(World world, BlockPos pos, IBlockState state, BlockHoneyLiquid honey) {
        int level = state.getValue(BlockHoneyLiquid.LEVEL);
        if (level >= FULL_HONEY_AMOUNT || honey.getDensity() <= 0
                || world.getBlockState(pos.up()).getBlock() != Blocks.AIR) return null;

        float ownHeight = (FULL_HONEY_AMOUNT - level) / (FULL_HONEY_AMOUNT + 1F);
        boolean fedThinNeighbor = false;
        double dx = 0D, dz = 0D;
        for (EnumFacing side : EnumFacing.Plane.HORIZONTAL) {
            BlockPos next = pos.offset(side);
            IBlockState neighbor = world.getBlockState(next);
            if (neighbor.getBlock() == Blocks.AIR) {
                // Leave step-down flow to Forge. These reads stay inside the already loaded border.
                if (world.getBlockState(next.down()).getBlock() == honey) return null;
                continue;
            }
            if (neighbor.getBlock() != honey) return null;
            int nextLevel = neighbor.getValue(BlockHoneyLiquid.LEVEL);
            if (nextLevel >= FULL_HONEY_AMOUNT) return null;
            if (nextLevel != 0 && world.getBlockState(next.up()).getBlock() == honey) fedThinNeighbor = true;
            float slope = ownHeight - (FULL_HONEY_AMOUNT - nextLevel) / (FULL_HONEY_AMOUNT + 1F);
            dx += side.getFrontOffsetX() * slope;
            dz += side.getFrontOffsetZ() * slope;
        }
        // Forge promotes a vertically fed neighbor to an effective source; 26.3 uses its own height.
        // Do not disturb flat streams that do not have this discrepancy.
        return fedThinNeighbor ? new Vec3d(dx, 0D, dz).normalize() : null;
    }

    private static final class Current {
        private Vec3d sum = Vec3d.ZERO;
        private double depth;
        private int samples;

        void add(Vec3d flow, double height) {
            depth = Math.max(depth, height);
            sum = sum.add(depth < SHALLOW_DEPTH ? flow.scale(depth) : flow);
            samples++;
        }

        void apply(Entity entity) {
            double lengthSquared = sum.lengthSquared();
            if (depth <= 0D || lengthSquared < 1.0E-5F) return;
            Vec3d impulse = sum.scale(MOTION_SCALE / (entity instanceof EntityPlayer ? samples : Math.sqrt(lengthSquared)));
            if (Math.abs(entity.motionX) < REST_SPEED && Math.abs(entity.motionZ) < REST_SPEED) {
                double length = impulse.lengthVector();
                if (length < MIN_IMPULSE) {
                    // The newer Vec3 normalizes down to 1e-5; 1.12's Vec3d uses a coarser cutoff.
                    if (length < 1.0E-5F) return;
                    impulse = impulse.scale(MIN_IMPULSE / length);
                }
            }
            entity.motionX += impulse.x;
            entity.motionY += impulse.y;
            entity.motionZ += impulse.z;
        }
    }
}
