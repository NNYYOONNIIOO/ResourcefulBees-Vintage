package com.teamresourceful.resourcefulbees.honey;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.block.Block;
import net.minecraft.block.BlockReed;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import javax.annotation.Nullable;
import java.util.Random;

/** The deferred 26.3 survival check applies only to a cane that lost opt-in RB honey support. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class HoneyReedTiming {
    private static final EnumFacing[] SIDES = {EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST};
    static final int NONE = 0, HONEY = 1, NATIVE = 2;
    private static boolean enabled;

    private HoneyReedTiming() {}

    static void enable() { enabled = true; }

    // Normal/quiet writes and accepted Forge block snapshots both reach markAndNotifyBlock, before notifications.
    // Speculative writes and the inverse writes used when Forge cancels a placement must not change history.
    public static void committed(World world, BlockPos pos, @Nullable Chunk chunk, IBlockState oldState, IBlockState newState) {
        if (!enabled || !(world instanceof WorldServer) || world.captureBlockSnapshots
                || world.restoringBlockSnapshots || oldState == newState) return;
        WorldServer server = (WorldServer) world;
        Block oldBlock = oldState.getBlock(), newBlock = newState.getBlock();
        int oldDonor = donor(oldState), newDonor = donor(newState);
        if (oldBlock == newBlock && oldDonor == newDonor) return; // Cane age, flowing level, etc.
        HoneyReedHistory data = HoneyReedHistory.get(server);

        if (oldBlock == Blocks.REEDS || newBlock == Blocks.REEDS) {
            data.forget(pos); // A different cane at the same position must not inherit a timer or provenance.
            if (newBlock == Blocks.REEDS) observe(server, data, pos, null, null);
        }
        // The old state can recover a pre-port root's provenance for one ordinary, fully observed write. In
        // a Forge snapshot batch the other cells already contain their final values; use the tracked history.
        IBlockState previous = chunk == null ? null : oldState;
        BlockPos above = pos.up();
        if (soil(oldBlock) != soil(newBlock) || data.get(above) != null) observe(server, data, above, pos, previous);
        if (oldDonor != newDonor) {
            for (EnumFacing side : SIDES) observe(server, data, above.offset(side), pos, previous);
        }
    }

    private static void observe(WorldServer world, HoneyReedHistory data, BlockPos root,
                                @Nullable BlockPos changed, @Nullable IBlockState previous) {
        HoneyReedHistory.Entry entry = data.get(root);
        IBlockState placed = loaded(world, root);
        if (placed == null && entry == null) return;
        if (placed != null && placed.getBlock() != Blocks.REEDS) {
            data.forget(root);
            return;
        }
        BlockPos base = root.down();
        IBlockState ground = loaded(world, base);
        boolean onSoil = ground == null ? entry != null && entry.soil : soil(ground.getBlock());
        int honey = 0, nativeWaterOrIce = 0;
        int previousHoney = 0, previousNative = 0;
        boolean complete = ground != null;
        for (int side = 0; side < SIDES.length; side++) {
            int bit = 1 << side;
            BlockPos contact = base.offset(SIDES[side]);
            IBlockState state = loaded(world, contact);
            complete &= state != null;
            int kind = state != null ? donor(state) : entry == null ? NONE : entry.donor(bit);
            if (kind == HONEY) honey |= bit;
            if (kind == NATIVE) nativeWaterOrIce |= bit;
            int oldKind = previous != null && contact.equals(changed) ? donor(previous) : kind;
            if (oldKind == HONEY) previousHoney |= bit;
            if (oldKind == NATIVE) previousNative |= bit;
        }
        if (entry == null && !complete) return; // No history for unknown neighboring chunks.

        boolean previousSoil = previous != null && base.equals(changed) ? soil(previous.getBlock()) : onSoil;
        boolean hadOnlyHoney = entry != null ? entry.onlyHoney() : previous != null && complete && previousSoil
                && previousHoney != 0 && previousNative == 0;
        // Vanilla dirt/grass/sand use Forge's Beach decision plus BlockReed's water/ice loop. Do not call a
        // custom soil hook with an old state against the new world. Any current custom support is read live.
        if (entry == null && (!onSoil || honey == 0) && !hadOnlyHoney) return;
        boolean supported = onSoil ? (honey | nativeWaterOrIce) != 0
                : ground != null && (ground.getBlock() == Blocks.REEDS || complete && Blocks.REEDS.canBlockStay(world, root));
        boolean lost = !supported && (hadOnlyHoney || entry != null && entry.lost);
        data.observe(root, onSoil, honey, nativeWaterOrIce, lost);
    }

    private static boolean soil(Block block) {
        return block == Blocks.DIRT || block == Blocks.GRASS || block == Blocks.SAND;
    }

    private static int donor(IBlockState state) {
        if (state.getMaterial() == Material.WATER || state.getBlock() == Blocks.FROSTED_ICE) return NATIVE;
        return HoneyReedHydration.isSupportingLiquid(state) ? HONEY : NONE;
    }

    public static boolean deferNeighborCheck(BlockReed reed, World world, BlockPos pos, BlockPos source) {
        if (!enabled || reed != Blocks.REEDS || !(world instanceof WorldServer)) return false;
        WorldServer server = (WorldServer) world;
        HoneyReedHistory data = HoneyReedHistory.get(server);
        HoneyReedHistory.Entry entry = data.get(pos);
        boolean fromDeferredParent = pos.down().equals(source) && source.equals(data.removing);
        if ((entry == null || !entry.lost) && !fromDeferredParent) return false;
        if (loadedFootprint(server, pos) && reed.canBlockStay(world, pos)) return false;
        if (fromDeferredParent) data.observe(pos, false, 0, 0, true);
        data.schedule(pos, world.getTotalWorldTime() + 1);
        return true;
    }

    public static void randomTick(BlockReed reed, World world, BlockPos pos, IBlockState state, Random random) {
        if (enabled && reed == Blocks.REEDS && world instanceof WorldServer) {
            HoneyReedHistory data = HoneyReedHistory.get((WorldServer) world);
            HoneyReedHistory.Entry entry = data.get(pos);
            if (entry != null && entry.lost) {
                BlockPos previous = data.randomCheck;
                data.randomCheck = pos;
                try {
                    reed.updateTick(world, pos, state, random);
                } finally {
                    data.randomCheck = previous;
                }
                return;
            }
        }
        // The inherited Block.randomTick delegates to updateTick, including for subclasses.
        reed.updateTick(world, pos, state, random);
    }

    public static boolean bypassRandomSurvival(World world, BlockPos pos) {
        if (!enabled || !(world instanceof WorldServer)) return false;
        HoneyReedHistory data = HoneyReedHistory.get((WorldServer) world);
        if (!pos.equals(data.randomCheck)) return false;
        data.randomCheck = null; // One invocation, not a general gate during crop event callbacks.
        return true;
    }

    // Called after the world increments total time, before the native scheduled and random block ticks.
    public static void beforeBlockTicks(WorldServer world) {
        if (!enabled) return;
        HoneyReedHistory data = HoneyReedHistory.get(world);
        data.runDue(world.getTotalWorldTime(), pos -> {
            if (!loadedFootprint(world, pos)) return false; // Retain the original deadline while unloaded.
            if (loaded(world, pos).getBlock() != Blocks.REEDS) {
                data.forget(pos);
            } else if (!Blocks.REEDS.canBlockStay(world, pos)) {
                BlockPos previous = data.removing;
                data.removing = pos;
                try {
                    if (!world.destroyBlock(pos, true)) data.finish(pos);
                } finally {
                    data.removing = previous;
                }
            } else {
                data.finish(pos);
                observe(world, data, pos, null, null);
            }
            return true;
        });
    }

    @SubscribeEvent public static void chunkLoaded(ChunkEvent.Load event) {
        if (enabled && event.getWorld() instanceof WorldServer) {
            HoneyReedHistory.get((WorldServer) event.getWorld()).wakeOnNextTick();
        }
    }

    private static boolean loadedFootprint(WorldServer world, BlockPos pos) {
        if (loaded(world, pos) == null) return false;
        BlockPos below = pos.down();
        for (EnumFacing side : SIDES) if (loaded(world, below.offset(side)) == null) return false;
        return true;
    }

    @Nullable private static IBlockState loaded(WorldServer world, BlockPos pos) {
        if (world.isOutsideBuildHeight(pos)) return Blocks.AIR.getDefaultState();
        Chunk chunk = world.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? null : chunk.getBlockState(pos);
    }
}
