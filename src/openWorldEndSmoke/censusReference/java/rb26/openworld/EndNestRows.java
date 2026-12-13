package rb26.openworld;

import com.teamresourceful.resourcefulbees.common.blockentities.TieredBeehiveBlockEntity;
import com.teamresourceful.resourcefulbees.common.lib.records.HiveType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Read completed chunks with the shared Plains census observer active. */
public final class EndNestRows implements AutoCloseable {
    private final Set<Block> nestBlocks = HiveType.values().stream().map(HiveType::tierOneNest).collect(Collectors.toUnmodifiableSet());
    private final NativeNestTrace trace;

    public EndNestRows(ServerLevel end, List<ChunkPos> targets) {
        require(!nestBlocks.isEmpty() && nestBlocks.stream().allMatch(block -> BuiltInRegistries.BLOCK.getKey(block)
                .getNamespace().equals("resourcefulbees")), "Expected live RB tier-one nest registry entries");
        trace = NativeNestTrace.open(end, targets.stream().map(ChunkPos::pack).collect(Collectors.toUnmodifiableSet()), nestBlocks);
    }

    public void read(ServerLevel end, List<ChunkPos> targets, Map<ChunkPos, ChunkAccess> completed, Map<String, Object> report) {
        require(trace.sawRegionWrite(), "Passive WorldGenRegion observer never ran");
        var biomes = end.getBiomeManager().withDifferentSource((qx, qy, qz) -> {
            ChunkAccess chunk = completed.get(new ChunkPos(qx >> 2, qz >> 2));
            require(chunk != null, "Biome read would escape completed halo");
            return chunk.getNoiseBiome(qx, qy, qz);
        });
        List<Map<String, Object>> rows = new ArrayList<>(), excluded = new ArrayList<>(), unknown = new ArrayList<>();
        for (ChunkPos cell : targets) {
            var chunk = (LevelChunk) completed.get(cell);
            List<Map<String, Object>> nests = new ArrayList<>();
            var sections = chunk.getSections();
            for (int index = 0; index < sections.length; index++) {
                var section = sections[index];
                if (!section.maybeHas(state -> nestBlocks.contains(state.getBlock()))) continue;
                int baseY = chunk.getSectionYFromSectionIndex(index) << 4;
                for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                    var state = section.getBlockState(x, y, z);
                    if (!nestBlocks.contains(state.getBlock())) continue;
                    var pos = new BlockPos(cell.x() * 16 + x, baseY + y, cell.z() * 16 + z);
                    int[] xyz = {pos.getX(), pos.getY(), pos.getZ()};
                    String material = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    var entity = chunk.getBlockEntities().get(pos);
                    var stamp = trace.find(pos);
                    if (stamp == null || stamp.state() != state || stamp.entity() != entity
                            || !(entity instanceof TieredBeehiveBlockEntity hive) || hive.isRemoved()) {
                        unknown.add(Map.of("pos", xyz, "material", material));
                        continue;
                    }
                    if (stamp.origin() == NativeNestTrace.Origin.STRUCTURE) {
                        excluded.add(Map.of("pos", xyz, "material", material, "writer_chunk", coords(stamp.center())));
                        continue;
                    }
                    List<String> occupants = hive.getBees().stream().map(bee -> BuiltInRegistries.ENTITY_TYPE
                            .getKey(bee.toOccupant().entityData().type()).toString()).toList();
                    require(occupants.size() <= 2 && occupants.stream().allMatch(id -> id.startsWith("resourcefulbees:")),
                            "Unexpected initial occupants at " + pos + ": " + occupants);
                    String biome = biomes.getBiome(pos).unwrapKey().orElseThrow().identifier().toString();
                    nests.add(Map.of("pos", xyz, "biome", biome, "material", material, "occupants", occupants,
                            "feature_chunk", coords(stamp.center())));
                }
            }
            rows.add(Map.of("chunk", coords(cell), "count", nests.size(), "nests", nests));
        }
        report.put("chunks", rows);
        report.put("excluded_structures", excluded);
        report.put("unattributed", unknown);
        report.put("native_feature_writes", trace.writeCount());
        report.put("native_structure_writes", trace.structureWriteCount());
    }

    @Override
    public void close() { NativeNestTrace.close(); }

    private static int[] coords(ChunkPos cell) { return new int[]{cell.x(), cell.z()}; }
    private static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
}
