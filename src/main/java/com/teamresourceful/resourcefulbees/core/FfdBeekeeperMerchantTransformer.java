package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Extends only FFD's merchant progress packet, not ownership of the villager's trade tables. */
public final class FfdBeekeeperMerchantTransformer implements IClassTransformer {
    private static final String TARGET = "xy177.farmersfuturedelight.common.network.PacketMerchantState";
    private static final String TABLES = "xy177/farmersfuturedelight/common/registry/FFDModernVillagerTrades";
    private static final String RESTOCKING = "xy177/farmersfuturedelight/common/registry/FFDVillagerRestocking";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/trade/BeekeeperProfession";
    private static final String GATE = "(Lnet/minecraft/entity/passive/EntityVillager;)Z";
    private static final String CTOR = "(ILnet/minecraft/entity/IMerchant;Lnet/minecraft/village/MerchantRecipeList;)V";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !TARGET.equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        if (!TARGET.replace('.', '/').equals(reader.getClassName())) return bytes;
        ClassNode packet = new ClassNode();
        reader.accept(packet, 0);
        for (MethodNode method : packet.methods) {
            if (!"<init>".equals(method.name) || !CTOR.equals(method.desc)) continue;
            MethodInsnNode gate = null;
            boolean managed = false;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (insn.getOpcode() != Opcodes.INVOKESTATIC) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (!GATE.equals(call.desc)) continue;
                if (HOOK.equals(call.owner) && "showsFfdMerchantProgress".equals(call.name)) return bytes;
                if (RESTOCKING.equals(call.owner) && "isManaged".equals(call.name)) managed = true;
                if (TABLES.equals(call.owner) && "canManage".equals(call.name)) {
                    if (!managed || gate != null) return skipped(bytes);
                    gate = call;
                }
            }
            if (gate == null) break;
            // Same descriptor and stack effect: retain FFD's own managed check, packet and offers.
            gate.owner = HOOK;
            gate.name = "showsFfdMerchantProgress";
            ClassWriter writer = new ClassWriter(reader, 0);
            packet.accept(writer);
            return writer.toByteArray();
        }
        return skipped(bytes);
    }

    private static byte[] skipped(byte[] bytes) {
        LogManager.getLogger("Resourceful Bees").warn("Skipped Beekeeper merchant progress: unrecognized FFD packet constructor");
        return bytes;
    }
}
