package com.teamresourceful.resourcefulbees.smoke.openworldnether.launch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.MessageDigest;
import java.security.ProtectionDomain;

/** Observation only: original Forge/FFD/RB methods, branches, instances and RNG still run. */
public final class NetherCensusAgent implements Opcodes {
    private static final String RB = "com/teamresourceful/resourcefulbees/worldgen/NaturalBeeNests";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/smoke/openworldnether/NetherCensusTrace";
    private static final String WORLD = "Lnet/minecraft/world/World;", POS = "Lnet/minecraft/util/math/BlockPos;";
    private static final String GENERATOR = "Lnet/minecraft/world/gen/IChunkGenerator;";
    private static final String PROVIDER = "Lnet/minecraft/world/chunk/IChunkProvider;";
    private static final String GENERATE = "(Ljava/util/Random;II" + WORLD + GENERATOR + PROVIDER + ")V";
    private static final String SEED = "(" + WORLD + POS + "Ljava/util/Random;)V";
    private static final String SET = "(" + POS + "Lnet/minecraft/block/state/IBlockState;)Z";
    public static final String PROVIDER_MARK = "rb.netherCensus.providerTrace";
    public static final String RB_INPUT = "rb.netherCensus.rbTraceInput";
    public static final String RB_ATTACHMENT_PREFIX = "rb$netherCensusTrace$";
    public static final String PROVIDER_ABI = "four-srg-entries-with-resident-budget";

    public static void premain(String args, Instrumentation instrumentation) {
        ProviderRequestAgent.premain(args, instrumentation); // Preserve the frozen zero-load scout counter.
        System.clearProperty(PROVIDER_MARK);
        System.clearProperty(RB_INPUT);
        instrumentation.addTransformer(new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader loader, String name, Class<?> redefining,
                                              ProtectionDomain domain, byte[] bytes) {
                boolean provider = ProviderRequestAgent.OWNER.equals(name);
                if (!provider && !RB.equals(name)) return null;
                String property = provider ? PROVIDER_MARK : RB_INPUT;
                try {
                    if (loader == null || !"net.minecraft.launchwrapper.LaunchClassLoader".equals(loader.getClass().getName())
                            || redefining != null) throw new IllegalArgumentException("Not the original FML class definition: " + name);
                    String marker = provider ? PROVIDER_ABI : hash(bytes);
                    byte[] result = provider ? weaveProvider(bytes) : weaveNaturalNests(bytes, marker);
                    System.setProperty(property, marker);
                    return result;
                } catch (Exception | LinkageError failure) {
                    System.clearProperty(property);
                    failure.printStackTrace(System.err);
                    return null; // Missing marker makes the probe fail closed before requests.
                }
            }
        });
    }

    static byte[] weaveProvider(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        if (!ProviderRequestAgent.OWNER.equals(reader.getClassName())) throw new IllegalArgumentException("Wrong provider");
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        int[] visited = new int[4];
        reader.accept(new ClassVisitor(ASM5, writer) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] exceptions) {
                MethodVisitor mv = super.visitMethod(access, name, desc, sig, exceptions);
                int kind = ProviderRequestAgent.entry(name, desc);
                if (kind < 0) return mv;
                expect((access & (ACC_STATIC | ACC_NATIVE | ACC_ABSTRACT)) == 0, name);
                return new MethodVisitor(ASM5, mv) {
                    @Override public void visitCode() {
                        super.visitCode();
                        visited[kind]++;
                        super.visitVarInsn(ALOAD, 0);
                        super.visitVarInsn(ILOAD, 1);
                        super.visitVarInsn(ILOAD, 2);
                        super.visitInsn(ICONST_0 + kind);
                        if (kind == 2) super.visitVarInsn(ALOAD, 3); // The only overload with a Runnable.
                        else super.visitInsn(ACONST_NULL);
                        super.visitMethodInsn(INVOKESTATIC, HOOK, "requested",
                                "(L" + ProviderRequestAgent.OWNER + ";IIILjava/lang/Runnable;)V", false);
                    }
                };
            }
        }, 0);
        for (int kind = 0; kind < visited.length; kind++) expect(visited[kind] == 1, "provider entry " + kind);
        return writer.toByteArray();
    }

    static byte[] weaveNaturalNests(byte[] bytes, String inputSha) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode cls = new ClassNode(ASM5);
        reader.accept(cls, 0);
        expect(RB.equals(cls.name), "natural nest class");
        expect(cls.fields.stream().noneMatch(field -> field.name.startsWith(RB_ATTACHMENT_PREFIX)), "previous RB attachment");
        MethodNode generate = null;
        for (MethodNode m : cls.methods) {
            if ("generate".equals(m.name) && GENERATE.equals(m.desc)) {
                expect(generate == null && (m.access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) == 0, "generate ABI");
                generate = m;
            }
        }
        expect(generate != null, "missing generate");
        MethodInsnNode set = null, seed = null;
        int returns = 0;
        for (AbstractInsnNode insn : generate.instructions.toArray()) {
            if (insn.getOpcode() == RETURN) {
                InsnList done = locals();
                done.add(new MethodInsnNode(INVOKESTATIC, HOOK, "rbReturn", "(" + WORLD + "II)V", false));
                generate.instructions.insertBefore(insn, done);
                returns++;
            }
            if (!(insn instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) insn;
            expect(!HOOK.equals(call.owner), "previously woven natural generator");
            if ((RB + "$WorldTerrain").equals(call.owner) && "set".equals(call.name)) {
                expect(set == null && seed == null && SET.equals(call.desc) && call.getOpcode() == INVOKEVIRTUAL,
                        "natural nest placement");
                set = call;
            }
            if (RB.equals(call.owner) && "seedOccupants".equals(call.name)) {
                expect(set != null && seed == null && SEED.equals(call.desc) && call.getOpcode() == INVOKESTATIC,
                        "natural nest seeding");
                seed = call;
            }
        }
        expect(set != null && seed != null && returns > 0, "natural nest placement/return sites");
        AbstractInsnNode branch = nextCode(set), skip = nextCode(branch);
        expect(branch.getOpcode() == IFNE && skip.getOpcode() == GOTO
                        && generate.instructions.indexOf(((JumpInsnNode) branch).label) < generate.instructions.indexOf(seed)
                        && generate.instructions.indexOf(((JumpInsnNode) skip).label) > generate.instructions.indexOf(seed),
                "seeding is not on the successful terrain.set branch");
        InsnList enter = locals();
        enter.add(new VarInsnNode(ALOAD, 5));
        enter.add(new VarInsnNode(ALOAD, 6));
        enter.add(new MethodInsnNode(INVOKESTATIC, HOOK, "rbEnter", "(" + WORLD + "II" + GENERATOR + PROVIDER + ")V", false));
        generate.instructions.insert(enter);
        // The original call consumes [world, pos, random]. Retain world/pos for the observation after it returns.
        int random = generate.maxLocals++;
        InsnList retain = new InsnList();
        retain.add(new VarInsnNode(ASTORE, random));
        retain.add(new InsnNode(DUP2));
        retain.add(new VarInsnNode(ALOAD, random));
        generate.instructions.insertBefore(seed, retain);
        generate.instructions.insert(seed, new MethodInsnNode(INVOKESTATIC, HOOK, "rbSeeded", "(" + WORLD + POS + ")V", false));
        // Let the probe check the actual defined class without initializing it or invoking the generator.
        cls.fields.add(new FieldNode(ACC_PRIVATE | ACC_STATIC | ACC_FINAL | ACC_SYNTHETIC,
                RB_ATTACHMENT_PREFIX + inputSha, "Z", null, null));
        ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
        cls.accept(writer);
        return writer.toByteArray();
    }

    private static AbstractInsnNode nextCode(AbstractInsnNode at) {
        do { at = at.getNext(); } while (at != null && at.getOpcode() < 0);
        expect(at != null, "unexpected end of ABI");
        return at;
    }

    private static InsnList locals() {
        InsnList code = new InsnList();
        code.add(new VarInsnNode(ALOAD, 4));
        code.add(new VarInsnNode(ILOAD, 2));
        code.add(new VarInsnNode(ILOAD, 3));
        return code;
    }

    static String hash(byte[] bytes) throws Exception {
        StringBuilder out = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
            out.append(Character.forDigit((b >>> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        }
        return out.toString();
    }

    private static void expect(boolean ok, String site) {
        if (!ok) throw new IllegalArgumentException("Unrecognized census hook ABI: " + site);
    }
    private NetherCensusAgent() {}
}
