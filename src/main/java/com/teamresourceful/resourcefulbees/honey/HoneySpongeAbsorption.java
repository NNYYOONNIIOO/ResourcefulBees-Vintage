package com.teamresourceful.resourcefulbees.honey;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.block.Block;
import net.minecraft.block.BlockSponge;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;

/** The 26.3 breadth-first sponge rule, scoped to a connected body containing opt-in RB honey. */
public final class HoneySpongeAbsorption {
    private static final int MAX_DISTANCE = 6;
    private static final int MAX_ABSORBED = 64;
    // Vanilla 26.3's Direction.values() (in this order) determines the last accepted cells at the cap.
    private static final EnumFacing[] ADJACENT = {EnumFacing.DOWN, EnumFacing.UP, EnumFacing.NORTH,
            EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST};
    private static final ThreadLocal<Placement> PLACING = new ThreadLocal<>();
    private static volatile boolean enabled;

    private HoneySpongeAbsorption() {}

    static void enable() { enabled = true; }

    /** True means the original legacy absorption must not run, even if a nested traversal found no fluid. */
    public static boolean tryAbsorb(World world, BlockPos origin, IBlockState state, boolean placement) {
        if (!enabled || world.isRemote || state.getBlock() != Blocks.SPONGE || state.getValue(BlockSponge.WET)) return false;
        Placement previous = PLACING.get();
        if (!isPlacing(previous, world, origin) && walk(world, origin, null) == 0) return false;
        if (placement) PLACING.set(new Placement(world, origin.toImmutable(), previous));
        try {
            // 26.3 can reenter a newly placed sponge via the first adjacent removal. A pass
            // started inside a neighbor notification queues its own updates until after wetting.
            List<Notice> deferred = placement ? null : new ArrayList<>();
            int removed = walk(world, origin, (pos, fluid, kind) -> remove(world, pos, fluid, kind, deferred));
            if (removed != 0) {
                IBlockState live = world.getBlockState(origin);
                if (live.getBlock() == Blocks.SPONGE) {
                    world.setBlockState(origin, live.withProperty(BlockSponge.WET, true), 2);
                    world.playEvent(2001, origin, Block.getIdFromBlock(Blocks.WATER));
                }
            }
            if (deferred != null) {
                for (Notice notice : deferred) notice.publish(world);
            }
            return true;
        } finally {
            if (placement) {
                if (previous == null) PLACING.remove(); else PLACING.set(previous);
            }
        }
    }

    private static boolean isPlacing(Placement p, World world, BlockPos pos) {
        for (; p != null; p = p.previous) {
            if (p.world == world && p.pos.equals(pos)) return true;
        }
        return false;
    }

    /** A read-only search selects the adapter. No nearby opt-in honey means exactly the unpatched Forge path. */
    private static int walk(World world, BlockPos origin, Sink sink) {
        Queue<Node> queue = new ArrayDeque<>();
        LongOpenHashSet visited = new LongOpenHashSet();
        queue.add(new Node(origin, 0));
        int count = 0;
        while (!queue.isEmpty()) {
            Node node = queue.remove();
            BlockPos pos = node.pos;
            if (!visited.add(pos.toLong()) || !world.isBlockLoaded(pos)) continue;
            if (node.distance != 0) {
                IBlockState state = world.getBlockState(pos);
                Kind kind = classify(world, pos, state);
                if (kind == Kind.NONE) continue;
                if (sink == null) {
                    if (kind == Kind.HONEY) return 1;
                } else {
                    if (!sink.remove(pos, state, kind)) continue;
                    if (++count == MAX_ABSORBED) break;
                }
            }
            if (node.distance < MAX_DISTANCE) {
                for (EnumFacing direction : ADJACENT) queue.add(new Node(pos.offset(direction), node.distance + 1));
            }
        }
        return count;
    }

    private static Kind classify(World world, BlockPos pos, IBlockState state) {
        Block block = state.getBlock();
        if (block instanceof BlockHoneyLiquid) {
            return ((BlockHoneyLiquid) block).hydratesFarmland ? Kind.HONEY : Kind.NONE;
        }
        if (block == Blocks.WATER || block == Blocks.FLOWING_WATER) return Kind.LIQUID;
        if (!WaterloggedBlockApi.isWaterlogged(world, pos) || !WaterloggedBlockApi.containsWater(world, pos)) return Kind.NONE;
        if (block == FFDBlocks.BUBBLE_COLUMN) return Kind.LIQUID;
        if (block == FFDBlocks.KELP || block == FFDBlocks.KELP_YOUNG || block == FFDBlocks.KELP_PLANT
                || block == FFDBlocks.SEAGRASS || block == FFDBlocks.TALL_SEAGRASS) return Kind.PLANT;
        return !WaterloggedBlockApi.isWaterlogged(state) || WaterloggedBlockApi.withWaterlogged(state, false) != null
                ? Kind.WATERLOGGED : Kind.NONE;
    }

    private static boolean remove(World world, BlockPos pos, IBlockState state, Kind kind, List<Notice> deferred) {
        IBlockState replacement = Blocks.AIR.getDefaultState();
        if (kind == Kind.WATERLOGGED) {
            replacement = WaterloggedBlockApi.isWaterlogged(state) ? WaterloggedBlockApi.withWaterlogged(state, false) : state;
        }
        if (kind == Kind.PLANT) state.getBlock().dropBlockAsItem(world, pos, state, 0);
        // Send client state now. Delay only the nested neighbor/observer notifications, and clear
        // a logged fluid before notifying so a reentrant read never sees the old stored fluid.
        if (replacement != state && !world.setBlockState(pos, replacement, 2 | 16)) return false;
        if (kind == Kind.WATERLOGGED) WaterloggedBlockApi.recordContainedFluid(world, pos, null);
        Notice notice = new Notice(pos, state.getBlock());
        if (deferred == null) notice.publish(world); else deferred.add(notice);
        return true;
    }

    private interface Sink { boolean remove(BlockPos pos, IBlockState state, Kind kind); }
    private enum Kind { NONE, HONEY, LIQUID, PLANT, WATERLOGGED }

    private static final class Node {
        final BlockPos pos;
        final int distance;
        Node(BlockPos pos, int distance) { this.pos = pos; this.distance = distance; }
    }

    private static final class Placement {
        final World world;
        final BlockPos pos;
        final Placement previous;
        Placement(World world, BlockPos pos, Placement previous) { this.world = world; this.pos = pos; this.previous = previous; }
    }

    private static final class Notice {
        final BlockPos pos;
        final Block old;
        Notice(BlockPos pos, Block old) { this.pos = pos; this.old = old; }
        void publish(World world) {
            world.notifyNeighborsRespectDebug(pos, old, true);
            IBlockState live = world.getBlockState(pos);
            if (live.hasComparatorInputOverride()) world.updateComparatorOutputLevel(pos, live.getBlock());
        }
    }
}
