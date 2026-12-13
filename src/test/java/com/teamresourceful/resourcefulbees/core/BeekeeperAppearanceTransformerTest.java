package com.teamresourceful.resourcefulbees.core;

import com.google.common.io.ByteStreams;
import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class BeekeeperAppearanceTransformerTest {
    private static final String RENDERER = "net.minecraft.client.renderer.entity.RenderLivingBase";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/client/BeekeeperProfessionAppearance";
    private final BeekeeperAppearanceTransformer transformer = new BeekeeperAppearanceTransformer();

    @Test public void splicesOnlyTheLocalIteratorInMcpAndSrg() throws Exception {
        byte[] forge;
        // Read the actual Forge class without initializing its OpenGL brightness texture.
        try (InputStream input = getClass().getResourceAsStream("/" + RENDERER.replace('.', '/') + ".class")) {
            assertNotNull(input);
            forge = ByteStreams.toByteArray(input);
        }
        assertSplice(forge, "renderLayers");
        ClassNode srg = read(forge);
        find(srg, "renderLayers").name = "func_177093_a";
        for (MethodNode method : srg.methods) {
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof FieldInsnNode && ((FieldInsnNode) insn).name.equals("layerRenderers")) {
                    ((FieldInsnNode) insn).name = "field_177097_h";
                }
            }
        }
        srg.fields.stream().filter(f -> f.name.equals("layerRenderers"))
                .forEach(f -> f.name = "field_177097_h");
        ClassWriter writer = new ClassWriter(0);
        srg.accept(writer);
        assertSplice(writer.toByteArray(), "func_177093_a");
    }

    private void assertSplice(byte[] forge, String name) throws Exception {
        byte[] patched = transformer.transform(RENDERER, RENDERER, forge);
        assertNotSame(forge, patched);
        assertSame(patched, transformer.transform(RENDERER, RENDERER, patched));
        ClassNode result = read(patched);
        MethodNode method = find(result, name);
        new Analyzer<>(new BasicVerifier()).analyze(result.name, method);
        List<Integer> original = opcodes(find(read(forge), name));
        List<Integer> newBody = opcodes(method);
        int iterator = original.indexOf(Opcodes.INVOKEINTERFACE);
        assertTrue(iterator >= 0);
        original.add(iterator + 1, Opcodes.ALOAD);
        original.add(iterator + 2, Opcodes.ALOAD);
        original.add(iterator + 3, Opcodes.INVOKESTATIC);
        assertEquals("The original layer loop must remain untouched", original, newBody);
        int calls = 0;
        for (MethodNode member : result.methods) {
            for (AbstractInsnNode insn : member.instructions.toArray()) {
                if (insn instanceof MethodInsnNode && ((MethodInsnNode) insn).owner.equals(HOOK)) {
                    assertSame(method, member);
                    assertEquals("appendOverlay", ((MethodInsnNode) insn).name);
                    calls++;
                }
            }
        }
        assertEquals(1, calls);
        assertSame(forge, transformer.transform("different.Target", "different.Target", forge));
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode result = new ClassNode();
        new ClassReader(bytes).accept(result, 0);
        return result;
    }

    private static MethodNode find(ClassNode node, String name) {
        return node.methods.stream().filter(m -> m.name.equals(name)).findFirst().get();
    }

    private static List<Integer> opcodes(MethodNode method) {
        List<Integer> result = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn.getOpcode() >= 0) result.add(insn.getOpcode());
        }
        return result;
    }
}
