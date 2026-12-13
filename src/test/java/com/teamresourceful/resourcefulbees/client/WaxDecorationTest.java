package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.testing.WaxTestRegistries;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockDoor;
import net.minecraft.block.BlockFence;
import net.minecraft.block.BlockFenceGate;
import net.minecraft.block.SoundType;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BlockModelShapes;
import net.minecraft.client.renderer.block.model.ModelBlockDefinition;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.ModelRotation;
import net.minecraft.client.renderer.block.model.Variant;
import net.minecraft.client.renderer.block.model.multipart.Multipart;
import net.minecraft.client.renderer.block.model.multipart.Selector;
import net.minecraft.client.renderer.block.statemap.BlockStateMapper;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemDoor;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.JsonUtils;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.event.furnace.FurnaceFuelBurnTimeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Registry and state/model checks using mapped 1.12.2 classes, without launching a client. */
public class WaxDecorationTest {
    private static final String DOMAIN = "resourcefulbees";
    private static final String FENCE = "waxed_fence";
    private static final String GATE = "waxed_fence_gate";
    private static final String DOOR = "waxed_door";
    private static final BlockPos POS = new BlockPos(0, 64, 0);

    @BeforeClass
    public static void registerWax() {
        WaxTestRegistries.register();
    }

    @Test
    public void recipesUseWaxedPlanksAndProduceRegisteredItems() throws IOException {
        assertCraft(FENCE, 3, "WSW", "WSW");
        assertCraft(GATE, 1, "SWS", "SWS");
        assertCraft(DOOR, 3, "WW", "WW", "WW");
        for (String name : new String[] { FENCE, GATE, DOOR }) {
            Block block = WaxContent.block(name);
            assertSame(block, ForgeRegistries.BLOCKS.getValue(id(name)));
            assertSame(SoundType.WOOD, block.getSoundType(block.getDefaultState(), null, POS, null));
            assertEquals(2.0F, block.getDefaultState().getBlockHardness(null, POS), 0.0F);
            assertEquals(3.0F, block.getExplosionResistance(null, POS, null, null), 0.0F);
            FurnaceFuelBurnTimeEvent fuel = new FurnaceFuelBurnTimeEvent(new ItemStack(item(name)), -1) {
                // FML's EventSubclassTransformer normally supplies this @Cancelable override.
                @Override public boolean isCancelable() { return true; }
            };
            WaxContent.furnaceFuel(fuel);
            assertEquals(name, 0, fuel.getBurnTime());
        }
        assertSame(item(FENCE), Item.getItemFromBlock(WaxContent.block(FENCE)));
        assertSame(item(GATE), Item.getItemFromBlock(WaxContent.block(GATE)));
        assertTrue(item(DOOR) instanceof ItemDoor);
    }

    @Test
    public void nativeFenceConnectionsAndGateWallRedstoneAndCollision() {
        TestWorld world = new TestWorld();
        IBlockState fence = WaxContent.block(FENCE).getDefaultState();
        IBlockState gate = WaxContent.block(GATE).getDefaultState().withProperty(BlockFenceGate.FACING, EnumFacing.NORTH);
        world.put(POS, fence);
        world.put(POS.north(), Blocks.OAK_FENCE.getDefaultState());
        world.put(POS.east(), gate);
        world.put(POS.west(), Blocks.NETHER_BRICK_FENCE.getDefaultState());
        IBlockState connected = fence.getActualState(world, POS);
        assertTrue(connected.getValue(BlockFence.NORTH));
        assertTrue(connected.getValue(BlockFence.EAST));
        assertFalse(connected.getValue(BlockFence.SOUTH));
        assertFalse(connected.getValue(BlockFence.WEST));
        world.put(POS.east(), gate.withProperty(BlockFenceGate.FACING, EnumFacing.EAST));
        assertFalse(fence.getActualState(world, POS).getValue(BlockFence.EAST));

        world.put(POS, gate);
        world.put(POS.west(), Blocks.COBBLESTONE_WALL.getDefaultState());
        assertTrue(gate.getActualState(world, POS).getValue(BlockFenceGate.IN_WALL));
        assertNotNull(gate.getCollisionBoundingBox(world, POS));
        world.powered = true;
        gate.neighborChanged(world, POS, Blocks.REDSTONE_BLOCK, POS.down());
        IBlockState opened = world.getBlockState(POS);
        assertTrue(opened.getValue(BlockFenceGate.OPEN));
        assertTrue(opened.getValue(BlockFenceGate.POWERED));
        assertNull(opened.getCollisionBoundingBox(world, POS));
        world.powered = false;
        opened.neighborChanged(world, POS, Blocks.REDSTONE_BLOCK, POS.down());
        assertSame(gate, world.getBlockState(POS));
    }

    @Test
    public void doorItemPlacesBothHalvesAndTheyShareStateAndPickItem() {
        TestWorld world = new TestWorld();
        world.put(POS.down(), Blocks.STONE.getDefaultState());
        EntityPlayer player = new EntityPlayer(world, new GameProfile(UUID.randomUUID(), "WaxTest")) {
            @Override public boolean isSpectator() { return false; }
            @Override public boolean isCreative() { return false; }
        };
        ItemStack stack = new ItemStack(item(DOOR));
        player.setHeldItem(EnumHand.MAIN_HAND, stack);
        assertEquals(EnumActionResult.SUCCESS, stack.getItem().onItemUse(player, world, POS.down(),
                EnumHand.MAIN_HAND, EnumFacing.UP, 0.25F, 1.0F, 0.5F));
        assertTrue(stack.isEmpty());
        Block door = WaxContent.block(DOOR);
        IBlockState lower = world.getBlockState(POS);
        IBlockState upper = world.getBlockState(POS.up());
        assertSame(door, lower.getBlock());
        assertSame(door, upper.getBlock());
        assertEquals(BlockDoor.EnumDoorHalf.LOWER, lower.getValue(BlockDoor.HALF));
        assertEquals(BlockDoor.EnumDoorHalf.UPPER, upper.getValue(BlockDoor.HALF));
        assertEquals(BlockDoor.EnumHingePosition.RIGHT, lower.getActualState(world, POS).getValue(BlockDoor.HINGE));
        assertEquals(BlockRenderLayer.CUTOUT, door.getBlockLayer());
        assertSame(item(DOOR), door.getItemDropped(lower, world.rand, 0));
        assertSame(Items.AIR, door.getItemDropped(upper, world.rand, 0));
        assertSame(item(DOOR), door.getPickBlock(upper, null, world, POS.up(), player).getItem());
        assertTrue(door.onBlockActivated(world, POS.up(), upper, player, EnumHand.MAIN_HAND, EnumFacing.NORTH, 0, 0, 0));
        assertTrue(upper.getActualState(world, POS.up()).getValue(BlockDoor.OPEN));
        assertEquals(EnumFacing.SOUTH, upper.getActualState(world, POS.up()).getValue(BlockDoor.FACING));
        assertTrue(door.onBlockActivated(world, POS.up(), upper, player, EnumHand.MAIN_HAND, EnumFacing.NORTH, 0, 0, 0));
        assertFalse(upper.getActualState(world, POS.up()).getValue(BlockDoor.OPEN));

        world.powered = true;
        upper.neighborChanged(world, POS.up(), Blocks.REDSTONE_BLOCK, POS.east());
        assertTrue(world.getBlockState(POS.up()).getValue(BlockDoor.POWERED));
        assertTrue(world.getBlockState(POS).getValue(BlockDoor.OPEN));
        world.powered = false;
        world.getBlockState(POS.up()).neighborChanged(world, POS.up(), Blocks.REDSTONE_BLOCK, POS.east());
        assertFalse(world.getBlockState(POS).getValue(BlockDoor.OPEN));
    }

    @Test
    public void forgeModelKeysResolveToAllArchivedGateAndDoorVariants() throws IOException {
        LegacyModels.registerWaxDecorationStateMappers();
        BlockStateMapper mapper = new BlockModelShapes(null).getBlockStateMapper();
        for (String name : new String[] { GATE, DOOR }) {
            ModelBlockDefinition definition = blockstate(name);
            JsonObject source = archivedBlockstate(name).getAsJsonObject("variants");
            Set<String> keys = new HashSet<>();
            for (ModelResourceLocation location : mapper.getVariants(WaxContent.block(name)).values()) {
                String key = location.getVariant();
                if (!keys.add(key)) continue;
                assertTrue(location.toString(), definition.hasVariant(key));
                assertVariant(source.getAsJsonObject(key), definition.getVariant(key).getVariantList().get(0));
            }
            assertEquals(source.entrySet().size(), keys.size());
            assertEquals(name.equals(GATE) ? 16 : 32, keys.size());
        }
    }

    @Test
    public void fenceMultipartRendersExactlyTheConnectedSides() throws IOException {
        Multipart multipart = blockstate(FENCE).getMultipartData();
        Block fence = WaxContent.block(FENCE);
        JsonArray source = archivedBlockstate(FENCE).getAsJsonArray("multipart");
        assertEquals(5, multipart.getSelectors().size());
        assertEquals(source.size(), multipart.getSelectors().size());
        for (int i = 0; i < source.size(); i++) {
            JsonObject part = source.get(i).getAsJsonObject();
            Selector selector = multipart.getSelectors().get(i);
            assertVariant(part.getAsJsonObject("apply"), selector.getVariantList().getVariantList().get(0));
            JsonObject condition = part.getAsJsonObject("when");
            for (IBlockState state : fence.getBlockState().getValidStates()) {
                boolean connected = condition == null || condition.entrySet().stream().allMatch(entry -> {
                    Object value = state.getValue(fence.getBlockState().getProperty(entry.getKey()));
                    return value.toString().equals(entry.getValue().getAsString());
                });
                assertEquals(state.toString(), connected, selector.getPredicate(fence.getBlockState()).apply(state));
            }
        }
    }

    private static JsonObject archivedBlockstate(String name) throws IOException {
        try (Reader reader = Files.newBufferedReader(Paths.get("upstream", "26.3", "generated", "assets", DOMAIN,
                "blockstates", name + ".json"), StandardCharsets.UTF_8)) {
            return new JsonParser().parse(reader).getAsJsonObject();
        }
    }

    private static void assertVariant(JsonObject source, Variant variant) throws IOException {
        assertNotNull(source);
        ResourceLocation model = variant.getModelLocation();
        assertEquals(source.get("model").getAsString(), model.toString());
        assertEquals(ModelRotation.getModelRotation(JsonUtils.getInt(source, "x", 0), JsonUtils.getInt(source, "y", 0)),
                variant.getRotation());
        assertEquals(JsonUtils.getBoolean(source, "uvlock", false), variant.isUvLock());
        try (Reader reader = resource("models/" + model.getResourcePath() + ".json")) {
            ResourceLocation parent = new ResourceLocation(new JsonParser().parse(reader).getAsJsonObject().get("parent").getAsString());
            assertNotNull(parent.toString(), WaxDecorationTest.class.getResource("/assets/" + parent.getResourceDomain()
                    + "/models/" + parent.getResourcePath() + ".json"));
        }
    }

    private static void assertCraft(String name, int count, String... pattern) throws IOException {
        try (Reader reader = resource("recipes/" + name + ".json")) {
            IRecipe recipe = CraftingHelper.getRecipe(new JsonParser().parse(reader).getAsJsonObject(), new JsonContext(DOMAIN));
            Item waxedPlanks = Item.getItemFromBlock(WaxContent.block("waxed_planks"));
            assertTrue(recipe.matches(grid(waxedPlanks, pattern), null));
            ItemStack output = recipe.getCraftingResult(grid(waxedPlanks, pattern));
            assertSame(item(name), output.getItem());
            assertEquals(count, output.getCount());
            assertFalse(recipe.matches(grid(Item.getItemFromBlock(Blocks.PLANKS), pattern), null));
        }
    }

    private static InventoryCrafting grid(Item plank, String[] pattern) {
        InventoryCrafting inventory = new InventoryCrafting(new Container() {
            @Override public boolean canInteractWith(EntityPlayer player) { return false; }
        }, 3, 3);
        for (int y = 0; y < pattern.length; y++) {
            for (int x = 0; x < pattern[y].length(); x++) {
                inventory.setInventorySlotContents(y * 3 + x, new ItemStack(pattern[y].charAt(x) == 'W' ? plank : Items.STICK));
            }
        }
        return inventory;
    }

    private static ModelBlockDefinition blockstate(String name) throws IOException {
        try (Reader reader = resource("blockstates/" + name + ".json")) {
            return ModelBlockDefinition.parseFromReader(reader, id(name));
        }
    }

    private static Reader resource(String path) {
        InputStream stream = WaxDecorationTest.class.getResourceAsStream("/assets/" + DOMAIN + "/" + path);
        assertNotNull(path, stream);
        return new InputStreamReader(stream, StandardCharsets.UTF_8);
    }

    private static ResourceLocation id(String path) { return new ResourceLocation(DOMAIN, path); }
    private static Item item(String name) {
        Item item = ForgeRegistries.ITEMS.getValue(id(name));
        assertNotNull(name, item);
        assertEquals(id(name), item.getRegistryName());
        return item;
    }

    /** Minimal in-memory state store; explicitly call neighbor updates under test. */
    private static final class TestWorld extends World {
        private final Map<BlockPos, IBlockState> states = new HashMap<>();
        private boolean powered;

        private TestWorld() { super(null, null, new WorldProviderSurface(), new Profiler(), false); }
        private void put(BlockPos pos, IBlockState state) { states.put(pos, state); }
        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) { put(pos, state); return true; }
        @Override public BlockPos getSpawnPoint() { return POS; }
        @Override public boolean isBlockPowered(BlockPos pos) { return powered; }
        @Override public void notifyNeighborsOfStateChange(BlockPos pos, Block block, boolean observers) { }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
