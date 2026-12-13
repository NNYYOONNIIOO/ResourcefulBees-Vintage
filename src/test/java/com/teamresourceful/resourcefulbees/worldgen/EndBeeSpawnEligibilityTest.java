package com.teamresourceful.resourcefulbees.worldgen;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.Block;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntitySpawnPlacementRegistry;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldEntitySpawner;
import net.minecraft.world.WorldProviderEnd;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.event.entity.living.LivingSpawnEvent;
import net.minecraftforge.fml.common.eventhandler.Event;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Field;

import static org.junit.Assert.*;

public class EndBeeSpawnEligibilityTest {
    private static final BlockPos FEET = new BlockPos(8, 65, 8), HEAD = FEET.up();
    private static BeeDefinition ender;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        ender = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "ender_bee"));
    }

    @Test public void supportedDryEndCellsRespectExactBlockLightAndAllowPartialHeadroom() throws Exception {
        assertEquals(Event.Result.ALLOW, check(candidate(new EndCell(Blocks.END_STONE, Blocks.AIR, 7)), false, Event.Result.DEFAULT));
        assertEquals(Event.Result.DENY, check(candidate(new EndCell(Blocks.END_STONE, Blocks.AIR, 8)), false, Event.Result.DEFAULT));
        assertEquals(Event.Result.ALLOW, check(candidate(new EndCell(Blocks.PURPUR_BLOCK, Blocks.PURPUR_SLAB, 7)), false, Event.Result.DEFAULT));
        assertFalse(placement(new EndCell(Blocks.AIR, Blocks.AIR, 7)));
        assertFalse(placement(new EndCell(Blocks.BEDROCK, Blocks.AIR, 7)));
    }

    @Test public void exposedNativeEndFailsAtZeroBlockLightWithoutChangingPriorResults() throws Exception {
        EndCell exposed = new EndCell(Blocks.END_STONE, Blocks.AIR, 0, Cover.OPEN, new WorldProviderEnd(), 1);
        assertTrue(exposed.canSeeSky(FEET));
        EntityResourcefulBee bee = candidate(exposed);
        assertEquals(Event.Result.DEFAULT, check(bee, true, Event.Result.DEFAULT));
        assertEquals(Event.Result.ALLOW, check(bee, false, Event.Result.ALLOW));
        assertEquals(Event.Result.DENY, check(bee, false, Event.Result.DENY));
        assertEquals(Event.Result.DENY, check(bee, false, Event.Result.DEFAULT));
    }

    @Test public void uncertainOcclusionAndNonNativeEndKeepThePreviousGate() throws Exception {
        // Legacy canSeeSky treats this column as open. It isn't an all-air proof of modern sky light.
        EndCell glass = new EndCell(Blocks.END_STONE, Blocks.AIR, 7, Cover.HIGH_GLASS, new WorldProviderEnd(), 1);
        assertTrue(glass.canSeeSky(FEET));
        assertSame(Blocks.GLASS, glass.getBlockState(FEET.up(32)).getBlock());
        assertEquals(Event.Result.ALLOW, check(candidate(glass), false, Event.Result.DEFAULT));
        EndCell alias = new EndCell(Blocks.END_STONE, Blocks.AIR, 7, Cover.OPEN, new WorldProviderEnd(), 42);
        assertEquals(Event.Result.ALLOW, check(candidate(alias), false, Event.Result.DEFAULT));
        EndCell custom = new EndCell(Blocks.END_STONE, Blocks.AIR, 7, Cover.OPEN, new WorldProviderEnd() {}, 1);
        assertEquals(Event.Result.ALLOW, check(candidate(custom), false, Event.Result.DEFAULT));
    }

    @Test public void chorusFlowerInHeadCellFailsEvenThoughOldPlacementAndBeeBoxPass() throws Exception {
        // The side-grown flower can be supported by a neighboring stem, with air directly below.
        EndCell open = new EndCell(Blocks.END_STONE, Blocks.AIR, 7);
        assertTrue(Blocks.CHORUS_FLOWER.canPlaceBlockAt(open, HEAD));
        EndCell covered = new EndCell(Blocks.END_STONE, Blocks.CHORUS_FLOWER, 7);
        assertEquals(Block.FULL_BLOCK_AABB, covered.getBlockState(HEAD).getCollisionBoundingBox(covered, HEAD));
        EntityResourcefulBee bee = candidate(covered);
        assertEquals(Event.Result.DENY, check(bee, false, Event.Result.DEFAULT));
    }

    @Test public void spawnerAndEarlierForgeResultsAreUntouched() throws Exception {
        EntityResourcefulBee bee = candidate(new EndCell(Blocks.END_STONE, Blocks.CHORUS_FLOWER, 7));
        assertEquals(Event.Result.DEFAULT, check(bee, true, Event.Result.DEFAULT));
        assertEquals(Event.Result.ALLOW, check(bee, false, Event.Result.ALLOW));
        assertEquals(Event.Result.DENY, check(bee, false, Event.Result.DENY));
    }

    private static boolean placement(World world) {
        return WorldEntitySpawner.canCreatureTypeSpawnAtLocation(EntityLiving.SpawnPlacementType.ON_GROUND, world, FEET);
    }

    private static EntityResourcefulBee candidate(EndCell world) {
        EntityResourcefulBee bee = new EntityResourcefulBee(world, ender) {};
        bee.setPosition(FEET.getX() + 0.5D, FEET.getY(), FEET.getZ() + 0.5D);
        assertSame(Biomes.SKY, world.getBiome(FEET));
        assertFalse(world.provider.hasSkyLight());
        assertEquals(world.light, world.getLight(FEET, false));
        assertSame(EntityLiving.SpawnPlacementType.ON_GROUND, EntitySpawnPlacementRegistry.getPlacementForEntity(bee.getClass()));
        assertTrue("stock placement must reach the event", placement(world));
        assertTrue("the bee is shorter than one block", bee.getEntityBoundingBox().maxY < HEAD.getY());
        assertTrue("stock body collision must not mask the head-cell check", bee.isNotColliding());
        return bee;
    }

    private static Event.Result check(EntityResourcefulBee bee, boolean spawner, Event.Result prior) throws Exception {
        // The category field is only a startup guard here. Do not mutate the creature registry or global event bus.
        Field category = BeeNaturalSpawns.class.getDeclaredField("creatureType");
        category.setAccessible(true);
        Object previous = category.get(null);
        try {
            category.set(null, EnumCreatureType.CREATURE);
            LivingSpawnEvent.CheckSpawn event = new LivingSpawnEvent.CheckSpawn(bee, bee.world,
                    (float) bee.posX, (float) bee.posY, (float) bee.posZ, spawner);
            event.setResult(prior);
            BeeNaturalSpawns.checkSpawn(event);
            return event.getResult();
        } finally {
            category.set(null, previous);
        }
    }

    private enum Cover { ENCLOSED, OPEN, HIGH_GLASS }

    /** Only chunk retrieval is supplied by the fixture. Block state, biome, lighting and collision use stock World/Chunk. */
    private static final class EndCell extends World {
        final int light;
        final Chunk chunk;

        EndCell(Block floor, Block ceiling, int light) {
            this(floor, ceiling, light, Cover.ENCLOSED, new WorldProviderEnd(), 1);
        }

        EndCell(Block floor, Block ceiling, int light, Cover cover, WorldProviderEnd provider, int dimension) {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, true, false, WorldType.DEFAULT), "end-eligibility"),
                    provider, new Profiler(), false);
            this.light = light;
            provider.setDimension(dimension);
            provider.setWorld(this);
            ChunkPrimer blocks = new ChunkPrimer();
            if (cover == Cover.ENCLOSED) {
                // A closed cavity keeps the R54 7/8 and headroom cases distinct from direct and lateral skylight.
                for (BlockPos pos : BlockPos.getAllInBoxMutable(FEET.add(-2, -1, -2), FEET.add(2, 2, 2))) {
                    if (Math.abs(pos.getX() - FEET.getX()) == 2 || Math.abs(pos.getZ() - FEET.getZ()) == 2
                            || pos.getY() == FEET.getY() - 1 || pos.getY() == FEET.getY() + 2) {
                        put(blocks, pos, Blocks.END_STONE);
                    }
                }
            } else if (cover == Cover.HIGH_GLASS) {
                put(blocks, FEET.up(32), Blocks.GLASS);
            }
            put(blocks, FEET.down(), floor);
            put(blocks, HEAD, ceiling);
            put(blocks, HEAD.east().down(2), Blocks.END_STONE);
            put(blocks, HEAD.east().down(), Blocks.CHORUS_PLANT);
            put(blocks, HEAD.east(), Blocks.CHORUS_PLANT);
            chunk = new Chunk(this, blocks, 0, 0);
            chunk.generateSkylightMap();
            chunk.setLightFor(EnumSkyBlock.BLOCK, FEET, light);
            chunkProvider = createChunkProvider();
        }

        private static void put(ChunkPrimer blocks, BlockPos pos, Block block) {
            blocks.setBlockState(pos.getX(), pos.getY(), pos.getZ(), block.getDefaultState());
        }

        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return x == 0 && z == 0; }

        @Override protected IChunkProvider createChunkProvider() {
            return new IChunkProvider() {
                @Override public Chunk getLoadedChunk(int x, int z) { return isChunkLoaded(x, z, true) ? chunk : null; }
                @Override public Chunk provideChunk(int x, int z) {
                    Chunk loaded = getLoadedChunk(x, z);
                    if (loaded == null) throw new AssertionError("Unexpected chunk lookup at " + x + ", " + z);
                    return loaded;
                }
                @Override public boolean tick() { throw new AssertionError("No ticking or game startup"); }
                @Override public String makeString() { return "End cell fixture"; }
                @Override public boolean isChunkGeneratedAt(int x, int z) { return getLoadedChunk(x, z) != null; }
            };
        }
    }
}
