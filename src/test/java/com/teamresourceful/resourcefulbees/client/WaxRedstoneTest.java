package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import com.teamresourceful.resourcefulbees.testing.WaxTestRegistries;
import net.minecraft.block.Block;
import net.minecraft.block.BlockButton;
import net.minecraft.block.BlockPressurePlate;
import net.minecraft.block.BlockTrapDoor;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BlockModelShapes;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelBlockDefinition;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.ModelRotation;
import net.minecraft.client.renderer.block.model.Variant;
import net.minecraft.client.renderer.block.statemap.BlockStateMapper;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.projectile.EntityTippedArrow;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.EntitySelectors;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.JsonUtils;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.AxisAlignedBB;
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
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class WaxRedstoneTest {
    private static final String DOMAIN = "resourcefulbees";
    private static final String BUTTON = "waxed_button";
    private static final String PLATE = "waxed_pressure_plate";
    private static final String TRAPDOOR = "waxed_trapdoor";
    private static final String[] NAMES = {BUTTON, PLATE, TRAPDOOR};
    private static final BlockPos POS = new BlockPos(0, 64, 0);

    @BeforeClass public static void registerWax() { WaxTestRegistries.register(); }

    @Test
    public void archivedRecipesUseOnlyWaxedPlanksAndDropTheRegisteredItems() throws IOException {
        assertRecipe(BUTTON, 1, 7);
        assertRecipe(PLATE, 1, 4, 5);
        assertRecipe(TRAPDOOR, 2, 3, 4, 5, 6, 7, 8);
        Item planks = Item.getItemFromBlock(WaxContent.block("waxed_planks"));
        assertFalse(recipe(PLATE).matches(grid(planks, 0, 3), null));
        assertFalse(recipe(TRAPDOOR).matches(grid(planks, 0, 1, 3, 4, 6, 7), null));

        TestWorld world = new TestWorld();
        for (String name : NAMES) {
            ResourceLocation id = new ResourceLocation(DOMAIN, name);
            Block block = WaxContent.block(name);
            IBlockState state = block.getDefaultState();
            Item item = Item.getItemFromBlock(block);
            assertSame(block, ForgeRegistries.BLOCKS.getValue(id));
            assertEquals(id, item.getRegistryName());
            assertSame(item, ForgeRegistries.ITEMS.getValue(id));
            assertSame(item, block.getItemDropped(state, world.rand, 0));
            assertSame(CreativeTabs.REDSTONE, item.getCreativeTab());
            assertSame(SoundType.WOOD, block.getSoundType(state, world, POS, null));
            assertSame(MapColor.WOOD, state.getMapColor(world, POS));
            assertEquals(2.0F, state.getBlockHardness(world, POS), 0.0F);
            assertEquals(3.0F, block.getExplosionResistance(world, POS, null, null), 0.0F);
            FurnaceFuelBurnTimeEvent fuel = new FurnaceFuelBurnTimeEvent(new ItemStack(item), -1) {
                @Override public boolean isCancelable() { return true; }
            };
            WaxContent.furnaceFuel(fuel);
            assertEquals(0, fuel.getBurnTime());
        }
    }

    @Test
    public void buttonPressesByHandOrArrowAndReschedulesWhileArrowRemains() {
        TestWorld world = new TestWorld();
        Block button = WaxContent.block(BUTTON);
        assertFalse(button.canPlaceBlockOnSide(world, POS, EnumFacing.NORTH));
        world.setBlockState(POS.south(), Blocks.STONE.getDefaultState());
        assertTrue(button.canPlaceBlockOnSide(world, POS, EnumFacing.NORTH));
        IBlockState off = button.getStateForPlacement(world, POS, EnumFacing.NORTH, 0, 0, 0, 0, null);
        assertEquals(EnumFacing.NORTH, off.getValue(BlockButton.FACING));
        assertNull(off.getCollisionBoundingBox(world, POS));
        world.setBlockState(POS, off);

        assertTrue(button.onBlockActivated(world, POS, off, null, EnumHand.MAIN_HAND, EnumFacing.NORTH, 0, 0, 0));
        IBlockState on = world.getBlockState(POS);
        assertTrue(on.getValue(BlockButton.POWERED));
        assertEquals(30, world.delay);
        assertEquals(15, on.getWeakPower(world, POS, EnumFacing.EAST));
        assertEquals(15, on.getStrongPower(world, POS, EnumFacing.NORTH));
        assertEquals(0, on.getStrongPower(world, POS, EnumFacing.SOUTH));
        assertTrue(world.notified.contains(POS.south()));
        button.updateTick(world, POS, on, world.rand);
        assertSame(off, world.getBlockState(POS));
        assertEquals(0, off.getWeakPower(world, POS, EnumFacing.EAST));

        EntityTippedArrow arrow = new EntityTippedArrow(world);
        arrow.setPosition(0.5, 64.5, 0.95);
        world.entities.add(arrow);
        button.onEntityCollidedWithBlock(world, POS, off, arrow);
        assertSame(on, world.getBlockState(POS));
        world.delay = -1;
        button.updateTick(world, POS, on, world.rand);
        assertSame(on, world.getBlockState(POS));
        assertEquals(30, world.delay);
        world.entities.clear();
        button.updateTick(world, POS, on, world.rand);
        assertSame(off, world.getBlockState(POS));
    }

    @Test
    public void plateSensesNonLivingEntitiesAtTheArchivedTouchBounds() {
        TestWorld world = new TestWorld();
        Block plate = WaxContent.block(PLATE);
        IBlockState off = plate.getDefaultState();
        assertFalse(plate.canPlaceBlockAt(world, POS));
        world.setBlockState(POS.down(), Blocks.STONE.getDefaultState());
        assertTrue(plate.canPlaceBlockAt(world, POS));
        assertNull(off.getCollisionBoundingBox(world, POS));
        world.setBlockState(POS, off);

        EntityItem item = new EntityItem(world, -0.07, 64, 0.5);
        world.entities.add(item);
        plate.onEntityCollidedWithBlock(world, POS, off, item);
        assertSame(off, world.getBlockState(POS));
        // Max X is now 1.5/16: inside the 26.3 touch box, outside 1.12's stock 2/16 margin.
        item.setPosition(-0.03125, 64, 0.5);
        plate.onEntityCollidedWithBlock(world, POS, off, item);
        IBlockState on = world.getBlockState(POS);
        assertTrue(on.getValue(BlockPressurePlate.POWERED));
        assertEquals(15, on.getWeakPower(world, POS, EnumFacing.EAST));
        assertEquals(15, on.getStrongPower(world, POS, EnumFacing.UP));
        assertEquals(0, on.getStrongPower(world, POS, EnumFacing.EAST));
        assertTrue(world.notified.contains(POS.down()));
        assertEquals(20, world.delay);
        world.entities.clear();
        plate.updateTick(world, POS, on, world.rand);
        assertSame(off, world.getBlockState(POS));
    }

    @Test
    public void dryTrapdoorKeepsItsFacingAndHalfWhenHandOrRedstoneTogglesIt() {
        TestWorld world = new TestWorld();
        Block trapdoor = WaxContent.block(TRAPDOOR);
        IBlockState placed = trapdoor.getStateForPlacement(world, POS, EnumFacing.EAST, 0, 0.75F, 0, 0, null);
        assertEquals(BlockTrapDoor.DoorHalf.TOP, placed.getValue(BlockTrapDoor.HALF));
        assertEquals(EnumFacing.EAST, placed.getValue(BlockTrapDoor.FACING));
        assertEquals(new AxisAlignedBB(0, 13 / 16.0, 0, 1, 1, 1), placed.getCollisionBoundingBox(world, POS));
        world.setBlockState(POS, placed);
        assertTrue(trapdoor.onBlockActivated(world, POS, placed, null, EnumHand.MAIN_HAND, EnumFacing.EAST, 0, 0, 0));
        IBlockState open = placed.withProperty(BlockTrapDoor.OPEN, true);
        assertSame(open, world.getBlockState(POS));
        assertEquals(new AxisAlignedBB(0, 0, 0, 3 / 16.0, 1, 1), open.getCollisionBoundingBox(world, POS));
        assertTrue(trapdoor.onBlockActivated(world, POS, open, null, EnumHand.MAIN_HAND, EnumFacing.EAST, 0, 0, 0));
        assertSame(placed, world.getBlockState(POS));
        world.powered = true;
        placed.neighborChanged(world, POS, Blocks.REDSTONE_BLOCK, POS.east());
        assertSame(open, world.getBlockState(POS));
        world.powered = false;
        open.neighborChanged(world, POS, Blocks.REDSTONE_BLOCK, POS.east());
        assertSame(placed, world.getBlockState(POS));
    }

    @Test
    public void generatedVariantsAndItemModelsResolveToTheArchivedApplications() throws IOException {
        LegacyModels.registerWaxDecorationStateMappers();
        BlockStateMapper mapper = new BlockModelShapes(null).getBlockStateMapper();
        for (String name : NAMES) {
            ResourceLocation id = new ResourceLocation(DOMAIN, name);
            String blockstate = "blockstates/" + name + ".json";
            JsonObject archived = archive(blockstate).getAsJsonObject("variants");
            try (Reader reader = resource(blockstate)) {
                ModelBlockDefinition definition = ModelBlockDefinition.parseFromReader(reader, id);
                Block block = WaxContent.block(name);
                Set<String> variants = new HashSet<>();
                for (Map.Entry<IBlockState, ModelResourceLocation> entry : mapper.getVariants(block).entrySet()) {
                    String key = entry.getValue().getVariant();
                    IBlockState state = entry.getKey();
                    IBlockState decoded = block.getStateFromMeta(block.getMetaFromState(state));
                    // Metadata here is dry 1.12 state; FFD's injected water state is not tested.
                    decoded.getProperties().forEach((property, value) -> {
                        if (!property.getName().equals("waterlogged")) assertEquals(value, state.getValue(property));
                    });
                    if (!variants.add(key)) continue;
                    assertTrue(key, definition.hasVariant(key));
                    Variant variant = definition.getVariant(key).getVariantList().get(0);
                    JsonObject expected = archived.getAsJsonObject(name.equals(BUTTON) ? buttonSourceKey(key) : key);
                    assertNotNull(key, expected);
                    assertEquals(new ResourceLocation(expected.get("model").getAsString()), variant.getModelLocation());
                    assertEquals(ModelRotation.getModelRotation(JsonUtils.getInt(expected, "x", 0), JsonUtils.getInt(expected, "y", 0)),
                            variant.getRotation());
                    assertEquals(JsonUtils.getBoolean(expected, "uvlock", false), variant.isUvLock());
                    assertBlockModel(variant.getModelLocation());
                }
                assertEquals(name.equals(BUTTON) ? 12 : archived.entrySet().size(), variants.size());
            }
            try (Reader reader = resource("models/item/" + name + ".json")) {
                String parent = parse(reader).get("parent").getAsString();
                assertEquals(archive("items/" + name + ".json").getAsJsonObject("model").get("model").getAsString(), parent);
                assertBlockModel(new ResourceLocation(parent));
            }
        }
    }

    private static String buttonSourceKey(String key) {
        if (key.startsWith("facing=up,")) return key.replace("facing=up,", "face=floor,facing=north,");
        if (key.startsWith("facing=down,")) return key.replace("facing=down,", "face=ceiling,facing=north,");
        return "face=wall," + key;
    }

    private static void assertBlockModel(ResourceLocation model) throws IOException {
        String path = "models/" + model.getResourcePath() + ".json";
        try (Reader reader = resource(path)) {
            JsonObject child = parse(reader);
            String modelPath = model.getResourcePath();
            boolean trapdoor = modelPath.startsWith("block/waxed_trapdoor_");
            JsonObject expectedTextures = archive(path).getAsJsonObject("textures");
            if (trapdoor) {
                // A same-layer #texture redirect returns missingno in the 1.12 ModelBlock resolver.
                String sprite = expectedTextures.get("texture").getAsString();
                expectedTextures.addProperty("particle", sprite);
                assertEquals(1, child.getAsJsonArray("elements").size());
                ModelBlock resolved = ModelBlock.deserialize(new StringReader(child.toString()));
                assertEquals(path, sprite, resolved.resolveTextureName("#particle"));
                if (modelPath.equals("block/waxed_trapdoor_bottom")) {
                    try (Reader itemSource = resource("models/item/waxed_trapdoor.json")) {
                        ModelBlock item = ModelBlock.deserialize(itemSource);
                        item.parent = resolved;
                        assertEquals("waxed trapdoor item particle", sprite, item.resolveTextureName("#particle"));
                    }
                }
            }
            assertEquals(expectedTextures, child.getAsJsonObject("textures"));
            if (trapdoor && !modelPath.equals("block/waxed_trapdoor_bottom")) {
                // Standalone block models; only the closed bottom model doubles as the item model.
                assertFalse(child.has("parent"));
            } else {
                assertTrue(path, child.has("parent"));
                ResourceLocation parent = new ResourceLocation(child.get("parent").getAsString());
                if (trapdoor) assertEquals(new ResourceLocation("minecraft:block/thin_block"), parent);
                assertNotNull(parent.toString(), WaxRedstoneTest.class.getResource("/assets/" + parent.getResourceDomain()
                        + "/models/" + parent.getResourcePath() + ".json"));
            }
            ResourceLocation texture = new ResourceLocation(child.getAsJsonObject("textures").get("texture").getAsString());
            assertNotNull(texture.toString(), WaxRedstoneTest.class.getResource("/assets/" + texture.getResourceDomain()
                    + "/textures/" + texture.getResourcePath() + ".png"));
        }
    }

    private static JsonObject archive(String path) throws IOException {
        try (Reader reader = Files.newBufferedReader(Paths.get("upstream", "26.3", "generated", "assets", DOMAIN, path))) {
            return parse(reader);
        }
    }

    private static JsonObject parse(Reader reader) { return new JsonParser().parse(reader).getAsJsonObject(); }

    private static Reader resource(String path) {
        InputStream stream = WaxRedstoneTest.class.getResourceAsStream("/assets/" + DOMAIN + "/" + path);
        assertNotNull(path, stream);
        return new InputStreamReader(stream, StandardCharsets.UTF_8);
    }

    private static IRecipe recipe(String name) throws IOException {
        try (Reader reader = resource("recipes/" + name + ".json")) {
            return CraftingHelper.getRecipe(parse(reader), new JsonContext(DOMAIN));
        }
    }

    private static void assertRecipe(String name, int count, int... slots) throws IOException {
        IRecipe recipe = recipe(name);
        InventoryCrafting ingredients = grid(Item.getItemFromBlock(WaxContent.block("waxed_planks")), slots);
        assertTrue(name, recipe.matches(ingredients, null));
        assertFalse(name, recipe.matches(grid(Item.getItemFromBlock(Blocks.PLANKS), slots), null));
        ItemStack result = recipe.getCraftingResult(ingredients);
        assertSame(Item.getItemFromBlock(WaxContent.block(name)), result.getItem());
        assertEquals(count, result.getCount());
    }

    private static InventoryCrafting grid(Item item, int... slots) {
        InventoryCrafting grid = new InventoryCrafting(new Container() {
            @Override public boolean canInteractWith(EntityPlayer player) { return false; }
        }, 3, 3);
        for (int slot : slots) grid.setInventorySlotContents(slot, new ItemStack(item));
        return grid;
    }

    private static final class TestWorld extends World {
        private final Map<BlockPos, IBlockState> states = new HashMap<>();
        private final List<Entity> entities = new ArrayList<>();
        private final Set<BlockPos> notified = new HashSet<>();
        private int delay = -1;
        private boolean powered;

        private TestWorld() { super(null, null, new WorldProviderSurface(), new Profiler(), false); }
        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) { states.put(pos, state); return true; }
        @Override public boolean isBlockPowered(BlockPos pos) { return powered; }
        @Override public void scheduleUpdate(BlockPos pos, Block block, int delay) { this.delay = delay; }
        @Override public void notifyNeighborsOfStateChange(BlockPos pos, Block block, boolean observers) { notified.add(pos); }
        @Override public void playSound(EntityPlayer player, BlockPos pos, SoundEvent sound, SoundCategory category, float volume, float pitch) { }
        @Override public List<Entity> getEntitiesWithinAABBExcludingEntity(Entity except, AxisAlignedBB bounds) {
            return entities.stream().filter(e -> e != except && EntitySelectors.NOT_SPECTATING.apply(e) && e.getEntityBoundingBox().intersects(bounds))
                    .collect(Collectors.toList());
        }
        @Override public <T extends Entity> List<T> getEntitiesWithinAABB(Class<? extends T> type, AxisAlignedBB bounds) {
            return getEntitiesWithinAABBExcludingEntity(null, bounds).stream().filter(type::isInstance).map(type::cast)
                    .collect(Collectors.toList());
        }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
