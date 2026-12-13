package com.teamresourceful.resourcefulbees.creative;

import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import java.util.function.Supplier;

public final class BlockCreativeMachine extends Block {
    private final Supplier<? extends TileEntity> tile;

    public BlockCreativeMachine(Supplier<? extends TileEntity> tile) {
        super(Material.IRON);
        this.tile = tile;
        setHardness(2F);
        setResistance(2F);
        setSoundType(SoundType.METAL);
    }

    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return tile.get(); }
}
