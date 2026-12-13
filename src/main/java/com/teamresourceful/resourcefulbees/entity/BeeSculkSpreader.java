package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.util.Constants.NBT;
import xy177.farmersfuturedelight.common.network.FFDNetwork;
import xy177.farmersfuturedelight.common.vibration.SculkSpread;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.ObjIntConsumer;

/** Entity-owned queue; only bee cursors use the fixed level substrate projection. */
final class BeeSculkSpreader {
    private static final int MAX_CURSORS = 32;
    private static final int MAX_DISTANCE = 1024;
    private static final String NBT_KEY = "ResourcefulSculkCursors";
    private final List<BeeSculkCursor> cursors = new ArrayList<>();

    // BeeTraits caps the exclusive charge bound at 1000, so each pollination fits one cursor.
    void addCharge(BlockPos pos, int charge) {
        if (cursors.size() < MAX_CURSORS) cursors.add(new BeeSculkCursor(pos, charge));
    }

    void tick(World world, BlockPos origin) {
        if (world.isRemote || cursors.isEmpty()) return;
        // The level cursor uses world.rand, never the bee's RNG.
        tick(origin, (cursor, beePos) -> cursor.update(world, beePos), (pos, payload) -> {
            if (world.isBlockLoaded(pos, false)) FFDNetwork.sendSculkParticles(world, pos, payload);
        });
    }

    void tick(BlockPos origin, BiConsumer<BeeSculkCursor, BlockPos> advance, ObjIntConsumer<BlockPos> particles) {
        Map<BlockPos, Integer> totals = new HashMap<>();
        Map<BlockPos, BeeSculkCursor> candidates = new HashMap<>();
        List<BeeSculkCursor> remaining = new ArrayList<>(cursors.size());
        for (BeeSculkCursor cursor : cursors) {
            // 26.3 drops unreasonable positions before ticking or emitting a spent-charge effect.
            if (outsideRange(cursor.pos, origin)) continue;
            advance.accept(cursor, origin);
            if (cursor.charge <= 0) {
                particles.accept(cursor.pos, 0);
                continue;
            }
            totals.merge(cursor.pos, cursor.charge, Integer::sum);
            BeeSculkCursor target = candidates.putIfAbsent(cursor.pos, cursor);
            if (target != null && target.charge + cursor.charge <= SculkSpread.MAX_CHARGE) {
                target.absorb(cursor);
            } else {
                remaining.add(cursor);
                if (target != null && cursor.charge < target.charge) candidates.put(cursor.pos, cursor);
            }
        }
        cursors.clear();
        cursors.addAll(remaining);
        // FFD packs a particle count above the low six face bits; zero is the spent-charge effect.
        totals.forEach((pos, charge) -> {
            int faces = candidates.get(pos).faces;
            if (faces >= 0) particles.accept(pos, ((int) (Math.log1p(charge) / 2.3F) + 1) << 6 | faces);
        });
    }

    private static boolean outsideRange(BlockPos pos, BlockPos origin) {
        return Math.abs((long) pos.getX() - origin.getX()) > MAX_DISTANCE
                || Math.abs((long) pos.getY() - origin.getY()) > MAX_DISTANCE
                || Math.abs((long) pos.getZ() - origin.getZ()) > MAX_DISTANCE;
    }

    void write(NBTTagCompound bee) {
        if (cursors.isEmpty()) {
            bee.removeTag(NBT_KEY);
            return;
        }
        NBTTagList list = new NBTTagList();
        for (BeeSculkCursor cursor : cursors) list.appendTag(cursor.write());
        bee.setTag(NBT_KEY, list);
    }

    void read(NBTTagCompound bee) {
        cursors.clear();
        NBTTagList list = bee.getTagList(NBT_KEY, NBT.TAG_COMPOUND);
        for (int i = 0; i < Math.min(MAX_CURSORS, list.tagCount()); i++) {
            BeeSculkCursor cursor = BeeSculkCursor.read(list.getCompoundTagAt(i));
            if (cursor != null) cursors.add(cursor);
        }
    }
}
