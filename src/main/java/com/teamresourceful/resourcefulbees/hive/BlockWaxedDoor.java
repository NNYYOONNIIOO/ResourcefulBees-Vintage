package com.teamresourceful.resourcefulbees.hive;

import net.minecraft.block.BlockDoor;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.Random;

/** Vanilla two-part wooden door; the vanilla item lookup is hardcoded to vanilla doors. */
public final class BlockWaxedDoor extends BlockDoor {
    public BlockWaxedDoor() {
        super(Material.WOOD);
        setSoundType(SoundType.WOOD);
    }

    @Override
    public Item getItemDropped(IBlockState state, Random random, int fortune) {
        return state.getValue(HALF) == EnumDoorHalf.LOWER ? Item.REGISTRY.getObject(getRegistryName()) : Items.AIR;
    }

    @Override
    public ItemStack getItem(World world, BlockPos pos, IBlockState state) {
        return new ItemStack(Item.REGISTRY.getObject(getRegistryName()));
    }
}
