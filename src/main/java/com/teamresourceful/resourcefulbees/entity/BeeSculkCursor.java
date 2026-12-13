package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import net.minecraft.block.Block;
import net.minecraft.block.BlockRedSandstone;
import net.minecraft.block.BlockSandStone;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.util.Constants.NBT;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.block.BlockSculkVein;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDSounds;
import xy177.farmersfuturedelight.common.vibration.SculkSpread;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;

/**
 * Bee-only adaptation of FFD's level cursor (xy177, MIT; see META-INF/LICENSE-FFD-SCULK).
 * The native cursor is final and uses its static substrate rule for both conversion and movement.
 * Keep the level update order and native block APIs; do not bring over the worldgen path.
 */
final class BeeSculkCursor {
    private static final int CHARGE_DECAY_RATE = 10;
    private static final int ADDITIONAL_DECAY_RATE = 5;
    private static final int GROWTH_COST = 10;
    private static final int NO_GROWTH_RADIUS = 4;
    private static final int GROWTH_DECAY_RADIUS = 24;
    private static final double SHAPE_EPSILON = 1.0E-7D;
    private static final List<BlockPos> NEIGHBORS = movementOffsets();
    private static final Predicate<IBlockState> NO_SNAPSHOT = BeeSculkCursor::fallbackSubstrate;

    BlockPos pos;
    int charge;
    int faces = -1;
    private int delay;
    private int life = 1;

    BeeSculkCursor(BlockPos pos, int charge) {
        this.pos = pos.toImmutable();
        this.charge = charge;
    }

    static boolean isReplaceableSubstrate(IBlockState state) {
        return activeSubstrates().test(state);
    }

    private static Predicate<IBlockState> activeSubstrates() {
        Predicate<IBlockState> active = BeeTraitRuntime.serverSculkSubstrates();
        return active == null ? NO_SNAPSHOT : active;
    }

    private static boolean fallbackSubstrate(IBlockState state) {
        Block block = state.getBlock();
        // 26.3 tags ordinary sandstone, not the separate cut/chiseled/smooth blocks.
        // 1.12's SMOOTH metadata is the old name for cut sandstone.
        if (block == Blocks.SANDSTONE) return state.getValue(BlockSandStone.TYPE) == BlockSandStone.EnumType.DEFAULT;
        if (block == Blocks.RED_SANDSTONE) return state.getValue(BlockRedSandstone.TYPE) == BlockRedSandstone.EnumType.DEFAULT;
        // The rest of the pinned level table is exactly the representable 26.3 tag subset.
        return SculkSpread.isReplaceableSubstrate(state);
    }

    void update(World world, BlockPos origin) {
        if (!world.isBlockLoaded(pos, false)) return;
        if (delay > 0) {
            --delay;
            return;
        }

        // Conversion and movement must see the same immutable server generation for this update.
        Predicate<IBlockState> substrates = activeSubstrates();
        Random random = world.rand;
        IBlockState state = world.getBlockState(pos);
        boolean sculk = isSculk(state);
        int veins = BlockSculkVein.mask(state);
        if (growVeins(world, pos, veins, faces, !sculk && veins == 0 && faces != 0)) {
            playSpread(world, pos);
            if (!sculk) veins = BlockSculkVein.mask(world.getBlockState(pos));
        }
        if (veins != 0) {
            if (replaceSubstrate(world, pos, veins, random, substrates)) --charge;
            else if (random.nextInt(CHARGE_DECAY_RATE) == 0) charge /= 2;
        } else if (sculk) {
            charge = chargeOnSculk(world, pos, origin, charge, random);
        } else if (life == 0) {
            charge = 0;
        }
        if (charge == 0) {
            if (veins != 0) discharge(world, pos);
            return;
        }
        BlockPos target = movement(world, pos, random, substrates);
        if (!target.equals(pos)) {
            if (veins != 0) discharge(world, pos);
            pos = target;
        }
        IBlockState arrival = world.getBlockState(pos);
        if (arrival.getBlock() instanceof BlockSculkVein || isSculk(arrival)) faces = BlockSculkVein.mask(arrival);
        life = veins != 0 || sculk ? 1 : 0;
        delay = 1;
    }

    private static boolean growVeins(World world, BlockPos pos, int veins, int previousFaces, boolean sameOnly) {
        boolean changed = false;
        if (sameOnly && previousFaces > 0) {
            IBlockState state = world.getBlockState(pos);
            if (state.getMaterial() != Material.AIR && !BlockSculkVein.isSourceWater(state)) return false;
            for (EnumFacing face : EnumFacing.VALUES) {
                if ((previousFaces & BlockSculkVein.bit(face)) != 0) {
                    changed |= BlockSculkVein.growFace(world, pos, face, false);
                }
            }
            return changed;
        }
        for (EnumFacing source : EnumFacing.VALUES) {
            if (veins != 0 && (veins & BlockSculkVein.bit(source)) == 0) continue;
            for (EnumFacing toward : EnumFacing.VALUES) {
                if (toward.getAxis() == source.getAxis() || (veins & BlockSculkVein.bit(toward)) != 0) continue;
                if (growFace(world, pos, pos, toward) || (!sameOnly && growAdjacentFace(world, pos, source, toward))) {
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static boolean growAdjacentFace(World world, BlockPos pos, EnumFacing source, EnumFacing toward) {
        BlockPos adjacent = pos.offset(toward);
        return growFace(world, pos, adjacent, source)
                || growFace(world, pos, adjacent.offset(source), toward.getOpposite());
    }

    private static boolean growFace(World world, BlockPos start, BlockPos target, EnumFacing face) {
        if (!world.isBlockLoaded(target, false) || !world.isBlockLoaded(target.offset(face), false)) return false;
        Block support = world.getBlockState(target.offset(face)).getBlock();
        if (support == FFDBlocks.SCULK || support == FFDBlocks.SCULK_CATALYST || support == Blocks.PISTON_EXTENSION) return false;
        if (start.distanceSq(target) == 2 && !openSide(world, start, face.getOpposite())) return false;
        return BlockSculkVein.growFace(world, target, face, true);
    }

    private static boolean replaceSubstrate(World world, BlockPos pos, int veins, Random random,
                                            Predicate<IBlockState> substrates) {
        List<EnumFacing> order = new ArrayList<>(Arrays.asList(EnumFacing.VALUES));
        Collections.shuffle(order, random);
        for (EnumFacing face : order) {
            if ((veins & BlockSculkVein.bit(face)) == 0) continue;
            BlockPos support = pos.offset(face);
            if (!world.isBlockLoaded(support, false)) continue;
            IBlockState previous = world.getBlockState(support);
            if (!substrates.test(previous)) continue;
            // FFD sculk is a full cube. Capture the actual old collision boxes while its state
            // and neighbours still describe the old shape, not a compound block's envelope.
            AxisAlignedBB sculk = new AxisAlignedBB(support);
            List<AxisAlignedBB> occupied = new ArrayList<>();
            previous.addCollisionBoxToList(world, support, sculk, occupied, null, false);
            if (!world.setBlockState(support, FFDBlocks.SCULK.getDefaultState(), 3)) continue;
            liftFromAddedCollision(world, sculk, occupied);
            playSpread(world, support);
            growVeins(world, support, 0, 0, false);
            for (EnumFacing adjacent : EnumFacing.VALUES) {
                if (adjacent != face.getOpposite()) discharge(world, support.offset(adjacent));
            }
            return true;
        }
        return false;
    }

    private static void liftFromAddedCollision(World world, AxisAlignedBB sculk, List<AxisAlignedBB> occupied) {
        List<AxisAlignedBB> added = Collections.singletonList(sculk);
        for (AxisAlignedBB existing : occupied) {
            List<AxisAlignedBB> remainder = new ArrayList<>();
            for (AxisAlignedBB part : added) subtract(part, existing, remainder);
            if (remainder.isEmpty()) return;
            added = remainder;
        }
        AxisAlignedBB bounds = added.get(0);
        for (int i = 1; i < added.size(); ++i) bounds = bounds.union(added.get(i));

        // Match pushEntitiesUp: one query of the difference's bounds, excluding spectators,
        // then one descent from a block above each candidate against the added volume only.
        for (Entity entity : world.getEntitiesWithinAABBExcludingEntity(null, bounds)) {
            AxisAlignedBB raised = entity.getEntityBoundingBox().offset(0D, 1D, 0D);
            double descent = -1D;
            for (AxisAlignedBB part : added) {
                double gap = part.maxY - raised.minY;
                if (gap <= SHAPE_EPSILON
                        && part.maxX > raised.minX + SHAPE_EPSILON && part.minX <= raised.maxX - SHAPE_EPSILON
                        && part.maxZ > raised.minZ + SHAPE_EPSILON && part.minZ <= raised.maxZ - SHAPE_EPSILON) {
                    descent = Math.max(descent, gap);
                }
            }
            if (descent > -1D) entity.setPositionAndUpdate(entity.posX, entity.posY + (1D + descent), entity.posZ);
        }
    }

    private static void subtract(AxisAlignedBB box, AxisAlignedBB existing, List<AxisAlignedBB> remainder) {
        double x0 = Math.max(box.minX, existing.minX), x1 = Math.min(box.maxX, existing.maxX);
        double y0 = Math.max(box.minY, existing.minY), y1 = Math.min(box.maxY, existing.maxY);
        double z0 = Math.max(box.minZ, existing.minZ), z1 = Math.min(box.maxZ, existing.maxZ);
        if (x0 >= x1 || y0 >= y1 || z0 >= z1) {
            remainder.add(box);
            return;
        }
        // Partition the part around the intersection, narrowing the other axes at each cut.
        addBox(remainder, box.minX, box.minY, box.minZ, x0, box.maxY, box.maxZ);
        addBox(remainder, x1, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
        addBox(remainder, x0, box.minY, box.minZ, x1, y0, box.maxZ);
        addBox(remainder, x0, y1, box.minZ, x1, box.maxY, box.maxZ);
        addBox(remainder, x0, y0, box.minZ, x1, y1, z0);
        addBox(remainder, x0, y0, z1, x1, y1, box.maxZ);
    }

    private static void addBox(List<AxisAlignedBB> boxes, double x0, double y0, double z0,
                               double x1, double y1, double z1) {
        if (x0 < x1 && y0 < y1 && z0 < z1) boxes.add(new AxisAlignedBB(x0, y0, z0, x1, y1, z1));
    }

    private static void discharge(World world, BlockPos pos) {
        if (!world.isBlockLoaded(pos, false)) return;
        IBlockState state = world.getBlockState(pos);
        int mask = BlockSculkVein.mask(state);
        int remaining = mask;
        for (EnumFacing face : EnumFacing.VALUES) {
            BlockPos support = pos.offset(face);
            if ((remaining & BlockSculkVein.bit(face)) != 0 && world.isBlockLoaded(support, false)
                    && isSculk(world.getBlockState(support))) remaining &= ~BlockSculkVein.bit(face);
        }
        if (remaining == mask) return;
        if (remaining == 0) WaterloggedBlockApi.restoreFluid(world, pos, state, 3);
        else world.setBlockState(pos, BlockSculkVein.stateFor(remaining, WaterloggedBlockApi.isWaterlogged(world, pos)), 3);
    }

    private static BlockPos movement(World world, BlockPos pos, Random random, Predicate<IBlockState> substrates) {
        List<BlockPos> offsets = new ArrayList<>(NEIGHBORS);
        Collections.shuffle(offsets, random);
        BlockPos result = pos;
        for (BlockPos offset : offsets) {
            BlockPos target = pos.add(offset);
            if (!world.isBlockLoaded(target, false)) continue;
            IBlockState state = world.getBlockState(target);
            int mask = BlockSculkVein.mask(state);
            if ((mask != 0 || isSculk(state)) && openPath(world, pos, offset)) {
                result = target;
                if (hasSubstrateAccess(world, target, mask, substrates)) break;
            }
        }
        return result;
    }

    private static boolean hasSubstrateAccess(World world, BlockPos pos, int mask, Predicate<IBlockState> substrates) {
        for (EnumFacing face : EnumFacing.VALUES) {
            BlockPos support = pos.offset(face);
            if ((mask & BlockSculkVein.bit(face)) != 0 && world.isBlockLoaded(support, false)
                    && substrates.test(world.getBlockState(support))) return true;
        }
        return false;
    }

    private static boolean openPath(World world, BlockPos from, BlockPos offset) {
        return offset.distanceSq(BlockPos.ORIGIN) == 1
                || (offset.getX() != 0 && openSide(world, from, offset.getX() > 0 ? EnumFacing.EAST : EnumFacing.WEST))
                || (offset.getY() != 0 && openSide(world, from, offset.getY() > 0 ? EnumFacing.UP : EnumFacing.DOWN))
                || (offset.getZ() != 0 && openSide(world, from, offset.getZ() > 0 ? EnumFacing.SOUTH : EnumFacing.NORTH));
    }

    private static boolean openSide(World world, BlockPos pos, EnumFacing face) {
        return world.isBlockLoaded(pos.offset(face), false) && !BlockSculkVein.hasSupport(world, pos, face);
    }

    private static List<BlockPos> movementOffsets() {
        List<BlockPos> offsets = new ArrayList<>(18);
        for (BlockPos offset : BlockPos.getAllInBox(new BlockPos(-1, -1, -1), new BlockPos(1, 1, 1))) {
            int distance = Math.abs(offset.getX()) + Math.abs(offset.getY()) + Math.abs(offset.getZ());
            if (distance == 1 || distance == 2) offsets.add(offset);
        }
        return offsets;
    }

    private static int chargeOnSculk(World world, BlockPos pos, BlockPos origin, int charge, Random random) {
        if (random.nextInt(CHARGE_DECAY_RATE) != 0) return charge;
        double distance = Math.sqrt(pos.distanceSq(origin));
        if (distance < NO_GROWTH_RADIUS || !canPlaceGrowth(world, pos)) {
            if (random.nextInt(ADDITIONAL_DECAY_RATE) != 0) return charge;
            double falloff = (distance - NO_GROWTH_RADIUS) / (GROWTH_DECAY_RADIUS - NO_GROWTH_RADIUS);
            double factor = Math.min(1.0, falloff * falloff);
            return charge - (distance < NO_GROWTH_RADIUS ? 1 : Math.max(1, (int) (charge * factor * 0.5)));
        }
        if (random.nextInt(GROWTH_COST) < charge) {
            BlockPos growth = pos.up();
            boolean waterlogged = BlockSculkVein.isSourceWater(world.getBlockState(growth));
            IBlockState state = SculkSpread.growth(random, false, waterlogged);
            if (world.setBlockState(growth, state, 3)) {
                world.playSound(null, pos, state.getBlock().getSoundType(state, world, growth, null).getPlaceSound(),
                        SoundCategory.BLOCKS, 1.0F, 1.0F);
            }
        }
        return Math.max(0, charge - GROWTH_COST);
    }

    private static boolean canPlaceGrowth(World world, BlockPos pos) {
        IBlockState above = world.getBlockState(pos.up());
        if (above.getMaterial() != Material.AIR && !BlockSculkVein.isSourceWater(above)) return false;
        int count = 0;
        for (BlockPos nearby : BlockPos.getAllInBoxMutable(pos.add(-4, 0, -4), pos.add(4, 2, 4))) {
            if (!world.isBlockLoaded(nearby, false)) continue;
            Block growth = world.getBlockState(nearby).getBlock();
            if ((growth == FFDBlocks.SCULK_SENSOR || growth == FFDBlocks.SCULK_SHRIEKER) && ++count > 2) return false;
        }
        return true;
    }

    private static boolean isSculk(IBlockState state) {
        return state.getBlock() == FFDBlocks.SCULK;
    }

    private static void playSpread(World world, BlockPos pos) {
        world.playSound(null, pos, FFDSounds.SCULK_SPREAD, SoundCategory.BLOCKS, 1.0F, 1.0F);
    }

    void absorb(BeeSculkCursor other) {
        charge += other.charge;
        delay = Math.min(delay, other.delay);
    }

    // Keep the exact saved fields of the old FFD cursor; no entity NBT migration is needed.
    NBTTagCompound write() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setLong("Pos", pos.toLong());
        tag.setInteger("Charge", charge);
        tag.setInteger("Faces", faces);
        tag.setInteger("Delay", delay);
        tag.setInteger("Life", life);
        return tag;
    }

    @Nullable
    static BeeSculkCursor read(NBTTagCompound tag) {
        if (!tag.hasKey("Pos", NBT.TAG_LONG) || !tag.hasKey("Charge", NBT.TAG_INT)
                || !tag.hasKey("Faces", NBT.TAG_INT) || !tag.hasKey("Delay", NBT.TAG_INT)
                || !tag.hasKey("Life", NBT.TAG_INT)) return null;
        int charge = tag.getInteger("Charge");
        if (charge < 1 || charge > SculkSpread.MAX_CHARGE) return null;
        BeeSculkCursor cursor = new BeeSculkCursor(BlockPos.fromLong(tag.getLong("Pos")), charge);
        cursor.faces = Math.max(-1, Math.min(63, tag.getInteger("Faces")));
        cursor.delay = Math.max(0, Math.min(1, tag.getInteger("Delay")));
        cursor.life = Math.max(0, Math.min(1, tag.getInteger("Life")));
        return cursor;
    }
}
