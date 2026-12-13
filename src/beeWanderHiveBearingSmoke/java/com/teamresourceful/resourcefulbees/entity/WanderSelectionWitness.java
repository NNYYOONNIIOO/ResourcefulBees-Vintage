package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigateFlying;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.tile.TileEntityBeehive;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Replace only the observer in a copy of the existing manual-mode SRG probe, never in the release. */
final class WanderSelectionWitness {
    static final String PREFIX = "WANDER_FEET_R62 ";
    static final int RADIUS = 16;
    static final BlockPos[] HIVES = {new BlockPos(21, -6, 0), new BlockPos(18, 12, 4)};
    static final double[] HEIGHTS = {0.25D, 0.75D, 1.25D};
    private static final Gson GSON = new Gson();

    static void run(WorldServer world, BlockPos start, List<String> rows) throws IllegalAccessException {
        check(world.provider.getDimension() == 0 && world.getWorldInfo().getTerrainType() == WorldType.FLAT,
                "Expected the existing integrated flat test world, not a natural survey");
        BlockPos base = new BlockPos((start.getX() & ~15) + 8, start.getY(), (start.getZ() & ~15) + 8);
        for (int x = -2; x <= 2; ++x) for (int z = -2; z <= 2; ++z)
            world.getChunkFromBlockCoords(base.add(16 * x, 0, 16 * z));
        for (BlockPos offset : HIVES) {
            BlockPos hive = base.add(offset);
            world.setBlockState(hive, FFDBlocks.BEE_NEST.getDefaultState(), 2 | 16);
            check(world.getBlockState(hive).getBlock() == FFDBlocks.BEE_NEST, "Missing FFD nest at " + hive);
            check(nativeHive(world, hive), "Missing valid native FFD tile at " + hive);
        }
        JsonObject header = new JsonObject();
        header.addProperty("dimension", world.provider.getDimension());
        header.addProperty("fixture", "flat_stone_air_native_ffd_nests");
        header.add("base", GSON.toJsonTree(point(base)));
        header.addProperty("pad_radius", RADIUS);
        header.addProperty("initial_floor_dy", -1);
        rows.add(PREFIX + "HEADER " + GSON.toJson(header));
        Field navigation = navigation();
        for (int height = 0; height < HEIGHTS.length; height++) {
            if (height == 0 || height == 2) preparePad(world, base, height);
            for (int hive = 0; hive < HIVES.length; hive++) {
                EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
                check(bee != null && PortContent.COAL_BEE.equals(EntityList.getKey(bee)), "Expected the registered port Coal Bee");
                rows.add(PREFIX + "ROW " + GSON.toJson(observe(base, hive, height, bee, navigation)));
            }
        }
        rows.add(PREFIX + "COMPLETE");
    }

    private static void preparePad(WorldServer world, BlockPos base, int height) {
        // Only for the actual-block-transition controls, translate the support up one as well.
        // This keeps the candidate terrain relative to the bee fixed; the hive offsets do not move.
        int support = floorDy(height);
        for (int x = -RADIUS; x <= RADIUS; ++x) for (int z = -RADIUS; z <= RADIUS; ++z) {
            if (support == 0) world.setBlockState(base.add(x, -1, z), Blocks.AIR.getDefaultState(), 2 | 16);
            BlockPos floor = base.add(x, support, z);
            world.setBlockState(floor, Blocks.STONE.getDefaultState(), 2 | 16);
            check(world.getBlockState(floor).getBlock() == Blocks.STONE, "Missing support at " + floor);
            for (int y = -11; y <= 9; ++y) if (y != support)
                check(world.isAirBlock(base.add(x, y, z)), "Obstructed test pad at " + base.add(x, y, z));
        }
    }

    static int floorDy(int height) { return height == 2 ? 0 : -1; }

    static Field navigation() {
        return ReflectionHelper.findField(EntityLiving.class, "navigator", "field_70699_by");
    }

    static JsonObject observe(BlockPos base, int hiveIndex, int heightIndex, EntityResourcefulBee bee, Field navigator)
            throws IllegalAccessException {
        BlockPos hive = base.add(HIVES[hiveIndex]);
        bee.setLocationAndAngles(base.getX() + 0.5D, base.getY() + HEIGHTS[heightIndex], base.getZ() + 0.5D, 0, 0);
        bee.setHivePos(hive);
        check(hive.equals(bee.getHivePos()) && nativeHive(bee.world, hive), "Bee needs this valid native hive");
        List<int[]> requests = new ArrayList<>();
        navigator.set(bee, new PathNavigateFlying(bee, bee.world) {
            @Override public Path getPathToPos(BlockPos target) {
                requests.add(point(target.subtract(base)));
                return null; // Observe exactly what production asked for, not path following.
            }
        });
        BeeWanderGoal goal = null;
        for (net.minecraft.entity.ai.EntityAITasks.EntityAITaskEntry entry : bee.tasks.taskEntries) {
            if (entry.action instanceof BeeWanderGoal) {
                check(goal == null, "Multiple default wander goals");
                goal = (BeeWanderGoal) entry.action;
            }
        }
        check(goal != null, "Default wander goal was not installed");
        bee.getRNG().setSeed(0L);
        check(goal.shouldExecute(), "Known first availability roll did not start default wander");
        goal.startExecuting();
        check(requests.size() == 1, "Expected one actual request, found " + requests.size());
        BlockPos feet = new BlockPos(bee.posX, bee.posY, bee.posZ);
        BlockPos legacy = bee.getPosition();
        JsonObject row = new JsonObject();
        row.addProperty("id", (hiveIndex == 0 ? "near-" : "exact-")
                + (heightIndex == 0 ? "y25" : heightIndex == 1 ? "y75" : "next-y25"));
        row.add("xyz", GSON.toJsonTree(new double[] {bee.posX - base.getX(), bee.posY - base.getY(), bee.posZ - base.getZ()}));
        row.add("feet", GSON.toJsonTree(point(feet.subtract(base))));
        row.add("legacy", GSON.toJsonTree(point(legacy.subtract(base))));
        row.add("hive", GSON.toJsonTree(point(Objects.requireNonNull(bee.getHivePos()).subtract(base))));
        row.addProperty("floor_dy", floorDy(heightIndex));
        row.addProperty("feet_d2", (int) hive.distanceSq(feet));
        row.addProperty("legacy_d2", (int) hive.distanceSq(legacy));
        row.add("request", GSON.toJsonTree(requests.get(0)));
        row.addProperty("next_random", bee.getRNG().nextInt(Integer.MAX_VALUE));
        return row;
    }

    private static boolean nativeHive(World world, BlockPos pos) {
        TileEntity tile = world.getTileEntity(pos);
        return tile != null && tile.getClass() == TileEntityBeehive.class && !tile.isInvalid();
    }

    private static int[] point(BlockPos pos) { return new int[]{pos.getX(), pos.getY(), pos.getZ()}; }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
