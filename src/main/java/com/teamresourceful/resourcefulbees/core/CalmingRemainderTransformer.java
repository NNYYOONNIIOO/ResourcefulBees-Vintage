package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Supply stand-local RB selection context and preserve the native apply/remainder anchors. */
public final class CalmingRemainderTransformer implements IClassTransformer, Opcodes {
    private static final Logger LOGGER = LogManager.getLogger(CalmingRemainderTransformer.class);
    private static final String STAND = "net/minecraft/tileentity/TileEntityBrewingStand";
    private static final String REGISTRY = "net/minecraftforge/common/brewing/BrewingRecipeRegistry";
    private static final String RECIPE = "net/minecraftforge/common/brewing/IBrewingRecipe";
    private static final String EVENTS = "net/minecraftforge/event/ForgeEventFactory";
    private static final String HOOKS = "com/teamresourceful/resourcefulbees/registry/CalmingRemainderHooks";
    private static final String LIST = "net/minecraft/util/NonNullList";
    private static final String STACK = "net/minecraft/item/ItemStack";
    private static final String ITEM = "net/minecraft/item/Item";
    private static final String POS = "net/minecraft/util/math/BlockPos";
    private static final String WORLD = "net/minecraft/world/World";
    private static final String N = "L" + LIST + ";";
    private static final String S = "L" + STACK + ";";
    private static final String P = "L" + POS + ";";
    private static final String W = "L" + WORLD + ";";
    private static final String APPLY_ARGS = "(" + N + S + "[I)";
    private static final String STAND_ARGS = "(" + N + S + "[IL" + STAND + ";)";
    private static final String OUTPUT_DESC = "(" + S + S + ")" + S;

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        boolean stand = STAND.replace('/', '.').equals(transformedName);
        if (bytes == null || (!stand && !REGISTRY.replace('/', '.').equals(transformedName))) return bytes;
        try {
            ClassReader reader = new ClassReader(bytes);
            require((stand ? STAND : REGISTRY).equals(reader.getClassName()), "unexpected bytecode owner (expected post-remap bytes)");
            ClassNode type = new ClassNode();
            reader.accept(type, stand ? ClassReader.EXPAND_FRAMES : 0);
            if (stand) {
                patchPreview(findMethod(type, "()Z", false, "canBrew", "func_145934_k"));
                patchStand(findMethod(type, "()V", false, "brewPotions", "func_145940_l"));
            } else {
                patchDispatch(findMethod(type, OUTPUT_DESC, true, "getOutput"));
            }
            // Neither edit needs class hierarchy resolution. In particular do not load game
            // types with ClassWriter.COMPUTE_FRAMES while LaunchClassLoader is transforming them.
            ClassWriter writer = new ClassWriter(reader, 0);
            type.accept(writer);
            byte[] patched = writer.toByteArray();
            LOGGER.debug("Applied RB brewing stand patch to {}", transformedName);
            return patched;
        } catch (RuntimeException mismatch) {
            LOGGER.warn("Skipping RB brewing stand patch for {}: {}; leaving bytecode unchanged",
                    transformedName, mismatch.toString());
            return bytes;
        }
    }

    private static MethodNode findMethod(ClassNode type, String desc, boolean isStatic, String... names) {
        MethodNode target = null;
        for (MethodNode method : type.methods) {
            if (!desc.equals(method.desc) || !named(method.name, names)) continue;
            require(target == null, "ambiguous " + names[0] + desc);
            target = method;
        }
        require(target != null, "missing " + names[0] + desc);
        require(((target.access & ACC_STATIC) != 0) == isStatic && target.tryCatchBlocks.isEmpty(),
                "unexpected access or exception handler in " + target.name);
        return target;
    }

    private static void patchPreview(MethodNode method) {
        Shape code = new Shape(method);
        code.slots();
        code.reagent();
        code.field(GETSTATIC, STAND, "[I", "OUTPUT_SLOTS", "field_145947_i");
        AbstractInsnNode call = code.call(INVOKESTATIC, REGISTRY, APPLY_ARGS + "Z", "canBrew");
        code.op(IRETURN);
        code.end();
        method.instructions.insertBefore(call, new VarInsnNode(ALOAD, 0));
        method.instructions.set(call, hook("canBrew", STAND_ARGS + "Z"));
        method.maxStack = Math.max(method.maxStack, 4);
    }

    private static void patchStand(MethodNode method) {
        // Check the complete small Forge 2859 control-flow shape before doing either edit.
        // Every path to set(3, ...) must store the capture; the canceled Pre path never does.
        Shape code = new Shape(method);
        code.slots();
        code.call(INVOKESTATIC, EVENTS, "(" + N + ")Z", "onPotionAttemptBrew");
        LabelNode uncanceled = code.jump(IFEQ);
        code.op(RETURN);
        code.at(uncanceled);
        code.reagent();
        code.var(ASTORE, 1);
        code.slots();
        code.reagent();
        code.field(GETSTATIC, STAND, "[I", "OUTPUT_SLOTS", "field_145947_i");
        AbstractInsnNode apply = code.call(INVOKESTATIC, REGISTRY, APPLY_ARGS + "V", "brewPotions");

        code.var(ALOAD, 1);
        code.op(ICONST_1);
        code.call(INVOKEVIRTUAL, STACK, "(I)V", "shrink", "func_190918_g");
        code.var(ALOAD, 0);
        code.call(INVOKEVIRTUAL, STAND, "()" + P, "getPos", "func_174877_v");
        code.var(ASTORE, 2);
        code.containerItemReceiver();
        code.call(INVOKEVIRTUAL, ITEM, "(" + S + ")Z", "hasContainerItem");
        LabelNode commit = code.jump(IFEQ);
        code.containerItemReceiver();
        code.call(INVOKEVIRTUAL, ITEM, "(" + S + ")" + S, "getContainerItem");
        code.var(ASTORE, 3);
        code.var(ALOAD, 1);
        code.isEmpty();
        LabelNode drop = code.jump(IFEQ);
        code.var(ALOAD, 3);
        code.var(ASTORE, 1);
        require(real(code.jump(GOTO)) == real(commit), "container remainder does not join the slot-3 write");
        code.at(drop);
        code.world();
        code.coordinate("getX", "func_177958_n");
        code.coordinate("getY", "func_177956_o");
        code.coordinate("getZ", "func_177952_p");
        code.var(ALOAD, 3);
        code.call(INVOKESTATIC, "net/minecraft/inventory/InventoryHelper", "(" + W + "DDD" + S + ")V",
                "spawnItemStack", "func_180173_a");
        code.at(commit);
        code.slots();
        code.op(ICONST_3);
        code.var(ALOAD, 1);
        AbstractInsnNode set = code.call(INVOKEVIRTUAL, LIST, "(ILjava/lang/Object;)Ljava/lang/Object;", "set");
        code.op(POP);
        code.world();
        require(((IntInsnNode) code.op(SIPUSH)).operand == 1035, "missing stock brew world event");
        code.var(ALOAD, 2);
        code.op(ICONST_0);
        code.call(INVOKEVIRTUAL, WORLD, "(I" + P + "I)V", "playEvent", "func_175718_b");
        code.slots();
        code.call(INVOKESTATIC, EVENTS, "(" + N + ")V", "onPotionBrewed");
        code.op(RETURN);
        code.end();

        List<FrameNode> frames = new ArrayList<>(3);
        for (AbstractInsnNode node : method.instructions.toArray()) {
            if (node instanceof FrameNode) frames.add((FrameNode) node);
        }
        require(frames.size() == 3 && method.maxLocals >= 4 && method.maxLocals < 65535,
                "unexpected stand frames or locals");
        checkFrame(frames.get(0), uncanceled, STAND);
        checkFrame(frames.get(1), drop, STAND, STACK, POS, STACK);
        checkFrame(frames.get(2), commit, STAND, STACK, POS);

        int saved = method.maxLocals++;
        // The Pre frame predates capture. At the drop and commit frames the saved reference
        // is live; the stock temporary in slot 3 is TOP on the path that skips the drop.
        appendSaved(frames.get(1), saved);
        appendSaved(frames.get(2), saved);
        MethodInsnNode capture = hook("brewAndCapture", STAND_ARGS + S);
        method.instructions.insertBefore(apply, new VarInsnNode(ALOAD, 0));
        method.instructions.set(apply, capture);
        method.instructions.insert(capture, new VarInsnNode(ASTORE, saved));
        method.instructions.insertBefore(set, new VarInsnNode(ALOAD, saved));
        method.instructions.insertBefore(set, hook("preferSavedRemainder", OUTPUT_DESC));
        method.maxStack = Math.max(method.maxStack, 4); // list, slot, stock, saved
    }

    private static void patchDispatch(MethodNode method) {
        // Match the actual list iteration and its first-nonempty return, not a preview or
        // an interface call whose result might go through a filter before being accepted.
        Shape code = new Shape(method);
        code.var(ALOAD, 0);
        code.isEmpty();
        LabelNode badInput = code.jump(IFNE);
        code.var(ALOAD, 0);
        code.call(INVOKEVIRTUAL, STACK, "()I", "getCount", "func_190916_E");
        code.op(ICONST_1);
        LabelNode inputOk = code.jump(IF_ICMPEQ);
        code.at(badInput);
        code.emptyReturn();
        code.at(inputOk);
        code.var(ALOAD, 1);
        code.isEmpty();
        LabelNode reagentOk = code.jump(IFEQ);
        code.emptyReturn();
        code.at(reagentOk);
        code.field(GETSTATIC, REGISTRY, "Ljava/util/List;", "recipes");
        code.call(INVOKEINTERFACE, "java/util/List", "()Ljava/util/Iterator;", "iterator");
        code.var(ASTORE, 2);
        AbstractInsnNode loop = code.var(ALOAD, 2);
        code.call(INVOKEINTERFACE, "java/util/Iterator", "()Z", "hasNext");
        LabelNode exhausted = code.jump(IFEQ);
        code.var(ALOAD, 2);
        code.call(INVOKEINTERFACE, "java/util/Iterator", "()Ljava/lang/Object;", "next");
        code.type(CHECKCAST, RECIPE);
        code.var(ASTORE, 3);
        code.var(ALOAD, 3);
        code.var(ALOAD, 0);
        code.var(ALOAD, 1);
        AbstractInsnNode dispatch = code.call(INVOKEINTERFACE, RECIPE, OUTPUT_DESC, "getOutput");
        code.var(ASTORE, 4);
        code.var(ALOAD, 4);
        code.isEmpty();
        LabelNode continueLoop = code.jump(IFNE);
        code.var(ALOAD, 4);
        code.op(ARETURN);
        code.at(continueLoop);
        require(real(code.jump(GOTO)) == loop, "empty recipe result does not continue iteration");
        code.at(exhausted);
        code.emptyReturn();
        code.end();

        // Same receiver and arguments, same result on the stack; leave registry frames alone.
        method.instructions.set(dispatch, hook("dispatchAndObserve", "(L" + RECIPE + ";" + S + S + ")" + S));
    }

    private static void checkFrame(FrameNode frame, LabelNode target, String... locals) {
        require(real(frame) == real(target) && frame.type == F_NEW && frame.stack.isEmpty()
                && frame.local.equals(Arrays.asList(locals)), "unexpected stand stack-map frame");
    }

    private static void appendSaved(FrameNode frame, int slot) {
        List<Object> locals = new ArrayList<>(frame.local);
        while (locals.size() < slot) locals.add(TOP);
        locals.add(STACK);
        frame.local = locals;
    }

    private static MethodInsnNode hook(String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, HOOKS, name, desc, false);
    }

    private static boolean named(String actual, String[] names) {
        for (String name : names) if (actual.equals(name)) return true;
        return false;
    }

    private static AbstractInsnNode real(AbstractInsnNode node) {
        while (node != null && node.getOpcode() < 0) node = node.getNext();
        return node;
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException(reason);
    }

    /** Compare real instructions and branch targets, ignoring label, line and frame encoding. */
    private static final class Shape {
        private AbstractInsnNode next;

        Shape(MethodNode method) { next = real(method.instructions.getFirst()); }

        AbstractInsnNode op(int opcode) {
            int actual = next == null ? -1 : next.getOpcode();
            require(actual == opcode, "expected opcode " + opcode + ", found " + actual);
            AbstractInsnNode current = next;
            next = real(next.getNext());
            return current;
        }

        AbstractInsnNode var(int opcode, int index) {
            VarInsnNode var = (VarInsnNode) op(opcode);
            require(var.var == index, "expected local " + index + ", found " + var.var);
            return var;
        }

        AbstractInsnNode call(int opcode, String owner, String desc, String... names) {
            MethodInsnNode call = (MethodInsnNode) op(opcode);
            require(call.owner.equals(owner) && call.desc.equals(desc) && named(call.name, names)
                    && call.itf == (opcode == INVOKEINTERFACE), "expected call to " + owner + "." + names[0] + desc);
            return call;
        }

        void field(int opcode, String owner, String desc, String... names) {
            FieldInsnNode field = (FieldInsnNode) op(opcode);
            require(field.owner.equals(owner) && field.desc.equals(desc) && named(field.name, names),
                    "expected field " + owner + "." + names[0] + ":" + desc);
        }

        void type(int opcode, String internalName) {
            require(((TypeInsnNode) op(opcode)).desc.equals(internalName), "expected type " + internalName);
        }

        LabelNode jump(int opcode) { return ((JumpInsnNode) op(opcode)).label; }
        void at(LabelNode target) { require(next != null && real(target) == next, "unexpected branch target"); }
        void end() { require(next == null, "unexpected instructions after the stock return"); }

        void slots() {
            var(ALOAD, 0);
            field(GETFIELD, STAND, N, "brewingItemStacks", "field_145945_j");
        }

        void reagent() {
            slots();
            op(ICONST_3);
            call(INVOKEVIRTUAL, LIST, "(I)Ljava/lang/Object;", "get");
            type(CHECKCAST, STACK);
        }

        void containerItemReceiver() {
            var(ALOAD, 1);
            call(INVOKEVIRTUAL, STACK, "()L" + ITEM + ";", "getItem", "func_77973_b");
            var(ALOAD, 1);
        }

        void world() {
            var(ALOAD, 0);
            field(GETFIELD, STAND, W, "world", "field_145850_b");
        }

        void coordinate(String mapped, String srg) {
            var(ALOAD, 2);
            call(INVOKEVIRTUAL, POS, "()I", mapped, srg);
            op(I2D);
        }

        void isEmpty() { call(INVOKEVIRTUAL, STACK, "()Z", "isEmpty", "func_190926_b"); }

        void emptyReturn() {
            field(GETSTATIC, STACK, S, "EMPTY", "field_190927_a");
            op(ARETURN);
        }
    }
}
