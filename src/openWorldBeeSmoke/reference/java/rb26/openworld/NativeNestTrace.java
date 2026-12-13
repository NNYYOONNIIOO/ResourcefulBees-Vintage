package rb26.openworld;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/** Diagnostic only: native return values, call stack, and the same block-entity identity at census. */
public final class NativeNestTrace {
    private static final String FEATURE = "com.teamresourceful.resourcefulbees.common.world.gen.BeeNestFeature";
    private static final String STEPS = "net.minecraft.world.level.chunk.status.ChunkStatusTasks";
    private static final String START = "net.minecraft.world.level.levelgen.structure.StructureStart";
    private static final String TEMPLATE = "net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate";
    private static final StackWalker STACK = StackWalker.getInstance();
    private static volatile NativeNestTrace current;
    private final ServerLevel level;
    private final Set<Long> targets;
    private final Set<Block> nestBlocks;
    private final ConcurrentHashMap<Long, Stamp> writes = new ConcurrentHashMap<>();
    private final LongAdder nativeWrites = new LongAdder(), structureWrites = new LongAdder();
    private volatile boolean sawRegionWrite;

    enum Origin { FEATURE, STRUCTURE }
    record Stamp(Origin origin, BlockState state, ChunkPos center, BlockEntity entity) {}

    private NativeNestTrace(ServerLevel level, Set<Long> targets, Set<Block> nestBlocks) {
        this.level = level;
        this.targets = targets;
        this.nestBlocks = nestBlocks;
    }

    static NativeNestTrace open(ServerLevel level, Set<Long> targets, Set<Block> nestBlocks) {
        if (current != null) throw new IllegalStateException("Nest observation already active");
        return current = new NativeNestTrace(level, targets, nestBlocks);
    }

    static void close() { current = null; }
    Stamp find(BlockPos pos) { return writes.get(pos.asLong()); }
    long writeCount() { return nativeWrites.sum(); }
    long structureWriteCount() { return structureWrites.sum(); }
    boolean sawRegionWrite() { return sawRegionWrite; }

    public static void afterWrite(WorldGenRegion region, BlockPos pos, BlockState state) {
        NativeNestTrace trace = current;
        if (trace == null || trace.level != region.getLevel()) return;
        if (!trace.sawRegionWrite) trace.sawRegionWrite = true;
        if (!trace.targets.contains(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4))) return;
        Origin origin = trace.nestBlocks.contains(state.getBlock()) ? origin("place") : null;
        if (origin != null) {
            trace.writes.put(pos.asLong(), new Stamp(origin, state, region.getCenter(), null));
            (origin == Origin.FEATURE ? trace.nativeWrites : trace.structureWrites).increment();
        } else if (!trace.writes.isEmpty()) {
            // Includes replacement by a structure or later write of the same block type.
            trace.writes.remove(pos.asLong());
        }
    }

    public static void afterEntityRead(WorldGenRegion region, BlockPos pos, BlockEntity existing) {
        NativeNestTrace trace = current;
        if (trace == null || existing == null || trace.level != region.getLevel()) return;
        long key = pos.asLong();
        Stamp stamp = trace.writes.get(key);
        if (stamp != null && stamp.entity() == null && stamp.center().equals(region.getCenter()) && origin("setNestBees") == stamp.origin()) {
            trace.writes.replace(key, stamp, new Stamp(stamp.origin(), stamp.state(), stamp.center(), existing));
        }
    }

    private static Origin origin(String featureMethod) {
        return STACK.walk(stream -> {
            var frames = stream.toList();
            if (frames.stream().noneMatch(frame -> frame.getClassName().equals(STEPS)
                    && frame.getMethodName().equals("generateFeatures"))) return null;
            if (frames.stream().anyMatch(frame -> frame.getClassName().equals(START) && frame.getMethodName().equals("placeInChunk"))) {
                // A direct template write, not a neighboring template shape update or a feature invoked by a piece.
                return frames.stream().filter(frame -> frame.getClassName().equals(TEMPLATE)).findFirst()
                        .filter(frame -> frame.getMethodName().equals("placeInWorld")).map(frame -> Origin.STRUCTURE).orElse(null);
            }
            return frames.stream().filter(frame -> frame.getClassName().equals(FEATURE)).findFirst()
                    .filter(frame -> frame.getMethodName().equals(featureMethod)).map(frame -> Origin.FEATURE).orElse(null);
        });
    }
}
