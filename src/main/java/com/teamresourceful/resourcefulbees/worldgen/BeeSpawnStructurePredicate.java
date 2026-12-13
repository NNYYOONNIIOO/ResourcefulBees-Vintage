package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonElement;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.ChunkGeneratorFlat;
import net.minecraft.world.gen.ChunkGeneratorHell;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraft.world.gen.structure.MapGenStructureData;
import net.minecraft.world.storage.MapStorage;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.common.world.ChunkGeneratorExtended;
import xy177.farmersfuturedelight.common.world.ChunkGeneratorModern;
import xy177.farmersfuturedelight.common.world.nether.ChunkGeneratorNether;

import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.regex.Pattern;

/** Read-only, piece-level projection of the 26.3 structure holder set onto proven native generators. */
public final class BeeSpawnStructurePredicate {
    private static final String FIELD = "spawnPredicate.structures";
    private static final Pattern ID = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");

    private BeeSpawnStructurePredicate() {}

    /** Only these modern IDs have a proven one-to-one legacy query in the pinned Forge/FFD versions. */
    public static boolean supports(ResourceLocation id) {
        return NativeStructure.from(id) != null;
    }

    /** The tag map has already been layered and expanded; unmapped OR alternatives never match. */
    public static BiPredicate<World, BlockPos> parse(JsonElement value,
            Map<ResourceLocation, Set<ResourceLocation>> tags) {
        Set<ResourceLocation> members;
        String source = "";
        if (value != null && value.isJsonArray()) {
            members = new LinkedHashSet<>();
            for (JsonElement member : value.getAsJsonArray()) {
                String text = string(member);
                if (text.startsWith("#")) {
                    throw new IllegalArgumentException(FIELD + " accepts a single tag, not tags inside an ID list");
                }
                members.add(id(text));
            }
        } else {
            String text = string(value);
            if (text.startsWith("#")) {
                ResourceLocation tag = id(text.substring(1));
                source = " in #" + tag;
                members = tags.get(tag);
                if (members == null) throw new BeeSpawnRules.Unsupported(FIELD + " has unmapped tag #" + tag);
            } else {
                members = Collections.singleton(id(text));
            }
        }
        EnumSet<NativeStructure> structures = EnumSet.noneOf(NativeStructure.class);
        Set<ResourceLocation> unmapped = new LinkedHashSet<>();
        for (ResourceLocation member : members) {
            NativeStructure structure = NativeStructure.from(member);
            if (structure == null) unmapped.add(member);
            else structures.add(structure);
        }
        if (!unmapped.isEmpty()) {
            if (structures.isEmpty()) {
                throw new BeeSpawnRules.Unsupported(FIELD + " has no mapped structure" + source + ": " + unmapped);
            }
            // A holder set is OR: making unavailable alternatives false only narrows the match.
            FMLLog.log.warn("Partially projecting {}{}; these structure alternatives cannot match: {}", FIELD, source, unmapped);
        }
        // The resolved enum set belongs to this predicate, not to the caller's mutable tag view.
        // An explicitly empty holder set matches nothing; it is not an absent condition.
        return (world, pos) -> matches(structures, world, pos);
    }

    private static String string(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(FIELD + " must be a structure ID, an ID list, or a #tag");
        }
        return value.getAsString();
    }

    private static ResourceLocation id(String text) {
        if (!ID.matcher(text).matches()) throw new IllegalArgumentException(FIELD + " contains invalid ID " + text);
        int colon = text.indexOf(':');
        // 1.12's single-string ResourceLocation constructor treats a one-character namespace as minecraft.
        return colon < 0 ? new ResourceLocation("minecraft", text)
                : new ResourceLocation(text.substring(0, colon), text.substring(colon + 1));
    }

    private static boolean matches(Set<NativeStructure> structures, World world, BlockPos pos) {
        if (structures.isEmpty() || !(world instanceof WorldServer) || world.isRemote || pos == null) return false;
        ChunkProviderServer chunks = ((WorldServer) world).getChunkProvider();
        // The server's isBlockLoaded uses this membership test. It neither loads a chunk nor clears unloadQueued.
        if (chunks == null || !chunks.chunkExists(pos.getX() >> 4, pos.getZ() >> 4)) return false;
        MapStorage storage = world.getPerWorldStorage();
        if (storage == null) return false;
        IChunkGenerator generator = chunks.chunkGenerator;
        for (NativeStructure structure : structures) {
            if (!structure.accepts(generator)) continue;
            // MapGenStructure.isInsideStructure can lazily register empty structure data when absent.
            // Only ask the generator if the native data already exists in this dimension's storage.
            if (!(storage.getOrLoadData(MapGenStructureData.class, structure.legacyName) instanceof MapGenStructureData)) {
                continue;
            }
            // MapGenStructure.getStructureAt checks isSizeableStructure AND a component's 3D BB.
            // isPositionInStructure instead checks only the start's outer BB and must not be used.
            if (generator.isInsideStructure(world, structure.legacyName, pos)) return true;
        }
        return false;
    }

    private enum NativeStructure {
        STRONGHOLD("Stronghold"), FORTRESS("Fortress"), MONUMENT("Monument");

        final String legacyName;

        NativeStructure(String legacyName) { this.legacyName = legacyName; }

        static NativeStructure from(ResourceLocation id) {
            if (id == null) return null;
            switch (id.toString()) {
                case "minecraft:stronghold": return STRONGHOLD;
                case "minecraft:fortress": return FORTRESS;
                case "minecraft:monument": return MONUMENT;
                default: return null;
            }
        }

        boolean accepts(IChunkGenerator generator) {
            if (generator == null) return false;
            Class<?> type = generator.getClass();
            // Unknown generator implementations may assign a different meaning to isInsideStructure.
            if (this == FORTRESS) return type == ChunkGeneratorHell.class || type == ChunkGeneratorNether.class;
            return type == ChunkGeneratorOverworld.class || type == ChunkGeneratorFlat.class
                    || type == ChunkGeneratorExtended.class || type == ChunkGeneratorModern.class;
        }
    }
}
