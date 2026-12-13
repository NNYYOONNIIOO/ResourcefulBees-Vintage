package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.util.Random;

import static org.junit.Assert.*;

public class BeeSculkHooksTest {
    private static final String KEY = "ResourcefulSculkCursors";
    private static final ResourceLocation SCULK = new ResourceLocation("resourcefulbees:sculk");
    private static final BlockPos FLOWER = new BlockPos(8, 64, 8);
    private static BundledDefaults defaults;

    @BeforeClass public static void bootstrap() throws IOException {
        Bootstrap.register();
        defaults = BundledDefaults.load();
    }

    @Test public void completedPollinationQueuesExactlyOneChargeAboveFlowerWithBeeRandom() {
        for (int bound : new int[] {10, 1000}) {
            for (int endpoint : new int[] {1, bound - 1}) {
                PollinationWorld world = new PollinationWorld(false);
                EntityResourcefulBee bee = bee(world, true, bound);
                long seed = seedFor(endpoint, bound);
                bee.getRNG().setSeed(seed);
                world.rand.setSeed(71L);
                finish(bee, 401);
                assertTrue(bee.hasNectar());
                NBTTagList queued = queue(bee);
                assertEquals(1, queued.tagCount());
                NBTTagCompound cursor = queued.getCompoundTagAt(0);
                assertEquals(FLOWER.up(), BlockPos.fromLong(cursor.getLong("Pos")));
                assertEquals(endpoint, cursor.getInteger("Charge"));
                assertEquals(-1, cursor.getInteger("Faces"));
                Random expected = new Random(seed);
                expected.nextInt(bound - 1);
                assertEquals(expected.nextLong(), bee.getRNG().nextLong());
                assertEquals(new Random(71L).nextLong(), world.rand.nextLong());
            }
        }
    }

    @Test public void nectarSetterIncompletePollinationMissingFlowerNonTraitAndClientNeverEnqueue() {
        EntityResourcefulBee typed = bee(new PollinationWorld(false), true, 10);
        typed.setHasNectar(true);
        assertNoQueue(typed);
        typed.setHasNectar(false);
        finish(typed, 400);
        assertFalse(typed.hasNectar());
        assertNoQueue(typed);
        typed.setFlowerPos(null);
        finish(typed, 401);
        assertNoQueue(typed);

        EntityResourcefulBee plain = bee(new PollinationWorld(false), false, 10);
        finish(plain, 401);
        assertTrue(plain.hasNectar());
        assertNoQueue(plain);
        EntityResourcefulBee client = bee(new PollinationWorld(true), true, 10);
        finish(client, 401);
        assertNoQueue(client);
    }

    @Test public void loadedQueuePausesOrExpiresOnlyForServerSculkBees() {
        PollinationWorld world = new PollinationWorld(false);
        EntityResourcefulBee first = bee(world, true, 10);
        finish(first, 401);
        NBTTagCompound saved = save(first);
        NBTTagList queued = queue(first);
        assertEquals(1, queued.tagCount());

        EntityResourcefulBee plain = bee(world, false, 10);
        assertFrozenAtDistance(saved, queued, plain);
        EntityResourcefulBee client = bee(new PollinationWorld(true), true, 10);
        assertFrozenAtDistance(saved, queued, client);

        EntityResourcefulBee reloaded = bee(world, true, 10);
        reloaded.readEntityFromNBT(saved.copy());
        move(reloaded, 1024);
        BeeAbilities.tick(reloaded);
        assertEquals("unloaded cursor exactly in range is paused", queued, queue(reloaded));
        move(reloaded, 1025);
        BeeAbilities.tick(reloaded);
        assertNoQueue(reloaded);
        assertEquals("queues are independent", queued, queue(first));
    }

    @Test public void pinnedSculkTraitIsDataDrivenAndNoBundledBeeUsesIt() {
        assertTrue(defaults.definition(BundledDefaults.Kind.TRAIT, SCULK).isPresent());
        for (ResourceLocation id : defaults.ids(BundledDefaults.Kind.BEE)) {
            assertFalse(id.toString(), BeeDefinition.decode(defaults, id,
                    defaults.definition(BundledDefaults.Kind.BEE, id).get()).traits().abilities.contains(SCULK));
        }
    }

    private static void assertFrozenAtDistance(NBTTagCompound saved, NBTTagList queued, EntityResourcefulBee bee) {
        bee.readEntityFromNBT(saved.copy());
        move(bee, 1025);
        BeeAbilities.tick(bee);
        assertEquals(queued, queue(bee));
    }

    private static void move(EntityResourcefulBee bee, int deltaX) {
        bee.setPosition(FLOWER.getX() + deltaX + 0.5, FLOWER.getY() + 1.5, FLOWER.getZ() + 0.5);
    }

    private static EntityResourcefulBee bee(World world, boolean hasTrait, int chargeBound) {
        JsonObject raw = new JsonObject();
        JsonObject rendering = new JsonObject();
        rendering.addProperty("texture", "test/sculk");
        raw.add("resourcefulbees:rendering/v1", rendering);
        JsonObject traits = new JsonObject();
        traits.addProperty("sculkCharge", chargeBound);
        JsonArray traitIds = new JsonArray();
        if (hasTrait) traitIds.add(SCULK.toString());
        traits.add("traits", traitIds);
        raw.add("resourcefulbees:trait/v1", traits);
        BeeDefinition definition = BeeDefinition.decode(defaults, new ResourceLocation("test:sculk_bee"), raw);
        EntityResourcefulBee result = new EntityResourcefulBee(world, definition) {};
        move(result, 0);
        result.setFlowerPos(FLOWER);
        return result;
    }

    private static void finish(EntityResourcefulBee bee, int pollinationTicks) {
        BeePollinationGoal goal = new BeePollinationGoal(bee);
        ReflectionHelper.setPrivateValue(BeePollinationGoal.class, goal, pollinationTicks, "pollinationTicks");
        goal.resetTask();
    }

    private static long seedFor(int charge, int bound) {
        for (long seed = 0; seed < 100000; seed++) {
            if (new Random(seed).nextInt(bound - 1) + 1 == charge) return seed;
        }
        throw new AssertionError("No seed for a reachable endpoint");
    }

    private static NBTTagCompound save(EntityResourcefulBee bee) {
        NBTTagCompound tag = new NBTTagCompound();
        bee.writeEntityToNBT(tag);
        return tag;
    }

    private static NBTTagList queue(EntityResourcefulBee bee) { return save(bee).getTagList(KEY, NBT.TAG_COMPOUND); }
    private static void assertNoQueue(EntityResourcefulBee bee) { assertFalse(save(bee).hasKey(KEY)); }

    /** Vanilla flower lookup only. The native cursor always sees an unloaded chunk; never bootstrap FFD block registries here. */
    private static final class PollinationWorld extends World {
        PollinationWorld(boolean remote) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "sculk-test"),
                    new WorldProviderSurface(), new Profiler(), remote);
            provider.setWorld(this);
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            assertEquals(FLOWER, pos);
            return Blocks.RED_FLOWER.getDefaultState();
        }
        @Override public boolean isBlockLoaded(BlockPos pos, boolean allowEmpty) { return allowEmpty && FLOWER.equals(pos); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
