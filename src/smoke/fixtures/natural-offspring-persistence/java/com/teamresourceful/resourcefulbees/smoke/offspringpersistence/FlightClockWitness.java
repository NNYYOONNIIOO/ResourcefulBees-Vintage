package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.lang.reflect.Method;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Run the exact scenario timeline on unspawned bees in the private integrated world. */
final class FlightClockWitness {
    private final long start;
    private final FlightClockScenarios rb, ffd;

    FlightClockWitness(WorldServer world, BlockPos floor, Map<String, Map<String, FlightClockScenarios.Frame>> result) {
        FlightNavigationWitness.build(world, floor, false);
        start = world.getTotalWorldTime();
        rb = new FlightClockScenarios(factory(world, floor.up(), "resourcefulbees:diamond_bee"));
        ffd = new FlightClockScenarios(factory(world, floor.up(), "farmers_future_delight:bee"));
        result.put("rb", rb.samples);
        result.put("ffd", ffd.samples);
        FlightClockScenarios.start(rb, ffd);
    }

    boolean observe(WorldServer world) {
        int tick = Math.toIntExact(world.getTotalWorldTime() - start);
        rb.tick(tick);
        ffd.tick(tick);
        return tick == FlightClockScenarios.TICKS;
    }

    private static FlightClockScenarios.Factory factory(WorldServer world, BlockPos cell, String species) {
        return new FlightClockScenarios.Factory() {
            @Override public long gameTime() { return world.getTotalWorldTime(); }

            @Override public FlightClockScenarios.Flyer create(float speed) {
                Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(species), world);
                require(entity instanceof EntityBee, "Missing flight specimen " + species);
                return new Flyer((EntityBee) entity, cell, speed);
            }
        };
    }

    private static final class Flyer implements FlightClockScenarios.Flyer {
        private final EntityBee bee;
        private final PathNavigate nav;
        private final BlockPos cell;
        private final Method stuck;

        Flyer(EntityBee bee, BlockPos cell, float speed) {
            this.bee = bee;
            this.cell = cell;
            nav = bee.getNavigator();
            stuck = stuckMethod(nav);
            bee.setGrowingAge(0);
            bee.setLocationAndAngles(cell.getX() + 0.5D, cell.getY(), cell.getZ() + 0.5D, 0, 0);
            bee.setAIMoveSpeed(speed);
        }

        @Override public void synthetic(int... westwardNodes) {
            PathPoint[] nodes = new PathPoint[westwardNodes.length];
            for (int i = 0; i < nodes.length; ++i) {
                nodes[i] = new PathPoint(cell.getX() - westwardNodes[i], cell.getY(), cell.getZ());
                nodes[i].nodeType = PathNodeType.DANGER_FIRE; // Keep the explicit cursor until the scenario advances it.
            }
            require(nav.setPath(new Path(nodes), 1.0D), "The navigator rejected the controlled route");
        }

        @Override public void plan(int eastwardTarget) {
            BlockPos target = cell.east(eastwardTarget);
            Path route = nav.getPathToPos(target);
            require(route != null && route.getFinalPathPoint().x == target.getX() && nav.setPath(route, 1.0D),
                    "No real test route to " + target);
        }

        @Override public void step(double displacement) {
            bee.setPosition(cell.getX() + 0.5D + displacement, cell.getY(), cell.getZ() + 0.5D);
            nav.onUpdateNavigation();
        }

        @Override public void node(int index) { nav.getPath().setCurrentPathIndex(index); }
        @Override public void replan() { nav.updatePath(); }
        @Override public void mount() { require(bee.startRiding(new EntityBoat(bee.world), true), "Test bee did not mount"); }
        @Override public void dismount() { bee.dismountRidingEntity(); }
        @Override public Object path() { return nav.getPath(); }
        @Override public boolean active() { return !nav.noPath(); }
        @Override public int index() { return nav.getPath() == null ? -1 : nav.getPath().getCurrentPathIndex(); }
        @Override public boolean delayed() { return nav.canUpdatePathOnTimeout(); }

        @Override public Boolean stuck() {
            try {
                return stuck == null ? null : (Boolean) stuck.invoke(nav);
            } catch (ReflectiveOperationException error) {
                throw new IllegalStateException("Unable to observe the navigator's stalled state", error);
            }
        }

        private static Method stuckMethod(PathNavigate nav) {
            try {
                Method method = nav.getClass().getDeclaredMethod("isStuck");
                method.setAccessible(true);
                return method;
            } catch (NoSuchMethodException legacy) {
                return null;
            }
        }
    }
}
