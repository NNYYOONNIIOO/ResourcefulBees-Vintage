package rb26.r89survey;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.zip.ZipFile;

/** Does not load any engine class. Inspects pinned class bytes and exercises only engine-free gates. */
public final class EntryFixture {
    private static final String SERVER = "net/minecraft/server/MinecraftServer";
    private static final String MAP = "net/minecraft/server/level/ChunkMap";
    private static final String CACHE = "net/minecraft/server/level/ServerChunkCache";
    private static final String HOLDER = "net/minecraft/server/level/ChunkHolder";
    private static final String INIT_CHECK = "net/minecraft/world/level/storage/ServerLevelData.isInitialized()Z";
    private static final String SPAWN = "setInitialSpawn(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/storage/ServerLevelData;ZZLnet/minecraft/server/level/progress/LevelLoadListener;)V";
    private static final String SCHEDULE = "updateChunkScheduling(JIL" + HOLDER + ";I)L" + HOLDER + ";";
    private static final String TICK = "tick(Ljava/util/function/BooleanSupplier;Z)V";
    private static final String PACKAGE = "rb26/r89survey/";

    public static void main(String[] args) throws Exception {
        requestCases(Files.readAllBytes(Path.of(args[0])));
        fenceCases();
        try (var engine = new ZipFile(args[1]); var mod = new ZipFile(args[2])) {
            bytecode(engine, mod);
        }
        System.out.println("FIXTURE_ONLY: 1 valid request, 6 request rejections, 4 fence checks; pinned checkpoint/holder/shutdown bytecode checked");
    }

    private static void requestCases(byte[] design) {
        var raw = SurveyLane.canonical(Map.of("schema", "rb-r89-natural-survey/reference-request/v1", "design_sha256", SurveyLane.DESIGN_SHA,
                "lane", "s02-reference", "run_id", "00000000-0000-0000-0000-000000000089"));
        String sha = SurveyLane.sha256(raw);
        var request = ReferenceRequest.bind(raw, sha, design);
        check(request.lane().seed == -670865867138967629L && request.saveId().equals("rb-r89-00000000-0000-0000-0000-000000000089"),
                "Wrong frozen seed or derived save");
        rejects(() -> ReferenceRequest.bind(raw, "0".repeat(64), design));
        rejects(() -> ReferenceRequest.bind(raw, null, design));
        String text = new String(raw, java.nio.charset.StandardCharsets.US_ASCII);
        for (String bad : List.of(text.replace("s02-reference", "s02-forge"), text.replace("000089", "00008A"),
                text.replace("{", "{\"lane\":\"s02-reference\","), text.replace("{", "{\"world_seed\":\"0\","))) {
            byte[] input = bad.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            rejects(() -> ReferenceRequest.bind(input, SurveyLane.sha256(input), design));
        }
    }

    private static void fenceCases() throws InterruptedException {
        PreInitFence.deny("inert_without_request");
        rejects(PreInitFence::check);
        PreInitFence.arm();
        PreInitFence.check();
        rejects(PreInitFence::arm);
        var denied = new java.util.concurrent.atomic.AtomicBoolean();
        var worker = new Thread(() -> {
            try { PreInitFence.deny("synthetic_worker"); }
            catch (IllegalStateException expected) { denied.set(true); }
        });
        worker.start();
        worker.join();
        check(denied.get(), "Worker holder attempt returned normally");
        rejects(PreInitFence::check); // Worker swallowed the exception, but the lane still fails.
    }

    private static void bytecode(ZipFile engine, ZipFile mod) throws IOException {
        var server = read(engine, SERVER);
        var create = method(server, "createLevels()V");
        var calls = calls(create);
        int event = locate(calls, c -> c.owner.equals("net/neoforged/bus/api/IEventBus") && c.name.equals("post"));
        int hook = locate(calls, c -> (c.owner + "." + c.name + c.desc).equals(INIT_CHECK));
        int spawn = locate(calls, c -> c.owner.equals(SERVER) && (c.name + c.desc).equals(SPAWN));
        int initialized = locate(calls, c -> c.name.equals("setInitialized"));
        check(event > 0 && event < hook && hook < spawn && spawn < initialized, "Vanilla pre-init order changed");
        int anchor = create.instructions.indexOf(calls.get(hook));
        check(create.tryCatchBlocks.stream().noneMatch(t -> create.instructions.indexOf(t.start) <= anchor
                && anchor < create.instructions.indexOf(t.end)), "Capture failure would be swallowed by vanilla initialization");
        long loadEvents = Arrays.stream(create.instructions.toArray()).filter(i -> i instanceof TypeInsnNode t
                && t.getOpcode() == org.objectweb.asm.Opcodes.NEW && t.desc.equals("net/neoforged/neoforge/event/level/LevelEvent$Load")).count();
        check(loadEvents == 2 && calls.get(event - 1).owner.equals("net/neoforged/neoforge/event/level/LevelEvent$Load"), "The first event is not native Load");
        method(server, SPAWN);
        check(server.methods.stream().filter(m -> m.name.startsWith("lambda$spin$")).flatMap(m -> calls(m).stream())
                .anyMatch(c -> c.owner.equals(SERVER) && c.name.equals("runServer") && c.getOpcode() == org.objectweb.asm.Opcodes.INVOKEVIRTUAL),
                "spin no longer dispatches to the scoped override");

        var chunkMap = read(engine, MAP);
        check(chunkMap.methods.stream().filter(m -> calls(m).stream().anyMatch(c -> c.owner.equals(HOLDER) && c.name.equals("<init>")))
                .map(m -> m.name + m.desc).toList().equals(List.of(SCHEDULE)), "Unexpected ChunkMap holder allocation path");
        method(read(engine, CACHE), TICK);
        injection(mod, "OverworldCheckpoint", "r89$beforeInitialSpawn", "createLevels()V", "INVOKE",
                "Lnet/minecraft/world/level/storage/ServerLevelData;isInitialized()Z");
        injection(mod, "OverworldCheckpoint", "r89$blockInitialSpawn", SPAWN, "HEAD", null);
        injection(mod, "NoChunkScheduling", "r89$blockScheduling", SCHEDULE, "HEAD", null);
        injection(mod, "NoChunkTicks", "r89$blockTick", TICK, "HEAD", null);

        var probe = read(mod, PACKAGE + "ReferenceEntry$ProbeServer");
        var driver = calls(method(probe, "runServer()V"));
        int about = locate(driver, c -> c.name.equals("handleServerAboutToStart"));
        int createOnce = locate(driver, c -> c.name.equals("createLevels"));
        int stop = locate(driver, c -> c.name.equals("stopServer"));
        check(about >= 0 && about < createOnce && createOnce < stop
                && locate(driver, c -> List.of("runServer", "initServer", "loadLevel", "prepareLevels").contains(c.name)) < 0,
                "Driver calls vanilla initialization or misses shutdown");
        var client = read(mod, PACKAGE + "ReferenceEntry");
        check(client.methods.stream().flatMap(m -> calls(m).stream()).noneMatch(c -> List.of("createFreshLevel", "doWorldLoad", "exit", "halt").contains(c.name)),
                "Diagnostic uses ordinary world entry or hard process exit");
    }

    private static void injection(ZipFile mod, String mixin, String name, String method, String kind, String target) throws IOException {
        var node = read(mod, PACKAGE + "mixin/" + mixin);
        check(node.interfaces.contains(PACKAGE + "PreInitFence$Installed"), "Missing runtime mixin marker");
        var handler = node.methods.stream().filter(m -> m.name.equals(name)).findFirst().orElseThrow();
        var annotation = handler.visibleAnnotations.stream().filter(a -> a.desc.endsWith("/Inject;")).findFirst().orElseThrow();
        check(List.of(method).equals(value(annotation, "method")) && Integer.valueOf(1).equals(value(annotation, "require"))
                && Integer.valueOf(1).equals(value(annotation, "allow")), "Mixin is not fail-closed: " + name);
        var at = (AnnotationNode) ((List<?>) value(annotation, "at")).getFirst();
        check(kind.equals(value(at, "value")) && java.util.Objects.equals(target, value(at, "target")), "Mixin selector changed: " + name);
        if (target != null) check(Boolean.TRUE.equals(value(annotation, "cancellable")) && Integer.valueOf(0).equals(value(at, "ordinal")),
                "Checkpoint must cut createLevels at the first native branch");
        var handlerCalls = calls(handler);
        if (target != null) {
            int capture = locate(handlerCalls, c -> c.owner.equals(PACKAGE + "ReferenceEntry") && c.name.equals("atCheckpoint"));
            int cancel = locate(handlerCalls, c -> c.name.equals("cancel"));
            check(capture >= 0 && capture < cancel, "Checkpoint handler stopped gating the exact scoped cut");
        } else {
            check(locate(handlerCalls, c -> c.owner.equals(PACKAGE + "PreInitFence") && c.name.equals("deny")) >= 0,
                    "Forbidden path is not guarded");
        }
    }

    private static Object value(AnnotationNode annotation, String key) {
        for (int i = 0; i < annotation.values.size(); i += 2) if (key.equals(annotation.values.get(i))) return annotation.values.get(i + 1);
        return null;
    }

    private static ClassNode read(ZipFile jar, String name) throws IOException {
        try (var in = jar.getInputStream(jar.getEntry(name + ".class"))) {
            var node = new ClassNode();
            new ClassReader(in).accept(node, 0);
            return node;
        }
    }

    private static MethodNode method(ClassNode owner, String signature) {
        return owner.methods.stream().filter(m -> (m.name + m.desc).equals(signature)).findFirst().orElseThrow();
    }

    private static List<MethodInsnNode> calls(MethodNode method) {
        return Arrays.stream(method.instructions.toArray()).filter(i -> i instanceof MethodInsnNode).map(i -> (MethodInsnNode) i).toList();
    }

    private static int locate(List<MethodInsnNode> calls, Predicate<MethodInsnNode> predicate) {
        for (int i = 0; i < calls.size(); i++) if (predicate.test(calls.get(i))) return i;
        return -1;
    }

    private static void rejects(Runnable test) {
        try { test.run(); } catch (IllegalStateException expected) { return; }
        throw new AssertionError("Expected rejection");
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
