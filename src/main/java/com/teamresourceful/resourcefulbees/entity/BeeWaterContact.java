package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.block.Block;
import net.minecraft.block.BlockAir;
import net.minecraft.block.BlockDynamicLiquid;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.BlockStaticLiquid;
import net.minecraft.block.BlockStone;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraftforge.fluids.IFluidBlock;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;

/** Read-only 26.3 water contact and current for proven native states. */
final class BeeWaterContact {
    private static final double INSET = 0.001D;
    private static final double LEGACY_Y_CONTRACTION = (double) 0.4F;
    private static final int FALLING_LEVEL = 8;
    private static final float SOURCE_HEIGHT = 8F / 9F;
    private static final double MIN_CURRENT_SUM_SQUARED = 1.0E-5F;
    private static final EnumFacing[] CURRENT_NEIGHBORS = {
            EnumFacing.NORTH, EnumFacing.EAST, EnumFacing.SOUTH, EnumFacing.WEST
    };
    // Upper bound allowance for rounding of a single normalized vector, then scale and lengthSq.
    private static final double UNIT_CURRENT_ROUNDING_BOUND = 1D + 0x1.0p-47;
    private static final BeeWaterContact UNSUPPORTED = new BeeWaterContact(Double.NaN);
    private static final BeeWaterContact DRY = new BeeWaterContact(0D);
    private final double depth;

    enum Cell { EMPTY, SOURCE, UNSUPPORTED }

    static final class FlowContact {
        static final FlowContact LEGACY = new FlowContact(null, false);
        static final FlowContact DRY = new FlowContact(null, false);
        private static final FlowContact NATIVE_WET_NO_PUSH = new FlowContact(Vec3d.ZERO, false);
        private static final FlowContact PROVEN_WET_NO_PUSH = new FlowContact(Vec3d.ZERO, true);

        // Null leaves native acceleration alone; ZERO vetoes it with no replacement.
        final Vec3d impulse;
        // Only a proof of both scans can also supply a missed wet transition.
        final boolean suppliesWetContact;

        private FlowContact(Vec3d impulse, boolean suppliesWetContact) {
            this.impulse = impulse;
            this.suppliesWetContact = suppliesWetContact;
        }

        private static FlowContact wet(Vec3d impulse, boolean suppliesWetContact) {
            if (impulse == Vec3d.ZERO) return suppliesWetContact ? PROVEN_WET_NO_PUSH : NATIVE_WET_NO_PUSH;
            return new FlowContact(impulse, suppliesWetContact);
        }
    }

    @FunctionalInterface
    interface Cells {
        Cell at(int x, int y, int z);

        default boolean isAreaLoaded(int minX, int minY, int minZ, int endX, int endY, int endZ) {
            return true;
        }
    }

    private BeeWaterContact(double depth) {
        this.depth = depth;
    }

    boolean isKnown() {
        return !Double.isNaN(depth);
    }

    boolean isWet() {
        return depth > 0D;
    }

    /** Maximum surface minus the original feet Y; NaN means use legacy behavior. */
    double depth() {
        return depth;
    }

    static boolean canSample(EntityResourcefulBee bee) {
        return !bee.world.isRemote && !bee.isRiding() && !bee.isBeingRidden() && !bee.isElytraFlying();
    }

    static boolean isEyeAboveExposedSource(EntityResourcefulBee bee) {
        if (!canSample(bee)) return false;
        double eyeY = bee.posY + (double) bee.getEyeHeight();
        BlockPos eye = new BlockPos(bee.posX, eyeY, bee.posZ);
        // 26.3 counts an eye exactly on the camera surface as submerged.
        if (!(eyeY > eye.getY() + (double) SOURCE_HEIGHT)) return false;

        World world = bee.world;
        BlockPos above = eye.up();
        if (world.isOutsideBuildHeight(eye) || !world.isValid(above) || !world.isBlockLoaded(eye, false)) return false;
        IBlockState source = world.getBlockState(eye);
        if (!isVanillaWater(source.getBlock()) || source.getValue(BlockLiquid.LEVEL) != 0) return false;

        // Same-fluid tops and sturdy undersides can give a full camera height in 26.3.
        // Only an exact vanilla air cap establishes the exposed surface on Forge.
        Block cap = world.getBlockState(above).getBlock();
        return cap == Blocks.AIR && cap.getClass() == BlockAir.class;
    }

    static FlowContact flowContact(EntityResourcefulBee bee) {
        if (!canSample(bee)) return FlowContact.LEGACY;
        AxisAlignedBB bounds = bee.getEntityBoundingBox();
        double feet = bounds.minY + INSET, top = bounds.maxY - INSET;
        if (!(feet < top && bounds.minX + INSET < bounds.maxX - INSET
                && bounds.minZ + INSET < bounds.maxZ - INSET)) return FlowContact.LEGACY;

        AxisAlignedBB legacy = legacyBox(bounds);
        World world = bee.world;
        FlowContact exposed = exposedFlow(world, bounds, legacy, feet, top);
        return exposed != FlowContact.LEGACY ? exposed : guardedFlow(world, bounds, legacy, feet, top);
    }

    private static FlowContact exposedFlow(World world, AxisAlignedBB bounds, AxisAlignedBB legacy,
                                           double feet, double top) {
        // The signed exposed paths require both scans to start in the same row.
        int x = MathHelper.floor(legacy.minX), y = MathHelper.floor(legacy.minY), z = MathHelper.floor(legacy.minZ);
        int endX = MathHelper.ceil(legacy.maxX), endZ = MathHelper.ceil(legacy.maxZ);
        int endY = MathHelper.ceil(Math.max(top, legacy.maxY));
        if (MathHelper.floor(feet) != y || endY > y + 2) return FlowContact.LEGACY;

        BlockPos pos = new BlockPos(x, y, z);
        int spanX = endX - x, spanZ = endZ - z;
        if ((spanX == 2 && spanZ == 1) || (spanX == 1 && spanZ == 2)) {
            if (MathHelper.ceil(legacy.maxY) <= y) return FlowContact.LEGACY;
            return exposedFlowPair(world, pos, new BlockPos(endX - 1, y, endZ - 1), feet, bounds.minY);
        }
        if (spanX != 1 || spanZ != 1) return FlowContact.LEGACY;
        BlockPos above = pos.up();
        BlockPos scanEnd = new BlockPos(endX, endY, endZ);
        if (world.isOutsideBuildHeight(pos) || !world.isValid(above)
                || !world.isAreaLoaded(pos, scanEnd, false)) return FlowContact.LEGACY;
        float height = FlowLayout.EXPOSED.ownHeight(nativeLevel(world.getBlockState(pos)));
        if (Float.isNaN(height)) return FlowContact.LEGACY;
        double surface = y + (double) height;
        boolean dry = feet > surface;
        if (!dry) {
            // Inclusion uses the inset feet, but the donor scales shallow flow by depth from the
            // original feet. With one cell, a unit vector times this depth cannot reach the cutoff.
            double depth = surface - bounds.minY;
            if (!(depth * depth * UNIT_CURRENT_ROUNDING_BOUND < MIN_CURRENT_SUM_SQUARED)
                    || !world.isAreaLoaded(pos.add(-1, 0, -1), scanEnd, false)) return FlowContact.LEGACY;
        }

        // Even a thin cell is full height under more water; only exact air proves exposure.
        Block cap = world.getBlockState(above).getBlock();
        if (!isNativeAir(cap)) return FlowContact.LEGACY;
        // A separate FFD layer vetoes either proof, regardless of material or level.
        if (WaterloggedBlockApi.isWaterlogged(world, pos)
                || WaterloggedBlockApi.isWaterlogged(world, above)) return FlowContact.LEGACY;
        return dry ? FlowContact.DRY : FlowContact.NATIVE_WET_NO_PUSH;
    }

    private static FlowContact exposedFlowPair(World world, BlockPos first, BlockPos last, double feet, double minY) {
        BlockPos haloMin = first.add(-1, -1, -1), haloMax = last.add(1, 1, 1);
        if (!world.isValid(haloMin) || !world.isValid(haloMax) || !world.isAreaLoaded(haloMin, haloMax, false)) {
            return FlowContact.LEGACY;
        }

        // Both cells must actually be wet, with the same flowing-water holder and no upper water.
        WaterCurrent current = new WaterCurrent();
        for (BlockPos pos : new BlockPos[] {first, last}) {
            int level = nativeLevel(world.getBlockState(pos));
            double surface = pos.getY() + (double) FlowLayout.EXPOSED.ownHeight(level);
            if (!(surface >= feet) || !isNativeAir(world.getBlockState(pos.up()).getBlock())
                    || WaterloggedBlockApi.isWaterlogged(world, pos)
                    || WaterloggedBlockApi.isWaterlogged(world, pos.up())) return FlowContact.LEGACY;
            Vec3d flow = nativeFlow(world, pos, level, FlowLayout.EXPOSED);
            if (flow == null) return FlowContact.LEGACY;

            current.add(flow, surface - minY);
        }
        return FlowContact.wet(current.impulse(), false);
    }

    private static FlowContact guardedFlow(World world, AxisAlignedBB bounds, AxisAlignedBB legacy,
                                           double feet, double top) {
        int x = MathHelper.floor(legacy.minX), z = MathHelper.floor(legacy.minZ);
        int endX = MathHelper.ceil(legacy.maxX), endZ = MathHelper.ceil(legacy.maxZ);
        int firstY = MathHelper.floor(feet), endY = MathHelper.ceil(top);
        int guardY = Math.min(firstY, MathHelper.floor(legacy.minY));
        int guardEndY = Math.max(endY, MathHelper.ceil(legacy.maxY));
        if (endX - x > 2 || endZ - z > 2 || guardEndY - guardY > 2) return FlowContact.LEGACY;

        // Guard both boxes, the cap row and the lateral/below stencil before reading any states.
        BlockPos haloMin = new BlockPos(x - 1, guardY - 1, z - 1);
        BlockPos haloMax = new BlockPos(endX, guardEndY, endZ);
        if (!world.isValid(haloMin) || !world.isValid(haloMax) || !world.isAreaLoaded(haloMin, haloMax, false)) {
            return FlowContact.LEGACY;
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        // Keep existing exposed paths and fallbacks. A falling cell in one of the scans
        // can opt into the falling proof; a falling cap outside both scans cannot do so alone.
        FlowLayout layout = guardedLayout(world, pos, x, guardY, z, endX, guardEndY, endZ);
        if (layout == null) return FlowContact.LEGACY;

        WaterCurrent current = new WaterCurrent();
        for (int i = x; i < endX; i++) {
            for (int y = guardY; y < guardEndY; y++) {
                for (int j = z; j < endZ; j++) {
                    pos.setPos(i, y, j);
                    IBlockState state = world.getBlockState(pos);
                    int level = nativeLevel(state);
                    float own = layout.ownHeight(level);
                    if ((Float.isNaN(own) && !isAirOrStone(state.getBlock()))
                            || WaterloggedBlockApi.isWaterlogged(world, pos)) return FlowContact.LEGACY;
                    if (Float.isNaN(own)) continue;

                    BlockPos above = pos.up();
                    IBlockState cap = world.getBlockState(above);
                    boolean full = layout.includes(nativeLevel(cap));
                    if ((!full && !isAirOrStone(cap.getBlock())) || WaterloggedBlockApi.isWaterlogged(world, above)) {
                        return FlowContact.LEGACY;
                    }
                    // Also check water seen only by the legacy box or dry in the modern box;
                    // suppressing its native current must not discard an unproved hook/stencil.
                    Vec3d flow = nativeFlow(world, pos, level, layout);
                    if (flow == null) return FlowContact.LEGACY;
                    double surface = y + (full ? 1D : (double) own);
                    if (y >= firstY && y < endY && surface >= feet) current.add(flow, surface - bounds.minY);
                }
            }
        }
        return current.depth > 0D ? FlowContact.wet(current.impulse(), true) : FlowContact.DRY;
    }

    private static FlowLayout guardedLayout(World world, BlockPos.MutableBlockPos pos,
                                            int x, int y, int z, int endX, int endY, int endZ) {
        boolean covered = false;
        for (int i = x; i < endX; i++) {
            for (int j = z; j < endZ; j++) {
                for (int k = y; k < endY; k++) {
                    pos.setPos(i, k, j);
                    int level = nativeLevel(world.getBlockState(pos));
                    if (level >= FALLING_LEVEL) return FlowLayout.FALLING;
                    if (!covered && FlowLayout.COVERED.includes(level)) {
                        covered = FlowLayout.COVERED.includes(nativeLevel(world.getBlockState(pos.up())));
                    }
                }
            }
        }
        return covered ? FlowLayout.COVERED : null;
    }

    private enum FlowLayout {
        EXPOSED, COVERED, FALLING;

        boolean includes(int level) {
            return level >= (this == EXPOSED ? 1 : 0) && (level < FALLING_LEVEL || this == FALLING);
        }

        float ownHeight(int level) {
            if (!includes(level)) return Float.NaN;
            // LiquidBlock clamps all falling levels to one flowing state: amount 8, FALLING=true.
            return level >= FALLING_LEVEL ? SOURCE_HEIGHT : (8 - level) / 9F;
        }
    }

    private static final class WaterCurrent {
        private double depth, x, y, z;

        void add(Vec3d flow, double cellDepth) {
            // 26.3 visits x/y/z in increasing order. Weight by the running maximum,
            // not by each cell's own depth or by the final maximum applied to all cells.
            depth = Math.max(depth, cellDepth);
            double weight = depth < 0.4D ? depth : 1D;
            x += flow.x * weight;
            y += flow.y * weight;
            z += flow.z * weight;
        }

        Vec3d impulse() {
            double sumSquared = x * x + y * y + z * z;
            if (sumSquared < MIN_CURRENT_SUM_SQUARED) return Vec3d.ZERO;
            double length = Math.sqrt(sumSquared);
            return new Vec3d((x / length) * 0.014D, (y / length) * 0.014D, (z / length) * 0.014D);
        }
    }

    private static Vec3d nativeFlow(World world, BlockPos pos, int level, FlowLayout layout) {
        float ownHeight = layout.ownHeight(level);
        boolean falling = level >= FALLING_LEVEL, wall = false;
        double x = 0D, z = 0D;
        for (EnumFacing side : CURRENT_NEIGHBORS) {
            BlockPos neighbor = pos.offset(side);
            IBlockState state = world.getBlockState(neighbor);
            float height = layout.ownHeight(nativeLevel(state));
            float difference = 0F;
            if (Float.isNaN(height)) {
                if (!isAirOrStone(state.getBlock())) return null;
                BlockPos below = neighbor.down();
                IBlockState lower = world.getBlockState(below);
                if (!isAirOrStone(lower.getBlock())) {
                    // Only exact air proves an open side. Borrow own height from one step down,
                    // with both subtractions in float as in 26.3, not the lower contact height.
                    float lowerHeight = layout.ownHeight(nativeLevel(lower));
                    if (!isNativeAir(state.getBlock()) || Float.isNaN(lowerHeight)) return null;
                    difference = ownHeight - (lowerHeight - SOURCE_HEIGHT);
                }
                if (WaterloggedBlockApi.isWaterlogged(world, below)) return null;
            } else {
                difference = ownHeight - height;
            }
            if (WaterloggedBlockApi.isWaterlogged(world, neighbor)) return null;
            if (falling) {
                BlockPos above = neighbor.up();
                IBlockState upper = world.getBlockState(above);
                if ((!isAirOrStone(upper.getBlock()) && !layout.includes(nativeLevel(upper)))
                        || WaterloggedBlockApi.isWaterlogged(world, above)) return null;
                // In this closed stencil, only exact stone has a sturdy horizontal face.
                // Check the full stencil even after finding one, so extra hooks can veto.
                wall |= isNativeStone(state.getBlock()) || isNativeStone(upper.getBlock());
            }
            if (difference == 0F) continue;
            x += side.getFrontOffsetX() * difference;
            z += side.getFrontOffsetZ() * difference;
        }
        Vec3d horizontal = unitVector(x, 0D, z);
        // Only a fall along a sturdy face adds (0,-6,0), after normalizing the horizontal.
        return wall ? unitVector(horizontal.x, -6D, horizontal.z) : horizontal;
    }

    private static Vec3d unitVector(double x, double y, double z) {
        double length = Math.sqrt(x * x + y * y + z * z);
        return length < (double) 1.0E-5F ? Vec3d.ZERO : new Vec3d(x / length, y / length, z / length);
    }

    private static int nativeLevel(IBlockState state) {
        return isVanillaWater(state.getBlock()) ? state.getValue(BlockLiquid.LEVEL) : -1;
    }

    private static boolean isNativeAir(Block block) {
        return block == Blocks.AIR && block.getClass() == BlockAir.class;
    }

    private static boolean isNativeStone(Block block) {
        return block == Blocks.STONE && block.getClass() == BlockStone.class;
    }

    private static boolean isAirOrStone(Block block) {
        return isNativeAir(block) || isNativeStone(block);
    }

    private static AxisAlignedBB legacyBox(AxisAlignedBB bounds) {
        return bounds.grow(0D, -LEGACY_Y_CONTRACTION, 0D).shrink(INSET);
    }

    static BeeWaterContact sample(World world, AxisAlignedBB bounds) {
        if (world.isRemote) return UNSUPPORTED;
        return sample(bounds, new Cells() {
            private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

            @Override
            public boolean isAreaLoaded(int minX, int minY, int minZ, int endX, int endY, int endZ) {
                // Both engines check the chunk containing ceil(max), even when the block loop excludes it.
                return world.isAreaLoaded(new BlockPos(minX, minY, minZ), new BlockPos(endX, endY, endZ), false);
            }

            @Override
            public Cell at(int x, int y, int z) {
                return classify(world.getBlockState(pos.setPos(x, y, z)));
            }
        });
    }

    private static boolean isVanillaWater(Block block) {
        return (block == Blocks.WATER && block.getClass() == BlockStaticLiquid.class)
                || (block == Blocks.FLOWING_WATER && block.getClass() == BlockDynamicLiquid.class);
    }

    private static Cell classify(IBlockState state) {
        Block block = state.getBlock();
        if (isVanillaWater(block)) return state.getValue(BlockLiquid.LEVEL) == 0 ? Cell.SOURCE : Cell.UNSUPPORTED;
        if (block == Blocks.AIR) return block.getClass() == BlockAir.class ? Cell.EMPTY : Cell.UNSUPPORTED;

        // Even a non-liquid mod block can opt into WATER via isEntityInsideMaterial.
        ResourceLocation id = block.getRegistryName();
        return id != null && "minecraft".equals(id.getResourceDomain()) && !state.getMaterial().isLiquid()
                && !(block instanceof IFluidBlock) && block.getClass().getName().startsWith("net.minecraft.block.")
                ? Cell.EMPTY : Cell.UNSUPPORTED;
    }

    static BeeWaterContact sample(AxisAlignedBB bounds, Cells cells) {
        double minX = bounds.minX + INSET, minY = bounds.minY + INSET, minZ = bounds.minZ + INSET;
        double maxX = bounds.maxX - INSET, maxY = bounds.maxY - INSET, maxZ = bounds.maxZ - INSET;
        if (!(minX < maxX && minY < maxY && minZ < maxZ)) return UNSUPPORTED;
        int firstY = MathHelper.floor(minY), endY = MathHelper.ceil(maxY);

        // Detect unsupported cells in either scan. On small bees the legacy box can extend
        // outside the body because AxisAlignedBB reorders the inverted Y endpoints.
        AxisAlignedBB legacy = legacyBox(bounds);
        int firstGuardY = Math.min(firstY, MathHelper.floor(legacy.minY));
        int endGuardY = Math.max(endY, MathHelper.ceil(legacy.maxY));
        int firstX = MathHelper.floor(minX), endX = MathHelper.ceil(maxX);
        int firstZ = MathHelper.floor(minZ), endZ = MathHelper.ceil(maxZ);
        if (!cells.isAreaLoaded(firstX, firstGuardY, firstZ, endX, endGuardY, endZ)) return UNSUPPORTED;
        double depth = 0D;
        for (int x = firstX; x < endX; x++) {
            for (int z = firstZ; z < endZ; z++) {
                for (int y = firstGuardY; y < endGuardY; y++) {
                    Cell cell = cells.at(x, y, z);
                    if (cell == Cell.UNSUPPORTED) return UNSUPPORTED;
                    if (cell != Cell.SOURCE || y < firstY || y >= endY) continue;

                    Cell above = cells.at(x, y + 1, z);
                    if (above == Cell.UNSUPPORTED) return UNSUPPORTED;
                    double surface = y + (above == Cell.SOURCE ? 1D : (double) SOURCE_HEIGHT);
                    if (surface >= minY) depth = Math.max(depth, surface - bounds.minY);
                }
            }
        }
        return depth > 0D ? new BeeWaterContact(depth) : DRY;
    }
}
