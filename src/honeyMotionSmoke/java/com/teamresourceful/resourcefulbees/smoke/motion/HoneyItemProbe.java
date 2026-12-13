package com.teamresourceful.resourcefulbees.smoke.motion;

import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.BlockFlags;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.FFDConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** ItemEntity/EntityItem comparison bench; use the real Forge + FFD tick, not a second physics implementation. */
final class HoneyItemProbe {
    private static final double MIN_DEPTH = 0.1F, LIMIT = 0.06F, LIFT = 0.0005F, DRAG = 0.98F;
    private static final double EPS = 0x1p-20, GRAVITY = (double) .04F;
    private static final long BOUNCE_SEED = 9963505L;
    private final WorldServer world;
    private final BlockPos at;
    private final boolean parity;
    private final Item netherite;
    private final List<String> rows = new ArrayList<>();

    HoneyItemProbe(WorldServer world, BlockPos at, boolean parity) {
        this.world = world;
        this.at = at;
        this.parity = parity;
        netherite = ForgeRegistries.ITEMS.getValue(new ResourceLocation("farmers_future_delight", "netherite_ingot"));
        require(netherite != null, "Missing FFD netherite ingot");
    }

    static String mode(boolean defaultParity) {
        String mode = System.getProperty("rb.item.expected", defaultParity ? "parity" : "legacy");
        require("legacy".equals(mode) || "parity".equals(mode), "Use legacy or parity for the item matrix");
        return mode;
    }

    void exercise() throws IOException {
        Medium honey = honey("honey", .0115);
        Medium noPush = honey("motion_no_push_probe_honey", 0);
        Medium water = new Medium("water", Blocks.WATER, .014);
        Medium lava = new Medium("lava", Blocks.LAVA, 0);
        Medium air = new Medium("air", Blocks.AIR, 0);
        for (Medium m : Arrays.asList(honey, honey("rainbow_honey", .0115), honey("motion_push_probe_honey", .0115),
                noPush, honey("motion_no_swim_probe_honey", .0115), water, lava, air)) {
            stage(m, false);
            for (Sample s : Arrays.asList(sample("surface", -.002, 0), sample("below", MIN_DEPTH - EPS, 0),
                    sample("at", MIN_DEPTH, 0), sample("above", MIN_DEPTH + EPS, 0), sample("fall", .30, -.125),
                    sample("limit_minus", .30, Math.nextDown(LIMIT)), sample("limit", .30, LIMIT),
                    sample("limit_plus", .30, Math.nextUp(LIMIT)), new Sample("no_gravity_deep", .30, 0, true, false),
                    new Sample("no_gravity_shallow", .05, 0, true, false), new Sample("enter", MIN_DEPTH - EPS, -.025, false, true),
                    new Sample("exit", MIN_DEPTH + EPS, .020, false, true))) {
                double top = top(m, 0);
                // FFD's older center-slice implementation adds .1F to the origin.
                verify("item", m, s, top, .5, m.block == Blocks.LAVA ? netherite : Items.IRON_INGOT,
                        m.itemDrag(parity), 0, false);
            }
            if (m.block != Blocks.AIR && m.block != Blocks.LAVA) {
                stage(m, true);
                verify("current", m, sample("stream", .16, 0), top(m, 4), .5, Items.IRON_INGOT,
                        m.itemDrag(parity), m.current, false);
            }
        }

        stage(lava, false);
        verify("control", lava, sample("ordinary_lava", .30, 0), top(lava, 0), .5, Items.IRON_INGOT, 1, 0, false);
        verify("control", lava, sample("scheduled_lava_bounce", .30, 0), top(lava, 0), .5, Items.IRON_INGOT, 1, 0, true);
        set(at.east(), state(noPush, 0));
        verify("control", lava, sample("lava_with_adjacent_honey", .30, 0), top(lava, 0), .95, netherite, .95F, 0, false);

        stage(water, false);
        set(at.east(), state(noPush, 0));
        verify("control", water, sample("water_with_adjacent_honey", .30, 0), top(water, 0), .95, Items.IRON_INGOT, .99F, 0, false);
        stage(air, false);
        IBlockState stair = Blocks.OAK_STAIRS.getDefaultState().withProperty(BlockStairs.FACING, EnumFacing.WEST);
        set(at.east(), Blocks.AIR.getDefaultState());
        set(at, stair);
        require(WaterloggedBlockApi.setContainedFluid(world, at, stair, FluidRegistry.WATER, BlockFlags.NO_OBSERVERS),
                "Could not waterlog fixture stair");
        require(WaterloggedBlockApi.getContainedFluid(world, at) == FluidRegistry.WATER, "Missing actual FFD waterlogged state");
        verify("control", water, sample("ffd_waterlogged_stair", .30, 0), at.getY() + 1.0, .95, Items.IRON_INGOT, .99F, 0, false);
        set(at.east(), state(noPush, 0));
        verify("control", water, sample("ffd_waterlogged_stair_with_adjacent_honey", .30, 0), at.getY() + 1.0, .95,
                Items.IRON_INGOT, .99F, 0, false);
        require(WaterloggedBlockApi.restoreFluid(world, at, world.getBlockState(at), BlockFlags.NO_OBSERVERS), "Could not clear FFD fluid");

        String[] original = FFDConfig.waterSinkingItems;
        try {
            FFDConfig.waterSinkingItems = new String[] { "minecraft:iron_ingot" };
            require(FFDConfig.isConfiguredItem(FFDConfig.waterSinkingItems, new ItemStack(Items.IRON_INGOT)), "No FFD sinking match");
            stage(water, false);
            verify("control", water, sample("ffd_sinking_rule_water", .30, 0), top(water, 0), .5, Items.IRON_INGOT, 1, 0, false);
            stage(honey, false);
            verify("control", honey, sample("ffd_sinking_rule_honey", .30, 0), top(honey, 0), .5,
                    Items.IRON_INGOT, honey.itemDrag(parity), 0, false);
        } finally {
            FFDConfig.waterSinkingItems = original;
        }
        stage(air, false);
        set(at.east(), state(noPush, 0));
        verify("control", noPush, sample("heel_inside_deflated_box", .30, 0), top(noPush, 0), .877, Items.IRON_INGOT,
                noPush.itemDrag(parity), 0, false);
        verify("control", noPush, sample("heel_outside_deflated_box", .30, 0), top(noPush, 0), .8755, Items.IRON_INGOT,
                1, 0, false);

        rows.add("PASS RB112 HONEY ITEM " + (parity ? "parity" : "legacy") + ": 96 still/shifts, 6 currents, 10 controls");
        Files.write(Paths.get("honey-item-result.txt"), rows, StandardCharsets.UTF_8);
    }

    private static Medium honey(String name, double impulse) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", name + "_fluid_block");
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        require(block instanceof BlockHoneyLiquid && id.equals(block.getRegistryName()), "wrong registered honey block " + id);
        return new Medium(name, block, impulse);
    }

    private void stage(Medium medium, boolean stream) {
        for (int x = -2; x <= 2; x++) {
            set(at.add(x, -1, 0), Blocks.STONE.getDefaultState());
            set(at.add(x, 0, 1), Blocks.STONE.getDefaultState());
            set(at.add(x, 0, -1), Blocks.STONE.getDefaultState());
        }
        set(at.up(), Blocks.AIR.getDefaultState());
        set(at.west(2), Blocks.STONE.getDefaultState());
        set(at.east(2), Blocks.STONE.getDefaultState());
        set(at.west(), stream ? state(medium, 0) : Blocks.STONE.getDefaultState());
        set(at.east(), stream ? state(medium, 6) : Blocks.STONE.getDefaultState());
        set(at, state(medium, stream ? 4 : 0));
    }

    private static IBlockState state(Medium medium, int level) {
        IBlockState state = medium.block.getDefaultState();
        if (medium.honey()) return state.withProperty(BlockFluidBase.LEVEL, level);
        return medium.block instanceof BlockLiquid ? state.withProperty(BlockLiquid.LEVEL, level) : state;
    }

    private double top(Medium medium, int level) {
        if (medium.honey() || medium.block == Blocks.AIR) return (double) at.getY() + (8 - level) / 9F;
        // FFD uses int + float here; preserve the float addition for the exact-depth controls.
        return at.getY() + (1F - BlockLiquid.getLiquidHeightPercent(level));
    }

    private void set(BlockPos pos, IBlockState state) {
        if (world.getBlockState(pos) == state) return;
        require(!world.captureBlockSnapshots && world.capturedBlockSnapshots.isEmpty(), "Unexpected capture scope");
        world.captureBlockSnapshots = true;
        try {
            require(world.setBlockState(pos, state, BlockFlags.NO_OBSERVERS), "stage " + pos + " / " + state);
        } finally {
            world.captureBlockSnapshots = false;
            world.capturedBlockSnapshots.clear();
        }
        require(world.getBlockState(pos) == state, "wrong staged state: " + pos);
    }

    private void verify(String group, Medium medium, Sample s, double top, double x, Item kind, double factor,
                        double current, boolean bounce) {
        ObservedItem item = new ObservedItem(world, at.getX() + x, top - s.depth, at.getZ() + .5, kind);
        item.setNoGravity(s.noGravity);
        item.motionX = .02;
        item.motionY = s.vy;
        item.motionZ = -.015;
        String key = medium.name + "/" + s.name;
        require(world.getCollisionBoxes(item, item.getEntityBoundingBox()).isEmpty(), key + " solid in fixture");
        if (group.equals("current")) {
            IBlockState staged = world.getBlockState(at);
            Vec3d flow = medium.honey() ? ((BlockHoneyLiquid) medium.block).getFlowVector(world, at)
                    : staged.getBlock().modifyAcceleration(world, at, item, Vec3d.ZERO);
            near(key + " raw x flow", flow.x, 1);
            near(key + " raw y/z flow", flow.y + Math.abs(flow.z), 0);
        }
        // The center stays in the staged cell for these ticks. The two heel controls
        // overlap side honey, but their center stays in the air cell.
        boolean centerHoney = medium.honey() && (!"control".equals(group) || "ffd_sinking_rule_honey".equals(s.name));
        float blockSpeed = centerHoney && "parity".equals(System.getProperty("rb.speed.expected")) ? 0.15F : 1F;
        String first = tick(item, key, top, factor, current, blockSpeed, bounce, medium.block == Blocks.LAVA && kind != netherite);
        String second = s.shift ? " next{" + tick(item, key + "/next", top, factor, current, blockSpeed, false, false) + "}" : "";
        rows.add(group + "=" + medium.name + " case=" + s.name + " " + first + second);
        item.setDead();
    }

    private static String tick(ObservedItem item, String key, double top, double factor, double current,
                               float blockSpeed, boolean bounce, boolean expectedDead) {
        double x = item.posX, y = item.posY, z = item.posZ, depth = top - item.getEntityBoundingBox().minY;
        double vx = item.motionX, vy = item.motionY, vz = item.motionZ;
        double movementFactor = depth > MIN_DEPTH ? factor : 1;
        double dx = (vx + current) * movementFactor, dz = vz * movementFactor;
        double dy = vy + (movementFactor != 1 ? (vy < LIMIT ? LIFT : 0) : item.hasNoGravity() ? 0 : -GRAVITY);
        item.samples = 0;
        item.ticksExisted = bounce ? 25 : item.ticksExisted + 1;
        item.onUpdate();
        require(item.isDead == expectedDead && !item.onGround && item.samples == 2,
                key + " invalid tick: dead=" + item.isDead + " ground=" + item.onGround + " samples=" + item.samples);
        near(key + " dx", item.posX - x, dx);
        near(key + " dy", item.posY - y, dy);
        near(key + " dz", item.posZ - z, dz);
        if (bounce) {
            // The scheduled 1.12 lava kick is after displacement, independent of FFD's netherite buoyancy.
            near(key + " vy", item.motionY, .2F * DRAG);
            require(Math.abs(item.motionX) <= .2 && Math.abs(item.motionZ) <= .2, key + " bad lava kick");
        } else {
            near(key + " vx", item.motionX, dx * blockSpeed * DRAG + current);
            near(key + " vy", item.motionY, dy * DRAG);
            near(key + " vz", item.motionZ, dz * blockSpeed * DRAG);
        }
        // Do not fingerprint the random x/z components of the ordinary lava sound/bounce code.
        return String.format(Locale.ROOT, "depth=%s vy0=%s noGravity=%s wetBefore=%s wet=%s dead=%s dx=%.12f dy=%.12f dz=%.12f vx=%s vy=%.12f vz=%s",
                Double.toHexString(depth), Double.toHexString(vy), item.hasNoGravity(), item.firstWet, item.isInWater(), item.isDead,
                item.posX - x, item.posY - y, item.posZ - z, bounce ? "randomized" : fixed(item.motionX),
                item.motionY, bounce ? "randomized" : fixed(item.motionZ));
    }

    private static String fixed(double value) { return String.format(Locale.ROOT, "%.12f", value); }
    private static Sample sample(String name, double depth, double vy) { return new Sample(name, depth, vy, false, false); }

    private static final class ObservedItem extends EntityItem {
        int samples;
        boolean firstWet;

        ObservedItem(WorldServer world, double x, double y, double z, Item item) {
            super(world, x, y, z, new ItemStack(item));
            rand.setSeed(BOUNCE_SEED);
        }

        @Override public boolean handleWaterMovement() {
            boolean wet = super.handleWaterMovement();
            if (samples++ == 0) firstWet = wet;
            return wet;
        }
    }

    private static final class Medium {
        final String name;
        final Block block;
        final double current;

        Medium(String name, Block block, double current) { this.name = name; this.block = block; this.current = current; }
        boolean honey() { return block instanceof BlockHoneyLiquid; }
        double itemDrag(boolean parity) { return block == Blocks.LAVA ? .95F : block == Blocks.WATER || honey() && parity ? .99F : 1; }
    }

    private static final class Sample {
        final String name;
        final double depth, vy;
        final boolean noGravity, shift;

        Sample(String name, double depth, double vy, boolean noGravity, boolean shift) {
            this.name = name; this.depth = depth; this.vy = vy; this.noGravity = noGravity; this.shift = shift;
        }
    }

    private static void require(boolean ok, String name) { if (!ok) throw new AssertionError(name); }
    private static void near(String key, double actual, double expected) {
        require(Math.abs(actual - expected) < 2e-10, key + ": expected " + expected + ", got " + actual);
    }
}
