package com.teamresourceful.resourcefulbees.logistics;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;

public class CourierDeparturesTest {
    @Test public void persistsDistinctNoticesAndConsumesOnlyMatchingControllerIdentity() {
        UUID bee = UUID.randomUUID(), second = UUID.randomUUID(), colony = UUID.randomUUID(), replacement = UUID.randomUUID();
        BlockPos pos = new BlockPos(32, -31, -17);
        CourierDepartures live = new CourierDepartures("test");
        live.record(-1, colony, pos, bee);
        live.record(-1, colony, pos, bee);
        live.record(-1, colony, pos, second);
        live.record(0, replacement, pos, bee);
        CourierDepartures restored = new CourierDepartures("test");
        restored.readFromNBT(live.writeToNBT(new NBTTagCompound()));
        List<UUID> removed = new ArrayList<>();
        restored.process(-1, replacement, pos, removed::add);
        restored.process(0, colony, pos, removed::add);
        restored.process(-1, colony, pos.east(), removed::add);
        assertEquals(Collections.emptyList(), removed);
        restored.process(-1, colony, pos, removed::add);
        restored.process(-1, colony, pos, removed::add);
        assertEquals(Arrays.asList(bee, second), removed);
        restored.process(0, replacement, pos, removed::add);
        assertEquals(Arrays.asList(bee, second, bee), removed);
    }
}
