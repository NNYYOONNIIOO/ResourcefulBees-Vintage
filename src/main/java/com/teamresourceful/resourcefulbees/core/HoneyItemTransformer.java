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
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Add a fallback for qualifying RB honey, after the existing Forge/FFD item gravity decision. */
public final class HoneyItemTransformer implements IClassTransformer {
    private static final String ITEM = "net/minecraft/entity/item/EntityItem";
    private static final String ENTITY = "net/minecraft/entity/Entity";
    private static final String DECISION = "(ZL" + ITEM + ";)Z";
    private static final String FFD = "xy177/farmersfuturedelight/core/FFDGameplayHooks";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/honey/HoneyItemHooks";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !"net.minecraft.entity.item.EntityItem".equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode item = new ClassNode();
        reader.accept(item, 0);
        for (MethodNode method : item.methods) {
            if (!method.desc.equals("()V") || !(method.name.equals("onUpdate") || method.name.equals("func_70071_h_"))) continue;
            AbstractInsnNode anchor = findGravityBranch(method);
            if (anchor == null) break;
            InsnList hook = new InsnList();
            hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "suppressGravity", DECISION, false));
            // Leave the exact same boolean on the stack. No changes to branches, other hooks or stack frames.
            method.instructions.insertBefore(anchor, hook);
            method.maxStack = Math.max(method.maxStack, 2);
            ClassWriter writer = new ClassWriter(reader, 0);
            item.accept(writer);
            return writer.toByteArray();
        }
        LogManager.getLogger("Resourceful Bees").warn("Skipped honey item buoyancy: expected one Forge/FFD item gravity branch");
        return bytes;
    }

    private static AbstractInsnNode findGravityBranch(MethodNode method) {
        AbstractInsnNode found = null;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn.getOpcode() != Opcodes.INVOKEVIRTUAL) continue;
            MethodInsnNode call = (MethodInsnNode) insn;
            if (!isEntity(call.owner) || !call.desc.equals("()Z")
                    || !(call.name.equals("hasNoGravity") || call.name.equals("func_189652_ae"))) continue;
            AbstractInsnNode branch = next(call);
            if (loadsThis(branch) && isFfdDecision(next(branch))) branch = next(next(branch));
            if (!isGravitySubtraction(branch)) continue;
            if (found != null) return null;
            found = branch;
        }
        return found;
    }

    private static boolean isFfdDecision(AbstractInsnNode insn) {
        if (insn == null || insn.getOpcode() != Opcodes.INVOKESTATIC) return false;
        MethodInsnNode call = (MethodInsnNode) insn;
        return FFD.equals(call.owner) && "itemWaterBuoyancy".equals(call.name) && DECISION.equals(call.desc);
    }

    private static boolean isGravitySubtraction(AbstractInsnNode branch) {
        if (branch == null || branch.getOpcode() != Opcodes.IFNE) return false;
        AbstractInsnNode load = next(branch), dup = next(load), read = next(dup);
        AbstractInsnNode gravity = next(read), subtract = next(gravity), write = next(subtract);
        return loadsThis(load) && dup != null && dup.getOpcode() == Opcodes.DUP
                && isVerticalMotion(read, Opcodes.GETFIELD) && isVerticalMotion(write, Opcodes.PUTFIELD)
                && gravity instanceof LdcInsnNode && Double.valueOf((double) 0.04F).equals(((LdcInsnNode) gravity).cst)
                && subtract != null && subtract.getOpcode() == Opcodes.DSUB;
    }

    private static boolean isVerticalMotion(AbstractInsnNode insn, int opcode) {
        if (insn == null || insn.getOpcode() != opcode) return false;
        FieldInsnNode field = (FieldInsnNode) insn;
        return isEntity(field.owner) && "D".equals(field.desc)
                && (field.name.equals("motionY") || field.name.equals("field_70181_x"));
    }

    private static boolean isEntity(String owner) { return ITEM.equals(owner) || ENTITY.equals(owner); }

    private static boolean loadsThis(AbstractInsnNode insn) {
        return insn != null && insn.getOpcode() == Opcodes.ALOAD && ((VarInsnNode) insn).var == 0;
    }

    private static AbstractInsnNode next(AbstractInsnNode insn) {
        if (insn == null) return null;
        do { insn = insn.getNext(); } while (insn != null && insn.getOpcode() < 0);
        return insn;
    }
}
