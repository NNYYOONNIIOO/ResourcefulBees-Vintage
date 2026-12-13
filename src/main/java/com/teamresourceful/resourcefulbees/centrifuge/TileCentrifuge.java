package com.teamresourceful.resourcefulbees.centrifuge;

import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.ItemStackHandler;

import javax.annotation.Nullable;
import java.util.List;

public final class TileCentrifuge extends TileEntity {
    static final int SLOTS = 13;
    private static final String PORTABLE_TANKS = "multi_tank_data";
    private final Inventory inventory = new Inventory();
    private final CentrifugeTanks tanks = new CentrifugeTanks(this::markDirty);
    private NBTTagCompound portableTankData = new NBTTagCompound();
    private CentrifugeRecipes.Bound cached;
    private boolean firstCheck = true;
    private boolean processing;
    private int rotations;

    ItemStackHandler inventory() { return inventory; }
    public IFluidHandler tanks() { return tanks; }

    boolean interactWithContainer(EntityPlayer player, EnumHand hand) {
        return tanks.interactWithContainer(player, hand);
    }

    /** The transient tank record applied by the placing item, not the contents of the live tanks. */
    public NBTTagCompound portableTankData() { return portableTankData.copy(); }

    void inventoryChanged() {
        markDirty();
        if (!processing) refreshRecipe();
    }

    private void refreshRecipe() {
        if (world == null || world.isRemote) return;
        firstCheck = false;
        CentrifugeRecipes.Bound recipe = CentrifugeRecipes.forManualInput(inventory.getStackInSlot(0));
        if (recipe != null && cached != recipe) {
            rotations = 0;
            IBlockState state = world.getBlockState(pos);
            if (state.getBlock() instanceof BlockCentrifuge) {
                world.setBlockState(pos, state.withProperty(BlockCentrifuge.ROTATION, 1).withProperty(BlockCentrifuge.USABLE, true), 3);
            }
        }
        cached = recipe;
    }

    void crank() {
        if (world == null || world.isRemote) return;
        // Reloads replace the lookup pool, not this tile's cached work.
        if (cached == null && firstCheck) refreshRecipe();
        if (cached == null || cached.data.hasItemOutputs() && inventory.allOccupied()
                || cached.data.hasFluidOutputs() && tanks.allOccupied()) {
            rotations = 0;
            setRotation(1);
        } else {
            int position = world.getBlockState(pos).getValue(BlockCentrifuge.ROTATION);
            if (position == 8) rotations++;
            if (rotations >= cached.data.rotations) {
                finish(cached);
                setRotation(1);
            } else {
                setRotation(position % 8 + 1);
            }
        }
        markDirty();
    }

    private void setRotation(int rotation) {
        IBlockState state = world.getBlockState(pos);
        world.setBlockState(pos, state.withProperty(BlockCentrifuge.ROTATION, rotation), 3);
    }

    private void finish(CentrifugeRecipes.Bound recipe) {
        List<CentrifugeRecipe.Output> items = recipe.data.rollItems(world.rand);
        List<CentrifugeRecipe.Output> fluids = recipe.data.rollFluids(world.rand);
        rotations = 0;
        processing = true;
        try {
            inventory.extractItem(0, recipe.data.inputAmount, false);
            for (CentrifugeRecipe.Output output : items) inventory.insertOutput(recipe.item(output));
            for (CentrifugeRecipe.Output output : fluids) tanks.insertOutput(recipe.fluid(output));
        } finally {
            processing = false;
        }
        refreshRecipe();
        world.playSound(null, pos, SoundEvents.ITEM_BOTTLE_FILL, SoundCategory.BLOCKS, 1F, 1F);
    }

    List<ItemStack> takeInventoryForRemoval() {
        return inventory.takeContents();
    }

    NBTTagCompound portableContents() {
        NBTTagCompound nbt = new NBTTagCompound();
        nbt.setTag("items", inventory.serializeNBT());
        nbt.setTag(PORTABLE_TANKS, tanks.write());
        return nbt.copy();
    }

    @Override
    public boolean shouldRefresh(net.minecraft.world.World world, net.minecraft.util.math.BlockPos pos, IBlockState oldState, IBlockState newState) {
        return oldState.getBlock() != newState.getBlock();
    }

    @Override
    public void readFromNBT(NBTTagCompound nbt) {
        super.readFromNBT(nbt);
        inventory.deserializeNBT(nbt.getCompoundTag("items"));
        // ItemBlock merges BlockEntityTag into the fresh tile NBT. The portable record is observable
        // on that tile but never fed to the live handler or written back into the world save.
        portableTankData = nbt.getCompoundTag(PORTABLE_TANKS).copy();
        tanks.read(nbt.getCompoundTag("fluids"));
        rotations = Math.max(0, nbt.getInteger("rotations"));
        // As upstream, the stored turns survive decoding, but selecting the recipe anew resets them.
        cached = null;
        firstCheck = true;
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound nbt) {
        super.writeToNBT(nbt);
        nbt.setTag("items", inventory.serializeNBT());
        nbt.setTag("fluids", tanks.write());
        nbt.setInteger("rotations", rotations);
        return nbt;
    }

    @Override
    public boolean hasCapability(Capability<?> capability, @Nullable EnumFacing side) {
        return capability == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY || super.hasCapability(capability, side);
    }

    @Override
    @Nullable
    public <T> T getCapability(Capability<T> capability, @Nullable EnumFacing side) {
        if (capability == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY) return CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY.cast(tanks);
        return super.getCapability(capability, side);
    }

    private final class Inventory extends ItemStackHandler {
        Inventory() { super(SLOTS); }
        @Override public boolean isItemValid(int slot, ItemStack stack) { return slot == 0; }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            return slot == 0 ? super.insertItem(slot, stack, simulate) : stack;
        }

        @Override
        public void setSize(int size) { super.setSize(SLOTS); }

        @Override
        protected void onContentsChanged(int slot) { inventoryChanged(); }

        List<ItemStack> takeContents() {
            List<ItemStack> contents = stacks;
            // Detach all slots before spawning entities, without recipe/block updates during removal.
            setSize(SLOTS);
            return contents;
        }

        boolean allOccupied() {
            for (ItemStack stack : stacks) if (stack.isEmpty()) return false;
            return true;
        }

        void insertOutput(ItemStack stack) {
            for (int i = 1; i < SLOTS && !stack.isEmpty(); i++) {
                // Bypass the public input filter but preserve normal stack and slot limits.
                ItemStack present = getStackInSlot(i);
                if (!present.isEmpty() && (!ItemStack.areItemsEqual(present, stack)
                        || !ItemStack.areItemStackTagsEqual(present, stack))) continue;
                int count = Math.min(stack.getCount(), getStackLimit(i, stack) - present.getCount());
                if (count <= 0) continue;
                ItemStack inserted = stack.copy();
                inserted.setCount(present.getCount() + count);
                setStackInSlot(i, inserted);
                stack.shrink(count);
            }
        }
    }
}
