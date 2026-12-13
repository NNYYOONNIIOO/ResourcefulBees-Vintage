package com.teamresourceful.resourcefulbees.honey;

import com.teamresourceful.resourcefulbees.data.HoneyDefinition;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import java.util.Random;

public final class BlockCustomHoney extends Block {
    private static final AxisAlignedBB SHAPE = new AxisAlignedBB(0.0625, 0, 0.0625, 0.9375, 0.9375, 0.9375);
    private final HoneyDefinition.Solid properties;

    public BlockCustomHoney(HoneyDefinition.Solid properties) {
        super(Material.CLAY, MapColor.ADOBE);
        this.properties = properties;
        setHardness(0F);
        setLightOpacity(0);
        setSoundType(new SoundType(1F, 1F, FFDSounds.HONEY_BLOCK_BREAK, FFDSounds.HONEY_BLOCK_STEP,
                FFDSounds.HONEY_BLOCK_PLACE, FFDSounds.HONEY_BLOCK_HIT, FFDSounds.HONEY_BLOCK_FALL));
        setCreativeTab(CreativeTabs.BUILDING_BLOCKS);
    }

    public float jumpFactor() { return properties.jump; }

    @Override
    public boolean isOpaqueCube(IBlockState state) { return false; }

    @Override
    public boolean isFullCube(IBlockState state) { return false; }

    @Override
    public boolean isStickyBlock(IBlockState state) { return true; }

    @Override
    public BlockRenderLayer getBlockLayer() { return BlockRenderLayer.TRANSLUCENT; }

    @Override
    public boolean shouldSideBeRendered(IBlockState state, IBlockAccess world, BlockPos pos, EnumFacing side) {
        return world.getBlockState(pos.offset(side)).getBlock() != this && super.shouldSideBeRendered(state, world, pos, side);
    }

    @Override
    public AxisAlignedBB getCollisionBoundingBox(IBlockState state, IBlockAccess world, BlockPos pos) { return SHAPE; }

    @Override
    public void onEntityWalk(World world, BlockPos pos, Entity entity) {
        entity.motionX *= properties.speed;
        entity.motionZ *= properties.speed;
    }

    @Override
    public void onFallenUpon(World world, BlockPos pos, Entity entity, float distance) {
        entity.playSound(FFDSounds.HONEY_BLOCK_SLIDE, 1F, 1F);
        if (!world.isRemote) PortNetwork.honeyContact(entity, true);
        entity.fall(distance, 0.2F);
    }

    @Override
    public void onEntityCollidedWithBlock(World world, BlockPos pos, IBlockState state, Entity entity) {
        double previousY = entity.motionY / 0.98F + 0.08D;
        if (entity.onGround || entity.posY > pos.getY() + 0.9375 - 1.0E-7D || previousY >= -0.08D) return;
        double edge = 0.4375D + entity.width / 2F;
        if (Math.abs(pos.getX() + 0.5D - entity.posX) + 1.0E-7D <= edge
                && Math.abs(pos.getZ() + 0.5D - entity.posZ) + 1.0E-7D <= edge) return;
        if (previousY < -0.13D) {
            entity.motionX *= -0.05D / previousY;
            entity.motionZ *= -0.05D / previousY;
        }
        entity.motionY = (-0.05D - 0.08D) * 0.98F;
        entity.fallDistance = 0F;
        if (entity instanceof EntityLivingBase || entity instanceof EntityMinecart || entity instanceof EntityTNTPrimed || entity instanceof EntityBoat) {
            if (world.rand.nextInt(5) == 0) entity.playSound(FFDSounds.HONEY_BLOCK_SLIDE, 1F, 1F);
            if (!world.isRemote && world.rand.nextInt(5) == 0) PortNetwork.honeyContact(entity, false);
        }
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void randomDisplayTick(IBlockState state, World world, BlockPos pos, Random random) {
        if (properties.tint.animated()) world.markBlockRangeForRenderUpdate(pos, pos);
    }
}
