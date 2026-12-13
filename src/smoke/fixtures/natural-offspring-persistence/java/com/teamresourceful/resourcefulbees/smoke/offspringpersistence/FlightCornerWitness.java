package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Observe a real living travel tick at a fixed corner after three ordinary juvenile ticks. */
final class FlightCornerWitness {
    private static final int ARM_AFTER = 3;
    private static final int START_AGE = -24000;
    private static final String FFD_BEE = "farmers_future_delight:bee";
    private final Map<String, Specimen> bees = new LinkedHashMap<>();
    private final long start;

    FlightCornerWitness(WorldServer world, BlockPos arena) {
        start = world.getTotalWorldTime();
        add(world, arena, "z_positive", false, Blocks.STONE, 0.70, 0, 0.70, 0.22, 0, 0.31);
        add(world, arena, "z_negative", false, Blocks.STONE, 2.30, 0, 2.30, -0.22, 0, -0.31);
        add(world, arena, "x_dominant", false, Blocks.STONE, 0.70, 0, 0.70, 0.31, 0, 0.22);
        add(world, arena, "tie", false, Blocks.STONE, 0.70, 0, 0.70, 0.25, 0, 0.25);
        add(world, arena, "slab_side", false, Blocks.STONE_SLAB, 0.70, 0.29, 0.70, 0.22, 0.04, 0.31);
        add(world, arena, "slab_over", false, Blocks.STONE_SLAB, 0.70, 0.42, 0.70, 0.22, 0.11, 0.31);
        add(world, arena, "ffd_native", true, Blocks.STONE, 0.70, 0, 0.70, 0.22, 0, 0.31);
    }

    private void add(WorldServer world, BlockPos arena, String id, boolean nativeBee, Block block,
                     double x, double y, double z, double dx, double dy, double dz) {
        int slot = bees.size();
        BlockPos origin = arena.add((slot % 4) * 5, 0, (slot / 4) * 5);
        BlockPos obstacle = origin.add(1, 0, 1);
        require(world.isBlockLoaded(obstacle) && world.setBlockState(obstacle, block.getDefaultState(), 2),
                "Could not build flight corner " + id);
        AxisAlignedBB bounds = world.getBlockState(obstacle).getCollisionBoundingBox(world, obstacle)
                .offset(obstacle.subtract(origin));
        String type = nativeBee ? FFD_BEE : BroodSnapshot.WITHER;
        Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(type), world);
        require(entity instanceof EntityBee, "Missing corner witness entity " + type);
        EntityBee bee = (EntityBee) entity;
        bee.enablePersistence();
        bee.setGrowingAge(START_AGE);
        // NoAI would disable server travel in 1.12.2. Drop the unstarted goals instead,
        // so the actual controller receives no destination and travel still runs.
        bee.tasks.taskEntries.clear();
        bee.targetTasks.taskEntries.clear();
        bee.setNoGravity(true);
        bee.setPosition(origin.getX() + x, origin.getY() + y, origin.getZ() + z);
        require(world.spawnEntity(bee), "Could not spawn corner witness " + id);
        bees.put(id, new Specimen(bee, origin, new Observation(type, bounds, dx, dy, dz)));
    }

    boolean observe(WorldServer world, Map<String, Observation> output) {
        long elapsed = world.getTotalWorldTime() - start;
        if (elapsed < ARM_AFTER) return false;
        for (Map.Entry<String, Specimen> entry : bees.entrySet()) {
            Specimen specimen = entry.getValue();
            EntityBee bee = specimen.bee;
            Observation observation = specimen.observation;
            require(bee.isEntityAlive() && world.getEntityFromUuid(bee.getUniqueID()) == bee && bee.isChild(),
                    "Lost a live juvenile at " + entry.getKey());
            if (elapsed == ARM_AFTER) {
                require(bee.ticksExisted == ARM_AFTER && !bee.onGround && !bee.collidedHorizontally
                                && bee.motionX == 0 && bee.motionY == 0 && bee.motionZ == 0,
                        "Expected a stationary, airborne juvenile before applying motion at " + entry.getKey());
                observation.start = specimen.pos();
                AxisAlignedBB box = bee.getEntityBoundingBox().offset(-specimen.origin.getX(),
                        -specimen.origin.getY(), -specimen.origin.getZ());
                observation.box = bounds(box);
                observation.tickBefore = bee.ticksExisted;
                bee.motionX = observation.input[0];
                bee.motionY = observation.input[1];
                bee.motionZ = observation.input[2];
            } else {
                require(elapsed == ARM_AFTER + 1 && bee.ticksExisted == observation.tickBefore + 1,
                        "Skipped a real travel tick at " + entry.getKey());
                observation.end = specimen.pos();
                observation.velocity = xyz(bee.motionX, bee.motionY, bee.motionZ);
                observation.collidedHorizontally = bee.collidedHorizontally;
                observation.collidedVertically = bee.collidedVertically;
                observation.onGround = bee.onGround;
                observation.tickAfter = bee.ticksExisted;
                output.put(entry.getKey(), observation);
                bee.setDead();
            }
        }
        return elapsed != ARM_AFTER;
    }

    private static double[] xyz(double x, double y, double z) { return new double[] {x, y, z}; }

    private static double[] bounds(AxisAlignedBB box) {
        return new double[] {box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ};
    }

    private static final class Specimen {
        final EntityBee bee;
        final BlockPos origin;
        final Observation observation;

        Specimen(EntityBee bee, BlockPos origin, Observation observation) {
            this.bee = bee;
            this.origin = origin;
            this.observation = observation;
        }

        double[] pos() { return xyz(bee.posX - origin.getX(), bee.posY - origin.getY(), bee.posZ - origin.getZ()); }
    }

    static final class Observation {
        final String species;
        final double[] obstacle, input;
        double[] box, start, end, velocity;
        boolean collidedHorizontally, collidedVertically, onGround;
        int tickBefore, tickAfter;

        Observation(String species, AxisAlignedBB obstacle, double dx, double dy, double dz) {
            this.species = species;
            this.obstacle = bounds(obstacle);
            input = xyz(dx, dy, dz);
        }
    }
}
