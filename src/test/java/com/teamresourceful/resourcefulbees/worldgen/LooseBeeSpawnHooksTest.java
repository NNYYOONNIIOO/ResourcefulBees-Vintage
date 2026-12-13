package com.teamresourceful.resourcefulbees.worldgen;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.util.math.ChunkPos;
import org.junit.Test;

import java.util.Arrays;
import java.util.Iterator;
import java.util.Random;

import static org.junit.Assert.*;

public class LooseBeeSpawnHooksTest {
    @Test
    public void fixedRowsAndInvalidBoundsConsumeNoDraw() {
        Random unused = new Random() {
            @Override public int nextInt(int bound) { throw new AssertionError("Unexpected draw"); }
        };
        assertEquals(1, LooseBeeSpawnHooks.sampleCount(4, 1, 1, unused));
        assertEquals(3, LooseBeeSpawnHooks.sampleCount(3, 0, 1, unused));
        assertEquals(3, LooseBeeSpawnHooks.sampleCount(3, 4, 2, unused));
    }

    @Test
    public void goldSamplesEveryEndpointFromOneInclusiveDraw() {
        for (int slot = 0; slot < 3; slot++) {
            final int sample = slot;
            int[] calls = {0};
            Random random = new Random() {
                @Override public int nextInt(int bound) {
                    assertEquals(3, bound);
                    calls[0]++;
                    return sample;
                }
            };
            assertEquals(slot + 1, LooseBeeSpawnHooks.sampleCount(4, 1, 3, random));
            assertEquals(1, calls[0]);
        }
    }

    @Test
    public void countsTheUnionOfWindowsWithSignedCoordinates() {
        LongOpenHashSet centers = new LongOpenHashSet();
        assertEquals(0, LooseBeeSpawnHooks.windowUnionSize(centers));
        centers.add(ChunkPos.asLong(-4, -8));
        centers.add(ChunkPos.asLong(-4, -8));
        assertEquals(289, LooseBeeSpawnHooks.windowUnionSize(centers));
        centers.add(ChunkPos.asLong(-3, -8));
        assertEquals(306, LooseBeeSpawnHooks.windowUnionSize(centers));
        centers.remove(ChunkPos.asLong(-3, -8));
        centers.add(ChunkPos.asLong(40, 40));
        assertEquals(578, LooseBeeSpawnHooks.windowUnionSize(centers));
    }

    @Test
    public void localDistanceIsStrictlyLessThan128FromChunkCenter() {
        LooseBeeSpawnHooks.LocalCaps caps = new LooseBeeSpawnHooks.LocalCaps(20);
        caps.addPlayer(8, 8);
        assertTrue(caps.allows(new ChunkPos(7, 0)));
        assertFalse(caps.allows(new ChunkPos(8, 0)));
        assertFalse(caps.allows(new ChunkPos(-8, 0)));
        assertFalse(caps.allows(new ChunkPos(6, 6)));
        LooseBeeSpawnHooks.LocalCaps moved = new LooseBeeSpawnHooks.LocalCaps(20);
        moved.addPlayer(8.5, 8);
        assertTrue(moved.allows(new ChunkPos(8, 0)));
    }

    @Test
    public void aNearbyPlayerUnderCapCanAdmitAChunkThatAnotherPlayerCannot() {
        LooseBeeSpawnHooks.LocalCaps caps = new LooseBeeSpawnHooks.LocalCaps(20);
        caps.addPlayer(8, 8);
        caps.addPlayer(8 + 10 * 16, 8);
        for (int i = 0; i < 20; i++) caps.addMob(0, 0);
        assertFalse(caps.allows(new ChunkPos(0, 0)));
        assertTrue(caps.allows(new ChunkPos(5, 0)));
        for (int i = 0; i < 20; i++) caps.addMob(10, 0);
        assertFalse(caps.allows(new ChunkPos(5, 0)));
    }

    @Test
    public void anExhaustedPlayerCannotAdmitTheNextChunkAfterAnInsertion() {
        ChunkPos first = new ChunkPos(4, 0);
        ChunkPos second = new ChunkPos(5, 0);
        LooseBeeSpawnHooks.LocalCaps caps = new LooseBeeSpawnHooks.LocalCaps(20);
        caps.addPlayer(8, 8);
        for (int i = 0; i < 19; i++) caps.addMob(first.x, first.z);
        Iterator<ChunkPos> chunks = new LooseBeeSpawnHooks.LocalChunks(Arrays.asList(first, second).iterator(), caps);
        assertTrue(chunks.hasNext());
        assertEquals(first, chunks.next());
        assertEquals(0, LooseBeeSpawnHooks.insertionDelta(false, chunks, null));
        caps.addMob(first.x, first.z);
        assertFalse(chunks.hasNext());
    }

    @Test
    public void nativeCreatureKeepsForgeInputsAndCancelledJoinIncrement() {
        EnumCreatureType nativeCategory = EnumCreatureType.CREATURE;
        Iterator<ChunkPos> chunks = Arrays.asList(new ChunkPos(4, 0)).iterator();
        assertSame(chunks, LooseBeeSpawnHooks.eligibleChunks(chunks, null, nativeCategory));
        assertEquals(23, LooseBeeSpawnHooks.highestAllowedCount(23, null, nativeCategory));
        assertEquals(4, LooseBeeSpawnHooks.selectedBudget(4, null, null, nativeCategory));
        double draw = LooseBeeSpawnHooks.initialRandom(null, nativeCategory);
        assertTrue(draw >= 0 && draw < 1);
        assertEquals(1, LooseBeeSpawnHooks.insertionDelta(false, chunks, null));
    }
}
