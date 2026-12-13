package com.teamresourceful.resourcefulbees.smoke.motion;

import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiConsumer;

/** Ticks a real item synchronously while leaving the staged fluid states fixed. */
final class HoneyItemFlowLayerProbe {
    private static final BlockPos MIDDLE = new BlockPos(8, 64, 7);
    private static final int TICKS = 14, FIRST_MIDDLE_ONLY_POST = 11;
    private static final double EPS = 2e-9, PUSH = .0115D;
    private static final double START_X = .84D, START_Y = .50D, START_Z = .50D, START_VX = .02D;

    static void run(WorldServer world, String mode, BiConsumer<BlockPos, IBlockState> stage) throws IOException {
        boolean parity = "parity".equals(mode);
        BlockPos west = MIDDLE.west(), east = MIDDLE.east();
        world.getChunkProvider().provideChunk(MIDDLE.getX() >> 4, MIDDLE.getZ() >> 4);
        IBlockState air = Blocks.AIR.getDefaultState();
        for (int x = -2; x <= 2; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) stage.accept(MIDDLE.add(x, y, z), air);
            }
        }
        ResourceLocation id = new ResourceLocation("resourcefulbees", "honey_fluid_block");
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        require(block instanceof BlockHoneyLiquid && id.equals(block.getRegistryName()), "Missing registered honey " + id);
        BlockHoneyLiquid honey = (BlockHoneyLiquid) block;
        IBlockState source = block.getDefaultState().withProperty(BlockFluidBase.LEVEL, 0);
        IBlockState middle = source.withProperty(BlockFluidBase.LEVEL, 2);
        IBlockState thin = source.withProperty(BlockFluidBase.LEVEL, 4);
        stage.accept(west, source);
        stage.accept(MIDDLE, middle);
        stage.accept(east, thin);
        stage.accept(east.up(), source);
        // Both jars still use the same raw Forge vector. The current hook alone changes the item sample.
        near("west source raw flow", honey.getFlowVector(world, west), 1, 0, 0);
        near("middle raw flow with fed east neighbor", honey.getFlowVector(world, MIDDLE), 0, 0, 0);

        ObservedItem item = new ObservedItem(world, west);
        List<String> rows = new ArrayList<>();
        double x = START_X, y = START_Y, vx = START_VX, vy = 0D;
        try {
            for (int tick = 1; tick <= TICKS; tick++) {
                // At the end of tick 11 the inset box first clears the west source. Only the
                // patched hook keeps the eastward impulse once the sample is entirely in the middle.
                double pre = parity || tick <= FIRST_MIDDLE_ONLY_POST ? PUSH : 0D;
                double post = parity || tick < FIRST_MIDDLE_ONLY_POST ? PUSH : 0D;
                double dx = (vx + pre) * .99F, dy = vy + .0005F;
                x += dx;
                y += dy;
                vx = dx * .15F * .98F + post;
                vy = dy * .98F;

                double startX = item.posX, startY = item.posY, startZ = item.posZ;
                item.samples = 0;
                item.ticksExisted = tick;
                item.onUpdate(); // Native item tick, including both transformed material queries.
                String key = mode + " tick " + tick;
                require(item.samples == 2 && !item.onGround && !item.isDead,
                        key + " invalid item tick: samples=" + item.samples + " ground=" + item.onGround + " dead=" + item.isDead);
                require(item.middleOnly[0] == (tick > FIRST_MIDDLE_ONLY_POST)
                                && item.middleOnly[1] == (tick >= FIRST_MIDDLE_ONLY_POST),
                        key + " wrong sampled cells: middle-only pre=" + item.middleOnly[0] + " post=" + item.middleOnly[1]);
                near(key + " pre-current", item.impulses[0], pre, 0, 0);
                near(key + " post-current", item.impulses[1], post, 0, 0);
                Vec3d position = new Vec3d(item.posX - west.getX(), item.posY - west.getY(), item.posZ - west.getZ());
                Vec3d displacement = new Vec3d(item.posX - startX, item.posY - startY, item.posZ - startZ);
                Vec3d velocity = new Vec3d(item.motionX, item.motionY, item.motionZ);
                near(key + " position", position, x, y, START_Z);
                near(key + " displacement", displacement, dx, dy, 0);
                near(key + " end velocity", velocity, vx, vy, 0);
                rows.add(String.format(Locale.ROOT,
                        "layer=ordinary tick=%02d preMiddle=%s postMiddle=%s preCurrentX=%.12f postCurrentX=%.12f"
                                + " x=%.12f y=%.12f z=%.12f dx=%.12f dy=%.12f dz=%.12f vx=%.12f vy=%.12f vz=%.12f",
                        tick, item.middleOnly[0], item.middleOnly[1], item.impulses[0].x, item.impulses[1].x,
                        position.x, position.y, position.z, displacement.x, displacement.y, displacement.z,
                        velocity.x, velocity.y, velocity.z));
            }
        } finally {
            item.setDead();
        }
        require(world.getBlockState(west) == source && world.getBlockState(MIDDLE) == middle
                && world.getBlockState(east) == thin && world.getBlockState(east.up()) == source, "Layer states changed during item ticks");
        rows.add("PASS RB112 HONEY ITEM FLOW LAYER " + mode + ": " + TICKS + " ticks");
        Files.write(Paths.get("honey-item-layer-result.txt"), rows, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
    }

    private static final class ObservedItem extends EntityItem {
        final Vec3d[] impulses = new Vec3d[2];
        final boolean[] middleOnly = new boolean[2];
        int samples;

        ObservedItem(WorldServer world, BlockPos west) {
            super(world, west.getX() + START_X, west.getY() + START_Y, west.getZ() + START_Z, new ItemStack(Items.IRON_INGOT));
            motionX = START_VX;
            motionY = motionZ = 0D;
        }

        @Override public boolean handleWaterMovement() {
            double x = motionX, y = motionY, z = motionZ;
            AxisAlignedBB box = getEntityBoundingBox().shrink(.001D);
            boolean wet = super.handleWaterMovement();
            if (samples < impulses.length) {
                impulses[samples] = new Vec3d(motionX - x, motionY - y, motionZ - z);
                middleOnly[samples] = box.minX >= MIDDLE.getX() && box.maxX <= MIDDLE.getX() + 1
                        && box.minY >= MIDDLE.getY() && box.maxY <= MIDDLE.getY() + 1
                        && box.minZ >= MIDDLE.getZ() && box.maxZ <= MIDDLE.getZ() + 1;
            }
            samples++;
            return wet;
        }
    }

    private static void near(String key, Vec3d actual, double x, double y, double z) {
        require(Math.abs(actual.x - x) <= EPS && Math.abs(actual.y - y) <= EPS && Math.abs(actual.z - z) <= EPS,
                key + ": expected (" + x + ", " + y + ", " + z + "), got " + actual);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
