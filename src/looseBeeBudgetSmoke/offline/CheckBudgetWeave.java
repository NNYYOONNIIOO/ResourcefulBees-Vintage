package com.teamresourceful.resourcefulbees.smoke.loosebeebudget.launch;

import com.teamresourceful.resourcefulbees.core.LooseBeeSpawnerTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.zip.ZipFile;

/** Static ABI check only: no LaunchWrapper, game classes defined from output, worlds or FML lifecycle. */
public final class CheckBudgetWeave {
    private static final String SPAWNER = "net/minecraft/world/WorldEntitySpawner";
    private static final String LIVE = "func_77192_a";

    public static void main(String[] args) throws Exception {
        boolean production = args.length == 2 && "--production".equals(args[1]);
        if (args.length != (production ? 2 : 1)) throw new IllegalArgumentException("Use <forge-srg.jar> [--production]");
        byte[] forge;
        try (ZipFile jar = new ZipFile(args[0]); InputStream input = jar.getInputStream(jar.getEntry(SPAWNER + ".class"))) {
            ByteArrayOutputStream copy = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = input.read(buffer)) != -1; ) copy.write(buffer, 0, n);
            forge = copy.toByteArray();
        }
        try {
            BudgetAgent.weave(forge);
            throw new AssertionError("Accepted a Forge class without the FFD patch");
        } catch (IllegalStateException expected) {
            if (!expected.getMessage().contains("getRandomChunkPosition")) throw expected;
        }
        Class<?> transformer = Class.forName("xy177.farmersfuturedelight.core.FFDHeightTransformer", false,
                CheckBudgetWeave.class.getClassLoader());
        Path jar = Paths.get(transformer.getProtectionDomain().getCodeSource().getLocation().toURI());
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar));
        StringBuilder pin = new StringBuilder();
        for (byte b : digest) pin.append(String.format("%02x", b & 255));
        if (!pin.toString().equals("6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76")) {
            throw new AssertionError("Use the original 9983436 FFD JAR on this static test's classpath");
        }
        Method patch = transformer.getDeclaredMethod("transformWorldEntitySpawner", byte[].class);
        patch.setAccessible(true);
        byte[] withFfd = (byte[]) patch.invoke(null, (Object) forge);
        verify(BudgetAgent.weave(withFfd), 17);
        System.out.println("PASS: Forge SRG class + official FFD transform, 17 live sites; ASM operand stack verified");
        if (!production) return;
        rejectWrongMode(withFfd, true, "missing production initial draw");
        String dotted = SPAWNER.replace('/', '.');
        LooseBeeSpawnerTransformer rb = new LooseBeeSpawnerTransformer();
        byte[] ffdThenRb = rb.transform(dotted, dotted, withFfd);
        byte[] rbThenFfd = (byte[]) patch.invoke(null, (Object) rb.transform(dotted, dotted, forge));
        for (byte[] woven : new byte[][]{ffdThenRb, rbThenFfd}) {
            if (woven != rb.transform(dotted, dotted, woven)) throw new AssertionError("Production weaver is not idempotent");
            rejectWrongMode(woven, false, "baseline requires ceil");
            untouched(withFfd, woven, "func_180621_a");  // FFD sampler
            untouched(withFfd, woven, "func_77191_a");   // world generation pass
            verify(BudgetAgent.weave(woven, true), 19);   // Requires FFD group initialization sites too.
        }
        System.out.println("PASS: both FFD/RB weave orders, FFD sampler and world generation unchanged, 19 live sites");
    }

    private static void rejectWrongMode(byte[] input, boolean production, String expectedReason) {
        try {
            BudgetAgent.weave(input, production);
            throw new AssertionError("Diagnostic accepted the wrong release mode");
        } catch (IllegalStateException expected) {
            if (!expected.getMessage().contains(expectedReason)) throw expected;
        }
    }

    private static void untouched(byte[] before, byte[] after, String name) {
        if (!Arrays.equals(methodBytes(before, name), methodBytes(after, name))) {
            throw new AssertionError("Production changed " + name);
        }
    }

    private static byte[] methodBytes(byte[] input, String name) {
        ClassNode node = new ClassNode();
        new ClassReader(input).accept(node, 0);
        for (MethodNode method : node.methods) {
            if (!name.equals(method.name)) continue;
            ClassWriter writer = new ClassWriter(0);
            writer.visit(node.version, node.access, node.name, node.signature, node.superName, null);
            method.accept(writer);
            writer.visitEnd();
            return writer.toByteArray();
        }
        throw new AssertionError("Missing " + name);
    }

    private static void verify(byte[] instrumented, int expectedCalls) throws Exception {
        ClassNode result = new ClassNode();
        new ClassReader(instrumented).accept(result, 0);
        int hooks = 0;
        for (Object item : result.methods) {
            MethodNode method = (MethodNode) item;
            if (LIVE.equals(method.name)) new Analyzer<>(new BasicVerifier()).analyze(SPAWNER, method);
            for (AbstractInsnNode i : method.instructions.toArray()) {
                if (i instanceof MethodInsnNode && ((MethodInsnNode) i).owner.endsWith("/BudgetTrace")) {
                    if (!LIVE.equals(method.name)) throw new AssertionError("Instrumented outside the live spawner");
                    hooks++;
                }
            }
        }
        if (hooks != expectedCalls) throw new AssertionError("Expected " + expectedCalls + " inserted calls, got " + hooks);
    }
}
