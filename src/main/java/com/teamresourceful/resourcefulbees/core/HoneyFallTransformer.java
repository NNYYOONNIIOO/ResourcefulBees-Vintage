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
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Adapt honey fall distance without changing legacy wetness or landing. */
public final class HoneyFallTransformer implements IClassTransformer {
    private static final String ENTITY = "net/minecraft/entity/Entity";
    private static final String HOOK_DESCRIPTOR = "(L" + ENTITY + ";)V";
    private static final String FALL = "(DZLnet/minecraft/block/state/IBlockState;Lnet/minecraft/util/math/BlockPos;)V";
    private static final String FFD = "xy177/farmersfuturedelight/core/FFDGameplayHooks";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/honey/HoneyFallHooks";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !"net.minecraft.entity.Entity".equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode entity = new ClassNode();
        reader.accept(entity, 0);
        for (MethodNode tick : entity.methods) {
            if (!"()V".equals(tick.desc) || !named(tick.name, "onEntityUpdate", "func_70030_z")) continue;
            AbstractInsnNode waterDone = discardedWaterResult(tick);
            if (waterDone == null) break;
            InsnList hook = new InsnList();
            hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "resetDistanceOnContact", HOOK_DESCRIPTOR, false));
            tick.instructions.insert(waterDone, hook);
            tick.maxStack = Math.max(tick.maxStack, 1);
            if (!patchAirborneDistance(entity)) {
                LogManager.getLogger("Resourceful Bees").warn("Skipped airborne honey fall guard: unexpected Entity.updateFallState layout");
            }
            ClassWriter writer = new ClassWriter(reader, 0);
            entity.accept(writer);
            return writer.toByteArray();
        }
        LogManager.getLogger("Resourceful Bees").warn("Skipped honey fall reset: expected one base-tick water call and discarded result");
        return bytes;
    }

    private static boolean patchAirborneDistance(ClassNode entity) {
        for (MethodNode method : entity.methods) {
            if (FALL.equals(method.desc) && named(method.name, "updateFallState", "func_184231_a")) {
                return patchAirborneDistance(method);
            }
        }
        return false;
    }

    private static boolean patchAirborneDistance(MethodNode fall) {
        // Match Forge 2859's else-if (y < 0) and its fallDistance write, not the landing path.
        AbstractInsnNode grounded = firstOpcode(fall.instructions.getFirst());
        AbstractInsnNode branch = nextOpcode(grounded);
        if (!loads(grounded, Opcodes.ILOAD, 3) || !opcode(branch, Opcodes.IFEQ)) return false;
        AbstractInsnNode dy = nextOpcode(((JumpInsnNode) branch).label);
        if (!loads(dy, Opcodes.DLOAD, 1)) return false;
        AbstractInsnNode nonDescending = afterOpcodes(nextOpcode(dy), Opcodes.DCONST_0, Opcodes.DCMPG);
        if (!opcode(nonDescending, Opcodes.IFGE)) return false;

        AbstractInsnNode receiver = nextOpcode(nonDescending);
        AbstractInsnNode self = nextOpcode(receiver);
        if (!loads(receiver, Opcodes.ALOAD, 0) || !loads(self, Opcodes.ALOAD, 0)) return false;
        AbstractInsnNode read = nextOpcode(self);
        AbstractInsnNode step = afterOpcodes(nextOpcode(read), Opcodes.F2D);
        AbstractInsnNode store = afterOpcodes(nextOpcode(step), Opcodes.DSUB, Opcodes.D2F);
        LabelNode exit = ((JumpInsnNode) nonDescending).label;
        if (!distanceField(read, Opcodes.GETFIELD) || !loads(step, Opcodes.DLOAD, 1)
                || !distanceField(store, Opcodes.PUTFIELD) || !opcode(nextOpcode(exit), Opcodes.RETURN)
                || nextOpcode(store) != nextOpcode(exit)) return false;

        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "skipAirborneDistance", "(L" + ENTITY + ";)Z", false));
        hook.add(new JumpInsnNode(Opcodes.IFNE, exit));
        // Both edges already have an empty stack; share the original return frame.
        fall.instructions.insert(nonDescending, hook);
        return true;
    }

    private static boolean distanceField(AbstractInsnNode node, int op) {
        if (!opcode(node, op)) return false;
        FieldInsnNode field = (FieldInsnNode) node;
        return ENTITY.equals(field.owner) && "F".equals(field.desc) && named(field.name, "fallDistance", "field_70143_R");
    }

    private static boolean loads(AbstractInsnNode node, int op, int local) {
        return opcode(node, op) && ((VarInsnNode) node).var == local;
    }

    private static boolean opcode(AbstractInsnNode node, int op) {
        return node != null && node.getOpcode() == op;
    }

    private static AbstractInsnNode afterOpcodes(AbstractInsnNode node, int... ops) {
        for (int op : ops) {
            if (!opcode(node, op)) return null;
            node = nextOpcode(node);
        }
        return node;
    }

    private static AbstractInsnNode discardedWaterResult(MethodNode method) {
        AbstractInsnNode result = null;
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (instruction.getOpcode() != Opcodes.INVOKEVIRTUAL) continue;
            MethodInsnNode call = (MethodInsnNode) instruction;
            if (!ENTITY.equals(call.owner) || !"()Z".equals(call.desc)
                    || !named(call.name, "handleWaterMovement", "func_70072_I")) continue;
            AbstractInsnNode next = nextOpcode(call);
            if (next instanceof VarInsnNode && next.getOpcode() == Opcodes.ALOAD && ((VarInsnNode) next).var == 0) {
                AbstractInsnNode hook = nextOpcode(next);
                if (!(hook instanceof MethodInsnNode) || hook.getOpcode() != Opcodes.INVOKESTATIC) return null;
                MethodInsnNode ffd = (MethodInsnNode) hook;
                // FFD 1.7.1 inserts its lava current between the water call and the POP.
                if (!FFD.equals(ffd.owner) || !"applyLavaCurrent".equals(ffd.name) || !HOOK_DESCRIPTOR.equals(ffd.desc)) return null;
                next = nextOpcode(hook);
            }
            if (result != null || next == null || next.getOpcode() != Opcodes.POP) return null;
            result = next;
        }
        return result;
    }

    private static AbstractInsnNode nextOpcode(AbstractInsnNode node) {
        return node == null ? null : firstOpcode(node.getNext());
    }

    private static AbstractInsnNode firstOpcode(AbstractInsnNode node) {
        while (node != null && node.getOpcode() < 0) node = node.getNext();
        return node;
    }

    private static boolean named(String name, String mcp, String srg) {
        return mcp.equals(name) || srg.equals(name);
    }
}
