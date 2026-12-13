package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.FlyingNodeProcessor;
import net.minecraft.pathfinding.NodeProcessor;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import xy177.farmersfuturedelight.common.block.BlockPointedDripstone;
import xy177.farmersfuturedelight.common.block.BlockSweetBerryBush;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Sample the installed evaluators, without block-update side effects or autonomous goals. */
final class FlightNodeTypeWitness {
    private static final BlockPos CELL = new BlockPos(0, 64, 0);
    private static final Method OPEN = ReflectionHelper.findMethod(FlyingNodeProcessor.class,
            "openPoint", "func_176159_a", int.class, int.class, int.class);

    static void observe(WorldServer world, List<Sample> output) {
        EntityBee rb = specimen(world, "resourcefulbees:diamond_bee");
        EntityBee ffd = specimen(world, "farmers_future_delight:bee");
        sample(output, world, rb, ffd, "air", 0, "");
        sample(output, world, rb, ffd, "stone_below", 0, "0,-1,0,stone");
        sample(output, world, rb, ffd, "fence_below", 0, "0,-1,0,oak_fence");
        sample(output, world, rb, ffd, "bee_on_fence_below", -1, "0,-1,0,oak_fence");
        sample(output, world, rb, ffd, "mud_brick_wall_below", 0, "0,-1,0,mud_brick_wall");
        sample(output, world, rb, ffd, "bee_on_mud_brick_wall_below", -1, "0,-1,0,mud_brick_wall");
        for (String block : new String[]{"wither_rose", "dripstone_tip_up", "cactus", "berry_age_0", "berry_age_3"}) {
            sample(output, world, rb, ffd, block + "_at_cell", 0, "0,0,0," + block);
            sample(output, world, rb, ffd, block + "_below", 0, "0,-1,0," + block);
            sample(output, world, rb, ffd, block + "_beside", 0, "1,0,0," + block);
        }
        sample(output, world, rb, ffd, "fire_below", 0, "0,-1,0,fire");
        sample(output, world, rb, ffd, "fire_above_center", 0, "0,1,0,fire");
        sample(output, world, rb, ffd, "fire_beside", 0, "1,0,0,fire");
        sample(output, world, rb, ffd, "fire_upper_diagonal", 0, "1,1,1,fire");
        sample(output, world, rb, ffd, "fire_lower_diagonal", 0, "1,-1,1,fire");
        sample(output, world, rb, ffd, "stone_below_fire_beside", 0, "0,-1,0,stone;1,0,0,fire");
        sample(output, world, rb, ffd, "stone_below_fire_upper_diagonal", 0, "0,-1,0,stone;1,1,1,fire");
        sample(output, world, rb, ffd, "rose_below_fire_beside", 0, "0,-1,0,wither_rose;1,0,0,fire");
    }

    private static EntityBee specimen(WorldServer world, String id) {
        Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(id), world);
        require(entity instanceof EntityBee, "Missing node evaluator specimen: " + id);
        EntityBee bee = (EntityBee) entity;
        bee.setGrowingAge(0);
        return bee;
    }

    private static void sample(List<Sample> output, WorldServer world, EntityBee rb, EntityBee ffd,
                               String name, int beeY, String layout) {
        Grid grid = new Grid(world, layout);
        output.add(new Sample(name, beeY, layout, inspect(grid, rb, beeY), inspect(grid, ffd, beeY)));
    }

    private static Observation inspect(Grid grid, EntityBee bee, int beeY) {
        bee.setLocationAndAngles(CELL.getX() + 0.5, CELL.getY() + beeY, CELL.getZ() + 0.5, 0F, 0F);
        NodeProcessor evaluator = bee.getNavigator().getNodeProcessor();
        float outsideCautious = bee.getPathPriority(PathNodeType.DAMAGE_OTHER);
        float outsideFire = bee.getPathPriority(PathNodeType.DANGER_FIRE);
        evaluator.init(grid, bee);
        try {
            int x = CELL.getX(), y = CELL.getY(), z = CELL.getZ();
            int width = MathHelper.floor(bee.width + 1.0F), height = MathHelper.floor(bee.height + 1.0F);
            // This overload supplies Forge's entity-sensitive block hooks (notably sweet berries).
            PathNodeType cell = evaluator.getPathNodeType(grid, x, y, z, bee, 1, 1, 1,
                    evaluator.getCanOpenDoors(), evaluator.getCanEnterDoors());
            PathNodeType volume = evaluator.getPathNodeType(grid, x, y, z, bee, width, height, width,
                    evaluator.getCanOpenDoors(), evaluator.getCanEnterDoors());
            PathPoint node = (PathPoint) OPEN.invoke(evaluator, x, y, z);
            require(node == null || node.nodeType == volume, "Inconsistent accepted node at " + CELL);
            return new Observation(cell, volume, bee, node);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Cannot observe the installed evaluator's accepted node", error);
        } finally {
            evaluator.postProcess();
            require(bee.getPathPriority(PathNodeType.DAMAGE_OTHER) == outsideCautious
                            && bee.getPathPriority(PathNodeType.DANGER_FIRE) == outsideFire,
                    "Flight costs leaked into the bee's other goals");
        }
    }

    static final class Sample {
        final String name, layout;
        final int beeY;
        final Observation rb, ffd;

        Sample(String name, int beeY, String layout, Observation rb, Observation ffd) {
            this.name = name;
            this.beeY = beeY;
            this.layout = layout;
            this.rb = rb;
            this.ffd = ffd;
        }
    }

    private static final class Observation {
        final PathNodeType cell, volume;
        final float width, height, priority;
        final Float cost;

        Observation(PathNodeType cell, PathNodeType volume, EntityBee bee, PathPoint node) {
            this.cell = cell;
            this.volume = volume;
            width = bee.width;
            height = bee.height;
            priority = bee.getPathPriority(volume);
            cost = node == null ? null : node.costMalus;
        }
    }

    private static final class Grid implements IBlockAccess {
        private final WorldServer world;
        private final Map<BlockPos, IBlockState> cells = new HashMap<>();

        Grid(WorldServer world, String layout) {
            this.world = world;
            if (!layout.isEmpty()) for (String encoded : layout.split(";")) {
                String[] pieces = encoded.split(",");
                cells.put(CELL.add(Integer.parseInt(pieces[0]), Integer.parseInt(pieces[1]),
                        Integer.parseInt(pieces[2])), state(pieces[3]));
            }
        }

        private static IBlockState state(String name) {
            switch (name) {
                case "stone": return Blocks.STONE.getDefaultState();
                case "oak_fence": return Blocks.OAK_FENCE.getDefaultState();
                case "fire": return Blocks.FIRE.getDefaultState();
                case "cactus": return Blocks.CACTUS.getDefaultState();
                case "mud_brick_wall": return FFDBlocks.MUD_BRICK_WALL.getDefaultState();
                case "wither_rose": return FFDBlocks.WITHER_ROSE.getDefaultState();
                case "dripstone_tip_up": return FFDBlocks.POINTED_DRIPSTONE.getDefaultState()
                        .withProperty(BlockPointedDripstone.VERTICAL_DIRECTION, EnumFacing.UP)
                        .withProperty(BlockPointedDripstone.THICKNESS, BlockPointedDripstone.Thickness.TIP);
                case "berry_age_0":
                case "berry_age_3": return FFDBlocks.SWEET_BERRY_BUSH.getDefaultState()
                        .withProperty(BlockSweetBerryBush.AGE, name.endsWith("3") ? 3 : 0);
                default: throw new IllegalArgumentException(name);
            }
        }

        @Override public IBlockState getBlockState(BlockPos pos) { return cells.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public TileEntity getTileEntity(BlockPos pos) { return null; }
        @Override public int getCombinedLight(BlockPos pos, int minimum) { return 0; }
        @Override public boolean isAirBlock(BlockPos pos) { return getBlockState(pos).getBlock() == Blocks.AIR; }
        @Override public Biome getBiome(BlockPos pos) { return world.getBiome(pos); }
        @Override public int getStrongPower(BlockPos pos, EnumFacing direction) { return 0; }
        @Override public WorldType getWorldType() { return world.getWorldType(); }
        @Override public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean fallback) {
            return getBlockState(pos).isSideSolid(this, pos, side);
        }
    }
}
