package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Only the 2859 falling-entity powder path. Leave movement, landing, and FFD's height checks in place. */
public final class HoneyFallingConcreteTransformer implements IClassTransformer {
    private static final String FALLING_ENTITY = "net.minecraft.entity.item.EntityFallingBlock";
    private static final String STATE = "Lnet/minecraft/block/state/IBlockState;";
    private static final String MATERIAL = "net/minecraft/block/material/Material";
    private static final String WORLD = "net/minecraft/world/World";
    private static final String FALLING = "net/minecraft/block/BlockFalling";
    private static final String HOOKS = "com/teamresourceful/resourcefulbees/honey/HoneyFallingConcreteHooks";
    private static final String RAY = "Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/Vec3d;Z)Lnet/minecraft/util/math/RayTraceResult;";
    private static final String LAND = "L" + WORLD + ";Lnet/minecraft/util/math/BlockPos;" + STATE + STATE + ")V";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !FALLING_ENTITY.equals(transformedName)) return bytes;
        ClassNode falling = new ClassNode();
        new ClassReader(bytes).accept(falling, 0);
        for (MethodNode method : falling.methods) {
            if (!named(method.name, "onUpdate", "func_70071_h_") || !method.desc.equals("()V")) continue;
            patch(method);
            ClassWriter out = new ClassWriter(0); // Same stack at the existing branches and frames.
            falling.accept(out);
            return out.toByteArray();
        }
        throw new IllegalStateException("Missing EntityFallingBlock update (honey concrete)");
    }

    private static void patch(MethodNode method) {
        int hydrates = 0, ray = 0, land = 0;
        for (AbstractInsnNode node : method.instructions.toArray()) {
            if (!(node instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) node;
            if (call.getOpcode() == Opcodes.INVOKEINTERFACE && call.owner.equals("net/minecraft/block/state/IBlockState")
                    && named(call.name, "getMaterial", "func_185904_a") && call.desc.equals("()L" + MATERIAL + ";")) {
                AbstractInsnNode field = nextOpcode(call);
                if (!(field instanceof FieldInsnNode) || field.getOpcode() != Opcodes.GETSTATIC) continue;
                FieldInsnNode water = (FieldInsnNode) field;
                if (!water.owner.equals(MATERIAL) || !water.desc.equals("L" + MATERIAL + ";")
                        || !named(water.name, "WATER", "field_151586_h")) continue;
                AbstractInsnNode branch = nextOpcode(water);
                if (!(branch instanceof JumpInsnNode) || branch.getOpcode() != Opcodes.IF_ACMPNE) continue;
                method.instructions.set(call, hook("canHydrate", "(" + STATE + ")Z"));
                method.instructions.remove(water);
                method.instructions.set(branch, new JumpInsnNode(Opcodes.IFEQ, ((JumpInsnNode) branch).label));
                hydrates++;
            } else if (call.getOpcode() == Opcodes.INVOKEVIRTUAL && call.owner.equals(WORLD)
                    && named(call.name, "rayTraceBlocks", "func_72901_a") && call.desc.equals("(" + RAY)) {
                method.instructions.set(call, hook("clipSources", "(L" + WORLD + ";" + RAY));
                ray++;
            } else if (call.getOpcode() == Opcodes.INVOKEVIRTUAL && call.owner.equals(FALLING)
                    && named(call.name, "onEndFalling", "func_176502_a_") && call.desc.equals("(" + LAND)) {
                method.instructions.set(call, hook("onEndFalling", "(L" + FALLING + ";" + LAND));
                land++;
            }
        }
        if (hydrates != 2 || ray != 1 || land != 1) {
            throw new IllegalStateException("Unexpected EntityFallingBlock layout (honey concrete): " + hydrates + "/" + ray + "/" + land);
        }
    }

    private static AbstractInsnNode nextOpcode(AbstractInsnNode node) {
        do { node = node.getNext(); } while (node != null && node.getOpcode() < 0);
        return node;
    }

    private static MethodInsnNode hook(String name, String desc) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, name, desc, false);
    }

    private static boolean named(String actual, String mapped, String srg) {
        return actual.equals(mapped) || actual.equals(srg);
    }
}
