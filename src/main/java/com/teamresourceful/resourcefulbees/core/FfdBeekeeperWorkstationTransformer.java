package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Narrow loader, work sound and binding seams in FFD's workstation system (verified on file 9983436). */
public final class FfdBeekeeperWorkstationTransformer implements IClassTransformer {
    private static final String REGISTRY = "xy177/farmersfuturedelight/common/registry/";
    private static final String FFD = REGISTRY + "FFDProfessionWorkstations";
    private static final String LIFECYCLE = REGISTRY + "FFDWorkstationLifecycle";
    private static final String WORK = REGISTRY + "FFDVillagerWork";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/trade/FfdBeekeeperWorkstations";
    private static final String WORK_HOOK = "com/teamresourceful/resourcefulbees/trade/FfdBeekeeperWork";
    private static final String VILLAGER = "Lnet/minecraft/entity/passive/EntityVillager;";
    private static final String POS = "Lnet/minecraft/util/math/BlockPos;";
    private static final String STATE = "Lnet/minecraft/block/state/IBlockState;";
    private static final String MAPPING = "L" + FFD + "$WorkstationMapping;";
    private static final String SOUND = "net/minecraft/util/SoundEvent";
    private static final String GENERATED = "addGeneratedModProfessionDefaults";
    private static final String JSON_ARRAY = "com/google/gson/JsonArray";
    private static final String GENERATED_DESC = "(Lcom/google/gson/JsonObject;L" + JSON_ARRAY + ";Ljava/io/File;)V";
    private static final String FORGE_REGISTRY = "net/minecraftforge/registries/IForgeRegistry";
    private static final String COLLECTION = "Ljava/util/Collection;";
    private static final String ITERATOR = "Ljava/util/Iterator;";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || transformedName == null) return bytes;
        String type = transformedName.replace('.', '/');
        if (!FFD.equals(type) && !WORK.equals(type) && !LIFECYCLE.equals(type)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode target = new ClassNode();
        reader.accept(target, 0);
        boolean patched = type.equals(target.name) && (FFD.equals(type) ? patchLoader(target)
                : WORK.equals(type) ? patchSound(target) : patchBinding(target));
        if (!patched) {
            LogManager.getLogger("Resourceful Bees").warn("Skipping beekeeper hooks for unrecognized FFD class {}", type);
            return bytes;
        }
        // Hook results preserve all original frame types and branch targets.
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        target.accept(writer);
        return writer.toByteArray();
    }

    private static boolean patchLoader(ClassNode target) {
        MethodNode load = method(target, "load", "()V");
        MethodNode generate = method(target, GENERATED, GENERATED_DESC);
        MethodInsnNode iterator = load == null ? null : mappingIterator(load);
        MethodInsnNode candidates = generate == null ? null : fallbackCandidates(generate);
        // Install both hooks or neither. An unfamiliar shape keeps stock FFD behavior.
        if (iterator == null || candidates == null) return false;
        generate.instructions.insert(candidates, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK,
                "fallbackCandidates", "(" + COLLECTION + ")" + COLLECTION, false));
        load.instructions.set(iterator, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK,
                "activeMappings", "(L" + JSON_ARRAY + ";)" + ITERATOR, false));
        return true;
    }

    private static boolean patchSound(ClassNode target) {
        MethodNode use = method(target, "use", "(" + VILLAGER + POS + ")V");
        MethodInsnNode profession = staticCall(use, REGISTRY + "FFDModernVillagerTrades", "getModernProfession",
                "(" + VILLAGER + ")Ljava/lang/String;");
        // Match FFD's sound = (profession == null ? null : (SoundEvent) registry lookup) join.
        AbstractInsnNode saveProfession = executable(profession, true);
        AbstractInsnNode readProfession = executable(saveProfession, true);
        AbstractInsnNode notNull = executable(readProfession, true);
        AbstractInsnNode nullSound = executable(notNull, true);
        AbstractInsnNode join = executable(nullSound, true);
        if (opcode(saveProfession) != Opcodes.ASTORE || !loadLocal(readProfession, ((VarInsnNode) saveProfession).var)
                || opcode(notNull) != Opcodes.IFNONNULL || opcode(nullSound) != Opcodes.ACONST_NULL
                || opcode(join) != Opcodes.GOTO) return false;
        AbstractInsnNode saveSound = executable(((JumpInsnNode) join).label, true);
        AbstractInsnNode cast = executable(saveSound, false);
        AbstractInsnNode readSound = executable(saveSound, true);
        if (opcode(cast) != Opcodes.CHECKCAST || !SOUND.equals(((TypeInsnNode) cast).desc)
                || opcode(saveSound) != Opcodes.ASTORE || !loadLocal(readSound, ((VarInsnNode) saveSound).var)
                || opcode(executable(readSound, true)) != Opcodes.IFNULL) return false;
        InsnList patch = new InsnList();
        patch.add(new VarInsnNode(Opcodes.ALOAD, 0));
        patch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, WORK_HOOK, "playWorkSound",
                "(L" + SOUND + ";" + VILLAGER + ")L" + SOUND + ";", false));
        use.instructions.insertBefore(saveSound, patch);
        return true;
    }

    private static boolean patchBinding(ClassNode target) {
        MethodNode bind = method(target, "tryBind", "(" + VILLAGER + POS + STATE + ")Z");
        MethodInsnNode find = staticCall(bind, FFD, "findMapping", "(" + VILLAGER + STATE + ")" + MAPPING);
        MethodInsnNode protect = staticCall(bind, REGISTRY + "FFDVillagerProfessionRetention", "isProtected",
                "(" + VILLAGER + ")Z");
        AbstractInsnNode save = executable(find, true);
        AbstractInsnNode mapping = executable(save, true);
        AbstractInsnNode missing = executable(mapping, true);
        if (opcode(save) != Opcodes.ASTORE || !loadLocal(mapping, ((VarInsnNode) save).var)
                || opcode(missing) != Opcodes.IFNULL || opcode(executable(protect, true)) != Opcodes.IFEQ) return false;
        // Keep the mapping and the original failure branch; no UUID is claimed on path failure.
        InsnList patch = new InsnList();
        patch.add(new VarInsnNode(Opcodes.ALOAD, 0));
        patch.add(new VarInsnNode(Opcodes.ALOAD, 1));
        patch.add(new MethodInsnNode(Opcodes.INVOKESTATIC, WORK_HOOK, "reachableMapping",
                "(" + MAPPING + VILLAGER + POS + ")" + MAPPING, false));
        bind.instructions.insertBefore(missing, patch);
        bind.instructions.set(protect, new MethodInsnNode(Opcodes.INVOKESTATIC, WORK_HOOK, "mustApproach",
                "(" + VILLAGER + ")Z", false));
        return true;
    }

    private static MethodNode method(ClassNode target, String name, String desc) {
        for (MethodNode node : target.methods) if (name.equals(node.name) && desc.equals(node.desc)) return node;
        return null;
    }

    private static MethodInsnNode staticCall(MethodNode method, String owner, String name, String desc) {
        MethodInsnNode result = null;
        if (method == null) return null;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (!call(insn, Opcodes.INVOKESTATIC, owner, name, desc)) continue;
            if (result != null) return null;
            result = (MethodInsnNode) insn;
        }
        return result;
    }

    private static boolean loadLocal(AbstractInsnNode insn, int index) {
        return opcode(insn) == Opcodes.ALOAD && ((VarInsnNode) insn).var == index;
    }

    private static MethodInsnNode mappingIterator(MethodNode method) {
        MethodInsnNode found = null;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (!call(insn, Opcodes.INVOKESTATIC, FFD, GENERATED, GENERATED_DESC)) continue;
            AbstractInsnNode file = executable(insn, false);
            AbstractInsnNode mappings = executable(file, false);
            AbstractInsnNode root = executable(mappings, false);
            AbstractInsnNode read = executable(insn, true);
            AbstractInsnNode iterator = executable(read, true);
            if (found != null || opcode(file) != Opcodes.ALOAD || opcode(mappings) != Opcodes.ALOAD
                    || opcode(root) != Opcodes.ALOAD || opcode(read) != Opcodes.ALOAD
                    || ((VarInsnNode) mappings).var != ((VarInsnNode) read).var
                    || !call(iterator, Opcodes.INVOKEVIRTUAL, JSON_ARRAY, "iterator", "()" + ITERATOR)) return null;
            found = (MethodInsnNode) iterator;
        }
        return found;
    }

    private static MethodInsnNode fallbackCandidates(MethodNode method) {
        MethodInsnNode found = null;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (!call(insn, Opcodes.INVOKEINTERFACE, FORGE_REGISTRY, "getValuesCollection", "()" + COLLECTION)) continue;
            AbstractInsnNode previous = executable(insn, false);
            if (!(previous instanceof FieldInsnNode) || previous.getOpcode() != Opcodes.GETSTATIC) continue;
            FieldInsnNode field = (FieldInsnNode) previous;
            if (!field.owner.equals("net/minecraftforge/fml/common/registry/ForgeRegistries")
                    || !field.name.equals("VILLAGER_PROFESSIONS") || !field.desc.equals("L" + FORGE_REGISTRY + ";")) continue;
            AbstractInsnNode save = executable(insn, true);
            AbstractInsnNode read = executable(save, true);
            AbstractInsnNode iterator = executable(read, true);
            if (found != null || opcode(save) != Opcodes.ASTORE || opcode(read) != Opcodes.ALOAD
                    || ((VarInsnNode) save).var != ((VarInsnNode) read).var
                    || !call(iterator, Opcodes.INVOKEINTERFACE, "java/util/Collection", "iterator", "()" + ITERATOR)) return null;
            found = (MethodInsnNode) insn;
        }
        return found;
    }

    private static boolean call(AbstractInsnNode insn, int opcode, String owner, String name, String desc) {
        if (!(insn instanceof MethodInsnNode) || insn.getOpcode() != opcode) return false;
        MethodInsnNode call = (MethodInsnNode) insn;
        return call.owner.equals(owner) && call.name.equals(name) && call.desc.equals(desc);
    }

    private static int opcode(AbstractInsnNode insn) {
        return insn == null ? -1 : insn.getOpcode();
    }

    private static AbstractInsnNode executable(AbstractInsnNode insn, boolean forward) {
        while (insn != null) {
            insn = forward ? insn.getNext() : insn.getPrevious();
            if (opcode(insn) >= 0) return insn;
        }
        return null;
    }
}
