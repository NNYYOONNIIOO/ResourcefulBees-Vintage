package rb26.openworldloose;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** Only reads class files, and reproduces a JDK stream call for the root object. No Minecraft startup. */
public final class CheckNative {
    private static final int API = Opcodes.ASM9;
    private static final String PREFIX = "net/minecraft/";
    private static final String SERVER = PREFIX + "server/MinecraftServer";
    private static final String LEVEL = PREFIX + "server/level/ServerLevel";
    private static final String CACHE = PREFIX + "server/level/ServerChunkCache";
    private static final String MAP = PREFIX + "server/level/ChunkMap";
    private static final String SPAWN = PREFIX + "world/level/NaturalSpawner";
    private static final String SECTIONS = PREFIX + "world/level/entity/PersistentEntitySectionManager";
    private static final String ACCESSOR = PREFIX + "world/level/ServerLevelAccessor";
    private static final String HOOKS = "net/neoforged/neoforge/event/EventHooks";

    public static void main(String[] args) throws Exception {
        try (var game = new JarFile(args[0]); var bus = new JarFile(args[1]); var observer = new JarFile(args[2])) {
            edge(game, PREFIX + "client/server/IntegratedServer", "tickServer", SERVER, "tickServer");
            edge(game, SERVER, "tickServer", SERVER, "tickChildren");
            ordered(game, SERVER, "tickChildren", HOOKS + ".fireLevelTickPre", LEVEL + ".tick", HOOKS + ".fireLevelTickPost");
            ordered(game, LEVEL, "tick", LEVEL + ".tickTime", CACHE + ".tick", SECTIONS + ".tick");
            edge(game, CACHE, "tick", CACHE, "tickChunks");
            edge(game, CACHE, "tickChunks", CACHE, "tickChunks");
            edge(game, CACHE, "tickChunks", CACHE, "tickSpawningChunk");
            edge(game, CACHE, "tickSpawningChunk", SPAWN, "spawnForChunk");
            edge(game, SPAWN, "spawnForChunk", SPAWN, "spawnCategoryForChunk");
            edge(game, SPAWN, "spawnCategoryForChunk", SPAWN, "spawnCategoryForPosition");
            edge(game, SPAWN, "spawnCategoryForPosition", LEVEL, "addFreshEntityWithPassengers");
            edge(game, SPAWN, "spawnMobsForChunkGeneration", ACCESSOR, "addFreshEntityWithPassengers");
            ordered(game, ACCESSOR, "addFreshEntityWithPassengers", PREFIX + "world/entity/Entity.getSelfAndPassengers", "java/util/stream/Stream.forEach");
            ordered(game, PREFIX + "world/entity/Entity", "getSelfAndPassengers", "java/util/stream/Stream.of", "java/util/stream/Stream.concat");
            edge(game, LEVEL, "addFreshEntity", LEVEL, "addEntity");
            ordered(game, LEVEL, "addEntity", SECTIONS + ".addNewEntity", PREFIX + "world/entity/Entity.onAddedToLevel");
            edge(game, SECTIONS, "addNewEntity", SECTIONS, "addEntity");
            ordered(game, SECTIONS, "addEntity", "net/neoforged/bus/api/IEventBus.post",
                    "net/neoforged/neoforge/event/entity/EntityJoinLevelEvent.isCanceled", SECTIONS + ".addEntityWithoutEvent");
            ordered(game, SECTIONS, "addEntityWithoutEvent", SECTIONS + ".addEntityUuid",
                    PREFIX + "world/level/entity/EntitySection.add", SECTIONS + ".startTracking");
            edge(game, SECTIONS, "startTracking", PREFIX + "world/level/entity/EntityLookup", "add");
            edge(game, MAP, "isChunkTracked", PREFIX + "server/network/PlayerChunkSender", "isPending");
            pureLookup(game, MAP, "getVisibleChunkIfPresent", "it/unimi/dsi/fastutil/longs/Long2ObjectLinkedOpenHashMap.get");
            pureLookup(game, PREFIX + "server/level/GenerationChunkHolder", "getChunkIfPresent",
                    PREFIX + "server/level/GenerationChunkHolder.isStatusDisallowed", PREFIX + "server/level/GenerationChunkHolder.getChunkIfPresentUnchecked");
            edge(game, PREFIX + "server/level/GenerationChunkHolder", "getChunkIfPresentUnchecked", "java/util/concurrent/CompletableFuture", "getNow");
            check(!calls(bus, "net/neoforged/bus/EventBus", "post").isEmpty(), "wrong NeoForge event bus");
            inspectObserver(observer);
        }
        streamShape();
        matcher();
        System.out.println("PASS: fixed 26.3 native stack, join/POST order, loaded-only calls and Java 25 root stream");
        System.out.println("CANONICAL_STACK " + String.join(" ", NativeJoinPath.PATH));
    }

    private static void inspectObserver(JarFile jar) throws Exception {
        boolean join = false, post = false, biome = false;
        int classes = 0;
        for (var entry : jar.stream().toList()) {
            if (entry.isDirectory() || entry.getName().equals("META-INF/neoforge.mods.toml")
                    || entry.getName().equals("META-INF/MANIFEST.MF")) continue;
            check(entry.getName().startsWith("rb26/openworldloose/") && entry.getName().endsWith(".class"),
                    "Non-observer jar payload: " + entry.getName());
            String cls = entry.getName().replace(".class", "");
            ++classes;
            for (var path : calls(jar, cls, null)) for (String target : path) {
                if (target.equals(SECTIONS + ".addNewEntity") || target.equals(LEVEL + ".addFreshEntity"))
                    throw new AssertionError("Observer may not add entities");
                if (!target.startsWith(PREFIX) && !target.startsWith("net/neoforged/")) continue;
                String name = target.substring(target.lastIndexOf('.') + 1);
                check(!name.matches("(set.*|spawn.*|addFresh.*|schedule.*|tick|tickChildren|tickServer|tickTime|tickChunks|move.*|teleport.*|load|loadChunk.*|getChunkNow|getChunk|getChunkFuture.*|getUncachedNoiseBiome)"),
                        "Observer called a mutation or provider path: " + target);
                if (name.equals("getBiome")) check(target.equals(PREFIX + "world/level/biome/BiomeManager.getBiome"), "Wrong biome path");
                join |= target.equals("net/neoforged/neoforge/event/entity/EntityJoinLevelEvent.loadedFromDisk");
                post |= target.equals(PREFIX + "world/entity/Entity.isAddedToLevel");
                biome |= target.equals(MAP + ".getVisibleChunkIfPresent");
            }
        }
        check(classes >= 4 && join && post && biome && jar.getJarEntry("META-INF/neoforge.mods.toml") != null, "Missing observer ABI");
    }

    private static void streamShape() {
        // The actual Java 25 stream library visits the physical root before the empty passenger portion.
        Consumer<Object> visitor = value -> {
            var frames = StackWalker.getInstance().walk(stream -> stream
                    .map(f -> f.getClassName() + "." + f.getMethodName()).toList());
            int first = frames.indexOf(NativeJoinPath.STREAM.getFirst());
            check(first > 0 && frames.subList(first, first + NativeJoinPath.STREAM.size()).equals(NativeJoinPath.STREAM),
                    "JDK root forEach frames: " + frames);
        };
        Stream.concat(Stream.of(new Object()), Stream.empty()).forEach(visitor);
    }

    private static void matcher() {
        var direct = new ArrayList<>(NativeJoinPath.PATH);
        direct.addFirst(direct.getFirst()); // EventBus inner and delegating overload frames can coexist.
        direct.addFirst("listener.capture");
        direct.add("server.outer");
        check(NativeJoinPath.PATH.equals(NativeJoinPath.match(direct)), "direct path rejected");
        mutate("spawnCategoryForPosition", "spawnMobsForChunkGeneration");
        mutate("tickSpawningChunk", "manuallySpawn");
        mutate("addNewEntity", "addLegacyChunkEntities");
        mutate("IntegratedServer.tickServer", "DedicatedServer.tickServer");
        mutate("$Head.forEach", "$Head.fake");
        direct.addFirst("mod.listenerSpawnsAgain");
        direct.addFirst(NativeJoinPath.PATH.getFirst());
        check(NativeJoinPath.match(direct).isEmpty(), "nested join was attributed to outer spawner");
    }

    private static void mutate(String from, String to) {
        var frames = NativeJoinPath.PATH.stream().map(frame -> frame.replace(from, to)).toList();
        check(!frames.equals(NativeJoinPath.PATH) && NativeJoinPath.match(frames).isEmpty(), "Accepted altered route: " + from);
    }

    private static List<List<String>> calls(JarFile jar, String type, String method) throws Exception {
        var entry = jar.getJarEntry(type + ".class");
        check(entry != null, "Missing class " + type);
        var found = new ArrayList<List<String>>();
        try (InputStream bytes = jar.getInputStream(entry)) {
            new ClassReader(bytes).accept(new ClassVisitor(API) {
                @Override public MethodVisitor visitMethod(int flags, String name, String descriptor, String signature, String[] exceptions) {
                    if (method != null && !method.equals(name)) return null;
                    var trace = new ArrayList<String>();
                    found.add(trace);
                    return new MethodVisitor(API) {
                        @Override public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean interfaze) {
                            trace.add(owner + "." + name);
                        }
                    };
                }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        return found;
    }

    private static void edge(JarFile jar, String cls, String method, String owner, String target) throws Exception {
        ordered(jar, cls, method, owner + "." + target);
    }

    private static void ordered(JarFile jar, String cls, String method, String... sequence) throws Exception {
        for (var path : calls(jar, cls, method)) {
            int i = 0;
            for (String call : path) if (i < sequence.length && call.equals(sequence[i])) ++i;
            if (i == sequence.length) return;
        }
        throw new AssertionError("Missing ordered calls in " + cls + "." + method + ": " + List.of(sequence));
    }

    private static void pureLookup(JarFile jar, String cls, String method, String... sequence) throws Exception {
        check(calls(jar, cls, method).equals(List.of(List.of(sequence))), "Lookup bytecode drift: " + cls + "." + method);
    }

    private static void check(boolean ok, String detail) { if (!ok) throw new AssertionError(detail); }
}
