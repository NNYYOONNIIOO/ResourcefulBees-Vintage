package com.teamresourceful.resourcefulbees.apiary;

import com.teamresourceful.resourcefulbees.beehouse.TileBeeHouse;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.HiveRecipes;
import com.teamresourceful.resourcefulbees.item.ItemPollen;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.ItemStackHandler;

import javax.annotation.Nullable;

public final class TileApiary extends TileBeeHouse {
    public static final int SLOTS = 28;
    private static final int FIRST_OUTPUT = 1;
    private final Inventory inventory = new Inventory();

    public ApiaryTier tier() {
        Block block = getBlockType();
        return block instanceof BlockApiary ? ((BlockApiary) block).tier() : ApiaryTier.ONE;
    }

    public ItemStackHandler items() { return inventory; }

    @Override protected int capacity() { return tier().capacity(); }
    @Override protected int maxSavedOccupants() { return ApiaryTier.FOUR.capacity(); }
    @Override protected int occupationTime(EntityResourcefulBee bee) { return tier().duration(bee.definition().hiveTime(), bee.hasNectar()); }

    @Override protected void deliverNectar(EntityResourcefulBee bee) {
        ApiaryTier tier = tier();
        ItemStack output = HiveRecipes.apiaryOutput(tier, bee);
        if (output.isEmpty()) return;
        inventory.insertOutput(output);
        if (inventory.getStackInSlot(0).getItem() == ApiaryContent.POLLEN_UPGRADE) {
            for (int i = 0; i < tier.pollenRolls(); i++) {
                if (world.rand.nextDouble() <= tier.pollenChance()) inventory.insertOutput(ItemPollen.apiaryOutput(world.rand));
            }
        }
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        super.writeToNBT(tag);
        tag.setTag("Items", inventory.serializeNBT());
        return tag;
    }

    @Override public void readFromNBT(NBTTagCompound tag) {
        super.readFromNBT(tag);
        NBTTagCompound items = tag.getCompoundTag("Items").copy();
        items.setInteger("Size", SLOTS);
        inventory.deserializeNBT(items);
    }

    @Override public NBTTagCompound getUpdateTag() { return super.writeToNBT(new NBTTagCompound()); }
    @Override public SPacketUpdateTileEntity getUpdatePacket() { return new SPacketUpdateTileEntity(pos, 0, getUpdateTag()); }
    @Override public void handleUpdateTag(NBTTagCompound tag) { super.readFromNBT(tag); }
    @Override public void onDataPacket(NetworkManager net, SPacketUpdateTileEntity packet) { handleUpdateTag(packet.getNbtCompound()); }

    public boolean hasContents() {
        if (!bees().isEmpty()) return true;
        for (int i = 0; i < SLOTS; i++) if (!inventory.getStackInSlot(i).isEmpty()) return true;
        return false;
    }

    @Override public boolean hasCapability(Capability<?> capability, @Nullable EnumFacing side) {
        return capability == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY && tier() == ApiaryTier.ONE || super.hasCapability(capability, side);
    }

    @Override @Nullable public <T> T getCapability(Capability<T> capability, @Nullable EnumFacing side) {
        if (capability == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY && tier() == ApiaryTier.ONE) return CapabilityItemHandler.ITEM_HANDLER_CAPABILITY.cast(inventory);
        return super.getCapability(capability, side);
    }

    private final class Inventory extends ItemStackHandler {
        private Inventory() { super(SLOTS); }
        @Override protected void onContentsChanged(int slot) { if (world != null && !world.isRemote) markDirty(); }
        @Override public int getSlotLimit(int slot) { return slot == 0 ? 1 : super.getSlotLimit(slot); }
        @Override public boolean isItemValid(int slot, ItemStack stack) { return slot == 0 && stack.getItem() == ApiaryContent.POLLEN_UPGRADE; }
        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            return isItemValid(slot, stack) ? super.insertItem(slot, stack, simulate) : stack;
        }
        private void insertOutput(ItemStack stack) {
            ItemStack remainder = stack;
            for (int i = FIRST_OUTPUT; i < SLOTS && !remainder.isEmpty(); i++) remainder = super.insertItem(i, remainder, false);
        }
    }
}
