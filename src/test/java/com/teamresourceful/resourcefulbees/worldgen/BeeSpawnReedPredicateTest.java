package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeSpawnReedTagsTest;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.BlockReed;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldEntitySpawner;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.feature.WorldGenReed;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.event.entity.living.LivingSpawnEvent;
import net.minecraftforge.fml.common.eventhandler.Event;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.BiPredicate;

import static org.junit.Assert.*;

public class BeeSpawnReedPredicateTest {
    private static final ResourceLocation IRON = new ResourceLocation("resourcefulbees:iron_bee");
    private static final ResourceLocation MODIFIER = new ResourceLocation("test:zz_r84_shore");
    private static final BlockPos FEET = new BlockPos(8, 65, 8);
    private static BeeDefinition iron;

    @Rule public final TemporaryFolder scratch = new TemporaryFolder();

    @BeforeClass public static void bootstrap() throws IOException {
        Bootstrap.register();
        iron = BeeDefinition.load(BundledDefaults.load(), IRON);
    }

    @Test public void modernSugarCaneAdmitsNativeDecoratedPlainsCandidate() throws Exception {
        checkCustomShore("minecraft:sugar_cane", scratch.newFolder("datapacks").toPath(), BeeSpawnRules.LocationTags.NONE);
    }

    @Test public void requiredNestedSugarCaneTagAdmitsTheSameNativeCandidate() throws Exception {
        Path root = scratch.newFolder("datapacks").toPath();
        checkCustomShore("#" + BeeSpawnReedTagsTest.SHORE_PLANTS, root, BeeSpawnReedTagsTest.prepareShoreLocationTags(root));
    }

    private void checkCustomShore(String blocks, Path root, BeeSpawnRules.LocationTags locationTags) throws Exception {
        Shore shore = new Shore();
        ResourceLocation plain = Biomes.PLAINS.getRegistryName();
        BeeSpawnRules defaults = rules(Collections.emptyMap(), BeeSpawnRules.LocationTags.NONE);
        Path pack = root.resolve("shore");
        Path modifier = pack.resolve("data/test/" + BeeSpawnRules.MODIFIERS + "/zz_r84_shore.json");
        Files.createDirectories(modifier.getParent());
        Files.write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":1,\"description\":\"R84\"}}".getBytes(StandardCharsets.UTF_8));
        Files.write(modifier, ("{\"type\":\"resourcefulbees:spawns\",\"whitelist\":\"minecraft:plains\","
                + "\"spawn\":{\"type\":\"resourcefulbees:iron_bee\",\"weight\":0,\"count\":1},"
                + "\"spawnPredicate\":{\"block\":{\"blocks\":\"" + blocks + "\",\"state\":{\"age\":\"0\"}}}}")
                .getBytes(StandardCharsets.UTF_8));
        Map<ResourceLocation, LegacyDataPacks.Resource> modifiers = LegacyDataPacks.load(Collections.emptyList(), root,
                BeeSpawnRules.MODIFIERS).get(BeeSpawnRules.MODIFIERS);
        assertTrue(modifiers.containsKey(MODIFIER));
        BeeSpawnRules custom = rules(modifiers, locationTags);
        assertTrue(defaults.pool(plain).contains(IRON));
        assertEquals(defaults.pool(plain).rows, custom.pool(plain).rows);
        assertFalse(custom.changesPools);
        assertSame(Biomes.PLAINS, LegacyBeeBiomes.biomeAt(shore, FEET));

        Field category = BeeNaturalSpawns.class.getDeclaredField("creatureType");
        category.setAccessible(true);
        Object previous = category.get(null);
        try {
            category.set(null, EnumCreatureType.AMBIENT);
            assertEquals(Event.Result.ALLOW, check(shore, defaults));
            assertEquals(Event.Result.DENY, check(shore, custom));
            shore.decorateReeds();
            assertEquals(Event.Result.ALLOW, check(shore, defaults));
            assertEquals("the same valid shore candidate must satisfy the custom location", Event.Result.ALLOW, check(shore, custom));
        } finally {
            BeeNaturalSpawns.clearWorldRules();
            category.set(null, previous);
        }
    }

    @Test public void directListPreservesLiveAgeAndDoesNotInventModernOnlyVegetation() {
        Shore shore = new Shore();
        shore.decorateReeds();
        BiPredicate<World, BlockPos> modernOnly = block("\"minecraft:firefly_bush\"", "{}");
        BiPredicate<World, BlockPos> ffdName = block("\"farmers_future_delight:sugar_cane\"", "{}");
        BiPredicate<World, BlockPos> nativeName = block("\"minecraft:reeds\"", "{\"age\":\"4\"}");
        BiPredicate<World, BlockPos> mixed = block("[\"minecraft:firefly_bush\",\"minecraft:sugar_cane\"]",
                "{\"age\":{\"min\":\"3\",\"max\":\"5\"}}");
        assertFalse(ffdName.test(shore, FEET));
        assertFalse(mixed.test(shore, FEET));
        for (int age = 1; age <= 15; age++) {
            shore.setBlockState(FEET, Blocks.REEDS.getDefaultState().withProperty(BlockReed.AGE, age), 2);
            assertFalse(modernOnly.test(shore, FEET));
            assertEquals(age == 4, nativeName.test(shore, FEET));
            assertEquals("native age " + age, age >= 3 && age <= 5, mixed.test(shore, FEET));
        }
        shore.setBlockState(FEET, Blocks.TALLGRASS.getStateFromMeta(1), 2);
        assertFalse(modernOnly.test(shore, FEET));
        assertFalse(mixed.test(shore, FEET));
    }

    private static BiPredicate<World, BlockPos> block(String blocks, String state) {
        return BeeSpawnBlockPredicate.parse(new JsonParser().parse("{\"blocks\":" + blocks + ",\"state\":" + state + "}"),
                Collections.emptyMap());
    }

    private static BeeSpawnRules rules(Map<ResourceLocation, LegacyDataPacks.Resource> modifiers,
            BeeSpawnRules.LocationTags locationTags) throws IOException {
        Set<ResourceLocation> biomes = Collections.singleton(Biomes.PLAINS.getRegistryName());
        Map<ResourceLocation, Set<ResourceLocation>> tags = new HashMap<>();
        BeeSpawnRules.projectedTags(biomes).forEach((tag, members) -> tags.put(tag, new HashSet<>(members)));
        return BeeSpawnRules.prepare(modifiers, tags, biomes,
                Collections.singletonMap(IRON, IronCandidate.class), false, false, locationTags);
    }

    private static Event.Result check(Shore shore, BeeSpawnRules rules) {
        // This in-memory World has no MinecraftServer; only the production subscriber is invoked.
        BeeNaturalSpawns.publish(shore.getMinecraftServer(), rules);
        assertTrue("native ON_GROUND", WorldEntitySpawner.canCreatureTypeSpawnAtLocation(
                EntityLiving.SpawnPlacementType.ON_GROUND, shore, FEET));
        IronCandidate bee = new IronCandidate(shore);
        bee.setPosition(FEET.getX() + 0.5D, FEET.getY(), FEET.getZ() + 0.5D);
        assertTrue("native body collision", bee.isNotColliding());
        LivingSpawnEvent.CheckSpawn event = new LivingSpawnEvent.CheckSpawn(bee, shore,
                (float) bee.posX, (float) bee.posY, (float) bee.posZ, false);
        BeeNaturalSpawns.checkSpawn(event);
        return event.getResult();
    }

    private static final class IronCandidate extends EntityResourcefulBee {
        IronCandidate(World world) { super(world, iron); }
    }

    private static final class Shore extends World {
        private final Chunk chunk;

        Shore() {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "r84-shore"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
            ChunkPrimer blocks = new ChunkPrimer();
            BlockPos soil = FEET.down();
            blocks.setBlockState(soil.getX(), soil.getY(), soil.getZ(), Blocks.GRASS.getDefaultState());
            BlockPos water = soil.east();
            blocks.setBlockState(water.getX(), water.getY(), water.getZ(), Blocks.WATER.getDefaultState());
            blocks.setBlockState(water.getX(), water.getY() - 1, water.getZ(), Blocks.DIRT.getDefaultState());
            chunk = new Chunk(this, blocks, 0, 0);
            Arrays.fill(chunk.getBiomeArray(), (byte) Biome.getIdForBiome(Biomes.PLAINS));
            chunkProvider = createChunkProvider();
            chunk.generateSkylightMap();
        }

        void decorateReeds() {
            // Pin the feature's sampling to this one column; its water, soil and plant checks are native.
            new WorldGenReed().generate(this, new Random(0L) {
                @Override public int nextInt(int bound) { return 0; }
            }, FEET);
            assertSame(Blocks.REEDS, getBlockState(FEET).getBlock());
            assertSame(Blocks.REEDS, getBlockState(FEET.up()).getBlock());
            assertEquals(Integer.valueOf(0), getBlockState(FEET).getValue(BlockReed.AGE));
        }

        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return x == 0 && z == 0; }

        @Override protected IChunkProvider createChunkProvider() {
            return new IChunkProvider() {
                @Override public Chunk getLoadedChunk(int x, int z) { return isChunkLoaded(x, z, true) ? chunk : null; }
                @Override public Chunk provideChunk(int x, int z) {
                    Chunk loaded = getLoadedChunk(x, z);
                    if (loaded == null) throw new AssertionError("Unexpected chunk request at " + x + ", " + z);
                    return loaded;
                }
                @Override public boolean tick() { throw new AssertionError("No chunk ticking"); }
                @Override public String makeString() { return "one in-memory Plains chunk"; }
                @Override public boolean isChunkGeneratedAt(int x, int z) { return getLoadedChunk(x, z) != null; }
            };
        }
    }
}
