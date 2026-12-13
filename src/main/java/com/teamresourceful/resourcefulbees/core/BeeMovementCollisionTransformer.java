package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Interpose on scoped collision resolution, leaving the native movement epilogue in charge. */
public final class BeeMovementCollisionTransformer implements IClassTransformer {
    private static final String ENTITY = "net/minecraft/entity/Entity";
    private static final String WORLD = "net/minecraft/world/World";
    private static final String BOX = "net/minecraft/util/math/AxisAlignedBB";
    private static final String VEC = "net/minecraft/util/math/Vec3d";
    private static final String LIST = "Ljava/util/List;";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/entity/BeeMovementCollision";
    private static final String MOVE_DESC = "(Lnet/minecraft/entity/MoverType;DDD)V";
    private static final String QUERY_DESC = "(L" + ENTITY + ";L" + BOX + ";)" + LIST;
    private static final String OFFSET_DESC = "(L" + BOX + ";D)D";
    private static final String CLIPPED_MOVE_ARGS = "(L" + ENTITY + ";L" + BOX + ";DDDDDD)";
    private static final String STEP_DESC = CLIPPED_MOVE_ARGS + "L" + VEC + ";";
    private static final String HOOK_ARGS = "(L" + BOX + ";L" + BOX + ";DL" + ENTITY + ";" + LIST;
    private static final int DX = 2, DY = 4, DZ = 6; // The three double arguments to Entity.move.

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !"net.minecraft.entity.Entity".equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);
        for (MethodNode method : node.methods) {
            if (!named(method.name, "move", "func_70091_d") || !MOVE_DESC.equals(method.desc)) continue;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn instanceof MethodInsnNode && HOOK.equals(((MethodInsnNode) insn).owner)) return bytes;
            }
            if (!patch(method)) break;
            ClassWriter writer = new ClassWriter(reader, 0);
            node.accept(writer);
            return writer.toByteArray();
        }
        LogManager.getLogger("Resourceful Bees").warn("Skipped scoped bee collision order: unexpected Entity.move collision loop");
        return bytes;
    }

    private static boolean patch(MethodNode method) {
        int boxes = -1;
        MethodInsnNode primaryQuery = null, stepQuery = null, xOffset = null, zOffset = null;
        boolean vertical = false;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (!(insn instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) insn;
            AbstractInsnNode next = next(call);
            if (isCall(call, WORLD, QUERY_DESC, "getCollisionBoxes", "func_184144_a")
                    && next instanceof VarInsnNode && next.getOpcode() == Opcodes.ASTORE) {
                // Sneaking's earlier probes call List.isEmpty. The first stored list is the
                // primary sweep; the next one belongs to the native step-up retry.
                if (boxes >= 0) {
                    stepQuery = call;
                    break;
                }
                primaryQuery = call;
                boxes = ((VarInsnNode) next).var;
            } else if (boxes >= 0 && isOffset(call, DY, "calculateYOffset", "func_72323_b")) {
                if (vertical || xOffset != null || zOffset != null) return false;
                vertical = true;
            } else if (boxes >= 0 && isOffset(call, DX, "calculateXOffset", "func_72316_a")) {
                if (!vertical || xOffset != null || zOffset != null) return false;
                xOffset = call;
            } else if (boxes >= 0 && isOffset(call, DZ, "calculateZOffset", "func_72322_c")) {
                if (xOffset == null || zOffset != null) return false;
                zOffset = call;
            }
        }
        if (xOffset == null || zOffset == null) return false;
        boolean stepped = patchStep(method, primaryQuery, zOffset, stepQuery);
        if (!stepped) LogManager.getLogger("Resourceful Bees").warn("Kept native bee step retry: unexpected Entity.move step gate");
        replace(method, xOffset, boxes, true);
        replace(method, zOffset, boxes, false);
        method.maxStack = Math.max(method.maxStack + 4, stepped ? 14 : 0);
        return true;
    }

    private static boolean patchStep(MethodNode method, MethodInsnNode primaryQuery, MethodInsnNode lastClip,
                                     MethodInsnNode stepQuery) {
        if (stepQuery == null) return false;
        AbstractInsnNode thisRef = next(next(primaryQuery));
        AbstractInsnNode boxCall = next(thisRef);
        AbstractInsnNode savedBox = next(boxCall);
        if (!localOp(thisRef, Opcodes.ALOAD, 0) || !(boxCall instanceof MethodInsnNode)
                || !isCall((MethodInsnNode) boxCall, ENTITY, "()L" + BOX + ";", "getEntityBoundingBox", "func_174813_aQ")
                || var(savedBox, Opcodes.ASTORE) < 0) return false;

        for (AbstractInsnNode cursor = lastClip.getNext(); cursor != stepQuery; cursor = cursor.getNext()) {
            if (!(cursor instanceof FieldInsnNode) || cursor.getOpcode() != Opcodes.GETFIELD) continue;
            FieldInsnNode field = (FieldInsnNode) cursor;
            if (!ENTITY.equals(field.owner) || !"F".equals(field.desc) || !named(field.name, "stepHeight", "field_70138_W")) continue;
            // Match the positive-step, support and either-horizontal-axis-clipped gate. Branch to
            // the same epilogue already targeted by all three rejects. Do not assume local slots
            // for the saved box or the pre-collision movement arguments.
            AbstractInsnNode[] gate = new AbstractInsnNode[13];
            AbstractInsnNode instruction = field;
            for (int i = 0; i < gate.length; i++) gate[i] = instruction = next(instruction);
            LabelNode end = target(gate[2], Opcodes.IFLE);
            LabelNode start = target(gate[8], Opcodes.IFNE);
            if (!opcode(gate[0], Opcodes.FCONST_0) || !opcode(gate[1], Opcodes.FCMPL)
                    || var(gate[3], Opcodes.ILOAD) < 0 || end == null || start == null
                    || target(gate[4], Opcodes.IFEQ) != end || target(gate[12], Opcodes.IFEQ) != end
                    || !localOp(gate[6], Opcodes.DLOAD, DX) || !localOp(gate[10], Opcodes.DLOAD, DZ)
                    || !opcode(gate[7], Opcodes.DCMPL) || !opcode(gate[11], Opcodes.DCMPL)
                    || !hasEmptyFrame(start) || next(start) != next(gate[12])
                    || !localOp(next(start), Opcodes.DLOAD, DX)) return false;
            int requestedX = var(gate[5], Opcodes.DLOAD), requestedZ = var(gate[9], Opcodes.DLOAD);
            int requestedY = savedY(method, primaryQuery, requestedX, requestedZ);
            if (requestedY < 0) return false;
            int originalBox = var(savedBox, Opcodes.ASTORE);
            insertStep(method, next(start), end, originalBox, requestedX, requestedY, requestedZ);
            if (hasEmptyFrame(end)) {
                // Both stepped and flat branches join here, before resetPositionToBB and
                // before vanilla consumes the original and clipped offsets for collision flags.
                InsnList code = clippedMoveArgs(originalBox, requestedX, requestedY, requestedZ);
                code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "restorePositionAfterTinyClip",
                        CLIPPED_MOVE_ARGS + "V", false));
                method.instructions.insertBefore(next(end), code);
            } else {
                LogManager.getLogger("Resourceful Bees").warn("Kept legacy bee motion epsilon: unexpected Entity.move epilogue");
            }
            return true;
        }
        return false;
    }

    private static boolean hasEmptyFrame(LabelNode start) {
        for (AbstractInsnNode a = start.getNext(); a != null && a.getOpcode() < 0; a = a.getNext()) {
            if (a instanceof FrameNode) {
                FrameNode frame = (FrameNode) a;
                return frame.stack == null || frame.stack.isEmpty();
            }
        }
        return false;
    }

    private static int savedY(MethodNode method, MethodInsnNode primaryQuery, int x, int z) {
        if (x < 0 || z < 0) return -1;
        for (AbstractInsnNode a = method.instructions.getFirst(); a != primaryQuery; a = a.getNext()) {
            if (!localOp(a, Opcodes.DLOAD, DX) || !localOp(next(a), Opcodes.DSTORE, x)) continue;
            AbstractInsnNode yLoad = next(next(a)), yStore = next(yLoad), zLoad = next(yStore);
            if (localOp(yLoad, Opcodes.DLOAD, DY) && var(yStore, Opcodes.DSTORE) >= 0
                    && localOp(zLoad, Opcodes.DLOAD, DZ) && localOp(next(zLoad), Opcodes.DSTORE, z)) {
                return var(yStore, Opcodes.DSTORE);
            }
        }
        return -1;
    }

    private static LabelNode target(AbstractInsnNode insn, int opcode) {
        return insn instanceof JumpInsnNode && opcode(insn, opcode) ? ((JumpInsnNode) insn).label : null;
    }

    private static boolean opcode(AbstractInsnNode insn, int opcode) {
        return insn != null && insn.getOpcode() == opcode;
    }

    private static void insertStep(MethodNode method, AbstractInsnNode legacy, LabelNode end,
                                   int box, int x, int y, int z) {
        InsnList code = clippedMoveArgs(box, x, y, z);
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "stepDry", STEP_DESC, false));
        code.add(new InsnNode(Opcodes.DUP));
        LabelNode fallback = new LabelNode();
        code.add(new JumpInsnNode(Opcodes.IFNULL, fallback));
        String[] fields = "move".equals(method.name) ? new String[]{"x", "y", "z"}
                : new String[]{"field_72450_a", "field_72448_b", "field_72449_c"};
        for (int i = 0; i < fields.length; i++) {
            if (i != 2) code.add(new InsnNode(Opcodes.DUP));
            code.add(new FieldInsnNode(Opcodes.GETFIELD, VEC, fields[i], "D"));
            code.add(new VarInsnNode(Opcodes.DSTORE, DX + i * 2));
        }
        code.add(new JumpInsnNode(Opcodes.GOTO, end));
        code.add(fallback);
        // Same locals as the existing retry entry frame. Only the null Vec3d is on stack.
        code.add(new FrameNode(Opcodes.F_SAME1, 0, null, 1, new Object[]{VEC}));
        code.add(new InsnNode(Opcodes.POP));
        method.instructions.insertBefore(legacy, code);
    }

    private static InsnList clippedMoveArgs(int box, int x, int y, int z) {
        InsnList code = new InsnList();
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        code.add(new VarInsnNode(Opcodes.ALOAD, box));
        for (int slot : new int[]{x, y, z, DX, DY, DZ}) code.add(new VarInsnNode(Opcodes.DLOAD, slot));
        return code;
    }

    private static void replace(MethodNode method, MethodInsnNode call, int boxes, boolean x) {
        InsnList context = new InsnList();
        context.add(new VarInsnNode(Opcodes.ALOAD, 0));
        context.add(new VarInsnNode(Opcodes.ALOAD, boxes));
        if (x) context.add(new VarInsnNode(Opcodes.DLOAD, DZ));
        method.instructions.insertBefore(call, context);
        method.instructions.set(call, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK,
                x ? "clipX" : "clipZ", HOOK_ARGS + (x ? "D)D" : ")D"), false));
    }

    private static boolean isOffset(MethodInsnNode call, int local, String mcp, String srg) {
        AbstractInsnNode before = call.getPrevious();
        while (before != null && before.getOpcode() < 0) before = before.getPrevious();
        AbstractInsnNode after = next(call);
        return isCall(call, BOX, OFFSET_DESC, mcp, srg)
                && localOp(before, Opcodes.DLOAD, local) && localOp(after, Opcodes.DSTORE, local);
    }

    private static boolean localOp(AbstractInsnNode insn, int opcode, int local) {
        return var(insn, opcode) == local;
    }

    private static int var(AbstractInsnNode insn, int opcode) {
        return insn instanceof VarInsnNode && insn.getOpcode() == opcode ? ((VarInsnNode) insn).var : -1;
    }

    private static boolean isCall(MethodInsnNode call, String owner, String desc, String mcp, String srg) {
        return call.getOpcode() == Opcodes.INVOKEVIRTUAL && owner.equals(call.owner)
                && desc.equals(call.desc) && named(call.name, mcp, srg);
    }

    private static boolean named(String actual, String mcp, String srg) {
        return mcp.equals(actual) || srg.equals(actual);
    }

    private static AbstractInsnNode next(AbstractInsnNode insn) {
        if (insn != null) do { insn = insn.getNext(); } while (insn != null && insn.getOpcode() < 0);
        return insn;
    }
}
