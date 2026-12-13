package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.smoke.flight.FlightHeight;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.NodeProcessor;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.WorldServer;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

import java.util.ArrayList;
import java.util.List;

final class FlightHeightWitness {
    private static final ResourceLocation RB = new ResourceLocation("resourcefulbees", "diamond_bee");
    private static final ResourceLocation FFD = new ResourceLocation("farmers_future_delight", "bee");
    private final List<Trial> trials = new ArrayList<>();
    private final FlightHeight trace;

    FlightHeightWitness(WorldServer world, EntityPlayerMP player) {
        int minY = FFDHeightHooks.minY(world), maxY = FFDHeightHooks.maxYExclusive(world);
        require(minY == -64 && maxY == 320 && "ffd_cac".equals(world.getWorldInfo().getTerrainType().getName()),
                "Expected the dependency's real extended-height Overworld; got " + minY + ".." + maxY);
        trace = new FlightHeight(minY, maxY);
        BlockPos here = player.getPosition();
        BlockPos base = new BlockPos((here.getX() & ~15) + 3, 0, (here.getZ() & ~15) + 3);
        if (world.getTotalWorldTime() <= 20) world.getWorldInfo().setWorldTotalTime(21);
        // Keep a real player in range without letting terrain trap or move the observer.
        BlockPos pad = base.add(0, 13, 2);
        place(world, pad, Blocks.STONE);
        place(world, pad.up(), Blocks.AIR);
        place(world, pad.up(2), Blocks.AIR);
        player.connection.setPlayerLocation(pad.getX() + 0.5D, pad.getY() + 1.0D, pad.getZ() + 0.5D, 0F, 0F);
        for (int y : FlightHeight.LEVELS) {
            build(world, base.up(y));
            build(world, base.up(y).south(8));
        }
        BlockPos bottom = base.up(minY), top = base.up(maxY - 1);
        clearEdge(world, bottom);
        clearEdge(world, top);
        boundary(world, "below-min-start", bottom, -0.25D, 1, 0);
        boundary(world, "min-to-void", bottom, FlightHeight.START_Y, 0, -1);
        boundary(world, "ceiling-to-sky", top, FlightHeight.START_Y, 0, 1);
        for (int y : FlightHeight.LEVELS) {
            route(world, base.up(y), RB, "rb:" + y);
            route(world, base.up(y).south(8), FFD, "ffd:" + y);
        }
    }

    boolean observe(List<String> rows) {
        for (Trial trial : trials) trial.observe();
        if (trials.stream().anyMatch(trial -> trial.report.observedTicks < FlightHeight.TICKS)) return false;
        for (Trial trial : trials) trial.bee.setDead();
        rows.add(FlightHeight.PREFIX + new Gson().toJson(trace));
        return true;
    }

    private void boundary(WorldServer world, String name, BlockPos origin, double feet, int dx, int dy) {
        EntityBee bee = bee(world, origin, RB, feet);
        trace.bounds.put(name, new ArrayList<>());
        copy(bee.getNavigator().getPathToPos(origin.add(dx, dy, 0)), origin, trace.bounds.get(name));
    }

    private void route(WorldServer world, BlockPos origin, ResourceLocation species, String id) {
        EntityBee bee = bee(world, origin, species, FlightHeight.START_Y);
        FlightHeight.Lane report = new FlightHeight.Lane();
        trace.lanes.put(id, report);
        BlockPos hot = origin.add(-1, 0, 3), air = origin.east();
        ChunkCache cache = new ChunkCache(world, origin.add(-3, -3, -3), origin.add(10, 3, 4), 0);
        for (BlockPos p : new BlockPos[]{air, air.down(), hot, hot.down()}) {
            require(cache.getBlockState(p).equals(world.getBlockState(p)), "ChunkCache did not read live block " + p);
        }
        PathNavigate nav = bee.getNavigator();
        NodeProcessor evaluator = nav.getNodeProcessor();
        evaluator.init(cache, bee);
        try {
            report.floor = name(evaluator, cache, air);
            report.magma = name(evaluator, cache, hot);
        } finally {
            evaluator.postProcess();
        }
        require(world.spawnEntity(bee), "Could not spawn flight specimen " + id);
        Path path = nav.getPathToPos(origin.east(FlightHeight.GOAL));
        copy(path, origin, report.nodes);
        report.installed = nav.setPath(path, 1.0D);
        nav.updatePath();
        Path replanned = nav.getPath();
        copy(replanned, origin, report.replanned);
        report.replaced = replanned != null && replanned != path;
        trials.add(new Trial(bee, origin, report));
    }

    private static String name(NodeProcessor evaluator, ChunkCache cache, BlockPos pos) {
        PathNodeType type = evaluator.getPathNodeType(cache, pos.getX(), pos.getY(), pos.getZ());
        return type == PathNodeType.DAMAGE_FIRE ? "FIRE" : type.name();
    }

    private static EntityBee bee(WorldServer world, BlockPos origin, ResourceLocation id, double feet) {
        Entity entity = EntityList.createEntityByIDFromName(id, world);
        require(entity instanceof EntityBee, "Missing live flight specimen: " + id);
        EntityBee bee = (EntityBee) entity;
        bee.enablePersistence();
        bee.setGrowingAge(0);
        bee.setNoGravity(true);
        bee.tasks.taskEntries.clear();
        bee.targetTasks.taskEntries.clear();
        bee.setLocationAndAngles(origin.getX() + 0.5D, origin.getY() + feet, origin.getZ() + 0.5D, 0F, 0F);
        return bee;
    }

    private static void build(WorldServer world, BlockPos origin) {
        for (int x = -2; x <= 9; ++x) for (int y = -1; y <= 1; ++y) for (int z = -2; z <= 2; ++z) {
            place(world, origin.add(x, y, z), FlightHeight.stone(x, y, z) ? Blocks.STONE : Blocks.AIR);
        }
        BlockPos hot = origin.add(-1, 0, 3);
        place(world, hot.down(), Blocks.MAGMA);
        place(world, hot, Blocks.AIR);
    }

    private static void clearEdge(WorldServer world, BlockPos at) {
        for (int x = -1; x <= 2; ++x) for (int z = -1; z <= 1; ++z) place(world, at.add(x, 0, z), Blocks.AIR);
    }

    private static void place(WorldServer world, BlockPos pos, Block block) {
        world.setBlockState(pos, block.getDefaultState(), 2 | 16);
        require(world.getBlockState(pos).getBlock() == block, "Unwritable FFD cell " + pos + " for " + block);
    }

    private static void copy(Path path, BlockPos origin, List<int[]> result) {
        if (path == null) return;
        for (int i = 0; i < path.getCurrentPathLength(); ++i) {
            PathPoint node = path.getPathPointFromIndex(i);
            result.add(new int[]{node.x - origin.getX(), node.y - origin.getY(), node.z - origin.getZ()});
        }
    }

    private static void require(boolean condition, String text) {
        if (!condition) throw new AssertionError(text);
    }

    private static final class Trial {
        final EntityBee bee;
        final BlockPos base;
        final FlightHeight.Lane report;

        Trial(EntityBee bee, BlockPos base, FlightHeight.Lane report) {
            this.bee = bee;
            this.base = base;
            this.report = report;
        }

        void observe() {
            int tick = bee.ticksExisted;
            if (tick == 0 || report.observedTicks == FlightHeight.TICKS) return;
            require(bee.isEntityAlive() && tick == report.observedTicks + 1, "Signed-flight specimen did not tick normally");
            report.observedTicks = tick;
            double x = bee.posX - base.getX(), y = bee.posY - base.getY(), z = bee.posZ - base.getZ();
            if (report.arrivedAt < 0 && FlightHeight.arrived(x, y, z)) report.arrivedAt = tick;
            if (FlightHeight.sampled(tick)) {
                Path path = bee.getNavigator().getPath();
                report.samples.put(tick, new double[]{x, y, z, path == null ? -1 : path.getCurrentPathIndex()});
            }
        }
    }
}
