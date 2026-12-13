package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraftforge.fluids.IFluidBlock;

/** The honey-only alternative to gravity at the dropped item's pre-movement decision. */
public final class HoneyItemHooks {
    private static final double FLOAT_HEIGHT = 0.1F;
    private static final double RISE_SPEED_LIMIT = 0.06F;
    private static final double LIFT = 0.0005F;
    private static final double FLUID_DRAG = 0.99F;

    private HoneyItemHooks() {}

    public static boolean suppressGravity(boolean existing, EntityItem item) {
        World world = item.world;
        AxisAlignedBB body = item.getEntityBoundingBox();
        AxisAlignedBB box = body.shrink(0.001D);
        int minX = MathHelper.floor(box.minX), maxX = MathHelper.ceil(box.maxX) - 1;
        int minY = MathHelper.floor(box.minY), maxY = MathHelper.ceil(box.maxY) - 1;
        int minZ = MathHelper.floor(box.minZ), maxZ = MathHelper.ceil(box.maxZ) - 1;
        // As in the current sampler, don't create missing border chunks just to test a liquid.
        if (!world.isAreaLoaded(new BlockPos(minX - 1, minY, minZ - 1), new BlockPos(maxX + 1, maxY, maxZ + 1))) return existing;

        boolean deepHoney = false;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    pos.setPos(x, y, z);
                    IBlockState state = world.getBlockState(pos);
                    if (state.getBlock() instanceof BlockHoneyLiquid) {
                        BlockHoneyLiquid honey = (BlockHoneyLiquid) state.getBlock();
                        double top = y + (double) honey.surfaceHeight(state, world, pos);
                        deepHoney |= top - body.minY > FLOAT_HEIGHT;
                    } else if (state.getMaterial().isLiquid() || state.getBlock() instanceof IFluidBlock) {
                        return existing; // Never decide mixed-fluid precedence here.
                    }
                }
            }
        }
        // FFD exposes contained water/lava through this World query even if the block is solid.
        if (!deepHoney || world.isMaterialInBB(box, Material.WATER) || world.isMaterialInBB(box, Material.LAVA)) return existing;

        // Independent of wetness, current, swimming and the NoGravity flag. That flag still
        // applies outside this branch; at depth, NeoForge applies buoyancy even to NoGravity items.
        if (item.motionY < RISE_SPEED_LIMIT) item.motionY += LIFT;
        item.motionX *= FLUID_DRAG;
        item.motionZ *= FLUID_DRAG;
        return true;
    }
}
