package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Leaves FFD's own JEI categories, pagination and per-item drop odds in charge. */
public final class FfdArchaeologyJeiTransformer implements IClassTransformer {
    private static final String TARGET = "xy177.farmersfuturedelight.compat.jei.FFDJeiLootTable";
    private static final String OPEN = "(Ljava/lang/String;)Ljava/io/InputStream;";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/registry/TrailRuinsPotteryLoot";

    @Override public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !TARGET.equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        if (!TARGET.replace('.', '/').equals(reader.getClassName())) return bytes;
        ClassNode type = new ClassNode();
        reader.accept(type, 0);
        for (MethodNode method : type.methods) {
            if (!"read".equals(method.name) || !"(Lnet/minecraft/util/ResourceLocation;)Ljava/util/List;".equals(method.desc)) continue;
            MethodInsnNode original = null;
            for (AbstractInsnNode instruction = method.instructions.getFirst(); instruction != null; instruction = instruction.getNext()) {
                if (!(instruction instanceof MethodInsnNode)) continue;
                MethodInsnNode invoke = (MethodInsnNode) instruction;
                if (HOOK.equals(invoke.owner) && "openForJei".equals(invoke.name)) return bytes;
                if (invoke.getOpcode() != Opcodes.INVOKEVIRTUAL || !"java/lang/Class".equals(invoke.owner)
                        || !"getResourceAsStream".equals(invoke.name) || !OPEN.equals(invoke.desc)) continue;
                if (original != null) {
                    LogManager.getLogger("resourcefulbees").warn("FFD JEI loot reader has multiple resource lookups; leaving it unchanged");
                    return bytes;
                }
                original = invoke;
            }
            if (original == null) break;
            // The static bridge consumes the same class and path already on the stack.
            method.instructions.set(original, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "openForJei",
                    "(Ljava/lang/Class;Ljava/lang/String;)Ljava/io/InputStream;", false));
            ClassWriter writer = new ClassWriter(reader, 0);
            type.accept(writer);
            return writer.toByteArray();
        }
        LogManager.getLogger("resourcefulbees").warn("FFD JEI archaeology loot reader not recognized");
        return bytes;
    }
}
