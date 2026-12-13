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

/** R99: supplement Forge's shortened Entity water scan with full-body honey contact. */
public final class R99HoneyContactTransformer implements IClassTransformer {
    private static final String ENTITY = "net.minecraft.entity.Entity";
    private static final String WORLD = "net/minecraft/world/World";
    private static final String ACCELERATION = "(Lnet/minecraft/util/math/AxisAlignedBB;"
            + "Lnet/minecraft/block/material/Material;Lnet/minecraft/entity/Entity;)Z";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/honey/R99HoneyContactHooks";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !ENTITY.equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode entity = new ClassNode();
        reader.accept(entity, 0);
        for (MethodNode method : entity.methods) {
            if (!"()Z".equals(method.desc) || !named(method.name, "handleWaterMovement", "func_70072_I")) continue;
            if (containsHook(method)) return bytes;
            MethodInsnNode query = null;
            int queryCount = 0;
            for (AbstractInsnNode node : method.instructions.toArray()) {
                if (!(node instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) node;
                if (call.getOpcode() == Opcodes.INVOKEVIRTUAL && WORLD.equals(call.owner) && named(call.name, "handleMaterialAcceleration", "func_72918_a")
                        && ACCELERATION.equals(call.desc)) {
                    query = call;
                    queryCount++;
                }
            }
            AbstractInsnNode branch = query == null ? null : nextOpcode(query);
            if (queryCount != 1 || branch == null || branch.getOpcode() != Opcodes.IFEQ) {
                throw new IllegalStateException("Unexpected Forge 2859 Entity.handleWaterMovement layout (R99 honey)");
            }
            InsnList hook = new InsnList();
            hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "includeMissedContact",
                    "(ZLnet/minecraft/entity/Entity;)Z", false));
            // Consume and return the same boolean stack value; the existing frames stay valid.
            method.instructions.insert(query, hook);
            method.maxStack = Math.max(method.maxStack, 2);
            ClassWriter writer = new ClassWriter(reader, 0);
            entity.accept(writer);
            return writer.toByteArray();
        }
        throw new IllegalStateException("Missing Forge 2859 Entity.handleWaterMovement (R99 honey)");
    }

    private static boolean containsHook(MethodNode method) {
        for (AbstractInsnNode node : method.instructions.toArray()) {
            if (node instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) node;
                if (HOOK.equals(call.owner) && "includeMissedContact".equals(call.name)) return true;
            }
        }
        return false;
    }

    private static AbstractInsnNode nextOpcode(AbstractInsnNode node) {
        AbstractInsnNode next = node.getNext();
        while (next != null && next.getOpcode() < 0) next = next.getNext();
        return next;
    }

    private static boolean named(String actual, String deobfuscated, String srg) {
        return deobfuscated.equals(actual) || srg.equals(actual);
    }
}
