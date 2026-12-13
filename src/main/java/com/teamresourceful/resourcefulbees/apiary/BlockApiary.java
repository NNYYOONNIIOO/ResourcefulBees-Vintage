package com.teamresourceful.resourcefulbees.apiary;

import com.teamresourceful.resourcefulbees.beehouse.BlockBeeHouse;
import com.teamresourceful.resourcefulbees.network.PortGui;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;

public final class BlockApiary extends BlockBeeHouse {
    private final ApiaryTier tier;

    public BlockApiary(ApiaryTier tier) { super(5F, 6F, PortGui.APIARY); this.tier = tier; }
    public ApiaryTier tier() { return tier; }
    @Override public MapColor getMapColor(IBlockState state, IBlockAccess world, BlockPos pos) { return MapColor.WOOD; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileApiary(); }

    @Override @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, @Nullable World world, List<String> tooltip, ITooltipFlag flags) {
        NBTTagCompound payload = stack.getSubCompound("BlockEntityTag");
        int stored = payload == null ? 0 : payload.getTagList("Bees", Constants.NBT.TAG_COMPOUND).tagCount();
        tooltip.add(TextFormatting.GRAY + I18n.format("tooltip.resourcefulbees.apiary.stored", stored));
        tooltip.add(TextFormatting.GOLD + I18n.format("tooltip.resourcefulbees.apiary.max_bees", tier.capacity()));
        String signedPercent = String.format(Locale.ROOT, "%+d", tier.timeModificationPercent());
        tooltip.add(TextFormatting.GOLD + I18n.format("tooltip.resourcefulbees.apiary.hive_time", signedPercent));
    }

    @Override protected ItemStack drop(@Nullable TileEntity tile) {
        ItemStack stack = new ItemStack(this);
        if (tile instanceof TileApiary && ((TileApiary) tile).hasContents()) {
            NBTTagCompound payload = tile.writeToNBT(new NBTTagCompound());
            payload.removeTag("x");
            payload.removeTag("y");
            payload.removeTag("z");
            stack.setTagInfo("BlockEntityTag", payload);
        }
        return stack;
    }
}
