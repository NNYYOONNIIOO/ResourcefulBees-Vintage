package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Route only the native sponge's two absorption triggers, leaving FFD's placement hook in place. */
public final class HoneySpongeTransformer implements IClassTransformer {
    private static final String SPONGE = "net.minecraft.block.BlockSponge";
    private static final String OWNER = "net/minecraft/block/BlockSponge";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/honey/HoneySpongeAbsorption";
    private static final String STATE = "Lnet/minecraft/block/state/IBlockState;";
    private static final String WORLD_POS = "Lnet/minecraft/world/World;Lnet/minecraft/util/math/BlockPos;";
    private static final String ABSORB = "(" + WORLD_POS + STATE + ")V";
    private static final String NEIGHBOR = "(" + STATE + WORLD_POS + "Lnet/minecraft/block/Block;Lnet/minecraft/util/math/BlockPos;)V";
    private static final String BRIDGE_NAME = "resourcefulbees$tryAbsorbHydratingHoney";
    private static final String BRIDGE_DESC = "(" + WORLD_POS + STATE + "Z)V";

    @Override public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !SPONGE.equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode sponge = new ClassNode();
        reader.accept(sponge, 0);
        String original = null;
        int placement = 0;
        int neighbor = 0;
        for (MethodNode method : sponge.methods) {
            boolean placed = method.desc.equals(ABSORB) && named(method.name, "onBlockAdded", "func_176213_c");
            if (!placed && !(method.desc.equals(NEIGHBOR) && named(method.name, "neighborChanged", "func_189540_a"))) continue;
            for (AbstractInsnNode node : method.instructions.toArray()) {
                if (!(node instanceof MethodInsnNode) || node.getOpcode() != Opcodes.INVOKEVIRTUAL) continue;
                MethodInsnNode call = (MethodInsnNode) node;
                if (!OWNER.equals(call.owner) || !ABSORB.equals(call.desc) || !named(call.name, "tryAbsorb", "func_176311_e")) continue;
                if (original != null && !original.equals(call.name)) throw new IllegalStateException("Mixed BlockSponge mappings");
                original = call.name;
                method.instructions.insertBefore(call, new InsnNode(placed ? Opcodes.ICONST_1 : Opcodes.ICONST_0));
                method.instructions.set(call, new MethodInsnNode(Opcodes.INVOKESPECIAL, OWNER, BRIDGE_NAME, BRIDGE_DESC, false));
                method.maxStack++;
                if (placed) placement++; else neighbor++;
            }
        }
        if (placement != 1 || neighbor != 1) {
            throw new IllegalStateException("Unexpected BlockSponge absorption calls: " + placement + "/" + neighbor);
        }
        sponge.methods.add(bridge(original));
        ClassWriter writer = new ClassWriter(reader, 0);
        sponge.accept(writer);
        return writer.toByteArray();
    }

    private static MethodNode bridge(String original) {
        MethodNode method = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC, BRIDGE_NAME, BRIDGE_DESC, null, null);
        InsnList code = method.instructions;
        LabelNode end = new LabelNode();
        for (int i = 1; i <= 3; i++) code.add(new VarInsnNode(Opcodes.ALOAD, i));
        code.add(new VarInsnNode(Opcodes.ILOAD, 4));
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "tryAbsorb", "(" + WORLD_POS + STATE + "Z)Z", false));
        code.add(new JumpInsnNode(Opcodes.IFNE, end));
        for (int i = 0; i <= 3; i++) code.add(new VarInsnNode(Opcodes.ALOAD, i));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, OWNER, original, ABSORB, false));
        code.add(end);
        code.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        code.add(new InsnNode(Opcodes.RETURN));
        method.maxStack = 4;
        method.maxLocals = 5;
        return method;
    }

    private static boolean named(String found, String mcp, String srg) {
        return mcp.equals(found) || srg.equals(found);
    }
}
