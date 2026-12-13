package com.teamresourceful.resourcefulbees.smoke.openworldnether.launch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import org.objectweb.asm.tree.analysis.BasicValue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.zip.ZipFile;

/** Bytecode only. ASM never defines or initializes an engine/mod class. */
public final class NetherCensusAbiCheck implements Opcodes {
    private static final String NEST = "com/teamresourceful/resourcefulbees/worldgen/NaturalBeeNests";
    private static final String FFD = "xy177/farmersfuturedelight/common/world/nether/ChunkGeneratorNether";
    private static final String CHUNK = "net/minecraft/world/chunk/Chunk";

    public static void main(String[] args) throws Exception {
        byte[] provider = from(args[0], ProviderRequestAgent.OWNER), chunk = from(args[0], CHUNK);
        byte[] rb = from(args[1], NEST), ffd = from(args[2], FFD);
        ClassNode p = read(NetherCensusAgent.weaveProvider(ProviderRequestAgent.weave(provider)));
        int entries = 0;
        for (MethodNode method : p.methods) {
            if (ProviderRequestAgent.entry(method.name, method.desc) < 0) continue;
            Analyzer<BasicValue> verifier = new Analyzer<>(new BasicVerifier());
            verifier.analyze(p.name, method);
            assertTrue(calls(method, "requested") == 1 && calls(method, "entered") == 1, "one coordinate and one frozen hook per entry");
            entries++;
        }
        assertTrue(entries == 4, "four transformed entries");
        String jarSha = NetherCensusAgent.hash(rb);
        ClassNode processed = read(rb);
        processed.sourceFile = "AfterLaunchWrapper.java";
        byte[] input = bytes(processed);
        String inputSha = NetherCensusAgent.hash(input);
        assertTrue(!jarSha.equals(inputSha), "class definition bytes differ from the release entry");
        ClassNode n = read(NetherCensusAgent.weaveNaturalNests(input, inputSha));
        assertTrue(n.fields.stream().anyMatch(field -> field.name.equals(NetherCensusAgent.RB_ATTACHMENT_PREFIX + inputSha)
                        && (field.access & ACC_SYNTHETIC) != 0)
                && n.fields.stream().noneMatch(field -> field.name.equals(NetherCensusAgent.RB_ATTACHMENT_PREFIX + jarSha)),
                "attachment identifies the actual weave input bytes");
        rejects(() -> NetherCensusAgent.weaveNaturalNests(bytes(n), inputSha), "repeated natural nest attachment");
        MethodNode generator = named(n, "generate");
        new Analyzer<BasicValue>(new BasicVerifier()).analyze(n.name, generator);
        int returns = 0;
        for (AbstractInsnNode i : generator.instructions.toArray()) if (i.getOpcode() == RETURN) returns++;
        assertTrue(returns > 0 && calls(generator, "rbReturn") == returns && calls(generator, "rbEnter") == 1
                && calls(generator, "rbSeeded") == 1 && calls(generator, "seedOccupants") == 1, "RB entry, every return, and one original seed");

        ClassNode damagedProvider = read(provider);
        for (MethodNode method : damagedProvider.methods) {
            if (ProviderRequestAgent.entry(method.name, method.desc) == 2) method.name = "notTheForgeCallbackOverload";
        }
        rejects(() -> NetherCensusAgent.weaveProvider(bytes(damagedProvider)), "missing callback ABI");
        ClassNode damagedBranch = read(rb);
        for (AbstractInsnNode i : named(damagedBranch, "generate").instructions.toArray()) {
            if (i instanceof MethodInsnNode && "set".equals(((MethodInsnNode) i).name)) {
                AbstractInsnNode next = i.getNext();
                while (next.getOpcode() < 0) next = next.getNext();
                ((JumpInsnNode) next).setOpcode(IFEQ);
                break;
            }
        }
        rejects(() -> NetherCensusAgent.weaveNaturalNests(bytes(damagedBranch), inputSha), "changed successful placement branch");

        MethodNode populate = named(read(ffd), "func_185931_b");
        int pre = index(populate, "net/minecraftforge/event/terraingen/PopulateChunkEvent$Pre", "<init>"),
                fortress = index(populate, "net/minecraft/world/gen/structure/MapGenNetherBridge", "func_175794_a"),
                bastion = index(populate, "xy177/farmersfuturedelight/common/worldgen/FFDNetherStructures", "populate"),
                portal = index(populate, "xy177/farmersfuturedelight/common/worldgen/MapGenFFDRuinedPortal", "generate"),
                decoration = index(populate, "xy177/farmersfuturedelight/common/world/nether/NetherDecoration", "generate"),
                post = index(populate, "net/minecraftforge/event/terraingen/PopulateChunkEvent$Post", "<init>");
        assertTrue(pre < fortress && fortress < bastion && bastion < portal && portal < decoration && decoration < post,
                "FFD Pre then structures/decoration then FFD Post");
        int consumers = 0;
        for (MethodNode method : read(chunk).methods) {
            if (calls(method, "generateWorld") == 0) continue;
            consumers++;
            assertTrue(index(method, "net/minecraft/world/gen/IChunkGenerator", "func_185931_b")
                            < index(method, "net/minecraftforge/fml/common/registry/GameRegistry", "generateWorld"),
                    "native generator populate precedes the Forge registry pass");
        }
        assertTrue(consumers == 1, "one stock Forge chunk population consumer");
        System.out.println("PASS Forge provider/FFD population/RB release ABI, ASM verification, separate input hash, and three refusals (no game)");
    }

    private static MethodNode named(ClassNode node, String name) {
        MethodNode result = null;
        for (MethodNode method : node.methods) {
            if (!name.equals(method.name)) continue;
            assertTrue(result == null, "ambiguous " + name);
            result = method;
        }
        assertTrue(result != null, "missing " + name);
        return result;
    }

    private static int index(MethodNode method, String owner, String name) {
        int position = -1;
        AbstractInsnNode[] instructions = method.instructions.toArray();
        for (int i = 0; i < instructions.length; i++) {
            if (!(instructions[i] instanceof MethodInsnNode)) continue;
            MethodInsnNode call = (MethodInsnNode) instructions[i];
            if (name.equals(call.name) && owner.equals(call.owner)) {
                assertTrue(position < 0, "duplicate " + owner + "." + name);
                position = i;
            }
        }
        assertTrue(position >= 0, "missing " + owner + "." + name);
        return position;
    }

    private static int calls(MethodNode method, String name) {
        int result = 0;
        for (AbstractInsnNode i : method.instructions.toArray()) {
            if (i instanceof MethodInsnNode && name.equals(((MethodInsnNode) i).name)) result++;
        }
        return result;
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode result = new ClassNode(ASM5);
        new ClassReader(bytes).accept(result, 0);
        return result;
    }

    private static byte[] bytes(ClassNode cls) {
        ClassWriter writer = new ClassWriter(0);
        cls.accept(writer);
        return writer.toByteArray();
    }

    private static byte[] from(String jar, String name) throws Exception {
        try (ZipFile zip = new ZipFile(jar);
             InputStream in = zip.getInputStream(zip.getEntry(name + ".class"))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) >= 0;) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    private static void rejects(Runnable action, String why) {
        try { action.run(); }
        catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Unexpectedly accepted: " + why);
    }

    private static void assertTrue(boolean test, String message) {
        if (!test) throw new AssertionError(message);
    }
}
