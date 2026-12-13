package com.teamresourceful.resourcefulbees.generator;

import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.honey.TileHoneyTank;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.EnergyStorage;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.items.ItemStackHandler;

import javax.annotation.Nullable;

public final class TileHoneyGenerator extends TileHoneyTank implements ITickable {
    private final PortConfig.HoneyGenerator settings = PortConfig.honeyGenerator;
    private final Battery battery = new Battery(settings.maxEnergyCapacity);
    private final ItemStackHandler upgrades = new ItemStackHandler(4) {
        @Override public boolean isItemValid(int slot, ItemStack stack) { return stack.getItem() == GeneratorContent.upgrade(slot); }
        @Override public int getSlotLimit(int slot) { return settings.upgradeStackLimit; }
        @Override public void setSize(int size) { super.setSize(4); }
        @Override protected void onContentsChanged(int slot) { refreshUpgrade(slot); }
    };
    private HoneyGeneratorRecipes.Fuel fuel;
    private boolean processing;
    private boolean guiDirty = true;
    private double energyMultiplier = 1;
    private double drainPenalty;

    public TileHoneyGenerator() {
        super(PortConfig.honeyGenerator.maxTankCapacity, true);
        recalculate();
    }

    @Override public boolean hasFastRenderer() { return true; }
    @Override public boolean shouldRenderInPass(int pass) { return pass == 1; }

    public IEnergyStorage energy() { return battery; }
    public int transferRate() { return battery.transferRate(); }
    public ItemStackHandler upgrades() { return upgrades; }

    void refreshUpgrade(int slot) {
        if (world != null && world.isRemote) return; // The network snapshot owns client-side capacities.
        recalculate(slot);
        changed();
    }

    private void recalculate() {
        // On load, restore capacities before deriving the transfer limit.
        for (int slot = 0; slot < upgrades.getSlots(); slot++) recalculate(slot);
    }

    private void recalculate(int slot) {
        int count = upgrades.getStackInSlot(slot).getCount();
        switch (slot) {
            case 0:
                int cap = (int) (settings.maxTankCapacity + settings.maxTankCapacity * settings.tankCapacityUpgradeBonus * count);
                tank.setCapacity(cap);
                FluidStack stored = tank.getFluid();
                if (stored != null && stored.amount > cap) stored.amount = cap;
                break;
            case 1:
                battery.setCapacity((int) (settings.maxEnergyCapacity + settings.maxEnergyCapacity * settings.energyCapacityUpgradeBonus * count));
                break;
            case 2:
                int transfer = (int) (settings.energyTransferAmount * Math.pow(settings.energyTransferUpgradeBonus, count));
                battery.setTransferRate(Math.min(battery.getMaxEnergyStored(), transfer));
                break;
            case 3:
                energyMultiplier = Math.pow(settings.energyFillUpgradeBonus, count);
                drainPenalty = settings.honeyConsumptionUpgradePenalty * count;
                break;
            default:
                throw new IllegalArgumentException("Unknown honey generator upgrade slot: " + slot);
        }
    }

    private void changed() {
        markDirty();
        guiDirty = true;
    }

    @Override public void onLoad() {
        super.onLoad();
        if (canCheckFuelBeforeTick()) checkRecipe();
    }

    private boolean canCheckFuelBeforeTick() {
        // Forge can load spawn chunks before ServerStarting publishes the world's recipes.
        return world != null && !world.isRemote
                && (!(world instanceof WorldServer) || BeeTraitRuntime.current(false) != null);
    }

    @Override protected void tankChanged() {
        if (canCheckFuelBeforeTick()) checkRecipe();
        changed();
    }

    private boolean checkRecipe() {
        FluidStack stored = tank.getFluid();
        if (stored == null || stored.amount <= 0) {
            fuel = null;
            processing = false;
        } else if (fuel == null) fuel = HoneyGeneratorRecipes.find(stored.getFluid());
        return fuel != null;
    }

    private int energyFillAmount() { return (int) (fuel.energy * energyMultiplier); }
    private int honeyDrainAmount() { return (int) (fuel.drain + fuel.drain * drainPenalty); }

    private boolean canProcess() {
        return tank.getFluidAmount() > 0 && checkRecipe()
                && (long) battery.getEnergyStored() + energyFillAmount() <= battery.getMaxEnergyStored()
                && tank.getFluidAmount() >= honeyDrainAmount();
    }

    @Override public void update() {
        if (world == null || world.isRemote || !(world.getBlockState(pos).getBlock() instanceof BlockHoneyGenerator)) return;
        if (!processing && canProcess()) {
            processing = true;
            setActive(true);
        }
        // As in 26.3, recheck after activation: changing the block state synchronously notifies neighbors.
        if (processing) {
            if (canProcess()) processEnergy(honeyDrainAmount(), energyFillAmount());
            else {
                processing = false;
                setActive(false);
            }
        }
        if (battery.getEnergyStored() > 0) pushEnergy();
        if (machineHoneyIntakeChanged() || (guiDirty && world.getTotalWorldTime() % 5 == 0)) {
            guiDirty = false;
            syncTank();
        }
    }

    private void processEnergy(int drain, int energy) {
        // 26.3 commits only if both amounts transfer in full, including the battery's per-insert limit.
        int available = tank.getFluidAmount();
        if (available <= 0 || available < drain || battery.receiveEnergy(energy, true) != energy) return;
        // Both stores are ours; record the RF before the tank's dirty callback can expose the result.
        if (energy > 0) battery.setStored(battery.getEnergyStored() + energy);
        if (drain > 0) tank.drain(drain, true);
        else if (energy > 0) changed();
    }

    private void setActive(boolean active) {
        IBlockState state = world.getBlockState(pos);
        if (state.getValue(BlockHoneyGenerator.ACTIVE) != active) world.setBlockState(pos, state.withProperty(BlockHoneyGenerator.ACTIVE, active));
    }

    private void pushEnergy() {
        for (EnumFacing side : EnumFacing.values()) {
            int send = battery.extractEnergy(Integer.MAX_VALUE, true);
            if (send == 0) return;
            BlockPos target = pos.offset(side);
            if (!world.isBlockLoaded(target)) continue;
            TileEntity adjacent = world.getTileEntity(target);
            if (adjacent == null) continue;
            // The source queries the neighbor using direction (not its opposite), and rejects partial pushes.
            IEnergyStorage receiver = adjacent.getCapability(CapabilityEnergy.ENERGY, side);
            if (receiver != null && receiver != battery && receiver.receiveEnergy(send, true) == send) {
                battery.extractEnergy(receiver.receiveEnergy(send, false), false);
            }
        }
    }

    @Override public void readFromNBT(NBTTagCompound tag) {
        upgrades.deserializeNBT(tag.getCompoundTag("inventory"));
        recalculate(); // Capacity must be restored before the base class clamps the fluid.
        super.readFromNBT(tag);
        battery.setStored(tag.getInteger("energy"));
        // Like 26.3, an in-place NBT read preserves this instance's fuel and stage. A new tile starts uncached.
        guiDirty = true;
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        super.writeToNBT(tag);
        tag.setTag("inventory", upgrades.serializeNBT());
        tag.setInteger("energy", battery.getEnergyStored());
        return tag;
    }

    @Override public NBTTagCompound getUpdateTag() {
        NBTTagCompound tag = super.getUpdateTag();
        tag.setInteger("capacity", tank.getCapacity());
        tag.setInteger("energy", battery.getEnergyStored());
        tag.setInteger("energyCapacity", battery.getMaxEnergyStored());
        tag.setInteger("transfer", battery.transferRate());
        return tag;
    }

    @Override public void handleUpdateTag(NBTTagCompound tag) {
        tank.setCapacity(tag.getInteger("capacity"));
        super.handleUpdateTag(tag);
        battery.setCapacity(tag.getInteger("energyCapacity"));
        battery.setTransferRate(tag.getInteger("transfer"));
        battery.setStored(tag.getInteger("energy"));
    }

    @Override public boolean hasCapability(Capability<?> capability, @Nullable EnumFacing side) {
        return capability == CapabilityEnergy.ENERGY || super.hasCapability(capability, side);
    }

    @Nullable @Override public <T> T getCapability(Capability<T> capability, @Nullable EnumFacing side) {
        return capability == CapabilityEnergy.ENERGY ? CapabilityEnergy.ENERGY.cast(battery) : super.getCapability(capability, side);
    }

    private final class Battery extends EnergyStorage {
        Battery(int capacity) { super(capacity); }
        void setCapacity(int capacity) {
            // As in SimpleEnergyHandler, the base per-insert limit is set by the constructor.
            this.capacity = capacity;
            setStored(energy);
        }
        void setTransferRate(int transfer) { maxExtract = transfer; }
        void setStored(int energy) { this.energy = Math.max(0, Math.min(capacity, energy)); }
        int transferRate() { return maxExtract; }
        @Override public int receiveEnergy(int limit, boolean simulate) {
            int moved = super.receiveEnergy(limit, simulate);
            if (moved > 0 && !simulate) changed();
            return moved;
        }
        @Override public int extractEnergy(int limit, boolean simulate) {
            int moved = super.extractEnergy(limit, simulate);
            if (moved > 0 && !simulate) changed();
            return moved;
        }
    }
}
