package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonNull;
import com.google.gson.JsonParser;
import net.minecraft.block.BlockCrops;
import net.minecraft.block.BlockFurnace;
import net.minecraft.block.BlockQuartz;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagByteArray;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLong;
import net.minecraft.nbt.NBTTagLongArray;
import net.minecraft.nbt.NBTTagShort;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Regression coverage for the pinned 26.3 block-location predicate projection onto Forge 1.12.2. */
public class BeeSpawnBlockPredicateTest {
    private static final BlockPos AT = new BlockPos(8, 64, 8);

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void absentAndNullAreUnconstrainedWhileEmptyPredicatesCheckLoadedCells() {
        for (BiPredicate<World, BlockPos> predicate : Arrays.asList(
                BeeSpawnBlockPredicate.parse(null, Collections.emptyMap()),
                BeeSpawnBlockPredicate.parse(JsonNull.INSTANCE, Collections.emptyMap()))) {
            Grid world = new Grid();
            assertTrue(predicate.test(world, AT));
            assertEquals(0, world.loadChecks);
            assertEquals(0, world.blockReads);
            assertEquals(0, world.tileReads);
        }
        for (BiPredicate<World, BlockPos> predicate : Arrays.asList(
                parse("{}"), parse("{\"unknownFutureField\":true}"), parse("{\"nbt\":null}"))) {
            Grid world = new Grid();
            assertTrue(predicate.test(world, AT));
            assertEquals(1, world.loadChecks);
            assertEquals(1, world.blockReads);
            assertEquals(0, world.tileReads);
        }
    }

    @Test public void blockIdsAndIdListsMatchTheActualBlockIdentity() {
        Grid world = new Grid();
        world.state = Blocks.STONE.getDefaultState();
        assertTrue(matches(world, "{\"blocks\":\"minecraft:stone\"}"));
        assertFalse(matches(world, "{\"blocks\":\"minecraft:dirt\"}"));
        assertTrue(matches(world, "{\"blocks\":[\"minecraft:dirt\",\"minecraft:stone\"]}"));
        assertFalse(matches(world, "{\"blocks\":[]}"));
        assertFalse(matches(world, "{\"blocks\":\"test:unregistered_block\"}"));
    }

    @Test public void blockTagsExpandAndEmptyOrUnknownTagsStayDistinct() {
        Grid world = new Grid();
        world.state = Blocks.STONE.getDefaultState();
        ResourceLocation tag = id("test:substrates");
        Map<ResourceLocation, Set<ResourceLocation>> tags = Collections.singletonMap(tag,
                new LinkedHashSet<>(Arrays.asList(id("minecraft:dirt"), id("minecraft:stone"))));
        assertTrue(parse("{\"blocks\":\"#test:substrates\"}", tags).test(world, AT));

        Map<ResourceLocation, Set<ResourceLocation>> empty = Collections.singletonMap(id("test:empty"),
                Collections.emptySet());
        Grid untouched = new Grid();
        assertFalse(parse("{\"blocks\":\"#test:empty\"}", empty).test(untouched, AT));
        assertEquals(0, untouched.blockReads);
        assertFalse(matches(untouched, "{\"blocks\":[]}"));
        assertThrows(BeeSpawnRules.Unsupported.class,
                () -> parse("{\"blocks\":\"#test:missing\"}", Collections.emptyMap()));
    }

    @Test public void statePropertiesComposeWithBlockIdentityAndInclusiveRanges() {
        Grid world = new Grid();
        world.state = Blocks.WHEAT.getDefaultState().withProperty(BlockCrops.AGE, 4);
        assertTrue(matches(world, "{\"blocks\":\"minecraft:wheat\",\"state\":{\"age\":\"4\"}}"));
        assertTrue(matches(world, "{\"state\":{\"age\":{\"min\":\"3\",\"max\":\"5\"}}}"));
        assertFalse(matches(world, "{\"state\":{\"age\":\"3\"}}"));
        assertFalse(matches(world, "{\"blocks\":\"minecraft:stone\",\"state\":{\"age\":\"4\"}}"));
    }

    @Test public void quartzAndFurnaceAliasesExposeTheirModernStateProperties() {
        Grid world = new Grid();
        world.state = Blocks.QUARTZ_BLOCK.getDefaultState().withProperty(BlockQuartz.VARIANT,
                BlockQuartz.EnumType.LINES_Z);
        assertTrue(matches(world, "{\"state\":{\"axis\":\"z\"}}"));
        assertFalse(matches(world, "{\"state\":{\"axis\":\"x\"}}"));

        world.state = Blocks.LIT_FURNACE.getDefaultState().withProperty(BlockFurnace.FACING, EnumFacing.EAST);
        assertTrue(matches(world, "{\"state\":{\"lit\":\"true\",\"facing\":\"east\"}}"));
        assertFalse(matches(world, "{\"state\":{\"lit\":\"false\"}}"));
    }

    @Test public void jsonCompoundAndListNbtMatchRecursivelyAsPartialConstraints() {
        Grid world = new Grid();
        world.tile = new DataTile(nestedInventory());
        assertTrue(matches(world, "{\"nbt\":{\"owner\":\"apiary\",\"items\":[{\"id\":\"minecraft:comb\"}]}}"));
        assertTrue(matches(world, "{\"nbt\":{\"nested\":{\"level\":3}}}"));
        assertTrue(matches(world, "{\"nbt\":{\"items\":[{\"id\":\"minecraft:comb\",\"Count\":1}]}}"));
        assertFalse(matches(world, "{\"nbt\":{\"items\":[{\"id\":\"minecraft:comb\"},"
                + "{\"id\":\"minecraft:comb\"},{\"id\":\"minecraft:comb\"}]}}"));
    }

    @Test public void jsonCompoundNbtMatchesFixedCodecNumericWidthsWithoutChangingSnbt() {
        Grid world = new Grid();
        NBTTagCompound actual = new NBTTagCompound();
        actual.setByte("small", (byte) 1);
        actual.setShort("medium", (short) 128);
        actual.setInteger("whole", 32768);
        actual.setLong("large", 2147483648L);
        actual.setFloat("exactFloat", .25F);
        actual.setDouble("roundedFloat", .1D);
        actual.setBoolean("flag", true);
        actual.setInteger("int", 1);
        actual.setDouble("double", 1D);
        NBTTagList array = new NBTTagList();
        array.appendTag(new NBTTagByte((byte) 1));
        array.appendTag(new NBTTagByte((byte) 2));
        actual.setTag("array", array);
        world.tile = new DataTile(actual);
        assertTrue(matches(world, "{\"nbt\":{\"small\":1,\"medium\":128,\"whole\":32768,"
                + "\"large\":2147483648,\"exactFloat\":0.25,\"roundedFloat\":0.1,\"flag\":true,\"array\":[1,2]}}"));
        assertTrue(matches(world, "{\"nbt\":{\"small\":1.0}}"));
        assertFalse(matches(world, "{\"nbt\":{\"int\":1}}"));
        assertFalse(matches(world, "{\"nbt\":{\"double\":1.0}}"));
        assertTrue(matches(world, "{\"nbt\":\"{small:1b,int:1,double:1.0d}\"}"));
        assertFalse(matches(world, "{\"nbt\":\"{small:1}\"}"));

        assertThrows(BeeSpawnRules.Unsupported.class, () -> parse("{\"nbt\":{\"mixed\":[1,128]}}"));
        assertThrows(BeeSpawnRules.Unsupported.class, () -> parse("{\"nbt\":{\"mixed\":[1,\"1\"]}}"));
        assertThrows(BeeSpawnRules.Unsupported.class, () -> parse("{\"nbt\":{\"nullValue\":null}}"));
    }

    @Test public void snbtSupportsScalarTypesQuotedStringsAndTypedArrays() {
        Grid world = new Grid();
        NBTTagCompound actual = new NBTTagCompound();
        actual.setTag("byte", new NBTTagByte((byte) 1));
        actual.setTag("short", new NBTTagShort((short) 2));
        actual.setTag("int", new NBTTagInt(3));
        actual.setTag("long", new NBTTagLong(4L));
        actual.setTag("float", new NBTTagFloat(1.25F));
        actual.setTag("double", new NBTTagDouble(2.5D));
        actual.setTag("plain", new NBTTagString("bee"));
        actual.setTag("quoted", new NBTTagString("1"));
        actual.setTag("scientific", new NBTTagDouble(1000D));
        actual.setTag("bytes", new NBTTagByteArray(new byte[]{1, 2}));
        actual.setTag("ints", new NBTTagIntArray(new int[]{3, 4}));
        actual.setTag("longs", new NBTTagLongArray(new long[]{5L, 6L}));
        world.tile = new DataTile(actual);
        assertTrue(matches(world, "{\"nbt\":\"{byte:1b,short:2s,int:3,long:4L,float:1.25f,double:2.5d,"
                + "plain:bee,quoted:'1',scientific:1e3,bytes:[B;1B,2B],ints:[I;3,4],longs:[L;5L,6L]}\"}"));
    }

    @Test public void snbtListsUseUnorderedSubsetMembershipAndRequireEnoughEntries() {
        Grid world = new Grid();
        world.tile = new DataTile(nestedInventory());
        assertTrue(matches(world, "{\"nbt\":\"{items:[{id:'minecraft:comb',Count:1b},"
                + "{id:'minecraft:glass_bottle'}]}\"}"));
        assertFalse(matches(world, "{\"nbt\":\"{items:[{id:'minecraft:missing'}]}\"}"));
    }

    @Test public void snbtRejectsNumericOverflowInsteadOfTreatingItAsAString() {
        for (String value : new String[]{"128b", "-129b", "32768s", "2147483648", "9223372036854775808L",
                "1e1000", "3.5e100f"}) {
            assertThrows("overflow must not become a string: " + value, BeeSpawnRules.Unsupported.class,
                    () -> parse("{\"nbt\":\"{value:" + value + "}\"}"));
        }
    }

    @Test public void snbtRejectsMixedListsExpressionsAndUnsupportedEscapes() {
        assertThrows(BeeSpawnRules.Unsupported.class, () -> parse("{\"nbt\":\"{mixed:[1,'two']}\"}"));
        assertThrows(BeeSpawnRules.Unsupported.class, () -> parse("{\"nbt\":\"{value:(1)}\"}"));
        assertThrows(BeeSpawnRules.Unsupported.class, () -> parse("{\"nbt\":\"{value:'line\\\\nfeed'}\"}"));
    }

    @Test public void nonemptyComponentsAndPredicatesCannotBeProjectedButEmptyMapsCan() {
        Grid world = new Grid();
        assertTrue(matches(world, "{\"components\":{},\"predicates\":{}}"));
        assertThrows(BeeSpawnRules.Unsupported.class,
                () -> parse("{\"components\":{\"minecraft:custom_data\":{}}}"));
        assertThrows(BeeSpawnRules.Unsupported.class,
                () -> parse("{\"predicates\":{\"minecraft:custom_data\":{}}}"));
        assertThrows(IllegalArgumentException.class, () -> parse("{\"components\":[]}"));
    }

    @Test public void unloadedCellsNeverReadBlockOrTileState() {
        Grid world = new Grid();
        world.loaded = false;
        for (BiPredicate<World, BlockPos> predicate : Arrays.asList(parse("{}"), parse("{\"nbt\":{}}"))) {
            assertFalse(predicate.test(world, AT));
        }
        assertEquals(2, world.loadChecks);
        assertEquals(0, world.blockReads);
        assertEquals(0, world.tileReads);
    }

    @Test public void nbtRequiresATileEvenWhenTheExpectedCompoundIsEmpty() {
        Grid world = new Grid();
        assertFalse(matches(world, "{\"nbt\":{}}"));
        assertEquals(1, world.tileReads);
        world.tile = new DataTile(new NBTTagCompound());
        assertTrue(matches(world, "{\"nbt\":{}}"));
        assertTrue(matches(world, "{\"nbt\":\"{}\"}"));

        Grid noNbt = new Grid();
        assertTrue(matches(noNbt, "{}"));
        assertEquals(0, noNbt.tileReads);
    }

    @Test public void malformedBlockAndNbtShapesAreRejectedAtParseTime() {
        assertThrows(IllegalArgumentException.class, () -> parse("{\"blocks\":12}"));
        assertThrows(IllegalArgumentException.class, () -> parse("{\"nbt\":12}"));
        assertThrows(IllegalArgumentException.class, () -> parse("{\"nbt\":\"not_a_compound\"}"));
    }

    private static NBTTagCompound nestedInventory() {
        NBTTagCompound data = new NBTTagCompound();
        data.setString("owner", "apiary");
        data.setString("ignored", "extra field");
        NBTTagCompound nested = new NBTTagCompound();
        nested.setByte("level", (byte) 3);
        nested.setString("extra", "kept by subset comparison");
        data.setTag("nested", nested);
        NBTTagList items = new NBTTagList();
        NBTTagCompound comb = new NBTTagCompound();
        comb.setString("id", "minecraft:comb");
        comb.setByte("Count", (byte) 1);
        comb.setString("display", "extra");
        NBTTagCompound bottle = new NBTTagCompound();
        bottle.setString("id", "minecraft:glass_bottle");
        bottle.setByte("Count", (byte) 2);
        items.appendTag(comb);
        items.appendTag(bottle);
        data.setTag("items", items);
        return data;
    }

    private static boolean matches(Grid world, String json) { return parse(json).test(world, AT); }

    private static BiPredicate<World, BlockPos> parse(String json) {
        return parse(json, Collections.emptyMap());
    }

    private static BiPredicate<World, BlockPos> parse(String json, Map<ResourceLocation, Set<ResourceLocation>> tags) {
        return BeeSpawnBlockPredicate.parse(new JsonParser().parse(json), tags);
    }

    private static ResourceLocation id(String value) { return new ResourceLocation(value); }

    private static final class Grid extends World {
        IBlockState state = Blocks.STONE.getDefaultState();
        TileEntity tile;
        boolean loaded = true;
        int loadChecks, blockReads, tileReads;

        Grid() {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                    "block-predicate-test"), new WorldProviderSurface(), new Profiler(), true);
        }

        @Override public boolean isBlockLoaded(BlockPos pos) {
            assertEquals(AT, pos);
            loadChecks++;
            return loaded;
        }
        @Override public IBlockState getBlockState(BlockPos pos) {
            assertEquals(AT, pos);
            assertTrue("Must not read an unloaded block", loaded);
            blockReads++;
            return state;
        }
        @Override public TileEntity getTileEntity(BlockPos pos) {
            assertEquals(AT, pos);
            assertTrue("Must not read an unloaded tile", loaded);
            tileReads++;
            return tile;
        }
        @Override protected IChunkProvider createChunkProvider() {
            throw new AssertionError("Predicate must not create a chunk provider");
        }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return loaded; }
    }

    private static final class DataTile extends TileEntity {
        private final NBTTagCompound data;

        DataTile(NBTTagCompound data) { this.data = data; }

        @Override public NBTTagCompound writeToNBT(NBTTagCompound ignored) { return data.copy(); }
    }
}
