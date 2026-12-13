package com.teamresourceful.resourcefulbees.breeder;

import com.teamresourceful.resourcefulbees.beehouse.BlockBeeHouse;
import com.teamresourceful.resourcefulbees.network.PortGui;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.Explosion;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

import javax.annotation.Nullable;
import java.util.List;

public final class BlockBreeder extends BlockBeeHouse {
    public BlockBreeder() { super(1F, 1F, PortGui.BREEDER); }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileBreeder(); }

    @Override @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, @Nullable World world, List<String> tooltip, ITooltipFlag flags) {
        tooltip.add(TextFormatting.GOLD + I18n.format("block.resourcefulbees.apiary_breeder.tooltip.info.1", 2400));
        tooltip.add(TextFormatting.GOLD + I18n.format("block.resourcefulbees.apiary_breeder.tooltip.info.2"));
    }

    @Override public boolean canDropFromExplosion(Explosion explosion) { return false; }

    @Override public void onBlockExploded(World world, BlockPos pos, Explosion explosion) {
        IBlockState state = world.getBlockState(pos);
        if (state.getBlock() != this) return;
        // The generated breeder pool has no survives_explosion condition. Capture the inventory before removing the tile.
        dropBlockAsItemWithChance(world, pos, state, 1F, 0);
        super.onBlockExploded(world, pos, explosion);
    }

    @Override protected ItemStack drop(@Nullable TileEntity tile) {
        ItemStack stack = new ItemStack(this);
        if (tile instanceof TileBreeder && ((TileBreeder) tile).hasItems()) {
            // Upstream copy_components saves only minecraft:container, not in-flight timers.
            NBTTagCompound payload = new NBTTagCompound();
            payload.setTag("Items", ((TileBreeder) tile).inventoryTag());
            stack.setTagInfo("BlockEntityTag", payload);
        }
        return stack;
    }
}
