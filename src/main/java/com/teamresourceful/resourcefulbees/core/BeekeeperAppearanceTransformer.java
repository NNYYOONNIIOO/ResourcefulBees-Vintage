package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Appends a draw-local layer without changing the renderer or its shared layer list. */
public final class BeekeeperAppearanceTransformer implements IClassTransformer {
    private static final String TARGET = "net.minecraft.client.renderer.entity.RenderLivingBase";
    private static final String RENDERER = TARGET.replace('.', '/');
    private static final String ENTITY = "Lnet/minecraft/entity/EntityLivingBase;";
    private static final String ITERATOR = "Ljava/util/Iterator;";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/client/BeekeeperProfessionAppearance";
    private static final String DESCRIPTOR = "(" + ITERATOR + "L" + RENDERER + ";" + ENTITY + ")" + ITERATOR;

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !TARGET.equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode target = new ClassNode();
        reader.accept(target, 0);
        for (MethodNode method : target.methods) {
            if (!(method.name.equals("renderLayers") || method.name.equals("func_177093_a"))
                    || !method.desc.equals("(" + ENTITY + "FFFFFFF)V")) continue;
            AbstractInsnNode anchor = null;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (call(insn, Opcodes.INVOKESTATIC, HOOK, "appendOverlay", DESCRIPTOR)) return bytes;
                if (insn.getOpcode() != Opcodes.GETFIELD) continue;
                FieldInsnNode field = (FieldInsnNode) insn;
                if (!field.owner.equals(RENDERER) || !field.desc.equals("Ljava/util/List;")
                        || !(field.name.equals("layerRenderers") || field.name.equals("field_177097_h"))) continue;
                AbstractInsnNode iterator = insn.getNext();
                while (iterator != null && iterator.getOpcode() < 0) iterator = iterator.getNext();
                if (!call(iterator, Opcodes.INVOKEINTERFACE, "java/util/List", "iterator", "()" + ITERATOR)) continue;
                if (anchor != null) return skip(bytes);
                anchor = iterator;
            }
            if (anchor == null) break;
            InsnList overlay = new InsnList();
            overlay.add(new VarInsnNode(Opcodes.ALOAD, 0));
            overlay.add(new VarInsnNode(Opcodes.ALOAD, 1));
            overlay.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "appendOverlay", DESCRIPTOR, false));
            // The hook consumes the iterator and the two added arguments, then leaves an iterator
            // for the original loop (including vanilla lightmap, hurt tint and outline handling).
            method.instructions.insert(anchor, overlay);
            method.maxStack += 2;
            ClassWriter writer = new ClassWriter(reader, 0);
            target.accept(writer);
            return writer.toByteArray();
        }
        return skip(bytes);
    }

    private static boolean call(AbstractInsnNode insn, int opcode, String owner, String name, String descriptor) {
        if (insn == null || insn.getOpcode() != opcode) return false;
        MethodInsnNode call = (MethodInsnNode) insn;
        return call.owner.equals(owner) && call.name.equals(name) && call.desc.equals(descriptor);
    }

    private static byte[] skip(byte[] bytes) {
        LogManager.getLogger("Resourceful Bees").warn("Skipped Beekeeper appearance: unrecognized renderer layer loop");
        return bytes;
    }
}
