package com.teamresourceful.resourcefulbees.flowhive;

import com.teamresourceful.resourcefulbees.data.LegacyFluidIds;
import com.teamresourceful.resourcefulbees.beehouse.TileBeeHouse;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.EntityList;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.capability.IFluidHandler;
import xy177.farmersfuturedelight.common.entity.EntityBee;

public final class TileFlowHive extends TileBeeHouse {
    public static final int CAPACITY = 32000;
    public static final int BEE_CAPACITY = 6;
    private static final int NECTAR_OCCUPATION_TICKS = 300;
    private final NativeBeeSupport nativeBees = new NativeBeeSupport(NECTAR_OCCUPATION_TICKS, this::fillFromBee);
    private final FluidTank nectar = new FluidTank(CAPACITY) {
        @Override protected void onContentsChanged() {
            if (getWorld() != null && !getWorld().isRemote) occupantsChanged();
        }
    };

    public TileFlowHive() { nectar.setCanFill(false); }

    // Player container interactions only: upstream does not register a fluid block capability here.
    public IFluidHandler tank() { return nectar; }
    @Override protected int capacity() { return BEE_CAPACITY; }
    @Override protected int maxSavedOccupants() { return BEE_CAPACITY; }
    @Override protected NativeBeeSupport nativeBeeSupport() { return nativeBees; }
    @Override protected int occupationTime(EntityResourcefulBee bee) {
        return bee.hasNectar() ? NECTAR_OCCUPATION_TICKS : bee.definition().hiveTime() / 2;
    }
    @Override protected void deliverNectar(EntityResourcefulBee bee) { fillFromBee(bee); }

    private void fillFromBee(EntityBee bee) {
        FluidStack result = FlowHiveRecipes.output(EntityList.getKey(bee));
        if (result != null) nectar.fillInternal(result, true);
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        super.writeToNBT(tag);
        tag.setTag("Nectar", nectar.writeToNBT(new NBTTagCompound()));
        return tag;
    }

    @Override public void readFromNBT(NBTTagCompound tag) {
        super.readFromNBT(tag);
        nectar.readFromNBT(LegacyFluidIds.migrateHoney(tag.getCompoundTag("Nectar")));
    }

    @Override public NBTTagCompound getUpdateTag() { return writeToNBT(new NBTTagCompound()); }
    @Override public SPacketUpdateTileEntity getUpdatePacket() { return new SPacketUpdateTileEntity(pos, 0, getUpdateTag()); }
    @Override public void onDataPacket(NetworkManager network, SPacketUpdateTileEntity update) { handleUpdateTag(update.getNbtCompound()); }
}
