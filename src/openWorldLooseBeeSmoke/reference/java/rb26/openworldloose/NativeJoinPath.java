package rb26.openworldloose;

import java.util.ArrayList;
import java.util.List;

/** Pinned source-rebuild-26.3 only. No search for a spawner name in the outer stack. */
final class NativeJoinPath {
    private static final String BUS = "net.neoforged.bus.EventBus.post";
    private static final String SECTION = "net.minecraft.world.level.entity.PersistentEntitySectionManager.";
    private static final String LEVEL = "net.minecraft.server.level.ServerLevel.";
    private static final String CACHE = "net.minecraft.server.level.ServerChunkCache.";
    private static final String SPAWNER = "net.minecraft.world.level.NaturalSpawner.";
    private static final String SERVER = "net.minecraft.server.MinecraftServer.";
    private static final StackWalker WALKER = StackWalker.getInstance();

    static final List<String> INSERT = List.of(SECTION + "addEntity", SECTION + "addNewEntity",
            LEVEL + "addEntity", LEVEL + "addFreshEntity");
    // ServerLevelAccessor consumes Entity.getSelfAndPassengers() as a sequential JDK concat stream.
    static final List<String> STREAM = List.of("java.util.stream.Streams$StreamBuilderImpl.forEachRemaining",
            "java.util.stream.Streams$ConcatSpliterator.forEachRemaining", "java.util.stream.ReferencePipeline$Head.forEach");
    static final List<String> TICK = List.of("net.minecraft.world.level.ServerLevelAccessor.addFreshEntityWithPassengers",
            SPAWNER + "spawnCategoryForPosition", SPAWNER + "spawnCategoryForChunk", SPAWNER + "spawnForChunk",
            CACHE + "tickSpawningChunk", CACHE + "tickChunks", CACHE + "tickChunks", CACHE + "tick",
            LEVEL + "tick", SERVER + "tickChildren", SERVER + "tickServer",
            "net.minecraft.client.server.IntegratedServer.tickServer");
    static final List<String> PATH;
    static {
        var frames = new ArrayList<String>();
        frames.add(BUS);
        frames.addAll(INSERT);
        frames.addAll(STREAM);
        frames.addAll(TICK);
        PATH = List.copyOf(frames);
    }

    private NativeJoinPath() {}

    static List<String> capture() {
        return WALKER.walk(frames -> match(frames.limit(96)
                .map(frame -> frame.getClassName() + "." + frame.getMethodName()).toList()));
    }

    static List<String> match(List<String> frames) {
        int bus = frames.indexOf(BUS);
        if (bus < 0) return List.of();
        // The one-argument overload delegates within EventBus; no other intermediary is allowed.
        while (bus + 1 < frames.size() && frames.get(bus + 1).equals(BUS)) ++bus;
        if (frames.size() - bus < PATH.size()) return List.of();
        var observed = frames.subList(bus, bus + PATH.size());
        return observed.equals(PATH) ? List.copyOf(observed) : List.of();
    }
}
