package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.Map;
import java.util.StringJoiner;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Real entity insertion and block notifications in the private integrated server. */
final class FlightWorldUpdateWitness {
    private final long start;
    private final FlightWorldUpdateScenarios rb, ffd;

    FlightWorldUpdateWitness(WorldServer world, BlockPos origin,
                             Map<String, Map<String, FlightWorldUpdateScenarios.Frame>> result) {
        start = world.getTotalWorldTime();
        require(start > 20L, "World update witness needs an open recompute window");
        rb = new FlightWorldUpdateScenarios(height -> new Flyer(world, origin.up(height), "resourcefulbees:diamond_bee"));
        ffd = new FlightWorldUpdateScenarios(height -> new Flyer(world, origin.up(height).south(18), "farmers_future_delight:bee"));
        result.put("rb", rb.samples);
        result.put("ffd", ffd.samples);
    }

    boolean observe(WorldServer world) {
        int elapsed = Math.toIntExact(world.getTotalWorldTime() - start);
        rb.tick(elapsed);
        ffd.tick(elapsed);
        return elapsed == FlightWorldUpdateScenarios.TICKS;
    }

    private static final class Flyer implements FlightWorldUpdateScenarios.Flyer {
        private final WorldServer world;
        private final BlockPos origin;
        private final EntityBee bee;
        private final PathNavigate nav;

        Flyer(WorldServer world, BlockPos origin, String species) {
            this.world = world;
            this.origin = origin;
            Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(species), world);
            require(entity instanceof EntityBee, "Missing flight specimen " + species);
            bee = (EntityBee) entity;
            bee.setGrowingAge(0);
            bee.setNoAI(true);
            bee.setNoGravity(true);
            bee.setPosition(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D);
            require(world.spawnEntity(bee) && world.getEntityByID(bee.getEntityId()) == bee,
                    "The flight specimen did not join the tracked world: " + species);
            nav = bee.getNavigator();
        }

        @Override public void place(int x, int z, FlightWorldUpdateScenarios.Cell cell) {
            BlockPos pos = origin.add(x, 0, z);
            Block block = cell == FlightWorldUpdateScenarios.Cell.AIR ? Blocks.AIR
                    : cell == FlightWorldUpdateScenarios.Cell.STONE ? Blocks.STONE : Blocks.MAGMA;
            require(world.isBlockLoaded(pos) && world.getChunkFromBlockCoords(pos).isPopulated(),
                    "World-update placement needs notifications from a populated chunk: " + pos);
            require(world.setBlockState(pos, block.getDefaultState(), 2 | 16),
                    "World-update placement failed: " + cell + " at " + pos);
        }

        @Override public void plan() {
            BlockPos target = origin.east(FlightWorldUpdateScenarios.TARGET_X);
            Path path = nav.getPathToPos(target);
            PathPoint end = path == null ? null : path.getFinalPathPoint();
            require(end != null && end.x == target.getX() && end.y == target.getY() && end.z == target.getZ()
                    && nav.setPath(path, 1.0D), "No complete initial route to " + target);
        }

        @Override public void leaveNodes(int count) {
            Path path = nav.getPath();
            require(path.getCurrentPathLength() >= count, "Not enough nodes for the eligibility boundary");
            path.setCurrentPathIndex(path.getCurrentPathLength() - count);
        }

        @Override public void stepNavigation() { nav.onUpdateNavigation(); }
        @Override public boolean active() { return !nav.noPath(); }
        @Override public boolean delayed() { return nav.canUpdatePathOnTimeout(); }
        @Override public Object path() { return nav.getPath(); }
        @Override public void close() { world.removeEntityDangerously(bee); }

        @Override public String route() {
            Path path = nav.getPath();
            if (path == null) return "";
            StringJoiner nodes = new StringJoiner(";");
            for (int i = 0; i < path.getCurrentPathLength(); i++) {
                PathPoint node = path.getPathPointFromIndex(i);
                nodes.add((node.x - origin.getX()) + "," + (node.y - origin.getY()) + "," + (node.z - origin.getZ()));
            }
            return nodes.toString();
        }
    }
}
