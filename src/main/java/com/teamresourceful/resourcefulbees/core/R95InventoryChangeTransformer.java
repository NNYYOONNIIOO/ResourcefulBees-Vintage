package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.Arrays;

import static org.objectweb.asm.Opcodes.*;

/** Tee the actual Forge 2859 detection read; leave the native listener/packet loop intact. */
public final class R95InventoryChangeTransformer implements IClassTransformer {
    private static final String CONTAINER = "net/minecraft/inventory/Container";
    private static final String SLOT = "net/minecraft/inventory/Slot";
    private static final String STACK = "Lnet/minecraft/item/ItemStack;";
    private static final String LIST = "Ljava/util/List;";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/advancement/ChangedInventoryStackHooks";
    private static final String PASS = HOOK + "$Pass";
    private static final String PASS_TYPE = "L" + PASS + ";";

    @Override public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !CONTAINER.replace('/', '.').equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        if (!CONTAINER.equals(reader.getClassName())) return bytes;
        ClassNode type = new ClassNode();
        reader.accept(type, ClassReader.EXPAND_FRAMES);
        MethodNode method = null;
        String listeners = null;
        for (MethodNode candidate : type.methods) {
            if ((candidate.access & ACC_STATIC) != 0 || !"()V".equals(candidate.desc)
                    || !named(candidate.name, "detectAndSendChanges", "func_75142_b")) continue;
            if (method != null) return skip(bytes);
            method = candidate;
        }
        for (FieldNode field : type.fields) {
            if ((field.access & ACC_STATIC) != 0 || !LIST.equals(field.desc)
                    || !named(field.name, "listeners", "field_75149_d")) continue;
            if (listeners != null) return skip(bytes);
            listeners = field.name;
        }
        if (method == null || listeners == null) return skip(bytes);
        AbstractInsnNode[] code = Arrays.stream(method.instructions.toArray())
                .filter(insn -> insn.getOpcode() >= 0).toArray(AbstractInsnNode[]::new);
        AbstractInsnNode read = null, exit = null;
        int full = -1, share = -1, send = -1;
        for (int i = 0; i < code.length; i++) {
            AbstractInsnNode insn = code[i];
            if (insn instanceof MethodInsnNode && HOOK.equals(((MethodInsnNode) insn).owner)) return bytes;
            if (insn.getOpcode() == RETURN) {
                if (exit != null || i + 1 != code.length) return skip(bytes);
                exit = insn;
            }
            if (call(insn, INVOKEVIRTUAL, SLOT, "()" + STACK, "getStack", "func_75211_c")) {
                if (read != null || i < 5 || i + 1 == code.length
                        || local(code[i - 5], ALOAD) != 0 || !slotsField(code[i - 4]) || local(code[i - 3], ILOAD) < 0
                        || !call(code[i - 2], INVOKEINTERFACE, "java/util/List", "(I)Ljava/lang/Object;", "get", "get")
                        || !(code[i - 1] instanceof TypeInsnNode) || code[i - 1].getOpcode() != CHECKCAST
                        || !SLOT.equals(((TypeInsnNode) code[i - 1]).desc) || local(code[i + 1], ASTORE) < 0) return skip(bytes);
                read = insn;
            }
            String equal = "(" + STACK + STACK + ")Z";
            if (call(insn, INVOKESTATIC, "net/minecraft/item/ItemStack", equal, "areItemStacksEqual", "func_77989_b")) {
                if (full >= 0 || read == null) return skip(bytes);
                full = i;
            }
            if (call(insn, INVOKESTATIC, "net/minecraft/item/ItemStack", equal,
                    "areItemStacksEqualUsingNBTShareTag", "areItemStacksEqualUsingNBTShareTag")) {
                if (share >= 0 || full < 0) return skip(bytes);
                share = i;
            }
            if (call(insn, INVOKEINTERFACE, "net/minecraft/inventory/IContainerListener", "(L" + CONTAINER + ";I" + STACK + ")V",
                    "sendSlotContents", "func_71111_a")) {
                if (send >= 0 || share < 0) return skip(bytes);
                send = i;
            }
        }
        if (exit == null || send < 0 || !method.tryCatchBlocks.isEmpty()) return skip(bytes);
        int pass = method.maxLocals;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (!(insn instanceof FrameNode)) continue;
            FrameNode frame = (FrameNode) insn;
            if (frame.type != F_NEW || frame.local == null || frame.local.size() > pass
                    || frame.local.contains(LONG) || frame.local.contains(DOUBLE)) return skip(bytes);
            frame.local = new ArrayList<>(frame.local);
            while (frame.local.size() < pass) frame.local.add(TOP);
            frame.local.add(PASS);
        }

        LabelNode start = new LabelNode(), stop = new LabelNode(), failed = new LabelNode();
        InsnList entry = new InsnList();
        entry.add(new VarInsnNode(ALOAD, 0));
        entry.add(new VarInsnNode(ALOAD, 0));
        entry.add(new FieldInsnNode(GETFIELD, CONTAINER, listeners, LIST));
        entry.add(new MethodInsnNode(INVOKESTATIC, HOOK, "begin", "(L" + CONTAINER + ";" + LIST + ")" + PASS_TYPE, false));
        entry.add(new VarInsnNode(ASTORE, pass));
        entry.add(start);
        method.instructions.insert(entry);
        method.instructions.insertBefore(read, new VarInsnNode(ALOAD, pass));
        method.instructions.set(read, new MethodInsnNode(INVOKESTATIC, HOOK, "read", "(L" + SLOT + ";" + PASS_TYPE + ")" + STACK, false));
        method.instructions.insertBefore(exit, stop);
        method.instructions.insertBefore(exit, end(pass, ICONST_1));
        method.instructions.add(failed);
        Object[] locals = new Object[pass + 1];
        Arrays.fill(locals, TOP);
        locals[0] = CONTAINER;
        locals[pass] = PASS;
        method.instructions.add(new FrameNode(F_NEW, locals.length, locals, 1, new Object[]{"java/lang/Throwable"}));
        method.instructions.add(end(pass, ICONST_0));
        method.instructions.add(new InsnNode(ATHROW));
        method.tryCatchBlocks.add(new TryCatchBlockNode(start, stop, failed, null));
        // This method has only category-one locals. The explicit frames avoid hierarchy loading here.
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        return writer.toByteArray();
    }

    private static InsnList end(int pass, int completed) {
        InsnList code = new InsnList();
        code.add(new VarInsnNode(ALOAD, pass));
        code.add(new InsnNode(completed));
        code.add(new MethodInsnNode(INVOKESTATIC, HOOK, "end", "(" + PASS_TYPE + "Z)V", false));
        return code;
    }

    private static boolean slotsField(AbstractInsnNode node) {
        if (!(node instanceof FieldInsnNode) || node.getOpcode() != GETFIELD) return false;
        FieldInsnNode field = (FieldInsnNode) node;
        return CONTAINER.equals(field.owner) && LIST.equals(field.desc) && named(field.name, "inventorySlots", "field_75151_b");
    }

    private static boolean call(AbstractInsnNode node, int opcode, String owner, String desc, String mcp, String srg) {
        if (!(node instanceof MethodInsnNode) || node.getOpcode() != opcode) return false;
        MethodInsnNode call = (MethodInsnNode) node;
        return owner.equals(call.owner) && desc.equals(call.desc) && named(call.name, mcp, srg);
    }

    private static int local(AbstractInsnNode insn, int opcode) {
        return insn.getOpcode() == opcode ? ((VarInsnNode) insn).var : -1;
    }

    private static boolean named(String name, String mcp, String srg) { return mcp.equals(name) || srg.equals(name); }

    private static byte[] skip(byte[] bytes) {
        LogManager.getLogger("Resourceful Bees").warn("Skipped R95 inventory delivery: unexpected Container detection loop");
        return bytes;
    }
}
