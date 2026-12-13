package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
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

/** Narrow post-deobfuscation seams for placement and the timing of lost RB honey support. */
public final class HoneyReedTransformer implements IClassTransformer {
    private static final String REED = "net/minecraft/block/BlockReed";
    private static final String WORLD = "net/minecraft/world/World";
    private static final String SERVER = WORLD + "Server";
    private static final String POS = "Lnet/minecraft/util/math/BlockPos;";
    private static final String SUPPORT = "(L" + WORLD + ";" + POS + ")Z";
    private static final String STATE = "net/minecraft/block/state/IBlockState";
    private static final String MATERIAL = "net/minecraft/block/material/Material";
    private static final String MATERIAL_TYPE = "L" + MATERIAL + ";";
    private static final String HYDRATION = "com/teamresourceful/resourcefulbees/honey/HoneyReedHydration";
    private static final String TIMING = "com/teamresourceful/resourcefulbees/honey/HoneyReedTiming";
    private static final String DROP = "(L" + WORLD + ";" + POS + "L" + STATE + ";)Z";
    private static final String TICK = "(L" + WORLD + ";" + POS + "L" + STATE + ";Ljava/util/Random;)V";
    private static final String NOTIFY = "(L" + STATE + ";L" + WORLD + ";" + POS + "Lnet/minecraft/block/Block;" + POS + ")V";
    private static final String WRITE_ARGS = POS + "Lnet/minecraft/world/chunk/Chunk;L" + STATE + ";L" + STATE + ";";
    private static final String MARK = "(" + WRITE_ARGS + "I)V";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || transformedName == null) return bytes;
        String target = transformedName.replace('.', '/');
        if (!target.equals(REED) && !target.equals(WORLD) && !target.equals(SERVER)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode type = new ClassNode();
        reader.accept(type, 0);
        if (target.equals(WORLD)) patchCommittedWrite(type);
        else if (target.equals(SERVER)) patchTimeAdvance(type);
        else patchReed(type);
        ClassWriter out = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        type.accept(out);
        return out.toByteArray();
    }

    private static void patchReed(ClassNode reed) {
        int placement = 0, notify = 0, tick = 0;
        String randomName = null;
        for (MethodNode method : reed.methods) {
            if (SUPPORT.equals(method.desc) && named(method.name, "canPlaceBlockAt", "func_176196_c")) {
                placement += patchWaterCheck(method);
            } else if (NOTIFY.equals(method.desc) && named(method.name, "neighborChanged", "func_189540_a")) {
                patchNeighbor(reed.name, method);
                notify++;
            } else if (TICK.equals(method.desc) && named(method.name, "updateTick", "func_180650_b")) {
                patchRandomPrecheck(reed.name, method);
                randomName = method.name.equals("updateTick") ? "randomTick" : "func_180645_a";
                tick++;
            } else if (TICK.equals(method.desc) && named(method.name, "randomTick", "func_180645_a")) {
                throw new IllegalStateException("BlockReed now defines randomTick; cannot isolate random growth");
            }
        }
        if (placement != 1 || notify != 1 || tick != 1) {
            throw new IllegalStateException("Unexpected BlockReed hydration/timing seams: " + placement + "/" + notify + "/" + tick);
        }
        MethodNode random = new MethodNode(Opcodes.ACC_PUBLIC, randomName, TICK, null, null);
        for (int slot = 0; slot <= 4; slot++) random.instructions.add(new VarInsnNode(Opcodes.ALOAD, slot));
        random.instructions.add(hook("randomTick", "(L" + reed.name + ";" + TICK.substring(1)));
        random.instructions.add(new InsnNode(Opcodes.RETURN));
        reed.methods.add(random);
    }

    private static void patchCommittedWrite(ClassNode world) {
        int writes = 0;
        for (MethodNode method : world.methods) {
            if (!method.name.equals("markAndNotifyBlock") || !method.desc.equals(MARK)) continue;
            InsnList before = new InsnList();
            for (int slot = 0; slot <= 4; slot++) before.add(new VarInsnNode(Opcodes.ALOAD, slot));
            before.add(hook("committed", "(L" + WORLD + ";" + WRITE_ARGS + ")V"));
            method.instructions.insert(before);
            writes++;
        }
        if (writes != 1) throw new IllegalStateException("Missing Forge committed block write seam for honey cane");
    }

    private static void patchTimeAdvance(ClassNode world) {
        int clocks = 0;
        for (MethodNode method : world.methods) {
            if (!method.desc.equals("()V") || !named(method.name, "tick", "func_72835_b")) continue;
            for (AbstractInsnNode node : method.instructions.toArray()) {
                if (!(node instanceof MethodInsnNode) || node.getOpcode() != Opcodes.INVOKEVIRTUAL) continue;
                MethodInsnNode call = (MethodInsnNode) node;
                if (!call.owner.equals(world.name) || !call.desc.equals("(Z)Z")
                        || !named(call.name, "tickUpdates", "func_72955_a")) continue;
                AbstractInsnNode flag = previousOpcode(call);
                if (flag == null || flag.getOpcode() != Opcodes.ICONST_0) continue;
                AbstractInsnNode receiver = previousOpcode(flag);
                if (!load(receiver, 0)) continue;
                InsnList before = new InsnList();
                before.add(new VarInsnNode(Opcodes.ALOAD, 0));
                before.add(hook("beforeBlockTicks", "(L" + SERVER + ";)V"));
                method.instructions.insertBefore(receiver, before);
                clocks++;
            }
        }
        if (clocks != 1) throw new IllegalStateException("Missing Forge block tick clock for honey cane");
    }

    private static void patchNeighbor(String owner, MethodNode method) {
        MethodInsnNode drop = dropCall(owner, method);
        LabelNode vanilla = new LabelNode();
        InsnList head = new InsnList();
        for (int slot : new int[]{0, 2, 3, 5}) head.add(new VarInsnNode(Opcodes.ALOAD, slot));
        head.add(hook("deferNeighborCheck", "(L" + owner + ";L" + WORLD + ";" + POS + POS + ")Z"));
        head.add(new JumpInsnNode(Opcodes.IFEQ, vanilla));
        head.add(new InsnNode(Opcodes.RETURN));
        head.add(vanilla);
        head.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        // The native neighbor path starts with the receiver and arguments of this call.
        AbstractInsnNode receiver = drop;
        for (int slot : new int[]{1, 3, 2, 0}) {
            receiver = previousOpcode(receiver);
            if (!load(receiver, slot)) throw new IllegalStateException("Unexpected BlockReed neighbor check layout");
        }
        if (previousOpcode(receiver) != null) throw new IllegalStateException("Expected initial BlockReed neighbor check");
        method.instructions.insertBefore(receiver, head);
    }

    private static void patchRandomPrecheck(String owner, MethodNode method) {
        AbstractInsnNode receiver = dropCall(owner, method);
        for (int slot : new int[]{3, 2, 1, 0}) {
            receiver = previousOpcode(receiver);
            if (!load(receiver, slot)) throw new IllegalStateException("Unexpected BlockReed growth check layout");
        }
        AbstractInsnNode stacked = previousOpcode(receiver);
        if (!(stacked instanceof JumpInsnNode) || stacked.getOpcode() != Opcodes.IF_ACMPEQ) {
            throw new IllegalStateException("Missing BlockReed stack check before growth");
        }
        InsnList guard = new InsnList();
        guard.add(new VarInsnNode(Opcodes.ALOAD, 1));
        guard.add(new VarInsnNode(Opcodes.ALOAD, 2));
        guard.add(hook("bypassRandomSurvival", SUPPORT));
        guard.add(new JumpInsnNode(Opcodes.IFNE, ((JumpInsnNode) stacked).label));
        method.instructions.insertBefore(receiver, guard);
    }

    private static MethodInsnNode dropCall(String owner, MethodNode method) {
        MethodInsnNode found = null;
        for (AbstractInsnNode node : method.instructions.toArray()) {
            if (!(node instanceof MethodInsnNode) || node.getOpcode() != Opcodes.INVOKEVIRTUAL) continue;
            MethodInsnNode call = (MethodInsnNode) node;
            if (!call.owner.equals(owner) || !call.desc.equals(DROP)) continue;
            if (found != null) throw new IllegalStateException("Ambiguous BlockReed drop guard in " + method.name);
            found = call;
        }
        if (found == null) throw new IllegalStateException("Missing BlockReed drop guard in " + method.name);
        return found;
    }

    private static AbstractInsnNode previousOpcode(AbstractInsnNode node) {
        do { node = node.getPrevious(); } while (node != null && node.getOpcode() < 0);
        return node;
    }

    private static boolean load(AbstractInsnNode node, int slot) {
        return node instanceof VarInsnNode && node.getOpcode() == Opcodes.ALOAD && ((VarInsnNode) node).var == slot;
    }

    private static MethodInsnNode hook(String name, String desc) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC, TIMING, name, desc, false);
    }

    private static int patchWaterCheck(MethodNode method) {
        int patched = 0;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (!(insn instanceof MethodInsnNode) || insn.getOpcode() != Opcodes.INVOKEINTERFACE) continue;
            MethodInsnNode getMaterial = (MethodInsnNode) insn;
            if (!STATE.equals(getMaterial.owner) || !getMaterial.desc.equals("()" + MATERIAL_TYPE)
                    || !named(getMaterial.name, "getMaterial", "func_185904_a")) continue;
            AbstractInsnNode next = insn.getNext();
            if (!(next instanceof FieldInsnNode) || next.getOpcode() != Opcodes.GETSTATIC) continue;
            FieldInsnNode water = (FieldInsnNode) next;
            if (!MATERIAL.equals(water.owner) || !MATERIAL_TYPE.equals(water.desc)
                    || !named(water.name, "WATER", "field_151586_h")) continue;
            AbstractInsnNode branch = water.getNext();
            if (!(branch instanceof JumpInsnNode) || branch.getOpcode() != Opcodes.IF_ACMPEQ) continue;

            // Replace only `neighbor.getMaterial() == Material.WATER`, leaving the native
            // canSustainPlant override, soil guard, horizontal search, and frosted ice intact.
            method.instructions.set(getMaterial, new MethodInsnNode(Opcodes.INVOKESTATIC, HYDRATION,
                    "isSupportingLiquid", "(L" + STATE + ";)Z", false));
            method.instructions.remove(water);
            method.instructions.set(branch, new JumpInsnNode(Opcodes.IFNE, ((JumpInsnNode) branch).label));
            patched++;
        }
        return patched;
    }

    private static boolean named(String found, String mcp, String srg) {
        return found.equals(mcp) || found.equals(srg);
    }
}
