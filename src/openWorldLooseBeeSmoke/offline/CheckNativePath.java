package com.teamresourceful.resourcefulbees.smoke.openworldloosebee;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.zip.ZipFile;

/** Offline API/ABI assertions. Reads class bytes, never defines any game world or invokes a spawn method. */
public final class CheckNativePath {
    private static final String WORLD = "net/minecraft/world/World";
    private static final String SERVER_WORLD = WORLD + "Server";
    private static final String SPAWNER = WORLD + "EntitySpawner";
    private static final String SERVER = "net/minecraft/server/MinecraftServer";
    private static final String INTEGRATED = "net/minecraft/server/integrated/IntegratedServer";
    private static final String FML = "net/minecraftforge/fml/common/FMLCommonHandler";
    private static final String BUS = "net/minecraftforge/fml/common/eventhandler/EventBus";
    private static final String CHUNK = "net/minecraft/world/chunk/Chunk";
    private static final String PROVIDER = "net/minecraft/world/gen/ChunkProviderServer";
    private static final String LIVE = "func_77192_a";
    private static final String SPAWN = "func_72838_d";
    private static final String TICK = "func_72835_b";
    private static final String SERVER_TICK = "func_71217_p";
    private static final String ALL_WORLDS = "func_71190_q";

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Expected cached Forge 2859 SRG JAR");
        try (ZipFile jar = new ZipFile(args[0])) {
            checkApi(jar, false);
            checkApi(jar, true);
            checkSpawner(jar);
        }
        checkStacks();
        System.out.println("PASS: Forge dispatch/tick/UUID/loaded API, official FFD + release RB spawner edges, and SRG stack negatives");
    }

    private static void checkApi(ZipFile jar, boolean ffd) throws Exception {
        ClassNode server = image(jar, SERVER, ffd ? "transformMinecraftServer" : null);
        ClassNode world = image(jar, WORLD, ffd ? "transformWorld" : null);
        ClassNode serverWorld = image(jar, SERVER_WORLD, ffd ? "transformWorldServer" : null);
        ClassNode provider = read(bytes(jar, PROVIDER));
        ClassNode chunk = image(jar, CHUNK, ffd ? "transformChunk" : null);
        ClassNode fml = read(bytes(jar, FML));
        ordered(method(read(bytes(jar, INTEGRATED)), SERVER_TICK), SERVER + "." + SERVER_TICK);
        ordered(method(server, SERVER_TICK), SERVER + "." + ALL_WORLDS);
        ordered(method(server, ALL_WORLDS), FML + ".onPreWorldTick", SERVER_WORLD + "." + TICK,
                SERVER_WORLD + ".func_72939_s", FML + ".onPostWorldTick");
        ordered(method(serverWorld, TICK), SPAWNER + "." + LIVE, "net/minecraft/world/storage/WorldInfo.func_82572_b");
        if (ffd) {
            ClassNode gameplay = image(jar, SERVER_WORLD, "transformWorldServerGameplayOnly");
            ordered(method(gameplay, TICK), SPAWNER + "." + LIVE);
            ordered(method(gameplay, SPAWN), WORLD + "." + SPAWN);
        }
        ordered(method(serverWorld, SPAWN), SERVER_WORLD + ".func_184165_i", WORLD + "." + SPAWN);
        ordered(method(world, SPAWN), BUS + ".post", CHUNK + ".func_76612_a", WORLD + ".func_72923_a");
        ordered(method(serverWorld, "func_72923_a"), "java/util/Map.put");
        ordered(method(serverWorld, "func_72847_b"), "java/util/Map.remove");
        ordered(method(serverWorld, "func_175733_a"), "java/util/Map.get");
        for (String phase : new String[]{"START", "END"}) {
            MethodNode send = method(fml, "START".equals(phase) ? "onPreWorldTick" : "onPostWorldTick");
            field(send, Opcodes.GETSTATIC, "net/minecraftforge/fml/common/gameevent/TickEvent$Phase", phase);
            ordered(send, FML + ".bus", BUS + ".post");
        }
        field(method(fml, "<init>"), Opcodes.GETSTATIC, "net/minecraftforge/common/MinecraftForge", "EVENT_BUS");
        onlyCall(method(provider, "func_189548_a"), "it/unimi/dsi/fastutil/longs/Long2ObjectMap.values");
        field(method(provider, "func_186026_b"), Opcodes.PUTFIELD, CHUNK, "field_189550_d");
        field(method(chunk, "func_76605_m"), Opcodes.GETFIELD, CHUNK, "field_76651_r");
        String manager = "net/minecraft/server/management/PlayerChunkMap";
        String entry = manager + "Entry";
        ordered(method(read(bytes(jar, manager)), "func_72694_a"), manager + ".func_187301_b",
                entry + ".func_187275_d", entry + ".func_187274_e");
        require("net/minecraft/entity/passive/EntityAmbientCreature".equals(
                read(bytes(jar, "net/minecraft/entity/passive/EntityBat")).superName), "Expected vanilla ambient bat");
    }

    private static void checkSpawner(ZipFile jar) throws Exception {
        String dotted = SPAWNER.replace('/', '.');
        byte[] stock = bytes(jar, SPAWNER);
        byte[] ffdOnly = ffd("transformWorldEntitySpawner", stock);
        Class<?> rb = Class.forName("com.teamresourceful.resourcefulbees.core.LooseBeeSpawnerTransformer");
        Object transformer = rb.getConstructor().newInstance();
        Method transform = rb.getMethod("transform", String.class, String.class, byte[].class);
        byte[] ffdThenRb = (byte[]) transform.invoke(transformer, dotted, dotted, ffdOnly);
        byte[] rbOnly = (byte[]) transform.invoke(transformer, dotted, dotted, stock);
        byte[] rbThenFfd = ffd("transformWorldEntitySpawner", rbOnly);
        for (byte[] image : new byte[][]{stock, ffdOnly, ffdThenRb, rbThenFfd}) {
            ClassNode spawner = read(image);
            ordered(method(spawner, LIVE), SERVER_WORLD + "." + SPAWN);
            ordered(method(spawner, "func_77191_a"), WORLD + "." + SPAWN);
        }
    }

    private static ClassNode image(ZipFile jar, String name, String patch) throws Exception {
        byte[] stock = bytes(jar, name);
        return read(patch == null ? stock : ffd(patch, stock));
    }

    private static byte[] ffd(String method, byte[] bytes) throws Exception {
        Class<?> ffd = Class.forName("xy177.farmersfuturedelight.core.FFDHeightTransformer");
        Method patch = ffd.getDeclaredMethod(method, byte[].class);
        patch.setAccessible(true);
        return (byte[]) patch.invoke(null, (Object) bytes);
    }

    private static void checkStacks() {
        String[] tail = {BUS.replace('/', '.') + ".post", WORLD.replace('/', '.') + "." + SPAWN,
                SERVER_WORLD.replace('/', '.') + "." + SPAWN, SPAWNER.replace('/', '.') + "." + LIVE,
                SERVER_WORLD.replace('/', '.') + "." + TICK, SERVER.replace('/', '.') + "." + ALL_WORLDS,
                SERVER.replace('/', '.') + "." + SERVER_TICK, INTEGRATED.replace('/', '.') + "." + SERVER_TICK};
        require(NativeJoinPath.match(frames(tail)).equals(Arrays.asList(tail)), "Rejected native SRG stack");
        for (String different : new String[]{"func_77191_a", "findChunksForSpawning", "commandSpawn", "releaseFromNest"}) {
            String[] wrong = tail.clone();
            wrong[3] = SPAWNER.replace('/', '.') + "." + different;
            require(NativeJoinPath.match(frames(wrong)).isEmpty(), "Accepted indirect/wrong path: " + different);
        }
        String[] nested = new String[tail.length + 3];
        nested[0] = tail[0];
        nested[1] = tail[1];
        nested[2] = "other.EventListener.spawnAgain";
        System.arraycopy(tail, 0, nested, 3, tail.length);
        require(NativeJoinPath.match(frames(nested)).isEmpty(), "Accepted nested dispatch above a native spawn");
        require(NativeJoinPath.match(frames(Arrays.copyOf(tail, tail.length - 1))).isEmpty(), "Accepted truncated/dedicated path");
    }

    private static StackTraceElement[] frames(String[] names) {
        StackTraceElement[] frames = new StackTraceElement[names.length + 1];
        frames[0] = new StackTraceElement("observer.Subscriber", "join", null, -1);
        for (int i = 0; i < names.length; i++) {
            int dot = names[i].lastIndexOf('.');
            frames[i + 1] = new StackTraceElement(names[i].substring(0, dot), names[i].substring(dot + 1), null, -1);
        }
        return frames;
    }

    private static byte[] bytes(ZipFile jar, String name) throws Exception {
        try (InputStream in = jar.getInputStream(jar.getEntry(name + ".class")); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int read; (read = in.read(buffer)) != -1;) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return node;
    }

    private static MethodNode method(ClassNode node, String name) {
        MethodNode result = null;
        for (Object item : node.methods) {
            MethodNode m = (MethodNode) item;
            if (!name.equals(m.name)) continue;
            require(result == null, "Ambiguous method " + node.name + "." + name);
            result = m;
        }
        if (result == null) throw new AssertionError("No method " + node.name + "." + name);
        return result;
    }

    private static void ordered(MethodNode node, String... calls) {
        int index = 0;
        for (AbstractInsnNode step : node.instructions.toArray()) {
            if (step instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) step;
                if ((call.owner + "." + call.name).equals(calls[index]) && ++index == calls.length) return;
            }
        }
        throw new AssertionError("Missing ordered edge " + calls[index] + " in " + node.name);
    }

    private static void onlyCall(MethodNode node, String expected) {
        int count = 0;
        for (AbstractInsnNode insn : node.instructions.toArray()) {
            require(insn.getOpcode() != Opcodes.PUTFIELD && insn.getOpcode() != Opcodes.PUTSTATIC, "Lookup mutates fields");
            if (insn instanceof MethodInsnNode) {
                MethodInsnNode call = (MethodInsnNode) insn;
                require((call.owner + "." + call.name).equals(expected), "Unexpected lookup call " + call.name);
                ++count;
            }
        }
        require(count == 1, "Wrong lookup call count");
    }

    private static void field(MethodNode node, int opcode, String owner, String name) {
        for (AbstractInsnNode insn : node.instructions.toArray()) {
            if (insn.getOpcode() == opcode && insn instanceof FieldInsnNode) {
                FieldInsnNode field = (FieldInsnNode) insn;
                if (owner.equals(field.owner) && name.equals(field.name)) return;
            }
        }
        throw new AssertionError("No field " + owner + "." + name + " in " + node.name);
    }

    private static void require(boolean yes, String message) {
        if (!yes) throw new AssertionError(message);
    }
}
