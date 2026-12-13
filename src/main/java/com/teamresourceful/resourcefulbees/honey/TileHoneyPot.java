package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.util.ITickable;

public final class TileHoneyPot extends TileHoneyTank implements ITickable {
    public static final int CAPACITY = 1_024_000;

    public TileHoneyPot() { super(CAPACITY, true); }

    @Override public void update() {
        if (world == null || world.isRemote) return;
        if (machineHoneyIntakeChanged()) syncTank();
    }
}
