package com.teamresourceful.resourcefulbees.mutation;

import com.google.gson.JsonObject;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.entity.passive.EntityMooshroom;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import org.junit.BeforeClass;
import org.junit.Test;
import sun.misc.Unsafe;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.*;

public class R85MutationEntityTargetTest {
    private static final BlockPos ORIGIN = new BlockPos(8, 70, 8);
    private static final BlockPos NEAR = ORIGIN.down();
    private static final BlockPos FAR = ORIGIN.down(2);
    private static final ResourceLocation RED_MUSHROOM = new ResourceLocation("resourcefulbees:mutations/red_mushroom");
    private static MutationRecipes.Recipe recipe;

    @BeforeClass public static void loadBundledRecipe() throws IOException, ReflectiveOperationException {
        Bootstrap.register();
        // Keep the original recipe; mask unrelated recipes that need FFD's full registration lifecycle.
        JsonObject otherType = new JsonObject();
        otherType.addProperty("type", "minecraft:crafting_shaped");
        Map<ResourceLocation, JsonObject> index = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(R85MutationEntityTargetTest.class
                .getResourceAsStream("/resourcefulbees-port/mutations/index.txt"), StandardCharsets.UTF_8))) {
            for (String name; (name = reader.readLine()) != null;) {
                if (name.isEmpty()) continue;
                ResourceLocation id = new ResourceLocation("resourcefulbees", "mutations/" + name.substring(0, name.length() - 5));
                if (!id.equals(RED_MUSHROOM)) index.put(id, otherType);
            }
        }
        MutationRecipes.Snapshot prepared = MutationRecipes.prepare(index);
        Field recipes = MutationRecipes.Snapshot.class.getDeclaredField("recipes");
        recipes.setAccessible(true);
        recipe = (MutationRecipes.Recipe) ((Map<?, ?>) recipes.get(prepared)).get(RED_MUSHROOM);
        assertNotNull(recipe);
        assertTrue(recipe.active());
    }

    @Test public void zeroHealthCowIsStillConsumableBeforeRemoval() throws ReflectiveOperationException {
        Pad world = Pad.create();
        EntityCow dying = dyingCow(world);
        assertTrue("A still-present cow in the death animation must match", recipe.apply(world, ORIGIN));
        assertTrue("The input must be marked for removal", dying.isDead);
        assertMooshroom(world, NEAR);
    }

    @Test public void zeroHealthCowIsNotSkippedInFavorOfTheNextCow() throws ReflectiveOperationException {
        Pad world = Pad.create();
        EntityCow dying = dyingCow(world);
        EntityCow healthy = world.add(new EntityCow(world), FAR);
        // Both occupy the same chunk section; exercise the native query's order, not a sorted mock list.
        assertEquals(Arrays.asList(dying, healthy), world.getEntitiesWithinAABB(Entity.class,
                new AxisAlignedBB(ORIGIN).expand(0, -2, 0), entity -> true));
        assertTrue(recipe.apply(world, ORIGIN));
        assertMooshroom(world, NEAR);
        assertTrue(dying.isDead);
        assertTrue("The second cow must not be consumed", healthy.isEntityAlive());
    }

    @Test public void normalCowAtTheFarCellStillMutates() throws ReflectiveOperationException {
        Pad world = Pad.create();
        EntityCow healthy = world.add(new EntityCow(world), FAR);
        assertTrue(recipe.apply(world, ORIGIN));
        assertTrue(healthy.isDead);
        assertMooshroom(world, FAR);
    }

    @Test public void removedWrongTypeAndOutsideColumnDoNotConsumeOrDrawAnOutput() throws ReflectiveOperationException {
        Pad world = Pad.create();
        EntityCow removed = world.add(new EntityCow(world), NEAR);
        removed.setDead(); // The 1.12 chunk entry can still exist until normal world cleanup.
        EntityPig pig = world.add(new EntityPig(world), NEAR);
        EntityCow beside = world.add(new EntityCow(world), NEAR.east());
        EntityCow below = world.add(new EntityCow(world), FAR.down(2));
        assertEquals(Arrays.asList(removed, pig), world.getEntitiesWithinAABB(Entity.class,
                new AxisAlignedBB(ORIGIN).expand(0, -2, 0), entity -> true));
        assertFalse(recipe.apply(world, ORIGIN));
        assertTrue(pig.isEntityAlive());
        assertTrue(beside.isEntityAlive());
        assertTrue(below.isEntityAlive());
        assertTrue(world.spawned.isEmpty());
        assertTrue(world.events.isEmpty());
        assertEquals("FF", world.rolls.toString()); // Input rolls only: grass, then cow.
    }

    private static EntityCow dyingCow(Pad world) {
        EntityCow cow = world.add(new EntityCow(world), NEAR);
        cow.setHealth(0);
        cow.deathTime = 1;
        assertFalse(cow.isEntityAlive());
        assertFalse(cow.isDead);
        return cow;
    }

    private static void assertMooshroom(Pad world, BlockPos target) {
        assertEquals(1, world.spawned.size());
        Entity output = world.spawned.get(0);
        assertEquals(EntityMooshroom.class, output.getClass());
        assertTrue(output.isEntityAlive());
        assertEquals("Output Y must come from the first matching cow", target.getY(), output.posY, 0D);
        assertEquals(Collections.singletonList(target.down()), world.events);
        assertEquals("FFDF", world.rolls.toString()); // Two input rolls, one weight draw, then output chance.
    }

    private static final class Pad extends WorldServer {
        private Chunk chunk;
        private List<Entity> spawned;
        private List<BlockPos> events;
        private StringBuilder rolls;

        private Pad() { super(null, null, null, 0, null); }

        static Pad create() throws ReflectiveOperationException {
            // Use real World/Chunk AABB enumeration and entities without starting a server or creating a save.
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            Pad world = (Pad) ((Unsafe) field.get(null)).allocateInstance(Pad.class);
            world.spawned = new ArrayList<>();
            world.events = new ArrayList<>();
            world.rolls = new StringBuilder();
            world.setWorldField("provider", new WorldProviderSurface());
            world.setWorldField("profiler", new Profiler());
            world.setWorldField("rand", new Random() {
                @Override public float nextFloat() { world.rolls.append('F'); return .5F; }
                @Override public double nextDouble() { world.rolls.append('D'); return .5D; }
            });
            world.chunk = new Chunk(world, 0, 0);
            return world;
        }

        private void setWorldField(String name, Object value) throws ReflectiveOperationException {
            Field field = World.class.getField(name);
            field.setAccessible(true);
            field.set(this, value);
        }

        <T extends Entity> T add(T entity, BlockPos pos) {
            entity.setPosition(pos.getX() + .5D, pos.getY(), pos.getZ() + .5D);
            chunk.addEntity(entity);
            return entity;
        }

        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return x == 0 && z == 0; }
        @Override public Chunk getChunkFromChunkCoords(int x, int z) { return chunk; }
        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            throw new AssertionError("Unexpected block write in cow mutation at " + pos);
        }
        @Override public boolean spawnEntity(Entity entity) { spawned.add(entity); return true; }
        @Override public void playEvent(int type, BlockPos pos, int data) {
            assertEquals(2005, type);
            assertEquals(0, data);
            events.add(pos.toImmutable());
        }
    }
}
