package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Adds the beekeeper house and defers its wall-sign attachment through FFD 1.7.1's saved pieces. */
public final class FfdBeekeeperVillageTransformer implements IClassTransformer {
    private static final String FFD = "xy177/farmersfuturedelight/common/worldgen/";
    private static final String TARGET = FFD + "FFDJigsawPlacement";
    private static final String SAVED = TARGET + "$SavedPiece";
    private static final String JSON = "Lcom/google/gson/JsonObject;";
    private static final String ID = "Lnet/minecraft/util/ResourceLocation;";
    private static final String READ_POOL = "(Lnet/minecraft/world/WorldServer;" + ID + ")L" + TARGET + "$Pool;";
    private static final String READ_JSON = "(Ljava/io/InputStream;Ljava/lang/String;)" + JSON;
    private static final String WORLD = "Lnet/minecraft/world/WorldServer;";
    private static final String POS = "Lnet/minecraft/util/math/BlockPos;";
    private static final String STATE = "Lnet/minecraft/block/state/IBlockState;";
    private static final String BOUNDS = "Lnet/minecraft/world/gen/structure/StructureBoundingBox;";
    private static final String TEMPLATE = "Lnet/minecraft/world/gen/structure/template/";
    private static final String INFO = TEMPLATE + "Template$BlockInfo;";
    private static final String MAP = "Ljava/util/Map;";
    private static final String SET = "Ljava/util/Set;";
    private static final String COLLECTION = "Ljava/util/Collection;";
    private static final String STRING = "Ljava/lang/String;";
    private static final String ATTACHMENT = "(" + STATE + ")Z";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/worldgen/BeekeeperVillagePool";

    @Override public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || (!TARGET.replace('/', '.').equals(transformedName)
                && !SAVED.replace('/', '.').equals(transformedName))) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode node = new ClassNode();
        reader.accept(node, 0);
        if (TARGET.equals(node.name)) {
            if (!patchPool(node) || !patchPlacement(node)) return unsupported(bytes, node.name);
        } else if (SAVED.equals(node.name)) {
            if (!patchSavedPiece(node)) return unsupported(bytes, node.name);
        } else {
            return bytes;
        }
        // All hooks are straight-line stack edits; the original frames and control flow stay valid.
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static boolean patchPool(ClassNode node) {
        MethodNode method = method(node, "readPool", READ_POOL);
        MethodInsnNode decode = uniqueCall(method, Opcodes.INVOKESTATIC, FFD + "FFDStructureResources", "readJson", READ_JSON);
        if (decode == null) return false;
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 1));
        hook.add(hook("append", "(" + JSON + ID + ")" + JSON));
        method.instructions.insert(decode, hook);
        return true;
    }

    private static boolean patchPlacement(ClassNode node) {
        MethodNode defer = method(node, "deferBed", "(" + POS + INFO + TEMPLATE + "PlacementSettings;)" + INFO);
        MethodInsnNode attachment = uniqueCall(defer, Opcodes.INVOKESTATIC, TARGET, "isAttachment", ATTACHMENT);
        MethodInsnNode readMap = uniqueCall(defer, Opcodes.INVOKESTATIC, TARGET + "$BedPlacement", "access$5400",
                "(L" + TARGET + "$BedPlacement;)" + MAP);
        if (attachment == null || readMap == null) return false;
        AbstractInsnNode store = readMap.getNext();
        while (store != null && store.getOpcode() < 0) store = store.getNext();
        if (!(store instanceof VarInsnNode) || store.getOpcode() != Opcodes.ASTORE) return false;
        // FFD already supplies the world position, transformed facing and a copy of the tile NBT here.
        defer.instructions.insertBefore(attachment, new InsnNode(Opcodes.DUP));
        InsnList deferHook = new InsnList();
        deferHook.add(new VarInsnNode(Opcodes.ALOAD, ((VarInsnNode) store).var));
        deferHook.add(hook("deferWallSign", "(" + STATE + "Z" + MAP + ")Z"));
        defer.instructions.insert(attachment, deferHook);

        MethodNode settle = method(node, "placeBeds", "(" + WORLD + MAP + ")Z");
        MethodInsnNode candidates = uniqueCall(settle, Opcodes.INVOKEINTERFACE, "java/util/Map", "values", "()" + COLLECTION);
        if (candidates == null) return false;
        // Don't run FFD's vanilla bed or attachment logic on the house sign. Resolve it after the
        // template and its normal deferred attachments have finished writing this population window.
        settle.instructions.set(candidates, hook("ordinaryAttachments", "(" + MAP + ")" + COLLECTION));
        for (AbstractInsnNode insn : settle.instructions.toArray()) {
            if (insn.getOpcode() != Opcodes.IRETURN) continue;
            InsnList finish = new InsnList();
            finish.add(new VarInsnNode(Opcodes.ALOAD, 0));
            finish.add(new VarInsnNode(Opcodes.ALOAD, 1));
            finish.add(hook("finishWallSigns", "(Z" + WORLD + MAP + ")Z"));
            settle.instructions.insertBefore(insn, finish);
        }
        return true;
    }

    private static boolean patchSavedPiece(ClassNode node) {
        MethodNode place = method(node, "tryPlace", "(" + WORLD + BOUNDS + ")Z");
        MethodNode resume = method(node, "resume", "(" + WORLD + ")Z");
        MethodNode read = method(node, "func_143011_b", "(Lnet/minecraft/nbt/NBTTagCompound;" + TEMPLATE + "TemplateManager;)V");
        if (read == null) read = method(node, "readStructureFromNBT", "(Lnet/minecraft/nbt/NBTTagCompound;" + TEMPLATE + "TemplateManager;)V");
        MethodNode pending = method(node, "lambda$hasPending$1", "(" + INFO + ")Z");
        return scopeBeds(place, true) && scopeBeds(resume, false)
                && retainWallSign(read) && retainWallSign(pending);
    }

    private static boolean scopeBeds(MethodNode method, boolean placingWindow) {
        if (method == null) return false;
        FieldInsnNode beds = null;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (!(insn instanceof FieldInsnNode) || insn.getOpcode() != Opcodes.GETFIELD) continue;
            FieldInsnNode field = (FieldInsnNode) insn;
            if (!SAVED.equals(field.owner) || !"beds".equals(field.name) || !MAP.equals(field.desc)) continue;
            if (beds != null) return false;
            beds = field;
        }
        if (beds == null) return false;
        InsnList hook = loadDefinition();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        hook.add(new FieldInsnNode(Opcodes.GETFIELD, SAVED, "placed", SET));
        hook.add(placingWindow ? new VarInsnNode(Opcodes.ALOAD, 2) : new InsnNode(Opcodes.ACONST_NULL));
        hook.add(hook("housePass", "(" + MAP + STRING + SET + BOUNDS + ")" + MAP));
        method.instructions.insert(beds, hook);
        return true;
    }

    private static boolean retainWallSign(MethodNode method) {
        MethodInsnNode attachment = uniqueCall(method, Opcodes.INVOKESTATIC, TARGET, "access$5600", ATTACHMENT);
        if (attachment == null) return false;
        method.instructions.insertBefore(attachment, new InsnNode(Opcodes.DUP));
        InsnList hook = loadDefinition();
        hook.add(hook("retainWallSign", "(" + STATE + "Z" + STRING + ")Z"));
        method.instructions.insert(attachment, hook);
        return true;
    }

    private static InsnList loadDefinition() {
        InsnList hook = new InsnList();
        hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
        hook.add(new FieldInsnNode(Opcodes.GETFIELD, SAVED, "definition", STRING));
        return hook;
    }

    private static MethodNode method(ClassNode node, String name, String desc) {
        for (MethodNode method : node.methods) {
            if (name.equals(method.name) && desc.equals(method.desc)) return method;
        }
        return null;
    }

    private static MethodInsnNode uniqueCall(MethodNode method, int opcode, String owner, String name, String desc) {
        if (method == null) return null;
        MethodInsnNode match = null;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (!(insn instanceof MethodInsnNode) || insn.getOpcode() != opcode) continue;
            MethodInsnNode call = (MethodInsnNode) insn;
            if (!owner.equals(call.owner) || !name.equals(call.name) || !desc.equals(call.desc)) continue;
            if (match != null) return null;
            match = call;
        }
        return match;
    }

    private static MethodInsnNode hook(String name, String desc) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, name, desc, false);
    }

    private static byte[] unsupported(byte[] bytes, String owner) {
        LogManager.getLogger("Resourceful Bees").warn("Skipping the beekeeper village hooks on unrecognized FFD class {}", owner);
        return bytes;
    }
}
