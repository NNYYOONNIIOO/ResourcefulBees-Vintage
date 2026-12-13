package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Keep the native first-person overlay order, without making honey a vanilla water overlay. */
public final class HoneyScreenOverlayTransformer implements IClassTransformer {
    private static final String ITEM_RENDERER = "net.minecraft.client.renderer.ItemRenderer";
    private static final String PLAYER = "net/minecraft/client/entity/EntityPlayerSP";
    private static final String MATERIAL = "net/minecraft/block/material/Material";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/client/HoneyScreenOverlay";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !ITEM_RENDERER.equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode type = new ClassNode();
        reader.accept(type, 0);
        for (MethodNode method : type.methods) {
            if (method.desc.equals("(F)V") && (method.name.equals("renderOverlays") || method.name.equals("func_78447_b"))) {
                patch(method);
                ClassWriter out = new ClassWriter(reader, 0);
                type.accept(out);
                return out.toByteArray();
            }
        }
        throw new IllegalStateException("Missing Forge 2859 ItemRenderer.renderOverlays (honey screen overlay)");
    }

    private static void patch(MethodNode method) {
        MethodInsnNode anchor = null;
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (instruction.getOpcode() != Opcodes.INVOKEVIRTUAL) continue;
            MethodInsnNode call = (MethodInsnNode) instruction;
            if (!call.owner.equals(PLAYER) || !call.desc.equals("(L" + MATERIAL + ";)Z")
                    || !(call.name.equals("isInsideOfMaterial") || call.name.equals("func_70055_a"))) continue;
            AbstractInsnNode previous = call.getPrevious();
            while (previous != null && previous.getOpcode() < 0) previous = previous.getPrevious();
            if (previous == null || previous.getOpcode() != Opcodes.GETSTATIC) continue;
            FieldInsnNode field = (FieldInsnNode) previous;
            if (!field.owner.equals(MATERIAL) || !field.desc.equals("L" + MATERIAL + ";")
                    || !(field.name.equals("WATER") || field.name.equals("field_151586_h"))) continue;
            if (anchor != null) throw new IllegalStateException("Ambiguous Forge water-overlay check");
            anchor = call;
        }
        if (anchor == null) throw new IllegalStateException("Missing Forge water-overlay check");
        // Same stack inputs/output: no new jumps, stack-map frames or max-stack slots.
        method.instructions.set(anchor, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "renderOrUseWater",
                "(L" + PLAYER + ";L" + MATERIAL + ";)Z", false));
    }
}
