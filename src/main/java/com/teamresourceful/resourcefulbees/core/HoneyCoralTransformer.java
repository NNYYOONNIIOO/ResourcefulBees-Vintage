package com.teamresourceful.resourcefulbees.core;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Extend only the per-neighbor predicate in the FFD solid coral block. */
final class HoneyCoralTransformer {
    static final String TARGET = "xy177.farmersfuturedelight.common.block.BlockCoralBlock";
    private static final String API = "xy177/farmersfuturedelight/api/WaterloggedBlockApi";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/honey/HoneyCoralHydration";
    private static final String POS = "Lnet/minecraft/util/math/BlockPos;";
    private static final String SCAN = "(Lnet/minecraft/world/World;" + POS + ")Z";
    private static final String NEIGHBOR = "(Lnet/minecraft/world/IBlockAccess;" + POS + ")Z";

    private HoneyCoralTransformer() {}

    static byte[] transform(byte[] bytes) {
        ClassNode coral = new ClassNode();
        new ClassReader(bytes).accept(coral, 0);
        MethodInsnNode original = null;
        MethodNode scan = null;
        for (MethodNode method : coral.methods) {
            if (!"hasWater".equals(method.name) || !SCAN.equals(method.desc)
                    || (method.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC)) != (Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC)) continue;
            scan = method;
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (!(instruction instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) instruction;
                if (call.getOpcode() != Opcodes.INVOKESTATIC || !API.equals(call.owner)
                        || !"containsWater".equals(call.name) || !NEIGHBOR.equals(call.desc)) continue;
                if (original != null) throw unexpected();
                original = call;
            }
        }
        if (original == null) throw unexpected();
        // Same stack shape and unchanged six-face loop, scheduling, and dead-variant update.
        scan.instructions.set(original, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "supportsNeighbor", NEIGHBOR, false));
        ClassWriter out = new ClassWriter(0);
        coral.accept(out);
        return out.toByteArray();
    }

    private static IllegalStateException unexpected() {
        return new IllegalStateException("Unexpected FFD solid coral hydration predicate (verified against FFD 1.7.1 / Curse 9983436)");
    }
}
