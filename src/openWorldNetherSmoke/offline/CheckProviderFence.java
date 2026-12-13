package com.teamresourceful.resourcefulbees.smoke.openworldnether.launch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.jar.JarFile;

/** Verify the four counter sites on the cached Forge provider without defining any Minecraft class. */
public final class CheckProviderFence implements Opcodes {
    public static void main(String[] args) throws Exception {
        byte[] original;
        try (JarFile jar = new JarFile(args[0]);
             InputStream raw = jar.getInputStream(jar.getJarEntry(ProviderRequestAgent.OWNER + ".class"))) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] block = new byte[8192];
            for (int n; (n = raw.read(block)) != -1;) bytes.write(block, 0, n);
            original = bytes.toByteArray();
        }
        ClassNode observed = new ClassNode(ASM5);
        new ClassReader(ProviderRequestAgent.weave(original)).accept(observed, 0);
        int hooks = 0;
        for (MethodNode method : observed.methods) {
            int calls = 0;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) insn;
                if (!ProviderRequestAgent.HOOK.equals(call.owner)) continue;
                if (insn != method.instructions.getFirst() || call.getOpcode() != INVOKESTATIC
                        || !"entered".equals(call.name) || !"()V".equals(call.desc)) {
                    throw new AssertionError("Not a stack-neutral first instruction in " + method.name);
                }
                calls++;
            }
            int matched = ProviderRequestAgent.entry(method.name, method.desc);
            if (calls != (matched >= 0 ? 1 : 0)) throw new AssertionError("Bad count in " + method.name);
            if (calls > 0) new Analyzer<>(new BasicVerifier()).analyze(observed.name, method);
            hooks += calls;
        }
        if (hooks != 4) throw new AssertionError("Expected four native provider entries");

        ClassWriter missing = new ClassWriter(0);
        new ClassReader(original).accept(new ClassVisitor(ASM5, missing) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] exceptions) {
                return ProviderRequestAgent.entry(name, desc) == 2 ? null : super.visitMethod(access, name, desc, sig, exceptions);
            }
        }, 0);
        try {
            ProviderRequestAgent.weave(missing.toByteArray());
            throw new AssertionError("Missing Forge callback overload was accepted");
        } catch (IllegalArgumentException expected) {
            if (!expected.getMessage().endsWith("entry 2")) throw expected;
        }
        System.out.println("PASS: four native provider entry hooks, verified frames, and a missing-overload negative control");
    }
}
