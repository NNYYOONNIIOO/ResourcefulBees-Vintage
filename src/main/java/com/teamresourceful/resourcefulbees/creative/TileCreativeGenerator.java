package com.teamresourceful.resourcefulbees.creative;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;

public final class TileCreativeGenerator extends TileEntity implements ITickable {
    @Override public void update() {
        if (world == null || world.isRemote) return;
        for (EnumFacing direction : EnumFacing.values()) {
            BlockPos neighborPos = pos.offset(direction);
            if (!world.isBlockLoaded(neighborPos)) continue;
            TileEntity neighbor = world.getTileEntity(neighborPos);
            if (neighbor == null || neighbor.isInvalid()) continue;
            // Preserve the upstream direction (not the inward/opposite side) and its
            // all-or-nothing transaction: a smaller simulated transfer was rolled back.
            IEnergyStorage energy = neighbor.getCapability(CapabilityEnergy.ENERGY, direction);
            if (energy != null && energy.receiveEnergy(Integer.MAX_VALUE, true) == Integer.MAX_VALUE) {
                energy.receiveEnergy(Integer.MAX_VALUE, false);
            }
        }
    }
}
