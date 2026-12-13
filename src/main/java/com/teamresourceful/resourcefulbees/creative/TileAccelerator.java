package com.teamresourceful.resourcefulbees.creative;

import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

public final class TileAccelerator extends TileEntity implements ITickable {
    private static final int EXTRA_TICKS = 384;
    private static final EnumFacing[] ORDER = {EnumFacing.DOWN, EnumFacing.UP, EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST};

    @Override public void update() {
        if (!(world instanceof WorldServer)) return;
        for (EnumFacing face : ORDER) {
            BlockPos neighbor = pos.offset(face);
            if (!world.isBlockLoaded(neighbor)) continue;
            IBlockState state = world.getBlockState(neighbor);
            randomTick(neighbor, state);
            TileEntity blockEntity = world.getTileEntity(neighbor);
            if (!(blockEntity instanceof ITickable) || blockEntity instanceof TileAccelerator
                    || blockEntity.isInvalid() || hasClientOnlyReferenceTicker(state.getBlock(), blockEntity)) continue;
            try {
                ITickable ticker = (ITickable) blockEntity;
                for (int i = 0; i < EXTRA_TICKS; i++) ticker.update();
            } catch (RuntimeException rejected) {
                // Match upstream: one incompatible tile does not stop the other sides.
            }
        }
    }

    private void randomTick(BlockPos neighbor, IBlockState state) {
        Block block = state.getBlock();
        // Legacy dynamic liquid random ticks run the flow update. Modern water only flows on scheduled ticks.
        if (block == Blocks.FLOWING_WATER || !block.getTickRandomly() || world.rand.nextInt(40) != 0) return;
        if (block == Blocks.FLOWING_LAVA) {
            // Modern lava's random callback lights fires; use the legacy still-lava callback for that only.
            state = Blocks.LAVA.getDefaultState().withProperty(BlockLiquid.LEVEL, state.getValue(BlockLiquid.LEVEL));
            block = Blocks.LAVA;
        }
        block.randomTick(world, neighbor, state, world.rand);
    }

    private static boolean hasClientOnlyReferenceTicker(Block block, TileEntity tile) {
        // Modern vanilla chests expose lid tickers only on the client. Leave other mods' tiles alone.
        return (tile.getClass() == TileEntityChest.class && (block == Blocks.CHEST || block == Blocks.TRAPPED_CHEST))
                || (tile.getClass() == TileEntityEnderChest.class && block == Blocks.ENDER_CHEST);
    }
}
