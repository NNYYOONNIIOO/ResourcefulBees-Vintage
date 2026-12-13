package com.teamresourceful.resourcefulbees.smoke.openworldend.launch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import java.util.Arrays;

/** Passive counters on the exact SRG entries, after LaunchWrapper's transformations. */
public final class EndRequestAgent implements Opcodes {
    private static final String PROVIDER = "net/minecraft/world/gen/ChunkProviderServer";
    private static final String GENERATOR = "net/minecraft/world/gen/ChunkGeneratorEnd";
    private static final String HOOKS = "com/teamresourceful/resourcefulbees/smoke/openworldend/EndRequests";
    private static final String CHUNK = "Lnet/minecraft/world/chunk/Chunk;";
    public static final String PROVIDER_READY = "rb.endScout.providerCounters";
    public static final String GENERATOR_READY = "rb.endScout.generatorCounters";

    public static void premain(String unused, Instrumentation instrumentation) {
        System.clearProperty(PROVIDER_READY);
        System.clearProperty(GENERATOR_READY);
        instrumentation.addTransformer(new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader loader, String name, Class<?> redefining,
                                              ProtectionDomain unused, byte[] bytes) {
                if (!PROVIDER.equals(name) && !GENERATOR.equals(name)) return null;
                String ready = PROVIDER.equals(name) ? PROVIDER_READY : GENERATOR_READY;
                try {
                    if (loader == null || !"net.minecraft.launchwrapper.LaunchClassLoader".equals(loader.getClass().getName())
                            || redefining != null) throw new IllegalStateException("Wrong loader/definition for " + name);
                    byte[] observed = weave(bytes);
                    System.setProperty(ready, "attached");
                    return observed;
                } catch (RuntimeException | LinkageError failure) {
                    System.clearProperty(ready);
                    failure.printStackTrace(System.err);
                    return null;  // the scout will reject the absent sentinel
                }
            }
        });
    }

    static byte[] weave(byte[] bytes) {
        ClassReader input = new ClassReader(bytes);
        String name = input.getClassName();
        boolean provider = PROVIDER.equals(name);
        if (!provider && !GENERATOR.equals(name)) throw new IllegalArgumentException("Wrong class: " + name);
        int[] seen = new int[provider ? 4 : 2];
        String hook = provider ? "provider" : "generator";
        ClassWriter output = new ClassWriter(input, 0);
        input.accept(new ClassVisitor(ASM5, output) {
            @Override public MethodVisitor visitMethod(int access, String method, String desc, String signature, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, method, desc, signature, exceptions);
                int index = entry(provider, method, desc);
                if (index < 0) return mv;
                if ((access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) != 0) {
                    throw new IllegalArgumentException("Expected an instance method: " + method);
                }
                return new MethodVisitor(ASM5, mv) {
                    @Override public void visitCode() {
                        super.visitCode();
                        seen[index]++;
                        super.visitMethodInsn(INVOKESTATIC, HOOKS, hook, "()V", false);
                    }
                };
            }
        }, 0);
        if (Arrays.stream(seen).anyMatch(i -> i != 1)) throw new IllegalArgumentException("Unrecognized SRG entries: " + name);
        return output.toByteArray();
    }

    private static int entry(boolean provider, String name, String desc) {
        if (provider) {
            if (desc.equals("(II)" + CHUNK)) {
                if (name.equals("func_186025_d")) return 0;  // provideChunk
                if (name.equals("func_186028_c")) return 1;  // loadChunk
                if (name.equals("func_73239_e")) return 2;   // loadChunkFromFile
            }
            return name.equals("loadChunk") && desc.equals("(IILjava/lang/Runnable;)" + CHUNK) ? 3 : -1;
        }
        if (name.equals("func_185932_a") && desc.equals("(II)" + CHUNK)) return 0; // generateChunk
        return name.equals("func_185931_b") && desc.equals("(II)V") ? 1 : -1;     // populate
    }

    private EndRequestAgent() {}
}
