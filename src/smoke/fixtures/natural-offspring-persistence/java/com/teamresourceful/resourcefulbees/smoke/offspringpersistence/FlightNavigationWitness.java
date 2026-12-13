package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Ask the real navigator for a route; let its controller and actual world ticks perform the trip. */
final class FlightNavigationWitness {
    private static final String RB = "resourcefulbees:diamond_bee", FFD = "farmers_future_delight:bee";
    private static final int LIMIT = 160;
    private static final BlockPos GOAL = new BlockPos(7, 1, 0), GAP_GOAL = new BlockPos(7, 1, 3);
    private final long start;
    private final Map<String, Specimen> bees = new LinkedHashMap<>();
    private final Map<String, Trip> report;

    FlightNavigationWitness(WorldServer world, BlockPos base, Map<String, Trip> report) {
        this.report = report;
        start = world.getTotalWorldTime();
        // Block updates can invalidate existing paths. Finish all construction before
        // routing any bee so the identical wall/open layouts do not force recomputation.
        build(world, base, true);
        build(world, base.south(13), true);
        build(world, base.south(26), false);
        build(world, base.up(26), true);
        route(world, base, "rb_wall", RB, true, GOAL);
        route(world, base.south(13), "ffd_wall", FFD, true, GOAL);
        route(world, base.south(26), "rb_open", RB, false, GOAL);
        route(world, base.up(26), "rb_gap", RB, true, GAP_GOAL);
    }

    static void build(WorldServer world, BlockPos origin, boolean hasWall) {
        // One flying layer, no path over the obstacle. Its opening is off to the south.
        for (int x = -2; x <= 10; x++) for (int z = -4; z <= 5; z++) for (int y = 0; y <= 2; y++) {
            boolean wall = y != 1 || x == -2 || x == 10 || z == -4 || z == 5 || hasWall && x == 3 && z <= 2;
            BlockPos at = origin.add(x, y, z);
            require(world.isBlockLoaded(at), "Flight arena is not loaded: " + origin);
            world.setBlockState(at, (wall ? Blocks.STONE : Blocks.AIR).getDefaultState(), 2);
        }
    }

    private void route(WorldServer world, BlockPos origin, String id, String species, boolean hasWall, BlockPos goal) {
        Entity mob = EntityList.createEntityByIDFromName(new ResourceLocation(species), world);
        require(mob instanceof EntityBee, "Missing live flight specimen: " + species);
        EntityBee bee = (EntityBee) mob;
        bee.enablePersistence();
        bee.setGrowingAge(0);
        bee.setNoGravity(true);
        // Only suppress independent choices of target; leave actual movement, path finding and navigation enabled.
        bee.tasks.taskEntries.clear();
        bee.targetTasks.taskEntries.clear();
        bee.setLocationAndAngles(origin.getX() + 0.5D, origin.getY() + 1, origin.getZ() + 0.5D, 0F, 0F);
        require(!bee.onGround && bee.motionX == 0D && bee.motionY == 0D && bee.motionZ == 0D, "Bad initial motion: " + id);
        require(world.spawnEntity(bee), "Could not add a flight specimen: " + id);
        Path path = bee.getNavigator().getPathToPos(origin.add(goal));
        require(path != null && path.getCurrentPathLength() > 5 && bee.getNavigator().setPath(path, 1.0D),
                "Navigator did not actually construct a route: " + id);
        Trip result = new Trip(species, hasWall, bee.width, bee.height, goal);
        for (int i = 0; i < path.getCurrentPathLength(); i++) {
            PathPoint node = path.getPathPointFromIndex(i);
            result.path.add(new Node(node, origin));
        }
        require(path.getFinalPathPoint().x == origin.getX() + goal.getX()
                        && path.getFinalPathPoint().y == origin.getY() + goal.getY()
                        && path.getFinalPathPoint().z == origin.getZ() + goal.getZ(), "The planned route did not reach the goal: " + id);
        require(!hasWall || result.path.stream().anyMatch(node -> node.x == 3 && node.z >= 3 && node.y == 1),
                "The planner did not route around the wall: " + id);
        result.samples.add(new Cursor(0, 0, bee, origin));
        result.trace.add(new Motion(result.samples.get(0), bee, origin, path));
        bees.put(id, new Specimen(bee, origin, path, result));
        report.put(id, result);
    }

    boolean observe(WorldServer world) {
        int tick = (int) (world.getTotalWorldTime() - start);
        require(tick > 0 && tick <= LIMIT, "Skipped the navigation witness window");
        for (Map.Entry<String, Specimen> entry : bees.entrySet()) {
            Specimen specimen = entry.getValue();
            EntityBee bee = specimen.bee;
            Trip row = specimen.trip;
            require(bee.ticksExisted == tick && bee.isEntityAlive() && world.getEntityFromUuid(bee.getUniqueID()) == bee,
                    "Flight specimen did not tick once in the live world: " + entry.getKey());
            Path active = bee.getNavigator().getPath();
            require(active == null || active == specimen.path, "Another target replaced the original path at tick " + tick + ": " + entry.getKey());
            Cursor now = new Cursor(tick, active == null ? -1 : active.getCurrentPathIndex(), bee, specimen.origin);
            if (tick == 1) row.firstChosen = now.index;
            if (now.index >= 0 && specimen.previousIndex >= 0)
                row.largestAdvance = Math.max(row.largestAdvance, now.index - specimen.previousIndex);
            if (tick <= 12 || now.index != specimen.previousIndex || tick == LIMIT) row.samples.add(now);
            row.trace.add(new Motion(now, bee, specimen.origin, active));
            specimen.previousIndex = now.index;
            if (bee.collidedHorizontally) row.horizontalHits++;
            if (row.crossZ == null && now.x >= 3.5D) row.crossZ = now.z;
            if (row.reachedAt < 0 && Math.abs(now.x - (row.goal[0] + 0.5D)) < 0.45D
                    && Math.abs(now.z - (row.goal[2] + 0.5D)) < 0.45D) row.reachedAt = tick;
            if (tick == LIMIT) {
                row.finishedTick = tick;
                bee.setDead();
            }
        }
        if (tick != LIMIT) return false;
        Trip wall = report.get("rb_wall"), open = report.get("rb_open"), nativeBee = report.get("ffd_wall");
        require(open.reachedAt > 0 && nativeBee.reachedAt < 0 && nativeBee.firstChosen > 1 && nativeBee.horizontalHits > 0,
                "Clear-air or native FFD controls changed");
        // The pinned 26.3 follower can cut back into this narrow corner. An adjacent
        // destination on the opening's side of the wall is a separate positive control.
        Trip gap = report.get("rb_gap");
        require(wall.reachedAt < 0 && wall.crossZ == null && wall.horizontalHits > 0 && wall.largestAdvance == 1,
                "Narrow-wall behavior changed (reached=" + wall.reachedAt + ", first=" + wall.firstChosen + ")");
        require(gap.reachedAt > 0 && gap.crossZ != null && gap.crossZ >= 3.35D && gap.largestAdvance == 1,
                "Resourceful bee did not cross the opening (reached=" + gap.reachedAt + ", first=" + gap.firstChosen + ")");
        return true;
    }

    static final class Trip {
        final String species;
        final boolean hasWall;
        final float width, height;
        final List<Node> path = new ArrayList<>();
        final int[] goal;
        final List<Cursor> samples = new ArrayList<>();
        final List<Motion> trace = new ArrayList<>();
        int reachedAt = -1, firstChosen, largestAdvance, horizontalHits, finishedTick;
        Double crossZ;

        Trip(String species, boolean hasWall, float width, float height, BlockPos goal) {
            this.species = species;
            this.hasWall = hasWall;
            this.width = width;
            this.height = height;
            this.goal = new int[] {goal.getX(), goal.getY(), goal.getZ()};
        }
    }

    private static final class Node {
        final int x, y, z;
        final PathNodeType type;

        Node(PathPoint point, BlockPos origin) {
            x = point.x - origin.getX();
            y = point.y - origin.getY();
            z = point.z - origin.getZ();
            type = point.nodeType;
        }
    }

    private static final class Cursor {
        final int tick, index;
        final double x, y, z;

        Cursor(int tick, int index, EntityBee bee, BlockPos origin) {
            this.tick = tick;
            this.index = index;
            x = bee.posX - origin.getX();
            y = bee.posY - origin.getY();
            z = bee.posZ - origin.getZ();
        }
    }

    private static final class Motion {
        final Cursor cursor;
        final float yaw, pitch, speed;
        final boolean onGround, horizontal, vertical, active;
        final double[] target, velocity;
        final float[] input;

        Motion(Cursor cursor, EntityBee bee, BlockPos origin, Path path) {
            this.cursor = cursor;
            yaw = bee.rotationYaw;
            pitch = bee.rotationPitch;
            speed = bee.getAIMoveSpeed();
            onGround = bee.onGround;
            horizontal = bee.collidedHorizontally;
            vertical = bee.collidedVertically;
            active = path != null && !path.isFinished();
            target = cursor.tick == 0 ? new double[3] : new double[] {bee.getMoveHelper().getX() - origin.getX(),
                    bee.getMoveHelper().getY() - origin.getY(), bee.getMoveHelper().getZ() - origin.getZ()};
            velocity = new double[] {bee.motionX, bee.motionY, bee.motionZ};
            // These are the entity fields after the tick, not an intercept of the travel call.
            input = new float[] {bee.moveStrafing, bee.moveVertical, bee.moveForward};
        }
    }

    private static final class Specimen {
        final EntityBee bee;
        final BlockPos origin;
        final Path path;
        final Trip trip;
        int previousIndex;

        Specimen(EntityBee bee, BlockPos origin, Path path, Trip trip) {
            this.bee = bee;
            this.origin = origin;
            this.path = path;
            this.trip = trip;
        }
    }
}
