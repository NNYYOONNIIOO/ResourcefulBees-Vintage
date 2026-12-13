package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathWorldListener;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.ToDoubleFunction;
import java.util.stream.DoubleStream;

/** Routes server block updates to the 26.3-style navigator for loaded Resourceful Bees. */
final class BeeFlightWorldUpdates extends PathWorldListener {
    private static final Set<World> INSTALLED = Collections.newSetFromMap(new WeakHashMap<>());

    private final PathWorldListener legacy;
    private final Set<BeePathNavigation> navigations = new HashSet<>();

    private BeeFlightWorldUpdates(PathWorldListener legacy) {
        this.legacy = legacy;
    }

    @SuppressWarnings("deprecation")
    static synchronized void install(World world) {
        if (world.isRemote || INSTALLED.contains(world)) return;
        PathWorldListener legacy = ReflectionHelper.getPrivateValue(World.class, world,
                new String[]{"pathListener", "field_184152_t"});
        world.addEventListener(new BeeFlightWorldUpdates(legacy));
        INSTALLED.add(world);
    }

    @Override public void onEntityAdded(Entity entity) {
        BeePathNavigation navigation = navigationOf(entity);
        if (navigation != null) {
            // World registers its own listener first. Move just this navigator out of its list.
            legacy.onEntityRemoved(entity);
            navigations.add(navigation);
        }
    }

    @Override public void onEntityRemoved(Entity entity) {
        navigations.remove(navigationOf(entity));
    }

    private static BeePathNavigation navigationOf(Entity entity) {
        if (!(entity instanceof EntityResourcefulBee)) return null;
        PathNavigate navigation = ((EntityResourcefulBee) entity).getNavigator();
        return navigation instanceof BeePathNavigation ? (BeePathNavigation) navigation : null;
    }

    @Override public void notifyBlockUpdate(World world, BlockPos pos, IBlockState oldState, IBlockState newState, int flags) {
        if (oldState == newState || navigations.isEmpty()) return;
        List<BeePathNavigation> affected = null;
        for (BeePathNavigation navigation : navigations) {
            if (!navigation.shouldRecomputePath(pos)) continue;
            if (affected == null) affected = new ArrayList<>();
            affected.add(navigation);
        }
        if (affected == null || !collisionChanged(world, pos, oldState, newState)) return;
        for (BeePathNavigation navigation : affected) navigation.updatePath();
    }

    private static boolean collisionChanged(World world, BlockPos pos, IBlockState oldState, IBlockState newState) {
        AxisAlignedBB bounds = new AxisAlignedBB(pos).grow(1.0D);
        List<AxisAlignedBB> before = new ArrayList<>(), after = new ArrayList<>();
        oldState.addCollisionBoxToList(world, pos, bounds, before, null, false);
        newState.addCollisionBoxToList(world, pos, bounds, after, null, false);
        if (before.equals(after)) return false;
        before.removeIf(BeeFlightWorldUpdates::empty);
        after.removeIf(BeeFlightWorldUpdates::empty);
        if (before.equals(after)) return false;
        if (before.isEmpty() || after.isEmpty() || (before.size() == 1 && after.size() == 1)) return true;

        // Compare occupied volume, including multipart blocks and equivalent box splits.
        List<AxisAlignedBB> boxes = new ArrayList<>(before);
        boxes.addAll(after);
        double[] xs = edges(boxes, b -> b.minX, b -> b.maxX);
        double[] ys = edges(boxes, b -> b.minY, b -> b.maxY);
        double[] zs = edges(boxes, b -> b.minZ, b -> b.maxZ);
        for (int x = 0; x + 1 < xs.length; x++) {
            for (int y = 0; y + 1 < ys.length; y++) {
                for (int z = 0; z + 1 < zs.length; z++) {
                    if (occupied(before, xs[x], ys[y], zs[z]) != occupied(after, xs[x], ys[y], zs[z])) return true;
                }
            }
        }
        return false;
    }

    private static boolean empty(AxisAlignedBB box) {
        return box.minX >= box.maxX || box.minY >= box.maxY || box.minZ >= box.maxZ;
    }

    private static double[] edges(List<AxisAlignedBB> boxes, ToDoubleFunction<AxisAlignedBB> min, ToDoubleFunction<AxisAlignedBB> max) {
        return boxes.stream().flatMapToDouble(box -> DoubleStream.of(min.applyAsDouble(box), max.applyAsDouble(box)))
                .distinct().sorted().toArray();
    }

    private static boolean occupied(List<AxisAlignedBB> boxes, double x, double y, double z) {
        for (AxisAlignedBB box : boxes) {
            if (x >= box.minX && x < box.maxX && y >= box.minY && y < box.maxY && z >= box.minZ && z < box.maxZ) return true;
        }
        return false;
    }
}
