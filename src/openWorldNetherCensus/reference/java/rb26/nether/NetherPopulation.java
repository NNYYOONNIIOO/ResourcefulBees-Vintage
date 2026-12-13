package rb26.nether;

import com.teamresourceful.resourcefulbees.common.blockentities.TieredBeehiveBlockEntity;
import com.teamresourceful.resourcefulbees.common.lib.records.HiveType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** The only path to provider requests. Called after durable freeze in the same unticked Nether. */
final class NetherPopulation {
    static void collect(ServerLevel level, NetherFence.Book book, NetherPlan plan, Map<String, Object> report) {
        NetherEntry.need(plan.targets.size() == NetherPlan.COUNT && report.containsKey("after_freeze")
                && report.containsKey("plan_sha256"), "Refusing population without a durably frozen complete draw");
        var cache = level.getChunkSource();
        Set<Block> nestBlocks = HiveType.values().stream().map(HiveType::tierOneNest).collect(Collectors.toUnmodifiableSet());
        NetherEntry.need(!nestBlocks.isEmpty() && nestBlocks.stream().allMatch(b -> BuiltInRegistries.BLOCK.getKey(b)
                .getNamespace().equals("resourcefulbees")), "Missing native RB tier-one nest catalog");
        Set<Long> targets = plan.targets.stream().map(ChunkPos::pack).collect(Collectors.toUnmodifiableSet());
        Set<Long> halo = plan.requests.stream().map(ChunkPos::pack).collect(Collectors.toUnmodifiableSet());
        var trace = NetherNestTrace.open(level, targets, nestBlocks);
        var completed = new HashMap<Long, ChunkAccess>();
        List<Map<String, Object>> requests = new ArrayList<>();
        report.put("requests", requests);
        NetherEntry.log("NATIVE_REQUESTS_BEGIN " + NetherEntry.runId() + " " + report.get("plan_sha256"));
        for (ChunkPos c : plan.requests) {
            ChunkStatus wanted = targets.contains(c.pack()) ? ChunkStatus.FULL : ChunkStatus.FEATURES;
            ChunkAccess got = cache.getChunk(c.x(), c.z(), wanted, true);
            if (got == null || !got.getPos().equals(c) || !got.getPersistedStatus().isOrAfter(wanted)) {
                throw new NetherEntry.Unavailable("incomplete_native_request", c + " -> " + wanted);
            }
            if (wanted == ChunkStatus.FULL && book.newFull.get(c.pack()) != got) {
                throw new NetherEntry.Unavailable("missing_fresh_full", c.toString());
            }
            completed.put(c.pack(), got);
            requests.add(Map.of("chunk", NetherPlan.coords(c), "requested", wanted.getName(),
                    "returned", got.getPersistedStatus().getName()));
            if (requests.size() % 64 == 0) NetherEntry.log("NATIVE_REQUESTS " + requests.size() + "/" + plan.requests.size());
        }
        report.put("native_dependencies", book.holderPositions.stream().filter(p -> !halo.contains(p)).map(ChunkPos::unpack)
                .sorted(NetherPlan.Z_X).map(NetherPlan::coords).toList());
        report.put("fresh_full_events", plan.targets.stream().filter(p -> book.newFull.containsKey(p.pack())).map(NetherPlan::coords).toList());
        var missingHolders = plan.requests.stream().filter(p -> !book.holderPositions.contains(p.pack())).map(NetherPlan::coords).toList();
        int covered = halo.size() - missingHolders.size();
        boolean regionWrite = trace.sawRegionWrite();
        report.put("population_witness", Map.of("covered_halo_holders", covered, "missing_halo_holders", missingHolders,
                "region_write_observed", regionWrite, "native_nest_feature", describeNestFeature(level)));
        var before = NetherEntry.snapshot(level, book);
        report.put("before_read", before);
        before.requireZeroClock("before_read");
        if (book.diskEvents.get() != 0 || book.nonfresh.get() != 0 || book.duplicateFull.get() != 0) {
            throw new NetherEntry.Unavailable("nonfresh_or_duplicate_chunk", book.counts().toString());
        }
        int providerEntries = before.events().get("provider_entries");
        if (providerEntries < requests.size() || !missingHolders.isEmpty() || !regionWrite) {
            throw new NetherEntry.Unavailable("unwitnessed_native_population", "provider_entries=" + providerEntries + "/" + requests.size()
                    + " halo_holders=" + covered + "/" + halo.size() + " region_write_observed=" + regionWrite);
        }

        // Use completed native chunk quart data with the same block-position zoom. Never query the ChunkSource here.
        var actualBiomes = level.getBiomeManager().withDifferentSource((qx, qy, qz) -> {
            var chunk = completed.get(ChunkPos.pack(qx >> 2, qz >> 2));
            if (chunk == null) throw new NetherEntry.Unavailable("census_read_outside_completed_halo", qx + "," + qy + "," + qz);
            return chunk.getNoiseBiome(qx, qy, qz);
        });
        List<Map<String, Object>> rows = new ArrayList<>(), origins = new ArrayList<>(), excluded = new ArrayList<>(), unknown = new ArrayList<>();
        for (ChunkPos c : plan.targets) {
            var chunk = (LevelChunk) completed.get(c.pack());
            List<Map<String, Object>> nests = new ArrayList<>();
            var sections = chunk.getSections();
            for (int i = 0; i < sections.length; ++i) {
                var section = sections[i];
                if (!section.maybeHas(s -> nestBlocks.contains(s.getBlock()))) continue;
                int baseY = chunk.getSectionYFromSectionIndex(i) << 4;
                for (int y = 0; y < 16; ++y) for (int z = 0; z < 16; ++z) for (int x = 0; x < 16; ++x) {
                    var state = section.getBlockState(x, y, z);
                    if (!nestBlocks.contains(state.getBlock())) continue;
                    var pos = new BlockPos((c.x() << 4) + x, baseY + y, (c.z() << 4) + z);
                    NetherEntry.need(pos.getY() >= 0 && pos.getY() < 256, "Census escaped native Nether build height");
                    var tile = chunk.getBlockEntities().get(pos);
                    var stamp = trace.find(pos);
                    String material = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    if (stamp == null || stamp.state() != state || stamp.entity() != tile
                            || !(tile instanceof TieredBeehiveBlockEntity hive) || hive.isRemoved()) {
                        unknown.add(Map.of("pos", coords(pos), "material", material));
                        continue;
                    }
                    if (stamp.origin() == NetherNestTrace.Origin.STRUCTURE) {
                        excluded.add(Map.of("pos", coords(pos), "material", material, "writer_chunk", NetherPlan.coords(stamp.center())));
                        continue;
                    }
                    List<String> occupants = hive.getBees().stream().map(b -> BuiltInRegistries.ENTITY_TYPE
                            .getKey(b.toOccupant().entityData().type()).toString()).toList();
                    if (occupants.size() > 2 || occupants.stream().anyMatch(id -> !id.startsWith("resourcefulbees:"))) {
                        throw new NetherEntry.Unavailable("unexpected_initial_occupants", pos + ": " + occupants);
                    }
                    String biome = actualBiomes.getBiome(pos).unwrapKey().orElseThrow().identifier().toString();
                    nests.add(Map.of("pos", coords(pos), "biome", biome, "material", material, "occupants", occupants));
                    origins.add(Map.of("pos", coords(pos), "feature_chunk", NetherPlan.coords(stamp.center())));
                }
            }
            rows.add(Map.of("chunk", NetherPlan.coords(c), "nests", nests));
        }
        var after = NetherEntry.snapshot(level, book);
        report.put("after_read", after);
        after.requireZeroClock("after_read");
        if (!before.equals(after)) throw new NetherEntry.Unavailable("new_activity_during_census_read", after.toString());
        report.put("native_write_trace", Map.of("observer_ran", regionWrite, "feature_writes", trace.writeCount(),
                "structure_writes", trace.structureWriteCount(), "origins", origins));
        report.put("excluded_structures", excluded);
        report.put("unattributed", unknown);
        if (!unknown.isEmpty()) throw new NetherEntry.Unavailable("unattributed_tier_one_nest", "Missing native provenance at " + unknown.size() + " positions");
        report.put("chunks", rows);
        report.put("status", "observed");
    }

    // Read live generation settings after the frozen requests. Binding and native placement are separate observations.
    private static Map<String, Object> describeNestFeature(ServerLevel level) {
        var generator = level.getChunkSource().getGenerator();
        var placement = level.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE)
                .get(ResourceKey.create(Registries.PLACED_FEATURE, Identifier.parse("resourcefulbees:nether_nests")));
        var bindings = new TreeMap<String, Boolean>();
        for (var biome : generator.getBiomeSource().possibleBiomes()) {
            bindings.put(biome.unwrapKey().orElseThrow().identifier().toString(), placement.isPresent()
                    && generator.getBiomeGenerationSettings(biome).hasFeature(placement.get().value()));
        }
        return Map.of("placed_registered", placement.isPresent(), "biome_bindings", bindings,
                "configured_id", placement.flatMap(p -> p.value().feature().unwrapKey()).map(key -> key.identifier().toString()).orElse(""));
    }

    static void close() { NetherNestTrace.close(); }
    private static int[] coords(BlockPos p) { return new int[] {p.getX(), p.getY(), p.getZ()}; }
    private NetherPopulation() {}
}
