package com.teamresourceful.resourcefulbees.beebox;

import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Enchantments;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.StatList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.event.ForgeEventFactory;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public final class BlockBeeBox extends Block {
    private final boolean temporary;

    public BlockBeeBox(boolean temporary) {
        super(Material.WOOD);
        this.temporary = temporary;
        setHardness(0.5F);
        setResistance(0.5F);
        setSoundType(SoundType.WOOD);
        setCreativeTab(CreativeTabs.TOOLS);
    }

    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileBeeBox(); }

    @Override public Item getItemDropped(IBlockState state, Random random, int fortune) {
        return temporary ? net.minecraft.init.Items.AIR : Item.getItemFromBlock(this);
    }

    @Override public void onBlockPlacedBy(World world, BlockPos pos, IBlockState state, @Nullable EntityLivingBase placer, ItemStack stack) {
        super.onBlockPlacedBy(world, pos, state, placer, stack);
        TileEntity tile = world.getTileEntity(pos);
        if (!world.isRemote && tile instanceof TileBeeBox) ((TileBeeBox) tile).takeFrom(stack);
    }

    @Override public void onBlockHarvested(World world, BlockPos pos, IBlockState state, EntityPlayer player) {
        super.onBlockHarvested(world, pos, state, player);
        if (world.isRemote || !player.capabilities.isCreativeMode || !world.getGameRules().getBoolean("doTileDrops")) return;
        TileEntity tile = world.getTileEntity(pos);
        if (tile instanceof TileBeeBox && ((TileBeeBox) tile).beeCount() > 0) {
            EntityItem drop = new EntityItem(world, pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D,
                    ((TileBeeBox) tile).portableDrop(this));
            drop.setDefaultPickupDelay();
            world.spawnEntity(drop);
        }
    }

    @Override public void harvestBlock(World world, EntityPlayer player, BlockPos pos, IBlockState state, @Nullable TileEntity tile, ItemStack tool) {
        if (world.isRemote) return;
        if (!player.isSneaking() && !temporary) {
            super.harvestBlock(world, player, pos, state, tile, tool);
        } else {
            player.addStat(StatList.getBlockStats(this));
            player.addExhaustion(0.005F);
            if (player.isSneaking()) {
                List<ItemStack> drops = new ArrayList<>(1);
                drops.add(tile instanceof TileBeeBox ? ((TileBeeBox) tile).portableDrop(this) : new ItemStack(this));
                int fortune = EnchantmentHelper.getEnchantmentLevel(Enchantments.FORTUNE, tool);
                float chance = ForgeEventFactory.fireBlockHarvesting(drops, world, pos, state, fortune, 1F, false, player);
                for (ItemStack drop : drops) if (world.rand.nextFloat() <= chance) spawnAsEntity(world, pos, drop);
            }
        }
        if (!player.isSneaking() && tile instanceof TileBeeBox) ((TileBeeBox) tile).summon();
    }
}
