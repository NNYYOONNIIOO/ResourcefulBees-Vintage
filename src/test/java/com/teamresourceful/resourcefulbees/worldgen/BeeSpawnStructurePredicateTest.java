package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonParser;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkGeneratorFlat;
import net.minecraft.world.gen.ChunkGeneratorHell;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraft.world.gen.MapGenBase;
import net.minecraft.world.gen.structure.MapGenNetherBridge;
import net.minecraft.world.gen.structure.MapGenStronghold;
import net.minecraft.world.gen.structure.MapGenStructure;
import net.minecraft.world.gen.structure.MapGenStructureData;
import net.minecraft.world.gen.structure.StructureOceanMonument;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldSavedData;
import org.junit.BeforeClass;
import org.junit.Test;
import sun.misc.Unsafe;
import xy177.farmersfuturedelight.common.world.ChunkGeneratorExtended;
import xy177.farmersfuturedelight.common.world.ChunkGeneratorModern;
import xy177.farmersfuturedelight.common.world.nether.ChunkGeneratorNether;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

import static org.junit.Assert.*;

/** Uses actual 2859 MapGenStructure saved-start/piece reads, not a simulated bounding-box matcher. */
public class BeeSpawnStructurePredicateTest {
    private static final BlockPos FIRST = new BlockPos(-32, 20, 16);
    private static final BlockPos SECOND = new BlockPos(-12, 24, 28);
    private static final BlockPos GAP = new BlockPos(-25, 22, 22);
    private static final BlockPos BELOW = new BlockPos(-32, 19, 16);

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void onlyVerifiedModernIdsAreSupported() {
        for (String path : Arrays.asList("stronghold", "fortress", "monument")) {
            assertTrue(path, BeeSpawnStructurePredicate.supports(mc(path)));
        }
        for (String path : Arrays.asList("mineshaft", "mineshaft_mesa", "village_plains", "village_desert",
                "desert_pyramid", "jungle_pyramid", "igloo", "swamp_hut", "shipwreck", "shipwreck_beached",
                "ocean_ruin_cold", "ruined_portal", "ancient_city", "bastion_remnant", "trial_chambers",
                "end_city", "mansion")) {
            assertFalse(path, BeeSpawnStructurePredicate.supports(mc(path)));
        }
        assertFalse(BeeSpawnStructurePredicate.supports(new ResourceLocation("ffd", "fortress")));
        assertFalse(BeeSpawnStructurePredicate.supports(new ResourceLocation("x", "stronghold")));
    }

    @Test public void malformedHolderSetsAreNotCoercedOrTreatedAsAbsent() {
        for (String json : Arrays.asList("null", "{}", "27", "true", "\"\"", "\"Stronghold\"", "\"#\"",
                "\"minecraft:\"", "\"minecraft:stronghold:other\"", "[null]", "[\"stronghold\",27]",
                "[\"#test:structures\"]", "[\"stronghold\",\"#test:structures\"]", "[[\"stronghold\"]]")) {
            IllegalArgumentException error = assertThrows(json, IllegalArgumentException.class, () -> parse(json));
            assertTrue(error.getMessage().contains("spawnPredicate.structures"));
        }
        assertThrows(IllegalArgumentException.class, () -> BeeSpawnStructurePredicate.parse(null, Collections.emptyMap()));
    }

    @Test public void allUnmappedOrMissingTagsAreUnsupportedRatherThanEmptyRule() {
        Map<ResourceLocation, Set<ResourceLocation>> tags = new HashMap<>();
        ResourceLocation tag = new ResourceLocation("test", "unmapped");
        tags.put(tag, new HashSet<>(Arrays.asList(mc("trial_chambers"), mc("mineshaft_mesa"))));
        for (String json : Arrays.asList("\"minecraft:trial_chambers\"", "\"x:stronghold\"",
                "[\"trial_chambers\",\"minecraft:mineshaft_mesa\"]", "\"#test:unmapped\"", "\"#test:missing\"")) {
            BeeSpawnRules.Unsupported error = assertThrows(json, BeeSpawnRules.Unsupported.class, () -> parse(json, tags));
            assertTrue(error.getMessage().contains("spawnPredicate.structures"));
        }
        assertTrue(assertThrows(BeeSpawnRules.Unsupported.class, () -> parse("\"x:stronghold\""))
                .getMessage().contains("x:stronghold"));
    }

    @Test public void mixedOrAlternativesOnlyMatchTheVerifiedSubset() throws Exception {
        Fixture fixture = overworld(ChunkGeneratorOverworld.class, true);
        fixture.seed("Stronghold", "SHS", true);
        fixture.load(FIRST);
        Map<ResourceLocation, Set<ResourceLocation>> tags = Collections.singletonMap(new ResourceLocation("test", "mixed"),
                new HashSet<>(Arrays.asList(mc("stronghold"), mc("trial_chambers"), mc("mineshaft_mesa"))));
        for (String json : Arrays.asList("[\"stronghold\",\"minecraft:trial_chambers\",\"mineshaft_mesa\"]", "\"#test:mixed\"")) {
            BiPredicate<World, BlockPos> predicate = parse(json, tags);
            assertTrue(predicate.test(fixture.world, FIRST));
            assertFalse(predicate.test(fixture.world, GAP));
            assertFalse(predicate.test(fixture.world, BELOW));
        }
    }

    @Test public void nativeStrongholdRejectsTheOuterBoxGapAndUsesAllThreeAxes() throws Exception {
        Fixture fixture = overworld(ChunkGeneratorOverworld.class, true);
        MapGenStructureData data = fixture.seed("Stronghold", "SHS", true);
        NBTTagCompound before = data.getTagCompound().copy();
        Chunk firstChunk = fixture.load(FIRST);
        BiPredicate<World, BlockPos> predicate = parse("\"minecraft:stronghold\"");

        assertTrue(predicate.test(fixture.world, FIRST));
        assertTrue(fixture.generators.get("Stronghold").isPositionInStructure(fixture.world, GAP)); // outer-box control
        assertFalse(predicate.test(fixture.world, GAP));
        assertFalse(predicate.test(fixture.world, BELOW));
        assertFalse(predicate.test(fixture.world, FIRST.up(5)));
        int reads = fixture.storage.reads.size();
        assertFalse(predicate.test(fixture.world, SECOND)); // valid piece, candidate chunk is not loaded
        assertEquals(reads, fixture.storage.reads.size());
        Chunk secondChunk = fixture.load(SECOND);
        assertTrue(predicate.test(fixture.world, SECOND)); // inclusive upper edge in another chunk
        assertFalse(predicate.test(fixture.world, SECOND.east()));
        assertTrue(firstChunk.unloadQueued);
        assertTrue(secondChunk.unloadQueued);
        assertFalse(data.isDirty());
        assertEquals(before, data.getTagCompound());
    }

    @Test public void bothNetherGeneratorsUseTheNativeFortressPieceQuery() throws Exception {
        for (Class<? extends IChunkGenerator> type : Arrays.asList(ChunkGeneratorHell.class, ChunkGeneratorNether.class)) {
            Fixture fixture = nether(type);
            fixture.seed("Fortress", "NeBS", true);
            fixture.load(FIRST);
            assertTrue(type.getName(), parse("\"fortress\"").test(fixture.world, FIRST));
            assertTrue(parse("[\"stronghold\",\"minecraft:fortress\"]").test(fixture.world, FIRST));
            assertFalse(parse("\"fortress\"").test(fixture.world, GAP));
            assertFalse(parse("\"fortress\"").test(fixture.world, BELOW));
            assertFalse(parse("\"stronghold\"").test(fixture.world, FIRST));
        }
    }

    @Test public void flatAndFfdOverworldsUseNativeStrongholdAndMonumentQueries() throws Exception {
        for (Class<? extends IChunkGenerator> type : Arrays.asList(ChunkGeneratorFlat.class, ChunkGeneratorOverworld.class,
                ChunkGeneratorExtended.class, ChunkGeneratorModern.class)) {
            Fixture fixture = overworld(type, true);
            fixture.seed("Stronghold", "SHS", true);
            fixture.seed("Monument", "OMB", true);
            fixture.load(FIRST);
            assertTrue(type.getName(), parse("\"stronghold\"").test(fixture.world, FIRST));
            assertTrue(type.getName(), parse("\"minecraft:monument\"").test(fixture.world, FIRST));
            assertFalse(parse("\"monument\"").test(fixture.world, GAP));
            assertFalse(parse("\"monument\"").test(fixture.world, BELOW));
        }
    }

    @Test public void listsAndExpandedTagsAreOrMembershipFrozenAtParseTime() throws Exception {
        Fixture fixture = nether(ChunkGeneratorHell.class);
        fixture.seed("Fortress", "NeBS", true);
        fixture.load(FIRST);
        ResourceLocation tag = new ResourceLocation("test", "native");
        Set<ResourceLocation> members = new HashSet<>(Arrays.asList(mc("fortress"), mc("monument")));
        Map<ResourceLocation, Set<ResourceLocation>> tags = Collections.singletonMap(tag, members);
        BiPredicate<World, BlockPos> tagged = parse("\"#test:native\"", tags);
        members.clear();
        members.add(mc("stronghold"));
        assertTrue(tagged.test(fixture.world, FIRST));
        assertFalse(tagged.test(fixture.world, GAP));
        assertFalse(parse("\"#test:native\"", tags).test(fixture.world, FIRST));
        members.clear();
        assertFalse(parse("\"#test:native\"", tags).test(fixture.world, FIRST));
        assertFalse(parse("[]").test(fixture.world, FIRST));
        assertFalse(parse("\"fortress\"").test(null, FIRST));
    }

    @Test public void absentDataAndUnverifiedGeneratorsNeverRegisterOrGenerateAnything() throws Exception {
        Fixture fixture = overworld(ChunkGeneratorOverworld.class, true);
        BiPredicate<World, BlockPos> predicate = parse("\"stronghold\"");
        assertFalse(predicate.test(fixture.world, FIRST));
        assertTrue(fixture.storage.reads.isEmpty());
        fixture.load(FIRST);
        // Native lazy initialization would call setData when absent; ReadOnlyStorage traps that call.
        assertFalse(predicate.test(fixture.world, FIRST));
        assertEquals(Collections.singletonList("Stronghold"), fixture.storage.reads);
        fixture.storage.reads.clear();
        assertFalse(parse("\"fortress\"").test(fixture.world, FIRST));
        assertTrue(fixture.storage.reads.isEmpty());

        IChunkGenerator unverified = (IChunkGenerator) Proxy.newProxyInstance(IChunkGenerator.class.getClassLoader(),
                new Class<?>[]{IChunkGenerator.class}, (proxy, method, args) -> { throw new AssertionError(method); });
        Fixture other = new Fixture(unverified);
        other.seed("Stronghold", "SHS", true);
        other.load(FIRST);
        assertFalse(predicate.test(other.world, FIRST));
        assertTrue(other.storage.reads.isEmpty());
    }

    @Test public void emptyStartsAndDisabledNativeWorldFeaturesDoNotMatch() throws Exception {
        Fixture empty = overworld(ChunkGeneratorOverworld.class, true);
        empty.seed("Stronghold", "SHS", false);
        empty.load(FIRST);
        assertFalse(parse("\"stronghold\"").test(empty.world, FIRST));
        assertTrue(empty.generators.get("Stronghold").isPositionInStructure(empty.world, FIRST));

        Fixture disabled = overworld(ChunkGeneratorOverworld.class, false);
        disabled.seed("Stronghold", "SHS", true);
        disabled.load(FIRST);
        assertFalse(parse("\"stronghold\"").test(disabled.world, FIRST));
    }

    private static BiPredicate<World, BlockPos> parse(String json) { return parse(json, Collections.emptyMap()); }

    private static BiPredicate<World, BlockPos> parse(String json, Map<ResourceLocation, Set<ResourceLocation>> tags) {
        return BeeSpawnStructurePredicate.parse(new JsonParser().parse(json), tags);
    }

    private static ResourceLocation mc(String path) { return new ResourceLocation("minecraft", path); }

    private static Fixture overworld(Class<? extends IChunkGenerator> type, boolean enabled) throws Exception {
        Fixture fixture = new Fixture(allocate(type));
        MapGenStronghold stronghold = new MapGenStronghold();
        StructureOceanMonument monument = new StructureOceanMonument();
        fixture.install(stronghold);
        fixture.install(monument);
        if (type == ChunkGeneratorFlat.class) {
            set(ChunkGeneratorFlat.class, fixture.generator, "structureGenerators", fixture.generators);
        } else {
            set(ChunkGeneratorOverworld.class, fixture.generator, "mapFeaturesEnabled", enabled);
            set(ChunkGeneratorOverworld.class, fixture.generator, "strongholdGenerator", stronghold);
            set(ChunkGeneratorOverworld.class, fixture.generator, "oceanMonumentGenerator", monument);
        }
        return fixture;
    }

    private static Fixture nether(Class<? extends IChunkGenerator> type) throws Exception {
        Fixture fixture = new Fixture(allocate(type));
        MapGenNetherBridge fortress = new MapGenNetherBridge();
        fixture.install(fortress);
        if (type == ChunkGeneratorNether.class) {
            set(type, fixture.generator, "structures", true);
            set(type, fixture.generator, "fortress", fortress);
        } else set(type, fixture.generator, "genNetherBridge", fortress);
        return fixture;
    }

    private static final class Fixture {
        final ReadOnlyStorage storage = new ReadOnlyStorage();
        final WorldServer world = allocate(WorldServer.class);
        final IChunkGenerator generator;
        final ChunkProviderServer chunks;
        final Map<String, MapGenStructure> generators = new HashMap<>();

        Fixture(IChunkGenerator generator) throws Exception {
            this.generator = generator;
            chunks = new ChunkProviderServer(world, null, generator);
            set(World.class, world, "chunkProvider", chunks);
            set(World.class, world, "perWorldStorage", storage);
            set(World.class, world, "saveHandler", new SaveHandlerMP());
        }

        void install(MapGenStructure map) throws Exception {
            // Supply the normally initialized native world field without calling MapGenBase.generate.
            set(MapGenBase.class, map, "world", world);
            generators.put(map.getStructureName(), map);
        }

        Chunk load(BlockPos pos) throws Exception {
            Chunk chunk = allocate(Chunk.class);
            chunk.unloadQueued = true;
            chunks.id2ChunkMap.put(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4), chunk);
            return chunk;
        }

        MapGenStructureData seed(String name, String pieceId, boolean pieces) {
            // Two real native component records, separated inside the union BB. No geometry is generated.
            NBTTagCompound start = new NBTTagCompound();
            start.setString("id", name);
            start.setInteger("ChunkX", -2);
            start.setInteger("ChunkZ", 1);
            start.setIntArray("BB", new int[]{-32, 20, 16, -12, 24, 28});
            NBTTagList children = new NBTTagList();
            if (pieces) {
                children.appendTag(piece(pieceId, -32, 20, 16, -28, 24, 20));
                children.appendTag(piece(pieceId, -16, 20, 24, -12, 24, 28));
            }
            start.setTag("Children", children);
            MapGenStructureData data = new MapGenStructureData(name);
            data.writeInstance(start, -2, 1);
            storage.seed(name, data);
            return data;
        }
    }

    private static NBTTagCompound piece(String id, int... bounds) {
        NBTTagCompound piece = new NBTTagCompound();
        piece.setString("id", id);
        piece.setIntArray("BB", bounds);
        piece.setInteger("O", 0);
        piece.setString("EntryDoor", "OPENING"); // required by the native stronghold piece reader
        return piece;
    }

    private static final class ReadOnlyStorage extends MapStorage {
        final List<String> reads = new ArrayList<>();
        ReadOnlyStorage() { super(null); }
        void seed(String name, MapGenStructureData data) { super.setData(name, data); }
        @Override public WorldSavedData getOrLoadData(Class<? extends WorldSavedData> type, String name) {
            reads.add(name);
            return super.getOrLoadData(type, name);
        }
        @Override public void setData(String name, WorldSavedData data) {
            throw new AssertionError("Predicate registered new saved structure data: " + name);
        }
    }

    private static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        // Like the existing headless WorldServer fixtures: do not construct/start a MinecraftServer,
        // initialize chunk generators, load terrain, or create a save. Only the query's fields are set.
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    private static void set(Class<?> owner, Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
