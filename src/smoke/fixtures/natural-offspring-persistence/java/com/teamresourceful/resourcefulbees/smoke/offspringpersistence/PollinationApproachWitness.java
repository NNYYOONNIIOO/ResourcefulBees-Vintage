package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.ai.EntityMoveHelper;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.Path;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Observe a naturally selected flower and the last flight command after each living tick. */
final class PollinationApproachWitness {
    private static final BlockPos FLOWER = new BlockPos(4, 1, 0);
    private static final int TICKS = 32;
    private final long start;
    private final Map<String, Visit> visits = new LinkedHashMap<>();

    PollinationApproachWitness(WorldServer world, BlockPos base, Map<String, List<Frame>> results) {
        start = world.getTotalWorldTime();
        arena(world, base, false);
        arena(world, base.up(8), true);
        for (String id : new String[]{"open", "pillar"}) {
            BlockPos origin = id.equals("open") ? base : base.up(8);
            Entity mob = EntityList.createEntityByIDFromName(new ResourceLocation("resourcefulbees", "coal_bee"), world);
            require(mob instanceof EntityResourcefulBee, "Missing registered Coal Bee");
            EntityResourcefulBee bee = (EntityResourcefulBee) mob;
            bee.enablePersistence();
            bee.setGrowingAge(0);
            bee.setNoGravity(true);
            bee.getRNG().setSeed(602L);
            bee.setLocationAndAngles(origin.getX() + 0.5D, origin.getY() + 2.5D, origin.getZ() + 0.5D, 0F, 0F);
            require(bee.isFlower(origin.add(FLOWER)) && bee.getFlowerPos() == null && !bee.hasNectar()
                    && world.spawnEntity(bee), "Bad initial natural Coal Bee visit: " + id);
            Visit visit = new Visit(bee, origin);
            visits.put(id, visit);
            results.put(id, visit.frames);
        }
    }

    private static void arena(WorldServer world, BlockPos base, boolean pillar) {
        for (int x = -1; x <= 6; x++) for (int z = -3; z <= 3; z++) for (int y = 0; y <= 4; y++) {
            BlockPos pos = base.add(x, y, z);
            require(world.isBlockLoaded(pos), "Pollination arena is not loaded: " + pos);
            boolean stone = x == -1 || x == 6 || z == -3 || z == 3 || y == 0 || y == 4
                    || pillar && x == 2 && z == 0;
            world.setBlockState(pos, (stone ? Blocks.STONE : Blocks.AIR).getDefaultState(), 2);
        }
        world.setBlockState(base.add(FLOWER), Blocks.COAL_BLOCK.getDefaultState(), 2);
    }

    boolean observe(WorldServer world) {
        boolean done = true;
        for (Map.Entry<String, Visit> entry : visits.entrySet()) {
            Visit visit = entry.getValue();
            if (visit.frames.size() == TICKS) continue;
            if (!visit.bee.isPollinating()) {
                require(visit.frames.isEmpty() && world.getTotalWorldTime() - start <= 80,
                        "Natural pollination did not start or ended prematurely: " + entry.getKey());
                done = false;
                continue;
            }
            require(visit.origin.add(FLOWER).equals(visit.bee.getFlowerPos()) && !visit.bee.hasNectar(),
                    "The bee did not choose the arena's block flower without injected nectar: " + entry.getKey());
            Path path = visit.bee.getNavigator().getPath();
            if (visit.frames.isEmpty()) visit.firstPath = path;
            visit.frames.add(new Frame(visit, path));
            if (visit.frames.size() == TICKS) visit.bee.setDead();
            else done = false;
        }
        return done;
    }

    private static final class Visit {
        final EntityResourcefulBee bee;
        final BlockPos origin;
        final List<Frame> frames = new ArrayList<>();
        Path firstPath;

        Visit(EntityResourcefulBee bee, BlockPos origin) {
            this.bee = bee;
            this.origin = origin;
        }
    }

    static final class Frame {
        final int tick, entityTick, index, length;
        final boolean samePath, hit;
        final double[] position, target;
        final double speed;

        Frame(Visit visit, Path path) {
            EntityResourcefulBee bee = visit.bee;
            EntityMoveHelper move = bee.getMoveHelper();
            tick = visit.frames.size() + 1;
            entityTick = bee.ticksExisted;
            index = path == null ? -1 : path.getCurrentPathIndex();
            length = path == null ? 0 : path.getCurrentPathLength();
            samePath = path != null && path == visit.firstPath;
            hit = bee.collidedHorizontally;
            position = relative(visit.origin, bee.posX, bee.posY, bee.posZ);
            target = relative(visit.origin, move.getX(), move.getY(), move.getZ());
            speed = move.getSpeed();
        }

        private static double[] relative(BlockPos origin, double x, double y, double z) {
            return new double[]{x - origin.getX(), y - origin.getY(), z - origin.getZ()};
        }
    }
}
