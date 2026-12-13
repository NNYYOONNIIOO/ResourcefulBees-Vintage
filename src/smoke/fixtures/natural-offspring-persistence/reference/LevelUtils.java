package com.teamresourceful.resourcefulbees.common.lib.util;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.pathfinder.PathType;

/** Probe-only bridge: the donor LevelUtils delegates to NeoForge's fluid extension. */
public final class LevelUtils {
    private LevelUtils() {}

    public static PathType getType(FluidState state, BlockGetter grid, BlockPos pos, Mob mob, boolean loggable) {
        if (state.is(FluidTags.LAVA)) return PathType.LAVA;
        if (loggable && state.is(FluidTags.WATER)) return PathType.WATER;
        return null;
    }
}
