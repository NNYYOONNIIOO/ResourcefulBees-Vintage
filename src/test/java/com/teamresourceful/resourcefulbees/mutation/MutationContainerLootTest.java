package com.teamresourceful.resourcefulbees.mutation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import org.junit.BeforeClass;
import org.junit.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.*;

public class MutationContainerLootTest {
    private static final String TABLE = "minecraft:chests/simple_dungeon";
    private static final long SEED = 9007199254740993L;
    private static final BlockPos ORIGIN = new BlockPos(0, 64, 0);
    private static final BlockPos NEAR = ORIGIN.down();
    private static final BlockPos FAR = ORIGIN.down(2);

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test
    public void signedLootSeedsReachNativeChestNbtExactly() throws ReflectiveOperationException {
        for (long seed : new long[] {SEED, Long.MIN_VALUE, Long.MAX_VALUE}) {
            assertChestLoot(",\"seed\":" + seed, seed);
        }
    }

    @Test
    public void missingAndZeroLootSeedsKeepTheUnseededDefault() throws ReflectiveOperationException {
        assertChestLoot("", 0L);
        assertChestLoot(",\"seed\":0", 0L);
    }

    @Test
    public void rejectsWrongTypeAndUnrepresentableLootSeeds() {
        for (String seed : new String[] {"1.5", "9223372036854775808", "-9223372036854775809", "\"4\"", "null"}) {
            JsonObject chest = lootChest(",\"seed\":" + seed);
            for (JsonObject raw : Arrays.asList(recipe(stone(), chest), recipe(chest, stone()))) {
                IllegalArgumentException invalid = assertThrows(IllegalArgumentException.class,
                        () -> MutationRecipeData.read(raw));
                assertTrue(invalid.getMessage(), invalid.getMessage().contains("container_loot.seed"));
            }
        }
    }

    @Test
    public void recipeSkipsNearWrongSeedAndConsumesOnlyTheMatchingChest() throws ReflectiveOperationException {
        MutationRecipes.Recipe recipe = bind(recipe(lootChest(",\"seed\":" + SEED), stone()));
        ChestPad pad = ChestPad.create();
        TileEntityChest near = pad.putChest(NEAR, TABLE, SEED - 1);
        pad.putChest(FAR, TABLE, SEED);

        assertTrue(recipe.apply(pad, ORIGIN));

        assertSame(near, pad.getTileEntity(NEAR));
        assertSame(Blocks.CHEST, pad.getBlockState(NEAR).getBlock());
        assertEquals(SEED - 1, near.writeToNBT(new NBTTagCompound()).getLong("LootTableSeed"));
        assertSame(Blocks.STONE, pad.getBlockState(FAR).getBlock());
        assertEquals(Arrays.asList(FAR, FAR), pad.writes);
        assertEquals("FDF", pad.rolls.toString());
    }

    @Test
    public void wrongTableOrNoPendingLootDoesNotConsumeOrRollForOutput() throws ReflectiveOperationException {
        JsonObject input = lootChest(",\"seed\":" + SEED);
        ChestPad pad = ChestPad.create();
        String otherTable = "minecraft:chests/abandoned_mineshaft";
        TileEntityChest near = pad.putChest(NEAR, otherTable, SEED);
        TileEntityChest far = pad.putChest(FAR, null, 0L);

        // Also check the action directly: allowing the shape in the decoder alone would consume NEAR.
        assertNull("The block ID must not bypass its loot predicate", MutationAction.read(input).consume(pad, ORIGIN));
        assertFalse(bind(recipe(input, stone())).apply(pad, ORIGIN));

        assertSame(near, pad.getTileEntity(NEAR));
        assertEquals(new ResourceLocation(otherTable), near.getLootTable());
        assertSame(far, pad.getTileEntity(FAR));
        assertTrue(pad.writes.isEmpty());
        assertEquals("F", pad.rolls.toString());
    }

    @Test
    public void unseededPredicateStillRequiresAChestWithPendingLoot() throws ReflectiveOperationException {
        ChestPad pad = ChestPad.create();
        pad.states.put(NEAR, Blocks.CHEST.getDefaultState()); // No tile at this position.
        TileEntityChest plain = pad.putChest(FAR, null, 0L);

        assertFalse(bind(recipe(lootChest(""), stone())).apply(pad, ORIGIN));

        assertNull(pad.getTileEntity(NEAR));
        assertSame(plain, pad.getTileEntity(FAR));
        assertTrue(pad.writes.isEmpty());
        assertEquals("F", pad.rolls.toString());
    }

    @Test
    public void omittedLootSeedMatchesOnlyZeroAndIsEquivalentToExplicitZero() throws ReflectiveOperationException {
        for (String seed : new String[] {"", ",\"seed\":0"}) {
            MutationRecipes.Recipe recipe = bind(recipe(lootChest(seed), stone()));
            ChestPad pad = ChestPad.create();
            pad.putChest(NEAR, TABLE, 1L);
            pad.putChest(FAR, TABLE, 0L);

            assertTrue(recipe.apply(pad, ORIGIN));
            assertEquals(Arrays.asList(FAR, FAR), pad.writes);
        }

        JsonObject duplicate = recipe(lootChest(""), stone());
        JsonObject explicitZero = recipe(lootChest(",\"seed\":0"), stone());
        duplicate.getAsJsonArray("mutations").add(explicitZero.getAsJsonArray("mutations").get(0));
        IllegalArgumentException invalid = assertThrows(IllegalArgumentException.class, () -> MutationRecipeData.read(duplicate));
        assertTrue(invalid.getMessage(), invalid.getMessage().contains("Duplicate mutation input"));
    }

    @Test
    public void otherBlockInputComponentsRemainUnsupported() {
        JsonObject nonChest = lootChest("");
        nonChest.getAsJsonObject("block").addProperty("id", "stone");
        JsonObject otherComponent = lootChest("");
        otherComponent.getAsJsonObject("block").add("components", new JsonParser().parse("{\"minecraft:custom_name\":\"other\"}"));
        for (JsonObject input : Arrays.asList(nonChest, otherComponent)) {
            assertThrows(IllegalArgumentException.class, () -> MutationRecipeData.read(recipe(input, stone())));
        }
    }

    private static MutationRecipes.Recipe bind(JsonObject raw) throws ReflectiveOperationException {
        // Bind just this recipe, without requiring other bundled registries or publishing a snapshot.
        Method bind = MutationRecipes.class.getDeclaredMethod("bind", ResourceLocation.class, JsonObject.class, boolean.class);
        bind.setAccessible(true);
        return (MutationRecipes.Recipe) bind.invoke(null, new ResourceLocation("r96:chest_input"), raw, false);
    }

    private static void assertChestLoot(String seedField, long expected) throws ReflectiveOperationException {
        MutationRecipeData parsed = MutationRecipeData.read(recipe(stone(), lootChest(seedField)));
        MutationAction action = MutationAction.read(parsed.entries.get(0).outputs.get(0));
        ChestPad pad = ChestPad.create();
        assertTrue(action.activate(pad, BlockPos.ORIGIN));
        assertSame(Blocks.CHEST, pad.getBlockState(BlockPos.ORIGIN).getBlock());
        NBTTagCompound tag = pad.getTileEntity(BlockPos.ORIGIN).writeToNBT(new NBTTagCompound());
        assertEquals(TABLE, tag.getString("LootTable"));
        assertEquals(expected != 0L, tag.hasKey("LootTableSeed", Constants.NBT.TAG_LONG));
        assertEquals(expected, tag.getLong("LootTableSeed"));
    }

    private static JsonObject recipe(JsonObject input, JsonObject output) {
        return new JsonParser().parse("{\"type\":\"resourcefulbees:mutation\",\"mutations\":[{"
                + "\"input\":" + input + ",\"outputs\":[" + output + "]}]}").getAsJsonObject();
    }

    private static JsonObject stone() {
        return new JsonParser().parse("{\"type\":\"block\",\"block\":{\"id\":\"stone\"}}").getAsJsonObject();
    }

    private static JsonObject lootChest(String seedField) {
        return new JsonParser().parse("{\"type\":\"block\",\"block\":{\"id\":\"chest\","
                + "\"components\":{\"minecraft:container_loot\":{\"loot_table\":\"" + TABLE + "\"" + seedField
                + "}}}}").getAsJsonObject();
    }

    private static final class ChestPad extends WorldServer {
        private Map<BlockPos, IBlockState> states;
        private Map<BlockPos, TileEntityChest> chests;
        private List<BlockPos> writes;
        private StringBuilder rolls;

        private ChestPad() { super(null, null, null, 0, null); }

        private static ChestPad create() throws ReflectiveOperationException {
            // Supply only the matching/placement boundary and RNG, without constructing a server or save.
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            ChestPad pad = (ChestPad)((Unsafe)field.get(null)).allocateInstance(ChestPad.class);
            pad.states = new HashMap<>();
            pad.chests = new HashMap<>();
            pad.writes = new ArrayList<>();
            pad.rolls = new StringBuilder();
            Field rand = World.class.getField("rand");
            rand.setAccessible(true);
            rand.set(pad, new Random(0L) {
                @Override public float nextFloat() { pad.rolls.append('F'); return 0.5F; }
                @Override public double nextDouble() { pad.rolls.append('D'); return 0.5D; }
            });
            return pad;
        }

        private TileEntityChest putChest(BlockPos pos, String table, long seed) {
            states.put(pos, Blocks.CHEST.getDefaultState());
            TileEntityChest chest = new TileEntityChest();
            chest.setPos(pos);
            if (table != null) chest.setLootTable(new ResourceLocation(table), seed);
            chests.put(pos, chest);
            return chest;
        }

        @Override public boolean isBlockLoaded(BlockPos pos) { return true; }

        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }

        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            writes.add(pos);
            if (state.getBlock() == Blocks.CHEST) putChest(pos, null, 0L);
            else chests.remove(pos);
            states.put(pos, state);
            return true;
        }

        @Override public TileEntity getTileEntity(BlockPos pos) { return chests.get(pos); }
    }
}
