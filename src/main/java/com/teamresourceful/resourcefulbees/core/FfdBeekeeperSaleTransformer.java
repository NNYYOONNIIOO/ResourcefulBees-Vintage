package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Hooks both exits of FFD 1.7.1's XP reward check; it still constructs and spawns the actual orb. */
public final class FfdBeekeeperSaleTransformer implements IClassTransformer {
    private static final String TARGET = "xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking";
    private static final String VILLAGER = "Lnet/minecraft/entity/passive/EntityVillager;";
    private static final String RECIPE = "net/minecraft/village/MerchantRecipe";
    private static final String ORB = "net/minecraft/entity/item/EntityXPOrb";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/trade/FfdBeekeeperSaleHooks";

    @Override public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !TARGET.equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        if (!TARGET.replace('.', '/').equals(reader.getClassName())) return bytes;
        ClassNode node = new ClassNode();
        reader.accept(node, 0);
        for (MethodNode method : node.methods) {
            if (!"useRecipe".equals(method.name) || !("(" + VILLAGER + "L" + RECIPE + ";)Z").equals(method.desc)
                    || (method.access & Opcodes.ACC_STATIC) == 0) continue;
            MethodInsnNode rewards = null, orb = null;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (HOOK.equals(call.owner)) return bytes;
                if (call.getOpcode() == Opcodes.INVOKEVIRTUAL && RECIPE.equals(call.owner) && "()Z".equals(call.desc)
                        && ("getRewardsExp".equals(call.name) || "func_180322_j".equals(call.name))) {
                    if (rewards != null) return skipped(bytes);
                    rewards = call;
                }
                if (call.getOpcode() == Opcodes.INVOKESPECIAL && ORB.equals(call.owner) && "<init>".equals(call.name)
                        && "(Lnet/minecraft/world/World;DDDI)V".equals(call.desc)) {
                    if (orb != null) return skipped(bytes);
                    orb = call;
                }
            }
            if (rewards == null || orb == null) break;
            AbstractInsnNode offer = previous(rewards);
            AbstractInsnNode branch = next(rewards);
            AbstractInsnNode amount = previous(orb);
            if (!(offer instanceof VarInsnNode) || offer.getOpcode() != Opcodes.ALOAD || ((VarInsnNode) offer).var != 1
                    || !(branch instanceof JumpInsnNode) || branch.getOpcode() != Opcodes.IFEQ
                    || method.instructions.indexOf(branch) >= method.instructions.indexOf(orb)
                    || method.instructions.indexOf(((JumpInsnNode) branch).label) <= method.instructions.indexOf(orb)
                    || amount == null || amount.getOpcode() != Opcodes.IADD) break;

            // Keep FFD's pre-existing rand.nextInt(4), vanilla offer flag, orb, and native career path.
            method.instructions.insertBefore(rewards, new VarInsnNode(Opcodes.ALOAD, 0));
            method.instructions.set(rewards, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK,
                    "rewardsExperience", "(L" + RECIPE + ";" + VILLAGER + ")Z", false));
            method.instructions.insertBefore(orb, new VarInsnNode(Opcodes.ALOAD, 0));
            method.instructions.insertBefore(orb, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK,
                    "withPromotionBonus", "(I" + VILLAGER + ")I", false));
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            return writer.toByteArray();
        }
        return skipped(bytes);
    }

    private static AbstractInsnNode previous(AbstractInsnNode from) {
        AbstractInsnNode node = from.getPrevious();
        while (node != null && node.getOpcode() < 0) node = node.getPrevious();
        return node;
    }

    private static AbstractInsnNode next(AbstractInsnNode from) {
        AbstractInsnNode node = from.getNext();
        while (node != null && node.getOpcode() < 0) node = node.getNext();
        return node;
    }

    private static byte[] skipped(byte[] bytes) {
        LogManager.getLogger("Resourceful Bees").warn("Skipping beekeeper sale bonus: unrecognized FFD trade method");
        return bytes;
    }
}
