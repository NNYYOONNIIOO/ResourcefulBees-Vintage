package rb26.nether;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

final class NetherPlan {
    static final String SOURCE = "native_block_xyz_zoom_of_live_nether_uncached_resolver";
    private static final int LOW = -48, HIGH = 47, MIN = 36, HALO = 1;
    static final int COUNT = 128, QUERIES = 442_368;
    private static final long DRAW = 0x52424652414d45L;
    private static final int[] OFFSETS = {2, 6, 10, 14}, HEIGHTS = {32, 64, 96};
    static final Comparator<ChunkPos> Z_X = Comparator.comparingInt(ChunkPos::z).thenComparingInt(ChunkPos::x);
    private static final List<String> PALETTE = List.of(Biomes.NETHER_WASTES, Biomes.SOUL_SAND_VALLEY,
            Biomes.CRIMSON_FOREST, Biomes.WARPED_FOREST, Biomes.BASALT_DELTAS).stream().map(k -> k.identifier().toString()).toList();

    final List<ChunkPos> frame = new ArrayList<>();
    final List<ChunkPos> targets, requests;
    final List<Map<String, Object>> raw = new ArrayList<>();
    private final int queries;

    NetherPlan(BiomeManager scout, boolean draw) {
        int count = 0;
        for (int z = LOW; z <= HIGH; ++z) for (int x = LOW; x <= HIGH; ++x) {
            int[][] layers = new int[HEIGHTS.length][16];
            int[] masks = new int[HEIGHTS.length];
            int wastes = 0;
            for (int i = 0; i < HEIGHTS.length; ++i) {
                int bit = 0;
                for (int dz : OFFSETS) for (int dx : OFFSETS) {
                    var biome = scout.getBiome((x << 4) + dx, HEIGHTS[i], (z << 4) + dz);
                    int value = PALETTE.indexOf(biome.unwrapKey().orElseThrow().identifier().toString());
                    NetherEntry.need(value >= 0, "Unexpected native Nether biome " + biome);
                    layers[i][bit] = value;
                    if (value == 0) masks[i] |= 1 << bit;
                    ++bit;
                    ++count;
                }
                wastes += Integer.bitCount(masks[i]);
            }
            ChunkPos cell = new ChunkPos(x, z);
            raw.add(Map.of("chunk", coords(cell), "layers", layers, "wastes_masks", masks));
            if (wastes >= MIN) frame.add(cell);
        }
        queries = count;
        NetherEntry.need(queries == QUERIES, "Incomplete XYZ scout");
        if (draw && frame.size() >= COUNT) {
            Map<ChunkPos, String> ranks = new HashMap<>();
            for (ChunkPos c : frame) ranks.put(c, NetherEntry.sha(("rb-world-distribution/v1/census/" + DRAW + "/" + c.x() + "/" + c.z())
                    .getBytes(StandardCharsets.US_ASCII)));
            targets = frame.stream().sorted(Comparator.comparing((ChunkPos p) -> ranks.get(p))
                    .thenComparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).limit(COUNT).toList();
        } else {
            targets = List.of();
        }
        var halo = new TreeSet<>(Z_X);
        for (ChunkPos c : targets) for (int dz = -HALO; dz <= HALO; ++dz) for (int dx = -HALO; dx <= HALO; ++dx) {
            halo.add(new ChunkPos(c.x() + dx, c.z() + dz));
        }
        requests = List.copyOf(halo);
        NetherEntry.need(requests.size() <= 1152, "halo request bound");
    }

    Map<String, Object> json(String mode, NetherEntry.Protocol input) {
        return Map.ofEntries(Map.entry("schema", "rb26-nether-wastes/plan-v1"), Map.entry("run_id", NetherEntry.runId()),
                Map.entry("world_seed", input.seed()), Map.entry("protocol_sha256", input.digest()),
                Map.entry("mode", mode), Map.entry("scout_source", SOURCE), Map.entry("xyz_queries", queries),
                Map.entry("palette", PALETTE), Map.entry("rows", raw), Map.entry("frame", frame.stream().map(NetherPlan::coords).toList()),
                Map.entry("draw_seed", DRAW), Map.entry("draw_count", COUNT),
                Map.entry("selected", targets.stream().map(NetherPlan::coords).toList()),
                Map.entry("provider_requests", requests.stream().map(NetherPlan::coords).toList()));
    }

    static int[] coords(ChunkPos c) { return new int[] {c.x(), c.z()}; }
}
