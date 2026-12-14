package com.teamresourceful.resourcefulbees.honey;

import com.teamresourceful.resourcefulbees.data.LegacyFluidIds;
import com.teamresourceful.resourcefulbees.data.MachineRecipeRuntime;
import net.minecraft.block.state.IBlockState;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Shared one-fluid store; the recipe machines opt into reloadable #c:honey intake. */
public abstract class TileHoneyTank extends TileEntity {
    private static final String MACHINE_HONEY_INTAKE = "machineHoneyIntake";
    protected final FluidTank tank;
    private final boolean useMachineHoneyTag;
    private Set<String> clientHoneyIntake = Collections.emptySet();
    @Nullable private Set<String> lastServerHoneyIntake;

    protected TileHoneyTank(int capacity) { this(capacity, false); }

    protected TileHoneyTank(int capacity, boolean useMachineHoneyTag) {
        this.useMachineHoneyTag = useMachineHoneyTag;
        tank = new FluidTank(capacity) {
            @Override public boolean canFillFluidType(FluidStack fluid) {
                return TileHoneyTank.this.useMachineHoneyTag ? machineHoneyIntake().contains(fluid.getFluid().getName())
                        : HoneyTransfers.variant(fluid.getFluid()) != null;
            }

            @Override protected void onContentsChanged() { tankChanged(); }
        };
    }

    private Set<String> machineHoneyIntake() {
        // The logical client only knows what the server sent, even in single player.
        return world != null && world.isRemote ? clientHoneyIntake : MachineRecipeRuntime.serverHoneyIntake();
    }

    protected final boolean machineHoneyIntakeChanged() {
        Set<String> active = MachineRecipeRuntime.serverHoneyIntake();
        if (active == lastServerHoneyIntake) return false;
        boolean changed = !active.equals(lastServerHoneyIntake);
        lastServerHoneyIntake = active;
        return changed;
    }

    protected void tankChanged() {
        markDirty();
        syncTank();
    }

    protected final void syncTank() {
        if (world != null && !world.isRemote && world.getTileEntity(pos) == this) {
            IBlockState state = world.getBlockState(pos);
            world.notifyBlockUpdate(pos, state, state, 2);
        }
    }

    public final FluidTank tank() { return tank; }

    @Override public boolean shouldRefresh(World world, BlockPos pos, IBlockState prior, IBlockState next) {
        return prior.getBlock() != next.getBlock();
    }

    @Override public void readFromNBT(NBTTagCompound tag) {
        super.readFromNBT(tag);
        readTank(tag);
    }

    private void readTank(NBTTagCompound tag) {
        tank.readFromNBT(LegacyFluidIds.migrateHoney(tag.getCompoundTag("tank")));
        FluidStack fluid = tank.getFluid();
        if (fluid != null) {
            if (fluid.amount <= 0) tank.setFluid(null);
            else fluid.amount = Math.min(fluid.amount, tank.getCapacity());
        }
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        super.writeToNBT(tag);
        tag.setTag("tank", tank.writeToNBT(new NBTTagCompound()));
        return tag;
    }

    @Override public NBTTagCompound getUpdateTag() {
        NBTTagCompound tag = super.writeToNBT(new NBTTagCompound());
        tag.setTag("tank", tank.writeToNBT(new NBTTagCompound()));
        if (useMachineHoneyTag) {
            NBTTagList intake = new NBTTagList();
            for (String name : machineHoneyIntake()) intake.appendTag(new NBTTagString(name));
            tag.setTag(MACHINE_HONEY_INTAKE, intake);
        }
        return tag;
    }

    @Override public void handleUpdateTag(NBTTagCompound tag) {
        readTank(tag);
        if (useMachineHoneyTag) {
            NBTTagList intake = tag.getTagList(MACHINE_HONEY_INTAKE, Constants.NBT.TAG_STRING);
            Set<String> names = new LinkedHashSet<>();
            for (int i = 0; i < intake.tagCount(); i++) names.add(intake.getStringTagAt(i));
            clientHoneyIntake = Collections.unmodifiableSet(names);
        }
    }
    @Override public SPacketUpdateTileEntity getUpdatePacket() { return new SPacketUpdateTileEntity(pos, 0, getUpdateTag()); }
    @Override public void onDataPacket(NetworkManager manager, SPacketUpdateTileEntity packet) { handleUpdateTag(packet.getNbtCompound()); }

    @Override public boolean hasCapability(Capability<?> capability, @Nullable EnumFacing side) {
        return capability == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY || super.hasCapability(capability, side);
    }

    @Nullable @Override public <T> T getCapability(Capability<T> capability, @Nullable EnumFacing side) {
        if (capability == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY) return CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY.cast(tank);
        return super.getCapability(capability, side);
    }
}
