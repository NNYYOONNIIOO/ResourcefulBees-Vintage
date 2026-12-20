package com.teamresourceful.resourcefulbees.core;

import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.InputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;

public class HoneyCoralTransformerTest {
    private static final String BLOCKS = "xy177.farmersfuturedelight.common.block.";
    private static final String CORAL = BLOCKS + "BlockCoralBlock";
    private static final String API = "xy177.farmersfuturedelight.api.WaterloggedBlockApi";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/honey/HoneyCoralHydration";

    @Test public void changesOnlyTheSolidCoralPredicateInThePinnedClass() throws IOException {
        assertPredicateReplacement(pinnedClass(CORAL));
    }

    @Test public void supportsPublicStaticScanFromFfd181() throws IOException {
        ClassNode coral = read(pinnedClass(CORAL));
        for (MethodNode method : coral.methods) {
            if ("hasWater".equals(method.name)) method.access = (method.access & ~Opcodes.ACC_PRIVATE) | Opcodes.ACC_PUBLIC;
        }
        ClassWriter writer = new ClassWriter(0);
        coral.accept(writer);
        assertPredicateReplacement(writer.toByteArray());
    }

    private static void assertPredicateReplacement(byte[] input) {
        ClassNode expected = read(input);
        int replacements = 0;
        for (MethodNode method : expected.methods) {
            if (!"hasWater".equals(method.name)) continue;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (!call.owner.equals(API.replace('.', '/')) || !call.name.equals("containsWater")) continue;
                call.owner = HOOK;
                call.name = "supportsNeighbor";
                replacements++;
            }
        }
        assertEquals(1, replacements);
        ClassWriter out = new ClassWriter(0);
        expected.accept(out);
        assertArrayEquals(out.toByteArray(), new HoneyBoatTransformer().transform(CORAL, CORAL, input));
    }

    @Test public void leavesPlantWallFanAndSharedWaterApiUntouched() throws IOException {
        HoneyBoatTransformer transformer = new HoneyBoatTransformer();
        for (String type : new String[] {BLOCKS + "BlockCoralPlant", BLOCKS + "BlockCoralWallFan", API}) {
            byte[] input = pinnedClass(type);
            assertSame(type, input, transformer.transform(type, type, input));
        }
    }

    private static byte[] pinnedClass(String type) throws IOException {
        try (InputStream input = HoneyCoralTransformerTest.class.getResourceAsStream("/" + type.replace('.', '/') + ".class")) {
            assertNotNull(type, input);
            // Canonicalize with ASM so comparison measures instructions, not constant pool ordering from the original JAR.
            ClassWriter writer = new ClassWriter(0);
            new ClassReader(input).accept(writer, 0);
            return writer.toByteArray();
        }
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }
}
