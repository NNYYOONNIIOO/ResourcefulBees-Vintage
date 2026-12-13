package com.teamresourceful.resourcefulbees.honey;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class HoneyReedHistoryTest {
    private final BlockPos root = new BlockPos(15, -20, -17);
    private final BlockPos second = root.west(6);

    @Test public void compressedHistoryRoundTripPreservesMasksAndOriginalDeadline() throws Exception {
        HoneyReedHistory original = new HoneyReedHistory("fixture");
        original.observe(root, true, 0b0011, 0b0100, false);
        original.observe(second, true, 0, 0, true);
        original.schedule(second, 22);
        original.schedule(second, 23); // A second signal must not replace the original deadline.
        original.observe(root.south(), true, 0, 0b0100, false); // Native-only, no history persisted.
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CompressedStreamTools.writeCompressed(original.writeToNBT(new NBTTagCompound()), bytes);
        HoneyReedHistory loaded = new HoneyReedHistory("fixture");
        loaded.readFromNBT(CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray())));
        assertFalse(loaded.get(root).onlyHoney());
        assertEquals(1, loaded.get(root).donor(0b0010));
        assertEquals(2, loaded.get(root).donor(0b0100));
        assertEquals(0, loaded.get(root).donor(0b1000));
        assertNull(loaded.get(root.south()));
        assertTrue(loaded.get(second).lost);
        loaded.runDue(21, pos -> { fail("due check ran early"); return true; });
        List<BlockPos> visited = new ArrayList<>();
        loaded.runDue(22, pos -> { visited.add(pos); loaded.forget(pos); return true; });
        loaded.runDue(23, pos -> { fail("duplicate survived read"); return true; });
        assertEquals(Collections.singletonList(second), visited);
    }

    @Test public void suspendedDeadlineWaitsAndDoesNotFollowReplacement() {
        HoneyReedHistory data = new HoneyReedHistory("fixture");
        for (BlockPos pos : Arrays.asList(root, second)) {
            data.observe(pos, true, 0, 0, true);
            data.schedule(pos, 1);
        }
        List<BlockPos> first = new ArrayList<>();
        data.runDue(1, pos -> { first.add(pos); return false; });
        assertEquals(Arrays.asList(root, second), first);
        data.runDue(2, pos -> { fail("Unloaded deadline retried without a chunk load"); return true; });
        data.forget(root);
        data.observe(root, true, 0b0010, 0, false); // A different reed at the same coordinates.
        data.wakeOnNextTick();
        List<BlockPos> recovered = new ArrayList<>();
        data.runDue(3, pos -> { recovered.add(pos); data.finish(pos); return true; });
        assertEquals(Collections.singletonList(second), recovered);
        assertTrue(data.get(root).onlyHoney());
    }

    @Test public void restoredNativeSupportClearsProvenanceButKeepsTheAlreadyScheduledCheck() {
        HoneyReedHistory data = new HoneyReedHistory("fixture");
        data.observe(root, true, 0, 0, true);
        data.schedule(root, 50);
        data.observe(root, true, 0, 0b0010, false);
        assertFalse(data.get(root).lost);
        List<BlockPos> due = new ArrayList<>();
        data.runDue(50, pos -> {
            due.add(pos);
            data.finish(pos);
            data.observe(pos, true, 0, 0b0010, false);
            return true;
        });
        assertEquals(Collections.singletonList(root), due);
        assertNull(data.get(root));
    }
}
