package com.teamresourceful.resourcefulbees.worldgen;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.Block;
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
import net.minecraft.world.WorldProviderHell;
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
import xy177.farmersfuturedelight.common.block.BlockSoulFire;

import java.lang.reflect.Field;

import static org.junit.Assert.*;

public class LooseBeeFireEligibilityTest {
    private static final BlockPos FEET = new BlockPos(8, 65, 8);
    private static final BlockPos HEAD = FEET.up();
    private static final BlockPos ADJACENT = FEET.east();
    private static BeeDefinition gold;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        gold = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "gold_bee"));
    }

    @Test public void rejectsOrdinaryFireInTheFeetCell() throws Exception {
        assertEquals(Event.Result.DENY, check(candidate(new NetherCell(Blocks.NETHERRACK, Blocks.FIRE, FEET)),
                false, Event.Result.DEFAULT));
    }

    @Test public void rejectsOrdinaryFireInTheHeadCellAboveTheBeeBox() throws Exception {
        EntityResourcefulBee bee = candidate(new NetherCell(Blocks.NETHERRACK, Blocks.FIRE, HEAD));
        assertTrue(bee.getEntityBoundingBox().maxY < HEAD.getY());
        assertEquals(Event.Result.DENY, check(bee, false, Event.Result.DEFAULT));
    }

    @Test public void rejectsFfdSoulFireEvenWithoutAModLightLimit() throws Exception {
        Block soulFire = new BlockSoulFire();
        assertEquals(new ResourceLocation("farmers_future_delight", "soul_fire"), soulFire.getRegistryName());
        EntityResourcefulBee bee = candidate(new NetherCell(Blocks.SOUL_SAND, soulFire, FEET));
        assertEquals(Event.Result.DENY, check(bee, false, Event.Result.DEFAULT));
    }

    @Test public void allowsDrySitesBesideFireAndInNonFireLight() throws Exception {
        assertEquals(Event.Result.ALLOW, check(candidate(new NetherCell(Blocks.NETHERRACK, Blocks.FIRE, ADJACENT)),
                false, Event.Result.DEFAULT));
        assertEquals(Event.Result.ALLOW, check(candidate(new NetherCell(Blocks.NETHERRACK, Blocks.TORCH, FEET)),
                false, Event.Result.DEFAULT));
    }

    @Test public void doesNotTakeOverSpawnerOrPriorForgeDecisions() throws Exception {
        EntityResourcefulBee bee = candidate(new NetherCell(Blocks.NETHERRACK, Blocks.FIRE, FEET));
        assertEquals(Event.Result.DEFAULT, check(bee, true, Event.Result.DEFAULT));
        assertEquals(Event.Result.ALLOW, check(bee, false, Event.Result.ALLOW));
        assertEquals(Event.Result.DENY, check(bee, false, Event.Result.DENY));
    }

    @Test public void rejectsMagmaOnlyWhenItIsTheSpawnFloor() throws Exception {
        NetherCell besideMagma = new NetherCell(Blocks.NETHERRACK, Blocks.MAGMA, Blocks.AIR, FEET);
        assertSame(Blocks.MAGMA, besideMagma.getBlockState(ADJACENT.down()).getBlock());
        assertEquals(Event.Result.ALLOW, check(candidate(besideMagma), false, Event.Result.DEFAULT));

        NetherCell overMagma = new NetherCell(Blocks.MAGMA, Blocks.AIR, FEET);
        assertSame(Blocks.MAGMA, overMagma.getBlockState(FEET.down()).getBlock());
        assertEquals(Event.Result.DENY, check(candidate(overMagma), false, Event.Result.DEFAULT));
    }

    @Test public void preservesSpawnerAndPriorForgeDecisionsOnMagma() throws Exception {
        EntityResourcefulBee bee = candidate(new NetherCell(Blocks.MAGMA, Blocks.AIR, FEET));
        assertEquals(Event.Result.DEFAULT, check(bee, true, Event.Result.DEFAULT));
        assertEquals(Event.Result.ALLOW, check(bee, false, Event.Result.ALLOW));
        assertEquals(Event.Result.DENY, check(bee, false, Event.Result.DENY));
    }

    private static EntityResourcefulBee candidate(NetherCell world) {
        assertSame(Biomes.HELL, LegacyBeeBiomes.biomeAt(world, FEET));
        assertSame(world.fixtureBlock, world.getBlockState(world.fixturePos).getBlock());
        assertTrue("fixture block has native placement support", world.fixtureBlock.canPlaceBlockAt(world, world.fixturePos));
        assertTrue("native Forge ON_GROUND must reach CheckSpawn",
                WorldEntitySpawner.canCreatureTypeSpawnAtLocation(EntityLiving.SpawnPlacementType.ON_GROUND, world, FEET));
        EntityResourcefulBee bee = new EntityResourcefulBee(world, gold) {};
        bee.setPosition(FEET.getX() + 0.5D, FEET.getY(), FEET.getZ() + 0.5D);
        assertTrue("native body collision must not mask the placement gap", bee.isNotColliding());
        return bee;
    }

    private static Event.Result check(EntityResourcefulBee bee, boolean spawner, Event.Result prior) throws Exception {
        Field category = BeeNaturalSpawns.class.getDeclaredField("creatureType");
        category.setAccessible(true);
        Object previous = category.get(null);
        try {
            // Only satisfy the startup guard. This is not a registry or event-bus bootstrap.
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

    private static final class NetherCell extends World {
        final Chunk chunk;
        final Block fixtureBlock;
        final BlockPos fixturePos;

        NetherCell(Block floor, Block fixtureBlock, BlockPos fixturePos) {
            this(floor, Blocks.NETHERRACK, fixtureBlock, fixturePos);
        }

        NetherCell(Block floor, Block adjacentFloor, Block fixtureBlock, BlockPos fixturePos) {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "loose-fire"),
                    new WorldProviderHell(), new Profiler(), false);
            this.fixtureBlock = fixtureBlock;
            this.fixturePos = fixturePos;
            provider.setDimension(-1);
            provider.setWorld(this);
            ChunkPrimer blocks = new ChunkPrimer();
            blocks.setBlockState(FEET.getX(), FEET.getY() - 1, FEET.getZ(), floor.getDefaultState());
            blocks.setBlockState(ADJACENT.getX(), ADJACENT.getY() - 1, ADJACENT.getZ(), adjacentFloor.getDefaultState());
            if (fixturePos.equals(HEAD)) {
                // A flammable adjacent block supports ordinary fire above the dry feet cell.
                blocks.setBlockState(HEAD.getX() + 1, HEAD.getY(), HEAD.getZ(), Blocks.PLANKS.getDefaultState());
            }
            chunk = new Chunk(this, blocks, 0, 0);
            // A local palette holds the actual FFD state without inventing a global block ID or starting FML.
            chunk.getBlockStorageArray()[fixturePos.getY() >> 4].set(fixturePos.getX(), fixturePos.getY() & 15,
                    fixturePos.getZ(), fixtureBlock.getDefaultState());
            chunk.generateSkylightMap();
            chunkProvider = createChunkProvider();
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
                @Override public boolean tick() { throw new AssertionError("No game or chunk ticking"); }
                @Override public String makeString() { return "single Nether spawn cell"; }
                @Override public boolean isChunkGeneratedAt(int x, int z) { return getLoadedChunk(x, z) != null; }
            };
        }
    }
}
