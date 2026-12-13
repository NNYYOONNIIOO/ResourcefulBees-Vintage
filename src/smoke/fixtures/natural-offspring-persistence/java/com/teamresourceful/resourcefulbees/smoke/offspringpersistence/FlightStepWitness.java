package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import net.minecraft.block.BlockSlab;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Sample one real travel tick with fixed input and no active AI goals. */
final class FlightStepWitness {
    private static final int ARM_AFTER = 3;
    private static final String FFD_BEE = "farmers_future_delight:bee";
    private static final IBlockState SLAB = Blocks.STONE_SLAB.getDefaultState();
    private static final IBlockState STONE = Blocks.STONE.getDefaultState();
    private final Map<String, Specimen> bees = new LinkedHashMap<>();
    private final long start;

    FlightStepWitness(WorldServer world, BlockPos arena) {
        start = world.getTotalWorldTime();
        add(world, arena, "landing_slab", false, false, .27, .5, .64, -.43, 0, block(1, 0, SLAB));
        add(world, arena, "landing_too_high", false, false, .45, .5, .64, -.55, 0,
                block(1, 0, Blocks.FARMLAND.getDefaultState()));
        add(world, arena, "grounded_slab", false, true, 0, .5, .64, 0, 0, block(1, 0, SLAB));
        add(world, arena, "low_ceiling", false, true, 0, .5, .64, -.08, 0,
                block(1, 0, SLAB), block(0, 0, SLAB.withProperty(BlockSlab.HALF, BlockSlab.EnumBlockHalf.TOP)));
        add(world, arena, "multiple_heights", false, true, 0, .66, .64, -.08, .38,
                block(1, 0, Blocks.CARPET.getDefaultState()), block(1, 1, SLAB));
        add(world, arena, "above_limit", false, true, 0, .5, .64, -.08, 0, block(1, 0, STONE));
        add(world, arena, "airborne_no_retry", false, false, .12, .5, .64, 0, 0, block(1, 0, SLAB));
        add(world, arena, "grounded_z_first", false, true, 0, .70, .22, -.08, .31, block(1, 1, STONE));
        // The native control deliberately uses the distinguishing high step, not a case
        // where both algorithms would coincidentally give the same result.
        add(world, arena, "ffd_native", true, false, .45, .5, .64, -.55, 0,
                block(1, 0, Blocks.FARMLAND.getDefaultState()));
    }

    private void add(WorldServer world, BlockPos arena, String id, boolean nativeBee, boolean ground,
                     double y, double z, double dx, double dy, double dz, FixtureBlock... obstacles) {
        int slot = bees.size();
        BlockPos origin = arena.add((slot % 4) * 5, 0, (slot / 4) * 5);
        String type = nativeBee ? FFD_BEE : BroodSnapshot.WITHER;
        Observation result = new Observation(type, ground, dx, dy, dz);
        for (int x = 0; x <= 1; x++) {
            for (int fz = 0; fz <= 1; fz++) place(world, id, origin, new BlockPos(x, -1, fz), STONE, result);
        }
        for (FixtureBlock obstacle : obstacles) place(world, id, origin, obstacle.pos, obstacle.state, result);
        Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(type), world);
        require(entity instanceof EntityBee, "Missing step witness entity " + type);
        EntityBee bee = (EntityBee) entity;
        bee.enablePersistence();
        bee.setGrowingAge(-24000);
        // NoAI stops travel, so instead remove the not-yet-started goals from this test specimen.
        bee.tasks.taskEntries.clear();
        bee.targetTasks.taskEntries.clear();
        bee.setNoGravity(true);
        bee.setPosition(origin.getX() + (id.equals("grounded_z_first") ? .70 : .66),
                origin.getY() + y, origin.getZ() + z);
        require(world.spawnEntity(bee), "Could not spawn step witness " + id);
        bees.put(id, new Specimen(bee, origin, result));
    }

    private static void place(WorldServer world, String id, BlockPos origin, BlockPos pos, IBlockState state,
                              Observation result) {
        BlockPos absolute = origin.add(pos);
        require(world.isBlockLoaded(absolute) && world.setBlockState(absolute, state, 2), "Could not build step " + id);
        AxisAlignedBB bounds = world.getBlockState(absolute).getCollisionBoundingBox(world, absolute);
        require(bounds != null, "Missing collision box at " + id + " " + pos);
        result.blocks.add(bounds(bounds.offset(pos)));
    }

    boolean observe(WorldServer world, Map<String, Observation> output) {
        long elapsed = world.getTotalWorldTime() - start;
        if (elapsed < ARM_AFTER - 1) return false;
        for (Map.Entry<String, Specimen> entry : bees.entrySet()) {
            Specimen specimen = entry.getValue();
            EntityBee bee = specimen.bee;
            Observation result = specimen.result;
            String id = entry.getKey();
            require(bee.isEntityAlive() && bee.isChild() && world.getEntityFromUuid(bee.getUniqueID()) == bee
                            && bee.ticksExisted == elapsed && !bee.isInWater() && !bee.isInLava(),
                    "Lost a dry live juvenile at " + id);
            if (elapsed == ARM_AFTER - 1) {
                // Establish real support through Entity.move rather than forcing the onGround flag.
                if (result.groundedBefore) bee.motionY = -.125;
            } else if (elapsed == ARM_AFTER) {
                require(bee.onGround == result.groundedBefore && !bee.collidedHorizontally
                                && bee.motionX == 0 && bee.motionY == 0 && bee.motionZ == 0,
                        "Invalid initial motion/support at " + id);
                result.start = specimen.pos();
                result.box = specimen.box();
                result.legacyStepHeight = bee.stepHeight;
                result.tickBefore = bee.ticksExisted;
                bee.motionX = result.input[0];
                bee.motionY = result.input[1];
                bee.motionZ = result.input[2];
            } else {
                require(elapsed == ARM_AFTER + 1 && bee.ticksExisted == result.tickBefore + 1,
                        "Skipped the measured travel tick at " + id);
                result.end = specimen.pos();
                result.endBox = specimen.box();
                result.velocity = new double[]{bee.motionX, bee.motionY, bee.motionZ};
                result.groundedAfter = bee.onGround;
                result.horizontal = bee.collidedHorizontally;
                result.vertical = bee.collidedVertically;
                result.collided = bee.collided;
                result.tickAfter = bee.ticksExisted;
                output.put(id, result);
                bee.setDead();
            }
        }
        return elapsed == ARM_AFTER + 1;
    }

    private static double[] bounds(AxisAlignedBB b) {
        return new double[]{b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ};
    }

    private static FixtureBlock block(int x, int z, IBlockState state) {
        return new FixtureBlock(new BlockPos(x, 0, z), state);
    }

    private static final class FixtureBlock {
        final BlockPos pos;
        final IBlockState state;

        FixtureBlock(BlockPos pos, IBlockState state) { this.pos = pos; this.state = state; }
    }

    private static final class Specimen {
        final EntityBee bee;
        final BlockPos origin;
        final Observation result;

        Specimen(EntityBee bee, BlockPos origin, Observation result) {
            this.bee = bee;
            this.origin = origin;
            this.result = result;
        }

        double[] pos() { return new double[]{bee.posX - origin.getX(), bee.posY - origin.getY(), bee.posZ - origin.getZ()}; }
        double[] box() { return bounds(bee.getEntityBoundingBox().offset(-origin.getX(), -origin.getY(), -origin.getZ())); }
    }

    static final class Observation {
        final String species;
        final boolean groundedBefore;
        final double[] input;
        final List<double[]> blocks = new ArrayList<>();
        double[] start, box, end, endBox, velocity;
        boolean groundedAfter, horizontal, vertical, collided;
        float legacyStepHeight;
        int tickBefore, tickAfter;

        Observation(String species, boolean groundedBefore, double x, double y, double z) {
            this.species = species;
            this.groundedBefore = groundedBefore;
            this.input = new double[]{x, y, z};
        }
    }
}
