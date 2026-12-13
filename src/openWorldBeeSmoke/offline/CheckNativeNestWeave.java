package com.teamresourceful.resourcefulbees.smoke.openworldbee.launch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import org.objectweb.asm.tree.analysis.Frame;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;

/** Offline only: inspect exact release class bytes without loading any Minecraft/FML or production classes. */
public final class CheckNativeNestWeave implements Opcodes {
    private static final String OWNER = "com/teamresourceful/resourcefulbees/worldgen/NaturalBeeNests";
    private static final String TERRAIN = OWNER + "$WorldTerrain";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/smoke/openworldbee/NestTrace";
    private static final String WORLD = "Lnet/minecraft/world/World;";
    private static final String POS = "Lnet/minecraft/util/math/BlockPos;";

    public static void main(String[] args) throws Exception {
        try (JarFile release = new JarFile(args[0])) {
            byte[] original = read(release, OWNER), terrain = read(release, TERRAIN);
            NativeNestAgent.verifyTerrain(terrain);
            ClassNode target = parse(original);
            MethodNode generate = namedGenerate(target);
            check(countCall(generate, OWNER + "$WorldTerrain", "set", "(" + POS
                    + "Lnet/minecraft/block/state/IBlockState;)Z", INVOKEVIRTUAL) == 1, "Missing single native write");
            check(countCall(generate, OWNER, "seedOccupants", "(" + WORLD + POS
                    + "Ljava/util/Random;)V", INVOKESTATIC) == 1, "Missing single native seed call");
            verifyControlFlow(generate);

            byte[] wrapped = NativeNestAgent.weave(original);
            ClassNode result = parse(wrapped);
            MethodNode changed = namedGenerate(result);
            String markerName = NativeNestAgent.ATTACHMENT_PREFIX
                    + String.format("%064x", new BigInteger(1, MessageDigest.getInstance("SHA-256").digest(original)));
            FieldNode marker = result.fields.remove(result.fields.size() - 1);
            check(result.fields.size() == target.fields.size() && markerName.equals(marker.name) && "Z".equals(marker.desc)
                            && marker.access == (ACC_PRIVATE | ACC_STATIC | ACC_FINAL | ACC_SYNTHETIC)
                            && Integer.valueOf(1).equals(marker.value), "Loaded-class marker does not bind transform input");
            new Analyzer<>(new BasicVerifier()).analyze(OWNER, changed);
            AbstractInsnNode[] code = changed.instructions.toArray();
            check(code.length == generate.instructions.size() + 8 && changed.maxLocals == generate.maxLocals + 1,
                    "Unexpected edits beyond two hook sites and a spill local");
            check(var(code[0], ALOAD, 4) && var(code[1], ILOAD, 2) && var(code[2], ILOAD, 3)
                    && call(code[3], HOOK, "generating", "(" + WORLD + "II)V", INVOKESTATIC), "Wrong entry stack");
            int seededIndex = -1;
            for (int i = 4; i < code.length; i++) {
                if (call(code[i], HOOK, "seeded", "(" + WORLD + POS + ")V", INVOKESTATIC)) {
                    check(seededIndex < 0, "Repeated successful placement hook");
                    seededIndex = i;
                }
            }
            check(seededIndex >= 8 && var(code[seededIndex - 4], ASTORE, generate.maxLocals)
                    && code[seededIndex - 3].getOpcode() == DUP2 && var(code[seededIndex - 2], ALOAD, generate.maxLocals)
                    && call(code[seededIndex - 1], OWNER, "seedOccupants", "(" + WORLD + POS
                    + "Ljava/util/Random;)V", INVOKESTATIC), "Seed ABI or native Random operand order changed");
            // Strip just those eight instructions and the marker above. All original code and metadata must remain.
            for (int i : new int[]{0, 1, 2, 3, seededIndex - 4, seededIndex - 3, seededIndex - 2, seededIndex}) {
                changed.instructions.remove(code[i]);
            }
            changed.maxLocals = generate.maxLocals;
            changed.maxStack = generate.maxStack;
            check(Arrays.equals(write(target), write(result)), "Weave changed original class code/metadata");

            reject(wrapped, "already has diagnostic hooks");
            reject(terrain, "Wrong natural nest trace class");
            ClassNode inverted = parse(original);
            JumpInsnNode condition = (JumpInsnNode) nextOpcode(nativeCall(namedGenerate(inverted), TERRAIN, "set"));
            condition.setOpcode(IFEQ);
            reject(write(inverted), "Changed natural placement success branch");
            ClassNode misdirected = parse(original);
            JumpInsnNode success = (JumpInsnNode) nextOpcode(nativeCall(namedGenerate(misdirected), TERRAIN, "set"));
            ((JumpInsnNode) nextOpcode(success)).label = success.label;
            reject(write(misdirected), "failure no longer skips occupant seeding");
            for (AbstractInsnNode i : generate.instructions.toArray()) {
                if (i instanceof MethodInsnNode) {
                    MethodInsnNode m = (MethodInsnNode) i;
                    if (OWNER.equals(m.owner) && "seedOccupants".equals(m.name)) m.desc = "(" + WORLD + POS + ")V";
                }
            }
            reject(write(target), "Unrecognized natural placement/seed sequence");
            rejectTerrain(original, "Wrong natural nest write adapter class");
            ClassNode adapter = parse(terrain);
            for (MethodNode method : adapter.methods) {
                if (!"set".equals(method.name)) continue;
                MethodInsnNode call = nativeCall(method, "net/minecraft/world/World", "func_180501_a");
                InsnNode ignoreResult = new InsnNode(POP), alwaysTrue = new InsnNode(ICONST_1);
                method.instructions.insert(call, ignoreResult);
                method.instructions.insert(ignoreResult, alwaysTrue);
            }
            rejectTerrain(write(adapter), "stopped forwarding World.setBlockState");
            System.out.println("PASS: exact SRG native write Boolean and success-only seeding; verified stack and unchanged code/RNG; "
                    + "5 negative weaves and 2 negative adapters");
        }
    }

    /** Independent control-flow check: deleting the true edge must make the original seed site unreachable. */
    private static void verifyControlFlow(MethodNode method) throws Exception {
        int write = method.instructions.indexOf(nativeCall(method, TERRAIN, "set"));
        int seed = method.instructions.indexOf(nativeCall(method, OWNER, "seedOccupants"));
        JumpInsnNode branch = (JumpInsnNode) nextOpcode(method.instructions.get(write));
        check(branch.getOpcode() == IFNE, "Native write did not guard seeding on true");
        int condition = method.instructions.indexOf(branch), success = method.instructions.indexOf(branch.label);
        List<List<Integer>> edges = new ArrayList<>();
        for (int i = 0; i < method.instructions.size(); i++) edges.add(new ArrayList<>());
        Frame<BasicValue>[] frames = new Analyzer<BasicValue>(new BasicVerifier()) {
            @Override protected void newControlFlowEdge(int from, int to) {
                if (from != condition || to != success) edges.get(from).add(to);
            }
            @Override protected boolean newControlFlowExceptionEdge(int from, int to) {
                edges.get(from).add(to);
                return true;
            }
        }.analyze(OWNER, method);
        check(frames[write] != null && frames[seed] != null, "Original write/seed not reachable");
        boolean[] visited = new boolean[edges.size()];
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        queue.add(0);
        while (!queue.isEmpty()) {
            int node = queue.removeFirst();
            if (visited[node]) continue;
            visited[node] = true;
            queue.addAll(edges.get(node));
        }
        check(visited[write] && !visited[seed], "Original method can seed without a successful native write");
    }

    private static AbstractInsnNode nextOpcode(AbstractInsnNode node) {
        do { node = node.getNext(); } while (node != null && node.getOpcode() < 0);
        return node;
    }

    private static MethodInsnNode nativeCall(MethodNode method, String owner, String name) {
        for (AbstractInsnNode i : method.instructions.toArray()) {
            if (!(i instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) i;
            if (owner.equals(call.owner) && name.equals(call.name)) return call;
        }
        throw new AssertionError("Missing native call " + owner + "." + name);
    }

    private static byte[] read(JarFile jar, String owner) throws Exception {
        ZipEntry entry = jar.getEntry(owner + ".class");
        check(entry != null, "Missing release class " + owner);
        try (InputStream bytes = jar.getInputStream(entry); ByteArrayOutputStream copy = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            for (int n; (n = bytes.read(buffer)) != -1; ) copy.write(buffer, 0, n);
            return copy.toByteArray();
        }
    }

    private static ClassNode parse(byte[] bytes) {
        ClassNode cls = new ClassNode(ASM5);
        new ClassReader(bytes).accept(cls, 0);
        return cls;
    }

    private static byte[] write(ClassNode cls) {
        ClassWriter writer = new ClassWriter(0);
        cls.accept(writer);
        return writer.toByteArray();
    }

    private static MethodNode namedGenerate(ClassNode cls) {
        for (MethodNode m : cls.methods) if ("generate".equals(m.name)) return m;
        throw new AssertionError("Missing native generator");
    }

    private static int countCall(MethodNode m, String owner, String name, String desc, int opcode) {
        int count = 0;
        for (AbstractInsnNode i : m.instructions.toArray()) if (call(i, owner, name, desc, opcode)) count++;
        return count;
    }

    private static boolean call(AbstractInsnNode i, String owner, String name, String desc, int opcode) {
        if (!(i instanceof MethodInsnNode)) return false;
        MethodInsnNode call = (MethodInsnNode) i;
        return owner.equals(call.owner) && name.equals(call.name) && desc.equals(call.desc) && call.getOpcode() == opcode;
    }

    private static boolean var(AbstractInsnNode i, int opcode, int index) {
        return i instanceof VarInsnNode && i.getOpcode() == opcode && ((VarInsnNode) i).var == index;
    }

    private static void reject(byte[] bytes, String reason) {
        try {
            NativeNestAgent.weave(bytes);
            throw new AssertionError("Accepted unexpected target: " + reason);
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains(reason), expected.toString());
        }
    }

    private static void rejectTerrain(byte[] bytes, String reason) {
        try {
            NativeNestAgent.verifyTerrain(bytes);
            throw new AssertionError("Accepted unexpected adapter: " + reason);
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains(reason), expected.toString());
        }
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
