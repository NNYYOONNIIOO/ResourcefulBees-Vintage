package com.teamresourceful.resourcefulbees.core;

import com.google.common.io.ByteStreams;
import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** Uses the stock class resources; the same tests run with the MCP or SRG Forge jar. */
public class CalmingRemainderTransformerTest implements Opcodes {
    private static final String STAND = "net.minecraft.tileentity.TileEntityBrewingStand";
    private static final String REGISTRY = "net.minecraftforge.common.brewing.BrewingRecipeRegistry";
    private static final String HOOKS = "com/teamresourceful/resourcefulbees/registry/CalmingRemainderHooks";
    private static final String LIST = "net/minecraft/util/NonNullList";
    private static final String STACK = "net/minecraft/item/ItemStack";
    private static final String S = "L" + STACK + ";";
    private static final String R = "Lnet/minecraftforge/common/brewing/IBrewingRecipe;";
    private static final String OUTPUT = "(" + S + S + ")" + S;
    private final CalmingRemainderTransformer transformer = new CalmingRemainderTransformer();

    @Test
    public void standSplicesOnlyPreviewCaptureAndTheFinalSlotWrite() throws Exception {
        byte[] bytes = fixture(STAND);
        ClassNode stock = read(bytes);
        byte[] transformed = transformer.transform("avk", STAND, bytes);
        assertNotSame(bytes, transformed);
        ClassNode patched = read(transformed);
        MethodNode before = brewMethod(stock);
        MethodNode after = brewMethod(patched);
        new Analyzer<>(new BasicVerifier()).analyze(patched.name, after);

        List<MethodInsnNode> hooks = calls(after, HOOKS);
        assertEquals(2, hooks.size());
        MethodInsnNode capture = hooks.get(0);
        MethodInsnNode prefer = hooks.get(1);
        String standArgs = "(L" + LIST + ";" + S + "[IL" + STAND.replace('.', '/') + ";)";
        assertHook(capture, "brewAndCapture", standArgs + S);
        AbstractInsnNode owner = capture.getPrevious();
        assertLocal(owner, ALOAD, 0);
        assertHook(prefer, "preferSavedRemainder", OUTPUT);
        int saved = before.maxLocals;
        assertEquals(saved + 1, after.maxLocals);
        assertEquals(Math.max(4, before.maxStack), after.maxStack);
        AbstractInsnNode store = capture.getNext();
        AbstractInsnNode load = prefer.getPrevious();
        assertLocal(store, ASTORE, saved);
        assertLocal(load, ALOAD, saved);
        assertLocal(realAfter(store), ALOAD, 1); // Native shrink starts here.
        MethodInsnNode set = (MethodInsnNode) realAfter(prefer);
        assertEquals(INVOKEVIRTUAL, set.getOpcode());
        assertEquals(LIST, set.owner);
        assertEquals("set", set.name);
        assertLocal(load.getPrevious(), ALOAD, 1); // Original stock argument stays on the stack.

        // Remove both apply splices and their frame edits. The full class must normalize
        // back to stock, including Pre cancellation, output slots, drop/sound/Post and update.
        after.instructions.remove(owner);
        after.instructions.remove(store);
        after.instructions.remove(load);
        after.instructions.remove(prefer);
        after.instructions.set(capture, copy(onlyCall(before, REGISTRY.replace('.', '/'), "brewPotions")));
        List<FrameNode> stockFrames = frames(before);
        List<FrameNode> patchedFrames = frames(after);
        assertEquals(3, stockFrames.size());
        assertEquals(stockFrames.size(), patchedFrames.size());
        for (int i = 0; i < stockFrames.size(); i++) {
            List<Object> expected = new ArrayList<>(stockFrames.get(i).local);
            if (i != 0) { // The uncanceled continuation has not stored the capture yet.
                while (expected.size() < saved) expected.add(TOP);
                expected.add(STACK);
            }
            assertEquals(expected, patchedFrames.get(i).local);
            patchedFrames.get(i).local = new ArrayList<>(stockFrames.get(i).local);
        }
        after.maxLocals = before.maxLocals;
        after.maxStack = before.maxStack;
        MethodNode oldPreview = stock.methods.stream().filter(m -> m.name.equals("canBrew")).findFirst().get();
        MethodNode preview = patched.methods.stream().filter(m -> m.name.equals("canBrew")).findFirst().get();
        new Analyzer<>(new BasicVerifier()).analyze(patched.name, preview);
        MethodInsnNode wrapped = onlyCall(preview, HOOKS, "canBrew");
        assertHook(wrapped, "canBrew", standArgs + "Z");
        assertLocal(wrapped.getPrevious(), ALOAD, 0);
        preview.instructions.remove(wrapped.getPrevious());
        preview.instructions.set(wrapped, copy(onlyCall(oldPreview, REGISTRY.replace('.', '/'), "canBrew")));
        preview.maxStack = oldPreview.maxStack;
        assertArrayEquals(write(stock), write(patched));
    }

    @Test
    public void registrySplicesOnlyTheWinningDispatchSite() throws Exception {
        byte[] bytes = fixture(REGISTRY);
        ClassNode stock = read(bytes);
        byte[] transformed = transformer.transform(REGISTRY, REGISTRY, bytes);
        assertNotSame(bytes, transformed);
        ClassNode patched = read(transformed);
        MethodNode lookup = method(patched, OUTPUT, "getOutput");
        new Analyzer<>(new BasicVerifier()).analyze(patched.name, lookup);
        MethodInsnNode dispatch = onlyCall(lookup, HOOKS, "dispatchAndObserve");
        assertHook(dispatch, "dispatchAndObserve", "(" + R + S + S + ")" + S);
        assertLocal(realAfter(dispatch), ASTORE, 4);
        lookup.instructions.set(dispatch, copy(onlyCall(method(stock, OUTPUT, "getOutput"),
                "net/minecraftforge/common/brewing/IBrewingRecipe", "getOutput")));
        assertArrayEquals(write(stock), write(patched));
    }

    @Test
    public void changedCommitSlotSkipsBothStandEdits() throws IOException {
        ClassNode stock = read(fixture(STAND));
        MethodNode brew = brewMethod(stock);
        MethodInsnNode set = onlyCall(brew, LIST, "set");
        AbstractInsnNode slot = set.getPrevious().getPrevious();
        assertEquals(ICONST_3, slot.getOpcode());
        brew.instructions.set(slot, new InsnNode(ICONST_2));
        byte[] drifted = write(stock);
        assertSame(drifted, transformer.transform(STAND, STAND, drifted));
    }

    @Test
    public void changedPreviewSkipsBothStandEdits() throws IOException {
        ClassNode stock = read(fixture(STAND));
        MethodNode preview = method(stock, "()Z", "canBrew", "func_145934_k");
        MethodInsnNode call = onlyCall(preview, REGISTRY.replace('.', '/'), "canBrew");
        ((FieldInsnNode) call.getPrevious()).name = "differentOutputSlots";
        byte[] drifted = write(stock);
        assertSame(drifted, transformer.transform(STAND, STAND, drifted));
    }

    @Test
    public void changedWinnerBranchSkipsRegistryEdit() throws IOException {
        ClassNode stock = read(fixture(REGISTRY));
        MethodInsnNode dispatch = onlyCall(method(stock, OUTPUT, "getOutput"),
                "net/minecraftforge/common/brewing/IBrewingRecipe", "getOutput");
        AbstractInsnNode afterResultTest = realAfter(realAfter(realAfter(realAfter(dispatch))));
        assertEquals(IFNE, afterResultTest.getOpcode());
        ((JumpInsnNode) afterResultTest).setOpcode(IFEQ);
        byte[] drifted = write(stock);
        assertSame(drifted, transformer.transform(REGISTRY, REGISTRY, drifted));
    }

    @Test
    public void ambiguousOrMissingStandMethodKeepsOriginalBytes() throws IOException {
        ClassNode stock = read(fixture(STAND));
        MethodNode brew = brewMethod(stock);
        String other = brew.name.equals("brewPotions") ? "func_145940_l" : "brewPotions";
        MethodNode second = new MethodNode(ACC_PRIVATE, other, "()V", null, null);
        second.instructions.add(new InsnNode(RETURN));
        second.maxLocals = 1;
        stock.methods.add(second);
        byte[] ambiguous = write(stock);
        assertSame(ambiguous, transformer.transform(STAND, STAND, ambiguous));
        stock.methods.remove(second);
        brew.name = "differentBrewMethod";
        byte[] missing = write(stock);
        assertSame(missing, transformer.transform(STAND, STAND, missing));
    }

    @Test
    public void ignoresNonTargetsAndRejectsPreRemapOwners() throws IOException {
        byte[] bytes = fixture(STAND);
        assertNull(transformer.transform(STAND, STAND, null));
        assertSame(bytes, transformer.transform("avk", "avk", bytes));
        ClassWriter raw = new ClassWriter(0);
        raw.visit(V1_8, ACC_PUBLIC, "avk", null, "java/lang/Object", null);
        raw.visitEnd();
        byte[] rawBytes = raw.toByteArray();
        assertSame(rawBytes, transformer.transform("avk", STAND, rawBytes));
    }

    private static void assertHook(MethodInsnNode call, String name, String desc) {
        assertEquals(INVOKESTATIC, call.getOpcode());
        assertFalse(call.itf);
        assertEquals(name, call.name);
        assertEquals(desc, call.desc);
    }

    private static void assertLocal(AbstractInsnNode node, int opcode, int index) {
        assertEquals(opcode, node.getOpcode());
        assertEquals(index, ((VarInsnNode) node).var);
    }

    private static AbstractInsnNode realAfter(AbstractInsnNode node) {
        do { node = node.getNext(); } while (node != null && node.getOpcode() < 0);
        return node;
    }

    private static MethodInsnNode copy(MethodInsnNode call) {
        return new MethodInsnNode(call.getOpcode(), call.owner, call.name, call.desc, call.itf);
    }

    private static List<MethodInsnNode> calls(MethodNode method, String owner) {
        List<MethodInsnNode> matches = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn instanceof MethodInsnNode && owner.equals(((MethodInsnNode) insn).owner)) {
                matches.add((MethodInsnNode) insn);
            }
        }
        return matches;
    }

    private static MethodInsnNode onlyCall(MethodNode method, String owner, String name) {
        List<MethodInsnNode> matches = calls(method, owner);
        matches.removeIf(call -> !name.equals(call.name));
        assertEquals(owner + "." + name, 1, matches.size());
        return matches.get(0);
    }

    private static List<FrameNode> frames(MethodNode method) {
        List<FrameNode> frames = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn instanceof FrameNode) frames.add((FrameNode) insn);
        }
        return frames;
    }

    private static MethodNode brewMethod(ClassNode stand) {
        return method(stand, "()V", "brewPotions", "func_145940_l");
    }

    private static MethodNode method(ClassNode type, String desc, String... names) {
        for (MethodNode method : type.methods) {
            if (!desc.equals(method.desc)) continue;
            for (String name : names) if (name.equals(method.name)) return method;
        }
        throw new AssertionError("missing " + names[0] + desc);
    }

    private static byte[] fixture(String name) throws IOException {
        try (InputStream stream = CalmingRemainderTransformerTest.class.getResourceAsStream("/" + name.replace('.', '/') + ".class")) {
            assertNotNull(name, stream);
            return ByteStreams.toByteArray(stream);
        }
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        return node;
    }

    private static byte[] write(ClassNode node) {
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }
}
