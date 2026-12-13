package com.teamresourceful.resourcefulbees.shelf;

import net.minecraft.block.state.IBlockState;
import net.minecraft.inventory.ItemStackHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.ItemStackHandler;

import javax.annotation.Nullable;

public final class TileWaxedShelf extends TileEntity {
    static final int SLOTS = 3;
    private final NonNullList<ItemStack> stacks = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
    private final ItemStackHandler handler = new ItemStackHandler(stacks) {
        @Override protected void onContentsChanged(int slot) { contentsChanged(); }
    };
    // Only facing, powered and waterlogged fit in metadata. The side-chain role is saved here.
    @Nullable private ShelfChain.Part part;
    private boolean alignToBottom;

    ItemStack stackAt(int slot) { return stacks.get(slot); }

    ItemStack swap(int slot, ItemStack incoming) { return stacks.set(slot, incoming); }

    int occupancy() {
        int signal = 0;
        for (int i = 0; i < SLOTS; i++) if (!stacks.get(i).isEmpty()) signal |= 1 << i;
        return signal;
    }

    void contentsChanged() {
        if (world != null && !world.isRemote) {
            markDirty(); // saves the chunk and notifies comparators
            sync();
        }
    }

    @Nullable ShelfChain.Part part() { return part; }
    boolean alignToBottom() { return alignToBottom; }

    void setPart(ShelfChain.Part part) {
        if (this.part == part) return;
        this.part = part;
        if (world != null && !world.isRemote) {
            world.markChunkDirty(pos, this);
            sync();
        }
    }

    private void sync() {
        IBlockState state = world.getBlockState(pos);
        world.notifyBlockUpdate(pos, state, state, 2);
    }

    @Override public boolean hasCapability(Capability<?> capability, @Nullable EnumFacing side) {
        return (capability != null && capability == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY)
                || super.hasCapability(capability, side);
    }

    @Nullable @Override public <T> T getCapability(Capability<T> capability, @Nullable EnumFacing side) {
        return capability != null && capability == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY
                ? CapabilityItemHandler.ITEM_HANDLER_CAPABILITY.cast(handler) : super.getCapability(capability, side);
    }

    @Override public boolean shouldRefresh(World world, BlockPos pos, IBlockState oldState, IBlockState newState) {
        return oldState.getBlock() != newState.getBlock();
    }

    @Override public void readFromNBT(NBTTagCompound tag) {
        super.readFromNBT(tag);
        stacks.clear();
        ItemStackHelper.loadAllItems(tag, stacks);
        part = ShelfChain.Part.read(tag.getString("side_chain_part"));
        alignToBottom = tag.getBoolean("align_items_to_bottom");
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        super.writeToNBT(tag);
        ItemStackHelper.saveAllItems(tag, stacks);
        if (part != null) tag.setString("side_chain_part", part.getName());
        else tag.removeTag("side_chain_part");
        tag.setBoolean("align_items_to_bottom", alignToBottom);
        return tag;
    }

    @Override public NBTTagCompound getUpdateTag() { return writeToNBT(new NBTTagCompound()); }
    @Override public SPacketUpdateTileEntity getUpdatePacket() { return new SPacketUpdateTileEntity(pos, 0, getUpdateTag()); }
    @Override public void onDataPacket(NetworkManager manager, SPacketUpdateTileEntity packet) {
        handleUpdateTag(packet.getNbtCompound());
        if (world != null && world.isRemote) world.markBlockRangeForRenderUpdate(pos, pos);
    }
}
