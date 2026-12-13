package com.teamresourceful.resourcefulbees.core;

import com.google.common.io.ByteStreams;
import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class BeeMovementCollisionTransformerTest {
    private static final String ENTITY = "net.minecraft.entity.Entity";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/entity/BeeMovementCollision";

    @Test
    public void wrapsTheScopedClipsStepAndPostCollisionPosition() throws IOException {
        byte[] original = entityClass();
        BeeMovementCollisionTransformer transformer = new BeeMovementCollisionTransformer();
        assertSame(original, transformer.transform("elsewhere", "elsewhere", original));
        byte[] patched = transformer.transform(ENTITY, ENTITY, original);
        assertNotSame(original, patched);
        assertSame(patched, transformer.transform(ENTITY, ENTITY, patched));
        ClassNode node = new ClassNode();
        new ClassReader(patched).accept(node, 0);
        List<String> patchedClips = new ArrayList<>();
        int untouchedStepClips = 0;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (HOOK.equals(call.owner)) {
                    assertEquals("move", method.name);
                    patchedClips.add(call.name);
                }
                if ("move".equals(method.name) && ("calculateXOffset".equals(call.name) || "calculateZOffset".equals(call.name))) {
                    untouchedStepClips++;
                }
            }
        }
        assertEquals(Arrays.asList("clipX", "clipZ", "stepDry", "restorePositionAfterTinyClip"), patchedClips);
        assertTrue("unscoped entities still have their legacy step-up loops", untouchedStepClips > 0);
    }

    private static byte[] entityClass() throws IOException {
        try (InputStream stream = BeeMovementCollisionTransformerTest.class.getResourceAsStream("/net/minecraft/entity/Entity.class")) {
            assertNotNull(stream);
            return ByteStreams.toByteArray(stream);
        }
    }
}
