package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Adapts the four WATER-only decisions in EntityBoat. Forge 2859's custom-fluid callbacks
 * classify every submerged custom fluid as flowing and use an absolute height in the
 * relative-height scan. Use the existing vanilla path instead of changing those callbacks
 * for other fluids or treating honey as water in other consumers.
 */
public final class HoneyBoatTransformer implements IClassTransformer {
    private static final String BOAT = "net.minecraft.entity.item.EntityBoat";
    private static final String STATE = "net/minecraft/block/state/IBlockState";
    private static final String LIQUID = "net/minecraft/block/BlockLiquid";
    private static final String HOOKS = "com/teamresourceful/resourcefulbees/honey/HoneyBoatFluidHooks";
    private static final String MATERIAL = "Lnet/minecraft/block/material/Material;";
    private static final String HEIGHT = "(L" + STATE + ";Lnet/minecraft/world/IBlockAccess;Lnet/minecraft/util/math/BlockPos;)F";
    private static final String FALL = "(DZL" + STATE + ";Lnet/minecraft/util/math/BlockPos;)V";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes != null && HoneyCoralTransformer.TARGET.equals(transformedName)) {
            return HoneyCoralTransformer.transform(bytes);
        }
        if (bytes == null || !BOAT.equals(transformedName)) return bytes;
        ClassNode boat = new ClassNode();
        new ClassReader(bytes).accept(boat, 0);
        int matched = 0;
        for (MethodNode method : boat.methods) {
            String height = null;
            if (named(method.name, "getWaterLevelAbove", "func_184451_k") && method.desc.equals("()F")) {
                height = "relativeHeight";
                matched |= 1;
            } else if (named(method.name, "checkInWater", "func_184446_u") && method.desc.equals("()Z")) {
                height = "absoluteHeight";
                matched |= 2;
            } else if (named(method.name, "getUnderwaterStatus", "func_184444_v")
                    && method.desc.equals("()Lnet/minecraft/entity/item/EntityBoat$Status;")) {
                height = "absoluteHeight";
                matched |= 4;
            } else if (named(method.name, "updateFallState", "func_184231_a") && method.desc.equals(FALL)) {
                matched |= 8;
            } else {
                continue;
            }
            patchMethod(method, height);
        }
        if (matched != 15) throw new IllegalStateException("Unexpected EntityBoat layout (honey boating): " + matched);
        ClassWriter out = new ClassWriter(0); // Replacements consume the same operands and produce the same return types.
        boat.accept(out);
        return out.toByteArray();
    }

    private static void patchMethod(MethodNode method, String height) {
        int materials = 0;
        int heights = 0;
        for (AbstractInsnNode node : method.instructions.toArray()) {
            if (!(node instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) node;
            if (call.getOpcode() == Opcodes.INVOKEINTERFACE && call.owner.equals(STATE) && call.desc.equals("()" + MATERIAL)
                    && named(call.name, "getMaterial", "func_185904_a")) {
                method.instructions.set(call, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, "material",
                        "(L" + STATE + ";)" + MATERIAL, false));
                materials++;
            } else if (height != null && call.getOpcode() == Opcodes.INVOKESTATIC && call.owner.equals(LIQUID)
                    && call.desc.equals(HEIGHT) && (height.equals("relativeHeight")
                    ? named(call.name, "getBlockLiquidHeight", "func_190973_f")
                    : named(call.name, "getLiquidHeight", "func_190972_g"))) {
                method.instructions.set(call, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, height, HEIGHT, false));
                heights++;
            }
        }
        if (materials != 1 || heights != (height == null ? 0 : 1)) {
            throw new IllegalStateException("Unexpected EntityBoat." + method.name + " operations (honey boating)");
        }
    }

    private static boolean named(String found, String mcp, String srg) {
        return found.equals(mcp) || found.equals(srg);
    }
}
