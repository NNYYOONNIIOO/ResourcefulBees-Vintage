package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.objectweb.asm.Opcodes.*;

/** Skip only the stock-shaped carrier matches for calming; keep both native recipe searches intact. */
public final class R94CalmingCarrierTransformer implements IClassTransformer {
    private static final String HELPER = "net/minecraft/potion/PotionHelper";
    private static final String TARGET = HELPER.replace('/', '.');
    private static final String MIX = HELPER + "$MixPredicate";
    private static final String STACK = "Lnet/minecraft/item/ItemStack;";
    private static final String PAIR = "(" + STACK + STACK + ")";
    private static final String INGREDIENT = "net/minecraft/item/crafting/Ingredient";
    private static final String DELEGATE = "net/minecraftforge/registries/IRegistryDelegate";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/registry/R94CalmingCarrierHooks";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !TARGET.equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        if (!HELPER.equals(reader.getClassName())) return bytes;
        ClassNode type = new ClassNode();
        reader.accept(type, 0);
        MethodNode probe = method(type, PAIR + "Z", "hasItemConversions", "func_185206_b");
        MethodNode react = method(type, PAIR + STACK, "doReaction", "func_185212_d");
        int probeHooks = hooks(probe), reactHooks = hooks(react);
        if (probeHooks == 1 && reactHooks == 1) return bytes;
        CarrierMatch probeMatch = carrierMatch(probe, 1);
        CarrierMatch reactMatch = carrierMatch(react, 0); // doReaction takes reagent first.
        String output = reactMatch == null ? null : carrierOutput(reactMatch.failure);
        if (probeHooks != 0 || reactHooks != 0 || probeMatch == null || output == null) {
            LogManager.getLogger("Resourceful Bees").warn("Skipped R94 calming carrier guard: unexpected PotionHelper carrier loops");
            return bytes;
        }
        probeMatch.guard(probe, output);
        reactMatch.guard(react, output);
        // Both new jumps reuse the existing 'next mix' frame. No hierarchy lookup is needed.
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        type.accept(writer);
        return writer.toByteArray();
    }

    private static MethodNode method(ClassNode type, String desc, String mcp, String srg) {
        MethodNode found = null;
        for (MethodNode method : type.methods) {
            if ((method.access & ACC_STATIC) == 0 || !desc.equals(method.desc) || !named(method.name, mcp, srg)) continue;
            if (found != null) return null;
            found = method;
        }
        return found;
    }

    private static int hooks(MethodNode method) {
        if (method == null) return 0;
        int result = 0;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn instanceof MethodInsnNode && HOOK.equals(((MethodInsnNode) insn).owner)) result++;
        }
        return result;
    }

    private static CarrierMatch carrierMatch(MethodNode method, int reagent) {
        if (method == null) return null;
        List<AbstractInsnNode> code = Arrays.stream(method.instructions.toArray())
                .filter(insn -> insn.getOpcode() >= 0).collect(Collectors.toList());
        CarrierMatch found = null;
        for (int i = 0; i + 14 < code.size(); i++) {
            // Bind this match to POTION_ITEM_CONVERSIONS.get(index), never the later type list.
            if (!field(code.get(i), GETSTATIC, HELPER, "Ljava/util/List;", "POTION_ITEM_CONVERSIONS", "field_185214_b")
                    || code.get(i + 1).getOpcode() != ILOAD
                    || !call(code.get(i + 2), INVOKEINTERFACE, "java/util/List", "(I)Ljava/lang/Object;", "get")
                    || code.get(i + 3).getOpcode() != CHECKCAST || !MIX.equals(((TypeInsnNode) code.get(i + 3)).desc)) continue;
            // The same MixPredicate supplies both the item check and reagent check; both failures advance the loop.
            int mix = local(code.get(i + 4), ASTORE);
            if (mix < 0 || local(code.get(i + 5), ALOAD) != mix
                    || !field(code.get(i + 6), GETFIELD, MIX, "L" + DELEGATE + ";", "input", "field_185198_a")
                    || !call(code.get(i + 7), INVOKEINTERFACE, DELEGATE, "()Ljava/lang/Object;", "get")
                    || local(code.get(i + 8), ALOAD) < 0 || code.get(i + 9).getOpcode() != IF_ACMPNE
                    || local(code.get(i + 10), ALOAD) != mix
                    || !field(code.get(i + 11), GETFIELD, MIX, "L" + INGREDIENT + ";", "reagent", "field_185199_b")
                    || local(code.get(i + 12), ALOAD) != reagent
                    || !call(code.get(i + 13), INVOKEVIRTUAL, INGREDIENT, "(" + STACK + ")Z", "apply")
                    || code.get(i + 14).getOpcode() != IFEQ) continue;
            JumpInsnNode failure = (JumpInsnNode) code.get(i + 14);
            if (failure.label != ((JumpInsnNode) code.get(i + 9)).label) continue;
            if (found != null) return null;
            found = new CarrierMatch(failure, mix, reagent);
        }
        return found;
    }

    private static String carrierOutput(JumpInsnNode failure) {
        // Reuse the field read by the native success path, including its mapped/SRG spelling.
        String found = null;
        for (AbstractInsnNode insn = failure.getNext(); insn != failure.label; insn = insn.getNext()) {
            if (insn == null) return null;
            if (!field(insn, GETFIELD, MIX, "L" + DELEGATE + ";", "output", "field_185200_c")) continue;
            if (found != null) return null;
            found = ((FieldInsnNode) insn).name;
        }
        return found;
    }

    private static boolean field(AbstractInsnNode insn, int opcode, String owner, String desc, String mcp, String srg) {
        if (insn.getOpcode() != opcode) return false;
        FieldInsnNode field = (FieldInsnNode) insn;
        return owner.equals(field.owner) && desc.equals(field.desc) && named(field.name, mcp, srg);
    }

    private static boolean call(AbstractInsnNode insn, int opcode, String owner, String desc, String name) {
        if (insn.getOpcode() != opcode) return false;
        MethodInsnNode call = (MethodInsnNode) insn;
        return owner.equals(call.owner) && desc.equals(call.desc) && name.equals(call.name);
    }

    private static int local(AbstractInsnNode insn, int opcode) {
        return insn.getOpcode() == opcode ? ((VarInsnNode) insn).var : -1;
    }

    private static boolean named(String name, String mcp, String srg) {
        return mcp.equals(name) || srg.equals(name);
    }

    private static final class CarrierMatch {
        private final JumpInsnNode failure;
        private final int mix, reagent;

        private CarrierMatch(JumpInsnNode failure, int mix, int reagent) {
            this.failure = failure;
            this.mix = mix;
            this.reagent = reagent;
        }

        private void guard(MethodNode method, String output) {
            InsnList check = new InsnList();
            check.add(new VarInsnNode(ALOAD, 1 - reagent));
            check.add(new VarInsnNode(ALOAD, reagent));
            check.add(new VarInsnNode(ALOAD, mix));
            check.add(new FieldInsnNode(GETFIELD, MIX, output, "L" + DELEGATE + ";"));
            check.add(new MethodInsnNode(INVOKESTATIC, HOOK, "blocksStockCarrier", "(" + STACK + STACK + "L" + DELEGATE + ";)Z", false));
            check.add(new JumpInsnNode(IFNE, failure.label));
            method.instructions.insert(failure, check);
        }
    }
}
