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
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Patch only the implicit loot draw and the legacy book offer, in either order with FFD. */
public final class HiveBreakPoolTransformer implements IClassTransformer {
    private static final String LOOT = "net.minecraft.world.storage.loot.functions.EnchantRandomly";
    private static final String TRADE = "net.minecraft.entity.passive.EntityVillager$ListEnchantedBookForEmeralds";
    private static final String HOOKS = "com/teamresourceful/resourcefulbees/enchantment/HiveBreakPoolHooks";
    private static final String ENCHANTMENT = "net/minecraft/enchantment/Enchantment";
    private static final String FFD = "xy177/farmersfuturedelight/common/enchantment/EnchantmentSwiftSneak";
    private static final String REGISTRY = "net/minecraft/util/registry/RegistryNamespaced";
    private static final String LIST = "java/util/List";
    private static final String RNG = "Ljava/util/Random;";
    private static final String OBJECT = "Ljava/lang/Object;";
    private static final String STACK = "Lnet/minecraft/item/ItemStack;";
    private static final String LOOT_APPLY = "(" + STACK + RNG + "Lnet/minecraft/world/storage/loot/LootContext;)" + STACK;
    private static final String TRADE_ADD = "(Lnet/minecraft/entity/IMerchant;Lnet/minecraft/village/MerchantRecipeList;" + RNG + ")V";
    private static final String REGISTRY_DRAW = "(" + RNG + ")" + OBJECT;
    private static final String TRADE_CHOICE = "(L" + REGISTRY + ";" + RNG + ")" + OBJECT;

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        boolean loot = LOOT.equals(transformedName);
        if (bytes == null || (!loot && !TRADE.equals(transformedName))) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode target = new ClassNode();
        reader.accept(target, 0);
        MethodNode matched = null;
        for (MethodNode method : target.methods) {
            if (!(loot ? LOOT_APPLY : TRADE_ADD).equals(method.desc)) continue;
            if (!(loot ? method.name.equals("apply") || method.name.equals("func_186553_a")
                    : method.name.equals("addMerchantRecipe") || method.name.equals("func_190888_a"))) continue;
            if (matched != null) throw unexpected(transformedName);
            matched = method;
        }
        if (matched == null) throw unexpected(transformedName);
        if (loot) patchImplicitLoot(matched); else patchBookTrade(matched);
        // Guard/replacement calls keep the original stack shape (including the existing Enchantment cast).
        ClassWriter writer = new ClassWriter(reader, 0);
        target.accept(writer);
        return writer.toByteArray();
    }

    private static void patchImplicitLoot(MethodNode method) {
        AbstractInsnNode empty = null;
        AbstractInsnNode get = null;
        for (AbstractInsnNode load : method.instructions.toArray()) {
            if (!(load instanceof VarInsnNode) || load.getOpcode() != Opcodes.ALOAD) continue;
            int candidates = ((VarInsnNode) load).var;
            // Only the implicit branch tests a local list for emptiness. Explicit loot reads a field.
            AbstractInsnNode isEmpty = next(load);
            if (!call(isEmpty, Opcodes.INVOKEINTERFACE, LIST, "isEmpty", "()Z")) continue;
            AbstractInsnNode branch = next(isEmpty);
            if (!(branch instanceof JumpInsnNode) || branch.getOpcode() != Opcodes.IFEQ) continue;
            AbstractInsnNode receiver = next(((JumpInsnNode) branch).label);
            AbstractInsnNode rng = next(receiver);
            AbstractInsnNode sizeReceiver = next(rng);
            AbstractInsnNode size = next(sizeReceiver);
            AbstractInsnNode roll = next(size);
            AbstractInsnNode choice = next(roll);
            if (!aload(receiver, candidates) || !aload(rng, 2) || !aload(sizeReceiver, candidates)
                    || !call(size, Opcodes.INVOKEINTERFACE, LIST, "size", "()I")
                    || !call(roll, Opcodes.INVOKEVIRTUAL, "java/util/Random", "nextInt", "(I)I")
                    || !call(choice, Opcodes.INVOKEINTERFACE, LIST, "get", "(I)" + OBJECT)
                    || !enchantmentCast(next(choice))) continue;
            if (get != null) throw unexpected(LOOT);
            empty = isEmpty;
            get = choice;
        }
        if (get == null) throw unexpected(LOOT);
        method.instructions.set(empty, hook("noLootChoice", "(Ljava/util/List;)Z"));
        // Preserve the original nextInt. The helper needs Random only if that roll hit Hive Break.
        method.instructions.insertBefore(get, new VarInsnNode(Opcodes.ALOAD, 2));
        method.instructions.set(get, hook("lootChoice", "(Ljava/util/List;I" + RNG + ")" + OBJECT));
    }

    private static void patchBookTrade(MethodNode method) {
        AbstractInsnNode draw = null;
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            AbstractInsnNode choice = instruction;
            if (!call(choice, Opcodes.INVOKESTATIC, FFD, "randomTrade", TRADE_CHOICE)) {
                // Cleanroom can run us before FFD. Match only Enchantment.REGISTRY and the method's Random.
                if (!enchantmentRegistry(instruction)) continue;
                AbstractInsnNode random = next(instruction);
                if (!aload(random, 3)) continue;
                choice = next(random);
                if (!call(choice, Opcodes.INVOKEVIRTUAL, REGISTRY, "getRandomObject", REGISTRY_DRAW)
                        && !call(choice, Opcodes.INVOKEVIRTUAL, REGISTRY, "func_186801_a", REGISTRY_DRAW)) continue;
            }
            if (!enchantmentCast(next(choice))) continue;
            if (draw != null) throw unexpected(TRADE);
            draw = choice;
        }
        if (draw == null) throw unexpected(TRADE);
        // The hook calls FFD's sampler, so a later FFD pass need not (and cannot) replace this call again.
        method.instructions.set(draw, hook("tradeChoice", TRADE_CHOICE));
    }

    private static boolean enchantmentRegistry(AbstractInsnNode instruction) {
        if (!(instruction instanceof FieldInsnNode) || instruction.getOpcode() != Opcodes.GETSTATIC) return false;
        FieldInsnNode field = (FieldInsnNode) instruction;
        return ENCHANTMENT.equals(field.owner) && ("L" + REGISTRY + ";").equals(field.desc)
                && ("REGISTRY".equals(field.name) || "field_185264_b".equals(field.name));
    }

    private static MethodInsnNode hook(String name, String descriptor) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, name, descriptor, false);
    }

    private static boolean call(AbstractInsnNode insn, int opcode, String owner, String name, String descriptor) {
        if (!(insn instanceof MethodInsnNode) || insn.getOpcode() != opcode) return false;
        MethodInsnNode call = (MethodInsnNode) insn;
        return owner.equals(call.owner) && name.equals(call.name) && descriptor.equals(call.desc);
    }

    private static boolean aload(AbstractInsnNode insn, int slot) {
        return insn instanceof VarInsnNode && insn.getOpcode() == Opcodes.ALOAD && ((VarInsnNode) insn).var == slot;
    }

    private static boolean enchantmentCast(AbstractInsnNode insn) {
        return insn instanceof TypeInsnNode && insn.getOpcode() == Opcodes.CHECKCAST
                && ENCHANTMENT.equals(((TypeInsnNode) insn).desc);
    }

    private static AbstractInsnNode next(AbstractInsnNode insn) {
        if (insn == null) return null;
        do {
            insn = insn.getNext();
        } while (insn != null && insn.getOpcode() < 0);
        return insn;
    }

    private static IllegalStateException unexpected(String target) {
        return new IllegalStateException("Unexpected " + target + " enchantment draw (verified against Forge 1.12.2 with FFD 1.7.1 / Curse 9983436)");
    }
}
