package com.teamresourceful.resourcefulbees.core;

import com.google.common.io.ByteStreams;
import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class LooseBeeSpawnerTransformerTest {
    private static final String SPAWNER = "net.minecraft.world.WorldEntitySpawner";
    private static final String LIVE = "findChunksForSpawning";
    private static final String HOOKS = "com/teamresourceful/resourcefulbees/worldgen/LooseBeeSpawnHooks";
    private final LooseBeeSpawnerTransformer transformer = new LooseBeeSpawnerTransformer();

    @Test
    public void weavesOnlyTheLiveSweepAndLeavesAVerifiableOperandStack() throws Exception {
        byte[] original = spawnerClass();
        byte[] patched = transformer.transform(SPAWNER, SPAWNER, original);
        assertNotSame(original, patched);
        assertSame(patched, transformer.transform(SPAWNER, SPAWNER, patched));
        assertSame(original, transformer.transform(SPAWNER, "other.Class", original));
        ClassNode node = read(patched);
        List<String> hooks = new ArrayList<>();
        for (MethodNode method : node.methods) {
            if (LIVE.equals(method.name)) new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode) || !HOOKS.equals(((MethodInsnNode) insn).owner)) continue;
                assertEquals(LIVE, method.name);
                hooks.add(((MethodInsnNode) insn).name);
            }
        }
        assertEquals(Arrays.asList("highestAllowedCount", "eligibleChunks", "initialRandom", "selectedBudget", "insertionDelta"), hooks);
    }

    @Test
    public void unexpectedCapShapeKeepsTheOriginalBytes() throws IOException {
        ClassNode node = read(spawnerClass());
        MethodNode live = node.methods.stream().filter(method -> LIVE.equals(method.name)).findFirst().get();
        for (AbstractInsnNode insn : live.instructions.toArray()) {
            if (insn instanceof MethodInsnNode && "getMaxNumberOfCreature".equals(((MethodInsnNode) insn).name)) {
                ((MethodInsnNode) insn).name = "otherCap";
            }
        }
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        byte[] unexpected = writer.toByteArray();
        assertSame(unexpected, transformer.transform(SPAWNER, SPAWNER, unexpected));
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static byte[] spawnerClass() throws IOException {
        try (InputStream stream = LooseBeeSpawnerTransformerTest.class.getResourceAsStream("/net/minecraft/world/WorldEntitySpawner.class")) {
            assertNotNull(stream);
            return ByteStreams.toByteArray(stream);
        }
    }
}
