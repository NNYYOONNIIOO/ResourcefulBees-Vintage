package com.teamresourceful.resourcefulbees.honey;

import com.teamresourceful.resourcefulbees.data.LegacyColor;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.material.MaterialLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.fluids.BlockFluidClassic;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import javax.annotation.Nullable;
import java.util.Random;

public final class BlockHoneyLiquid extends BlockFluidClassic {
    private final LegacyColor tint;
    private final boolean swim, drown, push, extinguish, supportsBoating;
    final boolean hydratesFarmland;

    public BlockHoneyLiquid(Fluid fluid, LegacyColor tint, boolean sources, boolean swim,
                            boolean drown, boolean push, boolean extinguish, boolean supportsBoating, boolean hydratesFarmland) {
        // Vanilla water-only paths (mixing, buckets, etc.) are separate from hydration and boating.
        super(fluid, new MaterialLiquid(MapColor.ADOBE));
        this.tint = tint;
        this.swim = swim;
        this.drown = drown;
        this.push = push;
        this.extinguish = extinguish;
        this.supportsBoating = supportsBoating;
        this.hydratesFarmland = hydratesFarmland;
        if (hydratesFarmland) {
            HoneyFarmlandHydration.enable();
            HoneyReedTiming.enable();
            HoneyConcreteHardening.enable();
            HoneySpongeAbsorption.enable();
        }
        canCreateSources = sources;
        tickRate = 30;
    }

    boolean supportsBoating() {
        return supportsBoating;
    }

    boolean pushesEntities() {
        return push;
    }

    boolean allowsSupplementalWetness() {
        // Forge's material callback gates contact on swim; handleWaterMovement
        // applies the wet, fall-distance, and extinguish effects to every hit.
        return swim;
    }

    float surfaceHeight(IBlockState state, IBlockAccess world, BlockPos pos) {
        if (world.getBlockState(pos.up()).getBlock() == this) return 1F;
        // The 26.3 surface uses amount/9, not Forge's filled-percentage approximation.
        return Math.max(1, quantaPerBlock - state.getValue(LEVEL)) / (quantaPerBlock + 1F);
    }

    public float cameraSurfaceHeight(IBlockState state, IBlockAccess world, BlockPos pos) {
        // 26.3 FluidState.getHeightForCamera lifts only covered sources to a full block.
        BlockPos above = pos.up();
        if (state.getValue(LEVEL) == 0 && world.getBlockState(above).isSideSolid(world, above, EnumFacing.DOWN)) return 1F;
        return surfaceHeight(state, world, pos);
    }

    @Override
    @Nullable
    public Boolean isEntityInsideMaterial(IBlockAccess world, BlockPos pos, IBlockState state, Entity entity,
                                          double yToTest, Material material, boolean testingHead) {
        if (material != Material.WATER) return null;
        if (testingHead) {
            if (!drown) return false;
            return yToTest <= pos.getY() + (double) cameraSurfaceHeight(state, world, pos);
        }
        if (!swim) return false;
        AxisAlignedBB body = entity.getEntityBoundingBox();
        // Items already use this test. For ordinary living entities, correct the
        // cells Forge actually visits without widening its shorter water query.
        // Keep FFD bees and resource bees on their existing contact path.
        if (entity instanceof EntityItem || (entity instanceof EntityLivingBase && !(entity instanceof EntityBee))) {
            AxisAlignedBB box = body.shrink(0.001D);
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            return box.intersects(x, y, z, x + 1D, y + 1D, z + 1D)
                    && box.minY <= y + (double) surfaceHeight(state, world, pos);
        }
        return body.minY < pos.getY() + getFilledPercentage(world, pos);
    }

    @Override
    public Vec3d modifyAcceleration(World world, BlockPos pos, Entity entity, Vec3d vector) {
        // Honey has a separate, depth-aware current in HoneyCurrentHooks. Do not add
        // it to Forge's shared 0.014 water vector or change the contact predicate.
        return vector;
    }

    @Override
    public void onEntityCollidedWithBlock(World world, BlockPos pos, IBlockState state, Entity entity) {
        if (extinguish) entity.extinguish();
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void randomDisplayTick(IBlockState state, World world, BlockPos pos, Random random) {
        if (tint.animated()) world.markBlockRangeForRenderUpdate(pos, pos);
    }
}
