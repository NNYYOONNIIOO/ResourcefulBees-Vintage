package com.teamresourceful.resourcefulbees.smoke.openworldnether.launch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;

/** Passive entry counter, after LaunchWrapper transforms. It never rejects or supplies a chunk. */
public final class ProviderRequestAgent implements Opcodes {
    static final String OWNER = "net/minecraft/world/gen/ChunkProviderServer";
    static final String HOOK = "com/teamresourceful/resourcefulbees/smoke/openworldnether/ProviderRequests";
    public static final String READY = "rb.netherScout.providerObserver";
    public static final String READY_VALUE = "four-srg-entry-counters";
    private static final String CHUNK = "Lnet/minecraft/world/chunk/Chunk;";

    public static void premain(String unused, Instrumentation instrumentation) {
        System.clearProperty(READY);
        instrumentation.addTransformer(new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader loader, String name, Class<?> redefining,
                                              ProtectionDomain domain, byte[] bytes) {
                if (!OWNER.equals(name)) return null;
                try {
                    if (loader == null || !"net.minecraft.launchwrapper.LaunchClassLoader".equals(loader.getClass().getName())
                            || redefining != null) {
                        throw new IllegalArgumentException("Not the first native FML provider definition");
                    }
                    byte[] observed = weave(bytes);
                    System.setProperty(READY, READY_VALUE);
                    return observed;
                } catch (RuntimeException | LinkageError failure) {
                    System.clearProperty(READY);
                    failure.printStackTrace(System.err);
                    return null; // Probe subsequently fails closed on the absent observer sentinel.
                }
            }
        });
    }

    // Runtime matches the SRG provider, including Forge's unrenamed callback overload.
    static int entry(String name, String desc) {
        if (("(II)" + CHUNK).equals(desc)) {
            if ("func_186025_d".equals(name)) return 0; // provideChunk
            if ("func_186028_c".equals(name)) return 1; // loadChunk(x,z)
            if ("func_73239_e".equals(name)) return 3;  // loadChunkFromFile
        }
        return "loadChunk".equals(name) && ("(IILjava/lang/Runnable;)" + CHUNK).equals(desc) ? 2 : -1;
    }

    static byte[] weave(byte[] bytes) {
        ClassReader input = new ClassReader(bytes);
        if (!OWNER.equals(input.getClassName())) throw new IllegalArgumentException("Wrong provider class");
        ClassWriter output = new ClassWriter(input, 0); // Insert a zero-argument, zero-result call; no stack/frame changes.
        int[] visited = new int[4];
        input.accept(new ClassVisitor(ASM5, output) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                int slot = entry(name, desc);
                if (slot < 0) return mv;
                if ((access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) != 0) {
                    throw new IllegalArgumentException("Provider request method has no native instance body: " + name);
                }
                return new MethodVisitor(ASM5, mv) {
                    @Override public void visitCode() {
                        super.visitCode();
                        visited[slot]++;
                        super.visitMethodInsn(INVOKESTATIC, HOOK, "entered", "()V", false);
                    }
                };
            }
        }, 0);
        for (int slot = 0; slot < visited.length; slot++) {
            if (visited[slot] != 1) throw new IllegalArgumentException("Unrecognized provider request ABI at entry " + slot);
        }
        return output.toByteArray();
    }

    private ProviderRequestAgent() {}
}
