package com.teamresourceful.resourcefulbees.smoke.openworldbee.launch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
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
import java.security.NoSuchAlgorithmException;
import java.security.ProtectionDomain;

/** A diagnostic-only observer, after LaunchWrapper transforms. Never matches an FFD or Minecraft class. */
public final class NativeNestAgent implements Opcodes {
    private static final String OWNER = "com/teamresourceful/resourcefulbees/worldgen/NaturalBeeNests";
    private static final String TERRAIN = OWNER + "$WorldTerrain";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/smoke/openworldbee/NestTrace";
    private static final String WORLD = "Lnet/minecraft/world/World;";
    private static final String POS = "Lnet/minecraft/util/math/BlockPos;";
    private static final String GENERATE = "(Ljava/util/Random;II" + WORLD
            + "Lnet/minecraft/world/gen/IChunkGenerator;Lnet/minecraft/world/chunk/IChunkProvider;)V";
    private static final String SEED = "(" + WORLD + POS + "Ljava/util/Random;)V";
    private static final String SUCCESS = "(" + WORLD + POS + ")V";
    private static final String STATE = "Lnet/minecraft/block/state/IBlockState;";
    private static final String SET = "(" + POS + STATE + ")Z";
    public static final String INPUT_PROPERTY = "rb.openWorldBee.traceInput";
    public static final String TERRAIN_INPUT_PROPERTY = "rb.openWorldBee.terrainTraceInput";
    public static final String ATTACHMENT_PREFIX = "rb$plainsNestTrace$";

    public static void premain(String args, Instrumentation instrumentation) {
        System.clearProperty(INPUT_PROPERTY);
        System.clearProperty(TERRAIN_INPUT_PROPERTY);
        instrumentation.addTransformer(new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader loader, String name, Class<?> redefining,
                                              ProtectionDomain domain, byte[] bytes) {
                boolean terrain = TERRAIN.equals(name);
                if (!terrain && !OWNER.equals(name)) return null;
                try {
                    String input = sha(bytes);
                    if (terrain) {
                        verifyTerrain(bytes);
                        System.setProperty(TERRAIN_INPUT_PROPERTY, input);
                        return null; // Inspect the adapter; never modify the native write.
                    }
                    byte[] woven = weave(bytes, input);
                    System.setProperty(INPUT_PROPERTY, input);
                    return woven;
                } catch (Exception | LinkageError failure) {
                    // Instrumentation otherwise treats this as "no transform" with no diagnostic.
                    failure.printStackTrace(System.err);
                    return null;
                }
            }
        });
    }

    static byte[] weave(byte[] bytes) { return weave(bytes, sha(bytes)); }

    private static byte[] weave(byte[] bytes, String input) {
        ClassNode cls = new ClassNode(ASM5);
        new ClassReader(bytes).accept(cls, 0);
        if (!OWNER.equals(cls.name)) throw new IllegalArgumentException("Wrong natural nest trace class");
        MethodNode generate = null;
        for (MethodNode method : cls.methods) {
            if ("generate".equals(method.name) && GENERATE.equals(method.desc)) {
                if (generate != null) throw new IllegalArgumentException("Duplicate natural generator");
                generate = method;
            }
        }
        if (generate == null || (generate.access & ACC_STATIC) != 0) throw new IllegalArgumentException("Missing native generate ABI");
        MethodInsnNode set = null, seed = null;
        for (AbstractInsnNode insn : generate.instructions.toArray()) {
            if (!(insn instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) insn;
            if (HOOK.equals(call.owner)) throw new IllegalArgumentException("Generate already has diagnostic hooks");
            if (TERRAIN.equals(call.owner) && "set".equals(call.name)) {
                if (!SET.equals(call.desc) || set != null || seed != null || call.itf || call.getOpcode() != INVOKEVIRTUAL) {
                    throw new IllegalArgumentException("Unrecognized natural placement write");
                }
                set = call;
            }
            if (OWNER.equals(call.owner) && "seedOccupants".equals(call.name)) {
                if (!SEED.equals(call.desc) || set == null || seed != null || call.itf || call.getOpcode() != INVOKESTATIC) {
                    throw new IllegalArgumentException("Unrecognized natural placement/seed sequence");
                }
                seed = call;
            }
        }
        if (seed == null) throw new IllegalArgumentException("Missing successful placement site");
        checkSuccessBranch(generate, set, seed);
        for (FieldNode field : cls.fields) {
            expect(!field.name.startsWith(ATTACHMENT_PREFIX), "Trace attachment already present");
        }
        // A process property alone could survive an unsuccessful class definition. Require this field on the actual class.
        cls.fields.add(new FieldNode(ACC_PRIVATE | ACC_STATIC | ACC_FINAL | ACC_SYNTHETIC,
                ATTACHMENT_PREFIX + input, "Z", null, 1));

        // Entry: read only the world and two chunk locals; leave an empty operand stack.
        InsnList entry = new InsnList();
        entry.add(new VarInsnNode(ALOAD, 4));
        entry.add(new VarInsnNode(ILOAD, 2));
        entry.add(new VarInsnNode(ILOAD, 3));
        entry.add(new MethodInsnNode(INVOKESTATIC, HOOK, "generating", "(" + WORLD + "II)V", false));
        generate.instructions.insert(entry);
        // Incoming stack is [world, pos, random]. Keep the actual Random (never touch its state),
        // call the original exactly once, and pass the retained world/position to the observer.
        // The extra local is confined to this straight-line site; original stack frames still apply.
        int randomLocal = generate.maxLocals++;
        InsnList retain = new InsnList();
        retain.add(new VarInsnNode(ASTORE, randomLocal));
        retain.add(new InsnNode(DUP2));
        retain.add(new VarInsnNode(ALOAD, randomLocal));
        generate.instructions.insertBefore(seed, retain);
        generate.instructions.insert(seed, new MethodInsnNode(INVOKESTATIC, HOOK, "seeded", SUCCESS, false));
        ClassWriter writer = new ClassWriter(new ClassReader(bytes), ClassWriter.COMPUTE_MAXS);
        cls.accept(writer);
        return writer.toByteArray();
    }

    private static void checkSuccessBranch(MethodNode generate, MethodInsnNode set, MethodInsnNode seed) {
        AbstractInsnNode onTrue = nextCode(set);
        AbstractInsnNode onFalse = nextCode(onTrue);
        expect(onTrue instanceof JumpInsnNode && onTrue.getOpcode() == IFNE
                        && onFalse instanceof JumpInsnNode && onFalse.getOpcode() == GOTO,
                "Changed natural placement success branch");
        AbstractInsnNode success = nextCode(((JumpInsnNode) onTrue).label);
        expect(success == nextCode(onFalse) && generate.instructions.indexOf(success) <= generate.instructions.indexOf(seed)
                        && nextCode(seed) != null && nextCode(((JumpInsnNode) onFalse).label) == nextCode(seed),
                "Native placement failure no longer skips occupant seeding");
    }

    /** Confirm that the loaded adapter calls actual stock SRG World#setBlockState and returns its Boolean unchanged. */
    static void verifyTerrain(byte[] bytes) {
        ClassNode cls = new ClassNode(ASM5);
        new ClassReader(bytes).accept(cls, 0);
        expect(TERRAIN.equals(cls.name), "Wrong natural nest write adapter class");
        MethodNode set = null;
        for (MethodNode method : cls.methods) {
            if ("set".equals(method.name) && SET.equals(method.desc)) {
                expect(set == null && (method.access & ACC_STATIC) == 0, "Duplicate/static native write adapter");
                set = method;
            }
        }
        expect(set != null && set.tryCatchBlocks.isEmpty(), "Missing direct native write adapter");
        AbstractInsnNode loadThis = nextCode(set.instructions.getFirst());
        // The first node can be an opcode if the class has no debug labels.
        if (set.instructions.getFirst() != null && set.instructions.getFirst().getOpcode() >= 0) {
            loadThis = set.instructions.getFirst();
        }
        AbstractInsnNode field = nextCode(loadThis), pos = nextCode(field), state = nextCode(pos);
        AbstractInsnNode flag = nextCode(state), call = nextCode(flag), result = nextCode(call);
        expect(local(loadThis, 0) && field instanceof FieldInsnNode && field.getOpcode() == GETFIELD
                        && TERRAIN.equals(((FieldInsnNode) field).owner) && "world".equals(((FieldInsnNode) field).name)
                        && WORLD.equals(((FieldInsnNode) field).desc) && local(pos, 1) && local(state, 2)
                        && flag != null && flag.getOpcode() == ICONST_2 && call instanceof MethodInsnNode
                        && call.getOpcode() == INVOKEVIRTUAL && !((MethodInsnNode) call).itf
                        && "net/minecraft/world/World".equals(((MethodInsnNode) call).owner)
                        && "func_180501_a".equals(((MethodInsnNode) call).name)
                        && ("(" + POS + STATE + "I)Z").equals(((MethodInsnNode) call).desc)
                        && result != null && result.getOpcode() == IRETURN && nextCode(result) == null,
                "Native write adapter stopped forwarding World.setBlockState(..., 2) success");
    }

    private static boolean local(AbstractInsnNode insn, int index) {
        return insn instanceof VarInsnNode && insn.getOpcode() == ALOAD && ((VarInsnNode) insn).var == index;
    }

    private static AbstractInsnNode nextCode(AbstractInsnNode insn) {
        do { insn = insn == null ? null : insn.getNext(); } while (insn != null && insn.getOpcode() < 0);
        return insn;
    }

    private static void expect(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }

    private static String sha(byte[] bytes) {
        try {
            StringBuilder result = new StringBuilder(64);
            for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
                result.append(Character.forDigit((b >>> 4) & 15, 16));
                result.append(Character.forDigit(b & 15, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private NativeNestAgent() {}
}
