package com.teamresourceful.resourcefulbees.smoke.openworldend.launch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipFile;

/** Inspects class bytes only. The assertion JVM has no Minecraft or Forge on its classpath. */
public final class EndAgentCheck {
    private static final String CHUNK = "Lnet/minecraft/world/chunk/Chunk;";

    public static void main(String[] args) throws IOException {
        try (ZipFile srg = new ZipFile(args[0]); ZipFile mcp = new ZipFile(args[1])) {
            check(srg, mcp, "ChunkProviderServer", "provider", Arrays.asList("func_186025_d(II)" + CHUNK,
                    "func_186028_c(II)" + CHUNK, "func_73239_e(II)" + CHUNK, "loadChunk(IILjava/lang/Runnable;)" + CHUNK));
            check(srg, mcp, "ChunkGeneratorEnd", "generator", Arrays.asList("func_185932_a(II)" + CHUNK, "func_185931_b(II)V"));
        }
    }

    private static void check(ZipFile srg, ZipFile mcp, String owner, String hook, List<String> expected) throws IOException {
        String entry = "net/minecraft/world/gen/" + owner + ".class";
        ClassNode clazz = new ClassNode();
        new ClassReader(EndRequestAgent.weave(read(srg, entry))).accept(clazz, 0);
        int found = 0;
        for (MethodNode method : clazz.methods) {
            int hooks = 0;
            for (AbstractInsnNode i = method.instructions.getFirst(); i != null; i = i.getNext()) {
                if (!(i instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) i;
                if (call.owner.endsWith("/EndRequests")) {
                    hooks++;
                    AbstractInsnNode first = method.instructions.getFirst();
                    while (first.getOpcode() < 0) first = first.getNext();
                    if (first != i || call.getOpcode() != Opcodes.INVOKESTATIC || !hook.equals(call.name) || !"()V".equals(call.desc)) {
                        throw new AssertionError(owner + " invalid passive hook: " + method.name);
                    }
                }
            }
            if (hooks != (expected.contains(method.name + method.desc) ? 1 : 0)) throw new AssertionError(owner + " wrong hook count");
            found += hooks;
        }
        if (found != expected.size()) throw new AssertionError(owner + " missing hooks");
        try {
            EndRequestAgent.weave(read(mcp, entry));
        } catch (IllegalArgumentException expectedRejection) {
            return;
        }
        throw new AssertionError(owner + " MCP was accepted");
    }

    private static byte[] read(ZipFile zip, String name) throws IOException {
        try (InputStream input = zip.getInputStream(zip.getEntry(name)); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int n; (n = input.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }
}
