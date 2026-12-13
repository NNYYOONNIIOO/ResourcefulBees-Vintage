package com.teamresourceful.resourcefulbees.smoke.courierrecovery;

import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import net.minecraft.block.BlockContainer;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.World;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.FluidTankProperties;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;

import javax.annotation.Nullable;

/** Persisted sided ports, based on CourierFlightChecks.Port, with honest simulation and real commit counters. */
public final class CourierRecoveryPort extends TileEntity {
    enum Role { SOURCE, OLD, EDITED }

    private Resource resource;
    private Role role;
    private int amount, allowance, inserts, extracts;
    // Live-only: this does not change the Anvil checkpoint format.
    private int rejectedFullFluidCommits;

    static final class FixtureBlock extends BlockContainer {
        FixtureBlock() {
            super(Material.ROCK);
            setRegistryName(CourierRecoveryProbe.ID, "port");
        }
        @Override public TileEntity createNewTileEntity(World world, int metadata) { return new CourierRecoveryPort(); }
        @Override public EnumBlockRenderType getRenderType(IBlockState state) { return EnumBlockRenderType.INVISIBLE; }
    }

    void initialize(Resource type, Role use, int units) {
        CourierRecoveryScenario.require(resource == null, "Refusing to initialize an already-loaded port");
        resource = type;
        role = use;
        amount = use == Role.SOURCE ? units : 0;
        allowance = use == Role.SOURCE ? 0 : units;
        super.markDirty();
    }

    void setAllowance(int units) {
        CourierRecoveryScenario.require(role == Role.OLD && units >= 0 && units <= capacity() - amount,
                "Invalid old endpoint allowance");
        allowance = units;
        super.markDirty();
    }

    int rejectedFullFluidCommits() { return rejectedFullFluidCommits; }

    /** Simulates the fixture's own downstream consumption, not a courier withdrawal. */
    void consumeFullFluid(int units) {
        CourierRecoveryScenario.require(resource == Resource.FLUID && role == Role.OLD && amount == capacity()
                && allowance == 0 && units > 0 && units <= amount, "Expected a genuinely full fluid receiver");
        amount -= units;
        setAllowance(units);
    }

    static ItemStack items(int units) {
        if (units == 0) return ItemStack.EMPTY;
        ItemStack stack = new ItemStack(Items.IRON_INGOT, units);
        stack.setTagCompound(identity());
        return stack;
    }

    static FluidStack fluid(int units) {
        return units == 0 ? null : new FluidStack(FluidRegistry.WATER, units, identity());
    }

    private static NBTTagCompound identity() {
        NBTTagCompound marker = new NBTTagCompound();
        marker.setString("Witness", "rb_recovery_shipment");
        return marker;
    }

    private int capacity() { return resource == Resource.ITEM ? 64 : 4096; }
    private boolean input() { return role == Role.OLD || role == Role.EDITED; }

    private int insert(int request, boolean simulate) {
        int moved = input() ? Math.max(0, Math.min(request, Math.min(allowance, capacity() - amount))) : 0;
        if (!simulate && moved > 0) {
            ++inserts;
            amount += moved;
            allowance -= moved;
            super.markDirty();
        }
        return moved;
    }

    private int extract(int request, boolean simulate) {
        int moved = role == Role.SOURCE ? Math.max(0, Math.min(request, amount)) : 0;
        if (!simulate && moved > 0) {
            ++extracts;
            amount -= moved;
            super.markDirty();
        }
        return moved;
    }

    private final IItemHandler itemAccess = new IItemHandler() {
        @Override public int getSlots() { return 1; }
        @Override public ItemStack getStackInSlot(int slot) { checkSlot(slot); return items(amount); }
        @Override public int getSlotLimit(int slot) { checkSlot(slot); return capacity(); }
        @Override public ItemStack extractItem(int slot, int units, boolean simulate) {
            checkSlot(slot);
            return items(extract(units, simulate));
        }
        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            checkSlot(slot);
            ItemStack expected = items(1);
            if (stack.isEmpty() || !ItemStack.areItemsEqual(stack, expected)
                    || !ItemStack.areItemStackTagsEqual(stack, expected)) return stack;
            int moved = insert(stack.getCount(), simulate);
            if (moved == 0) return stack;
            if (moved == stack.getCount()) return ItemStack.EMPTY;
            ItemStack remainder = stack.copy();
            remainder.shrink(moved);
            return remainder;
        }
    };

    private static void checkSlot(int slot) {
        if (slot != 0) throw new IndexOutOfBoundsException("Fixture port slot " + slot);
    }

    private final IFluidHandler fluidAccess = new IFluidHandler() {
        @Override public IFluidTankProperties[] getTankProperties() {
            return new IFluidTankProperties[]{new FluidTankProperties(fluid(amount), capacity(), input(), role == Role.SOURCE)};
        }
        @Override public int fill(FluidStack stack, boolean doFill) {
            if (stack == null || !stack.isFluidEqual(fluid(1))) return 0;
            int moved = insert(stack.amount, !doFill);
            if (doFill && stack.amount > 0 && moved == 0 && role == Role.OLD && amount == capacity()) {
                ++rejectedFullFluidCommits;
            }
            return moved;
        }
        @Override public FluidStack drain(FluidStack stack, boolean doDrain) {
            return stack != null && stack.isFluidEqual(fluid(1)) ? drain(stack.amount, doDrain) : null;
        }
        @Override public FluidStack drain(int units, boolean doDrain) { return fluid(extract(units, !doDrain)); }
    };

    private final IEnergyStorage energyAccess = new IEnergyStorage() {
        @Override public int receiveEnergy(int units, boolean simulate) { return insert(units, simulate); }
        @Override public int extractEnergy(int units, boolean simulate) { return extract(units, simulate); }
        @Override public int getEnergyStored() { return amount; }
        @Override public int getMaxEnergyStored() { return capacity(); }
        @Override public boolean canExtract() { return role == Role.SOURCE; }
        @Override public boolean canReceive() { return input(); }
    };

    private boolean exposes(Capability<?> capability, @Nullable EnumFacing side) {
        return side == EnumFacing.WEST && (resource == Resource.ITEM && capability == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY
                || resource == Resource.FLUID && capability == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY
                || resource == Resource.ENERGY && capability == CapabilityEnergy.ENERGY);
    }

    @Override public boolean hasCapability(Capability<?> capability, @Nullable EnumFacing side) {
        return exposes(capability, side) || super.hasCapability(capability, side);
    }

    @Override public <T> T getCapability(Capability<T> capability, @Nullable EnumFacing side) {
        if (!exposes(capability, side)) return super.getCapability(capability, side);
        switch (resource) {
            case ITEM: return CapabilityItemHandler.ITEM_HANDLER_CAPABILITY.cast(itemAccess);
            case FLUID: return CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY.cast(fluidAccess);
            case ENERGY: return CapabilityEnergy.ENERGY.cast(energyAccess);
            default: throw new AssertionError(resource);
        }
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        super.writeToNBT(tag);
        if (resource != null) {
            tag.setString("Resource", resource.name());
            tag.setString("Role", role.name());
            tag.setInteger("Amount", amount);
            tag.setInteger("Allowance", allowance);
            tag.setInteger("Inserts", inserts);
            tag.setInteger("Extracts", extracts);
        }
        return tag;
    }

    @Override public void readFromNBT(NBTTagCompound tag) {
        super.readFromNBT(tag);
        // The vanilla client chunk packet may carry only the base tile metadata.
        if (!tag.hasKey("Resource")) return;
        resource = Resource.valueOf(tag.getString("Resource"));
        role = Role.valueOf(tag.getString("Role"));
        amount = tag.getInteger("Amount");
        allowance = tag.getInteger("Allowance");
        inserts = tag.getInteger("Inserts");
        extracts = tag.getInteger("Extracts");
    }
}
