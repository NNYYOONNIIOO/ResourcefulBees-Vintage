package com.teamresourceful.resourcefulbees.client;

import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.InputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

public class BeeWorldShadowTest {
    private static final String RENDER_LIVING = "net/minecraft/client/renderer/entity/RenderLiving";
    private static final String SHADOW_CTOR = "(Lnet/minecraft/client/renderer/entity/RenderManager;"
            + "Lnet/minecraft/client/model/ModelBase;F)V";

    @Test
    public void resourceBeeUsesZeroGroundShadowRadius() throws IOException {
        assertRadius("com/teamresourceful/resourcefulbees/client/RenderResourcefulBee", 0F);
    }

    @Test
    public void ffdNativeBeeKeepsItsVanillaStyleRadius() throws IOException {
        assertRadius("xy177/farmersfuturedelight/client/render/RenderBee", 0.4F);
    }

    private static void assertRadius(String renderer, float expected) throws IOException {
        // RenderLivingBase initializes an OpenGL brightness texture. Read the real constructor's
        // superclass argument without loading a renderer or altering GL state.
        ClassNode node = new ClassNode();
        try (InputStream input = BeeWorldShadowTest.class.getResourceAsStream("/" + renderer + ".class")) {
            assertNotNull(renderer, input);
            new ClassReader(input).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        assertEquals(RENDER_LIVING, node.superName);
        int calls = 0;
        for (MethodNode method : node.methods) {
            if (!"<init>".equals(method.name)) continue;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode) || insn.getOpcode() != Opcodes.INVOKESPECIAL) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (!RENDER_LIVING.equals(call.owner) || !"<init>".equals(call.name)) continue;
                assertEquals(SHADOW_CTOR, call.desc);
                AbstractInsnNode radius = call.getPrevious();
                while (radius != null && radius.getOpcode() < 0) radius = radius.getPrevious();
                assertNotNull(renderer + " has no shadow radius argument", radius);
                Object value = radius.getOpcode() == Opcodes.FCONST_0 ? 0F
                        : radius instanceof LdcInsnNode ? ((LdcInsnNode) radius).cst : null;
                assertEquals(renderer + " shadow radius; last argument opcode " + radius.getOpcode(),
                        Float.valueOf(expected), value);
                calls++;
            }
        }
        assertEquals(renderer + " superclass constructor count", 1, calls);
    }
}
