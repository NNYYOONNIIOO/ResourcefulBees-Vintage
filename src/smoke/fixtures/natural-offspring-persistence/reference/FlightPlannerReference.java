import com.teamresourceful.resourcefulbees.common.entities.pathfinding.BeePathNavigation;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagLoader;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.pathfinder.FlyNodeEvaluator;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.PathfindingContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Function;

/** Search a fixed block grid with the original 26.3 navigator's vanilla PathFinder and donor evaluator. */
public final class FlightPlannerReference {
    private static final Vec3 START = new Vec3(0.5, 1, 0.5);
    private static final BlockPos GOAL = new BlockPos(7, 1, 0), CELL = new BlockPos(0, 1, 0);
    private static final EntityDimensions SIZE = EntityDimensions.scalable(0.7F, 0.6F);
    private static final double DIAMOND_FOLLOW_RANGE = 48;

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        loadBlockTags();
        Bee bee = detachedDiamondBee();
        List<String> lines = new ArrayList<>();
        List<String> layouts = Files.readAllLines(java.nio.file.Path.of(args[0]));
        if (!layouts.isEmpty()) {
            sharedClassification(bee, layouts, lines);
            Files.write(java.nio.file.Path.of(args[1]), lines);
            return;
        }
        for (boolean wall : new boolean[]{true, false}) {
            Grid grid = grid(pos -> FlightNavigationReference.arenaBlock(wall, pos));
            BeePathNavigation navigation = new BeePathNavigation(bee, null, () -> true);
            PathFinder finder = (PathFinder) field(PathNavigation.class, "pathFinder").get(navigation);
            // Request the exact goal, matching Forge's explicit getPathToPos fixture, not a flower goal.
            // Constructor visit budget and door/float flags are those of the real donor navigator.
            float range = (float) bee.getAttributeValue(Attributes.FOLLOW_RANGE);
            Path path = finder.findPath(grid, bee, Set.of(GOAL), range, 0, 1.0F);
            if (path == null || path.getNodeCount() == 0 || !GOAL.equals(path.getTarget())) {
                throw new IllegalStateException("No valid 26.3 route for " + (wall ? "wall" : "open"));
            }
            StringJoiner nodes = new StringJoiner(";");
            for (int i = 0; i < path.getNodeCount(); i++) {
                Node node = path.getNode(i);
                nodes.add(node.x + "," + node.y + "," + node.z + "," + node.type + "," + node.costMalus + "," + node.g);
            }
            lines.add("route\t" + (wall ? "rb_wall" : "rb_open") + "\t" + path.canReach() + "\t" + range + "\t" + nodes);
        }
        classification(bee, lines);
        Files.write(java.nio.file.Path.of(args[1]), lines);
    }

    private static void loadBlockTags() throws Exception {
        var registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        try (var serverData = new MultiPackResourceManager(PackType.SERVER_DATA,
                List.of(ServerPacksSource.createVanillaPackSource().fullResources()))) {
            TagLoader.loadTagsForExistingRegistries(serverData, registries).forEach(tags -> tags.apply());
        }
        if (!Blocks.OAK_FENCE.defaultBlockState().is(BlockTags.FENCES)
                || !Blocks.OAK_TRAPDOOR.defaultBlockState().is(BlockTags.TRAPDOORS)
                || !NodeEvaluator.isBurningBlock(Blocks.FIRE.defaultBlockState())
                || !Blocks.WATER.defaultBlockState().getFluidState().is(FluidTags.WATER)
                || !Blocks.LAVA.defaultBlockState().getFluidState().is(FluidTags.LAVA)) {
            throw new IllegalStateException("Vanilla server tags did not load");
        }
    }

    private static void classification(Bee bee, List<String> output) throws Exception {
        var cells = List.of(
                new Cell("stone_below", Blocks.STONE.defaultBlockState()),
                new Cell("water_below", Blocks.WATER.defaultBlockState()),
                new Cell("fire_below", Blocks.FIRE.defaultBlockState()),
                new Cell("lava_below", Blocks.LAVA.defaultBlockState()),
                new Cell("wither_rose_below", Blocks.WITHER_ROSE.defaultBlockState()),
                new Cell("pointed_dripstone_below", Blocks.POINTED_DRIPSTONE.defaultBlockState()),
                new Cell("sweet_berry_bush_below", Blocks.SWEET_BERRY_BUSH.defaultBlockState()),
                new Cell("cactus_below", Blocks.CACTUS.defaultBlockState()),
                new Cell("cocoa_below", Blocks.COCOA.defaultBlockState()),
                new Cell("trapdoor_below", Blocks.OAK_TRAPDOOR.defaultBlockState()),
                new Cell("fence_below", Blocks.OAK_FENCE.defaultBlockState()),
                new Cell("bee_on_fence_below", Blocks.OAK_FENCE.defaultBlockState(), false, true),
                new Cell("wither_rose_below_fire_beside", Blocks.WITHER_ROSE.defaultBlockState(), true, false)
        );
        BeePathNavigation navigation = new BeePathNavigation(bee, null, () -> true);
        NodeEvaluator donor = (NodeEvaluator) field(PathNavigation.class, "nodeEvaluator").get(navigation);
        FlyNodeEvaluator vanilla = new FlyNodeEvaluator();
        for (Cell fixture : cells) {
            Grid grid = grid(pos -> pos.equals(CELL.below()) ? fixture.below
                    : fixture.fireBeside && pos.equals(CELL.east()) ? Blocks.FIRE.defaultBlockState() : Blocks.AIR.defaultBlockState());
            field(Entity.class, "blockPosition").set(bee, fixture.onFence ? CELL.below() : CELL);
            donor.prepare(grid, bee);
            vanilla.prepare(grid, bee);
            try {
                var ctx = new PathfindingContext(grid, bee);
                PathType a = donor.getPathType(ctx, CELL.getX(), CELL.getY(), CELL.getZ());
                PathType b = vanilla.getPathType(ctx, CELL.getX(), CELL.getY(), CELL.getZ());
                output.add("cell\t" + fixture.name + "\t" + a + "\t" + b + "\t"
                        + bee.getPathfindingMalus(a) + "\t" + bee.getPathfindingMalus(b));
            } finally {
                vanilla.done();
                donor.done();
            }
        }
    }

    private static Bee detachedDiamondBee() throws Exception {
        // A real constructor needs Level entity IDs. Only the inputs used by search are seeded;
        // nothing spawns or ticks this receiver. Values are from RegistryHandler, CombatData,
        // the default Diamond bee (no overrides), and the pinned base Bee constructor.
        Bee bee = allocate(Bee.class);
        field(Entity.class, "position").set(bee, START);
        field(Entity.class, "blockPosition").set(bee, BlockPos.containing(START));
        field(Entity.class, "dimensions").set(bee, SIZE);
        field(Entity.class, "random").set(bee, RandomSource.create(0));
        bee.setBoundingBox(SIZE.makeBoundingBox(START));
        AttributeMap attrs = new AttributeMap(DefaultAttributes.getSupplier(EntityTypes.BEE));
        attrs.getInstance(Attributes.FOLLOW_RANGE).setBaseValue(DIAMOND_FOLLOW_RANGE);
        field(LivingEntity.class, "attributes").set(bee, attrs);
        field(Mob.class, "pathfindingMalus").set(bee, new EnumMap<PathType, Float>(PathType.class));
        bee.setPathfindingMalus(PathType.FIRE, -1.0F);
        bee.setPathfindingMalus(PathType.WATER, -1.0F);
        bee.setPathfindingMalus(PathType.WATER_BORDER, 16.0F);
        bee.setPathfindingMalus(PathType.COCOA, -1.0F);
        bee.setPathfindingMalus(PathType.FENCE, -1.0F);
        return bee;
    }

    private static void sharedClassification(Bee bee, List<String> layouts, List<String> output) throws Exception {
        BlockPos sample = new BlockPos(0, 64, 0);
        BeePathNavigation navigation = new BeePathNavigation(bee, null, () -> true);
        FlyNodeEvaluator evaluator = (FlyNodeEvaluator) field(PathNavigation.class, "nodeEvaluator").get(navigation);
        var accepted = FlyNodeEvaluator.class.getDeclaredMethod("findAcceptedNode", int.class, int.class, int.class);
        accepted.setAccessible(true);
        for (String row : layouts) {
            String[] columns = row.split("\t", -1);
            int beeY = Integer.parseInt(columns[1]);
            Vec3 feet = Vec3.atBottomCenterOf(sample.offset(0, beeY, 0));
            field(Entity.class, "position").set(bee, feet);
            field(Entity.class, "blockPosition").set(bee, BlockPos.containing(feet));
            bee.setBoundingBox(SIZE.makeBoundingBox(feet));
            Map<BlockPos, BlockState> cells = new HashMap<>();
            if (!columns[2].isEmpty()) for (String encoded : columns[2].split(";")) {
                String[] pieces = encoded.split(",");
                var pos = sample.offset(Integer.parseInt(pieces[0]), Integer.parseInt(pieces[1]), Integer.parseInt(pieces[2]));
                if (cells.put(pos, sharedState(pieces[3])) != null) throw new IllegalArgumentException("Duplicate " + pos);
            }
            Grid grid = grid(pos -> cells.getOrDefault(pos, Blocks.AIR.defaultBlockState()));
            evaluator.prepare(grid, bee);
            try {
                var ctx = new PathfindingContext(grid, bee);
                int x = sample.getX(), y = sample.getY(), z = sample.getZ();
                PathType cell = evaluator.getPathType(ctx, x, y, z);
                PathType volume = evaluator.getPathTypeOfMob(ctx, x, y, z, bee);
                Node node = (Node) accepted.invoke(evaluator, x, y, z);
                if (node != null && node.type != volume) throw new IllegalStateException("Inconsistent node at " + sample);
                output.add(columns[0] + "\t" + cell + "\t" + volume + "\t" + bee.getPathfindingMalus(volume)
                        + "\t" + (node == null ? "-" : node.costMalus) + "\t" + bee.getBbWidth() + "\t" + bee.getBbHeight());
            } finally {
                evaluator.done();
            }
        }
    }

    private static BlockState sharedState(String name) {
        return switch (name) {
            case "stone" -> Blocks.STONE.defaultBlockState();
            case "oak_fence" -> Blocks.OAK_FENCE.defaultBlockState();
            case "mud_brick_wall" -> Blocks.MUD_BRICK_WALL.defaultBlockState();
            case "wither_rose" -> Blocks.WITHER_ROSE.defaultBlockState();
            case "cactus" -> Blocks.CACTUS.defaultBlockState();
            case "fire" -> Blocks.FIRE.defaultBlockState();
            case "dripstone_tip_up" -> Blocks.POINTED_DRIPSTONE.defaultBlockState()
                    .setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.UP)
                    .setValue(PointedDripstoneBlock.THICKNESS, SpeleothemThickness.TIP);
            case "berry_age_0", "berry_age_3" -> Blocks.SWEET_BERRY_BUSH.defaultBlockState()
                    .setValue(BlockStateProperties.AGE_3, name.endsWith("3") ? 3 : 0);
            default -> throw new IllegalArgumentException(name);
        };
    }

    private static Grid grid(Function<BlockPos, BlockState> cells) throws Exception {
        Grid grid = allocate(Grid.class);
        grid.cells = cells;
        grid.border = new WorldBorder();
        return grid;
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        return type.cast(((Unsafe) field(Unsafe.class, "theUnsafe").get(null)).allocateInstance(type));
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private record Cell(String name, BlockState below, boolean fireBeside, boolean onFence) {
        Cell(String name, BlockState below) { this(name, below, false, false); }
    }

    private static final class Grid extends PathNavigationRegion {
        private Function<BlockPos, BlockState> cells;
        private WorldBorder border;

        // Constructor-free in this fixture only: no chunk map, mob scheduler, or level save.
        private Grid() { super(null, BlockPos.ZERO, BlockPos.ZERO); }

        @Override public int getMinY() { return -64; }
        @Override public int getHeight() { return 384; }
        @Override public WorldBorder getWorldBorder() { return border; }
        @Override public BlockGetter getChunkForCollisions(int x, int z) { return this; }
        @Override public List<VoxelShape> getEntityCollisions(Entity entity, AABB area) { return List.of(); }
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public BlockState getBlockState(BlockPos pos) { return cells.apply(pos); }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
    }
}
