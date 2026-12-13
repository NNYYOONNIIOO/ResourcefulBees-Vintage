import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import net.minecraft.world.entity.ai.navigation.FlyingPathNavigation;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Call the real 26.3 waypoint follower on positions and paths sampled in the Forge maze. */
public class FlightNavigationReference {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Entity construction allocates a Level entity ID in 26.3. This detached receiver
        // is never spawned or ticked. RegistryHandler/CustomBeeEntityType use scalable
        // 0.7 x 0.6 for the default diamond bee, not Minecraft's native bee dimensions.
        Field unsafeField = field(Unsafe.class, "theUnsafe");
        Bee bee = (Bee) ((Unsafe) unsafeField.get(null)).allocateInstance(Bee.class);
        field(Entity.class, "dimensions").set(bee, EntityDimensions.scalable(0.7F, 0.6F));
        field(LivingEntity.class, "attributes").set(bee, new AttributeMap(DefaultAttributes.getSupplier(EntityTypes.BEE)));
        Field position = field(Entity.class, "position");
        List<String> results = new ArrayList<>();
        for (String row : Files.readAllLines(java.nio.file.Path.of(args[0]))) {
            String[] data = row.split("\t");
            if (data.length != 9) throw new IllegalArgumentException(row);
            double x = Double.parseDouble(data[5]), y = Double.parseDouble(data[6]), z = Double.parseDouble(data[7]);
            if (bee.getBbWidth() != Float.parseFloat(data[2]) || bee.getBbHeight() != Float.parseFloat(data[3])) {
                throw new IllegalArgumentException("Not the same adult hitbox: " + row);
            }
            int cursor = Integer.parseInt(data[4]);
            List<Node> nodes = new ArrayList<>();
            for (String n : data[8].split(";")) {
                String[] encoded = n.split(",");
                Node node = new Node(Integer.parseInt(encoded[0]), Integer.parseInt(encoded[1]), Integer.parseInt(encoded[2]));
                node.type = PathType.valueOf(encoded[3]);
                nodes.add(node);
            }
            Path path = new Path(nodes, nodes.getLast().asBlockPos(), true);
            path.setNextNodeIndex(cursor);
            position.set(bee, new Vec3(x, y, z));
            Follower follower = new Follower(bee, new Arena(Boolean.parseBoolean(data[1])));
            int next = follower.advance(path);
            results.add(data[0] + "\t" + next + "\t" + follower.clip);
        }
        Files.write(java.nio.file.Path.of(args[1]), results);
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class Follower extends FlyingPathNavigation {
        private final BlockGetter arena;
        private String clip = "not_queried";

        Follower(Bee bee, BlockGetter arena) {
            super(bee, null);
            this.arena = arena;
        }

        int advance(Path input) {
            path = input;
            followThePath();
            return path.getNextNodeIndex();
        }

        @Override protected void doStuckDetection(Vec3 position) {
            // No clocked world in an isolated one-tick waypoint replay.
        }

        @Override protected boolean canMoveDirectly(Vec3 start, Vec3 end) {
            // FlyingPathNavigation -> PathNavigation.isClearForMovementBetween supplies this
            // endpoint and these clip modes. The real BlockGetter.clip runs on the same maze.
            ClipContext request = new ClipContext(start, end.add(0, mob.getBbHeight() * 0.5D, 0),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, CollisionContext.empty());
            boolean clear = arena.clip(request).getType() == HitResult.Type.MISS;
            clip = clear ? "clear" : "blocked";
            return clear;
        }
    }

    private record Arena(boolean hasWall) implements BlockGetter {
        @Override public int getMinY() { return -64; }
        @Override public int getHeight() { return 384; }
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }

        @Override public BlockState getBlockState(BlockPos pos) {
            return arenaBlock(hasWall, pos);
        }
    }

    static BlockState arenaBlock(boolean hasWall, BlockPos pos) {
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        boolean stone = x >= -2 && x <= 10 && z >= -4 && z <= 5 && y >= 0 && y <= 2
                && (y != 1 || x == -2 || x == 10 || z == -4 || z == 5 || hasWall && x == 3 && z <= 2);
        return (stone ? Blocks.STONE : Blocks.AIR).defaultBlockState();
    }
}
