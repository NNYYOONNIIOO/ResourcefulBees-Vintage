package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Run honey's separate current at Forge 2859's loaded-area exit, after FFD and the native water vector. */
public final class HoneyCurrentTransformer implements IClassTransformer {
    private static final String WORLD = "net.minecraft.world.World";
    private static final String ARGUMENTS = "Lnet/minecraft/util/math/AxisAlignedBB;"
            + "Lnet/minecraft/block/material/Material;Lnet/minecraft/entity/Entity;";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/honey/HoneyCurrentHooks";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !WORLD.equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode world = new ClassNode();
        reader.accept(world, 0);
        for (MethodNode method : world.methods) {
            if ((method.name.equals("handleMaterialAcceleration") || method.name.equals("func_72918_a"))
                    && method.desc.equals("(" + ARGUMENTS + ")Z")) {
                patch(method);
                ClassWriter out = new ClassWriter(reader, 0);
                world.accept(out);
                return out.toByteArray();
            }
        }
        throw new IllegalStateException("Missing Forge 2859 World.handleMaterialAcceleration (honey current)");
    }

    private static void patch(MethodNode method) {
        AbstractInsnNode loadedReturn = null;
        int unloadedReturns = 0;
        for (AbstractInsnNode node : method.instructions.toArray()) {
            if (node.getOpcode() != Opcodes.IRETURN) continue;
            AbstractInsnNode prev = node.getPrevious();
            while (prev != null && prev.getOpcode() < 0) prev = prev.getPrevious();
            if (prev != null && prev.getOpcode() == Opcodes.ICONST_0) {
                unloadedReturns++;
            } else if (prev != null && prev.getOpcode() == Opcodes.ILOAD && loadedReturn == null) {
                loadedReturn = prev;
            } else {
                throw new IllegalStateException("Unexpected World material-acceleration return (honey current)");
            }
        }
        if (unloadedReturns != 1 || loadedReturn == null) {
            throw new IllegalStateException("Expected Forge's unloaded and loaded material-acceleration returns");
        }
        InsnList hook = new InsnList();
        for (int i = 0; i <= 3; i++) hook.add(new VarInsnNode(Opcodes.ALOAD, i));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "applyHoneyCurrent",
                "(Lnet/minecraft/world/World;" + ARGUMENTS + ")V", false));
        // Empty stack on entry/exit; keep existing Forge/FFD frames and the original contact result.
        method.instructions.insertBefore(loadedReturn, hook);
        method.maxStack = Math.max(method.maxStack, 4);
    }
}
