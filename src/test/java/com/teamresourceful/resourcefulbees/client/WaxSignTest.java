package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.testing.WaxTestRegistries;
import com.google.common.io.ByteStreams;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedSign;
import com.teamresourceful.resourcefulbees.item.ItemWaxedSign;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockStandingSign;
import net.minecraft.block.BlockWallSign;
import net.minecraft.block.SoundType;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BlockModelShapes;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelBlockDefinition;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.statemap.BlockStateMapper;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.GameRules;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.event.furnace.FurnaceFuelBurnTimeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.FFDSignText;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class WaxSignTest {
    private static final String DOMAIN = "resourcefulbees";
    private static final String SIGN = "waxed_sign";
    private static final String WALL_SIGN = "waxed_wall_sign";
    private static final BlockPos POS = new BlockPos(0, 64, 0);

    @BeforeClass
    public static void registerWax() { WaxTestRegistries.register(); }

    @Test
    public void bothBlocksUseTheOneNonFuelSignItem() {
        assertFalse(ForgeRegistries.ITEMS.containsKey(id(WALL_SIGN)));
        assertSame(Items.AIR, Item.getItemFromBlock(WaxContent.block(WALL_SIGN)));
        assertSame(signItem(), Item.getItemFromBlock(WaxContent.block(SIGN)));
        assertSame(CreativeTabs.DECORATIONS, signItem().getCreativeTab());
        assertEquals(64, new ItemStack(signItem()).getMaxStackSize());
        assertNull(WaxContent.block(WALL_SIGN).getCreativeTabToDisplayOn());
        for (String name : new String[] {SIGN, WALL_SIGN}) {
            Block block = WaxContent.block(name);
            IBlockState state = block.getDefaultState();
            assertSame(block, ForgeRegistries.BLOCKS.getValue(id(name)));
            assertSame(SoundType.WOOD, block.getSoundType(state, null, POS, null));
            assertEquals(2.0F, state.getBlockHardness(null, POS), 0.0F);
            assertEquals(3.0F, block.getExplosionResistance(null, POS, null, null), 0.0F);
            assertNull(state.getCollisionBoundingBox(null, POS));
            assertSame(signItem(), block.getPickBlock(state, null, null, POS, null).getItem());
        }
        FurnaceFuelBurnTimeEvent event = new FurnaceFuelBurnTimeEvent(new ItemStack(signItem()), -1) {
            @Override public boolean isCancelable() { return true; }
        };
        WaxContent.furnaceFuel(event);
        assertEquals(0, event.getBurnTime());
    }

    @Test
    public void exactArchivedCraftUsesSixWaxedPlanksAndAStick() throws IOException {
        try (Reader reader = resource("recipes/" + SIGN + ".json")) {
            JsonObject json = new JsonParser().parse(reader).getAsJsonObject();
            JsonObject archived = archivedJson("generated", "data/recipe/" + SIGN + ".json");
            assertEquals(archived.get("pattern"), json.get("pattern"));
            assertEquals(archived.getAsJsonObject("result").get("id"), json.getAsJsonObject("result").get("item"));
            IRecipe craft = CraftingHelper.getRecipe(json, new JsonContext(DOMAIN));
            InventoryCrafting grid = new InventoryCrafting(new Container() {
                @Override public boolean canInteractWith(EntityPlayer player) { return false; }
            }, 3, 3);
            Item planks = Item.getItemFromBlock(WaxContent.block("waxed_planks"));
            for (int slot = 0; slot < 6; slot++) grid.setInventorySlotContents(slot, new ItemStack(planks));
            grid.setInventorySlotContents(7, new ItemStack(Items.STICK));
            assertTrue(craft.matches(grid, null));
            ItemStack output = craft.getCraftingResult(grid);
            assertSame(signItem(), output.getItem());
            assertEquals(3, output.getCount());
            grid.setInventorySlotContents(0, new ItemStack(Blocks.PLANKS));
            assertFalse(craft.matches(grid, null));
            grid.setInventorySlotContents(0, new ItemStack(planks));
            grid.setInventorySlotContents(7, ItemStack.EMPTY);
            assertFalse(craft.matches(grid, null));
        }
    }

    @Test
    public void uprightRotationWallDirectionAndSupportLoss() {
        for (int rotation = 0; rotation < 16; rotation++) {
            TestWorld world = new TestWorld(false);
            TestPlayer player = new TestPlayer(world);
            player.rotationYaw = rotation * 22.5F - 180.0F;
            assertPlacementAndDrop(world, player, EnumFacing.UP, SIGN, rotation);
        }
        for (EnumFacing face : EnumFacing.Plane.HORIZONTAL) {
            TestWorld world = new TestWorld(false);
            TestPlayer player = new TestPlayer(world);
            assertPlacementAndDrop(world, player, face, WALL_SIGN, face.getIndex());
        }
    }

    private static void assertPlacementAndDrop(TestWorld world, TestPlayer player, EnumFacing face, String name, int meta) {
        BlockPos support = POS.offset(face.getOpposite());
        world.setBlockState(support, Blocks.STONE.getDefaultState());
        assertTrue(signItem().canPlaceBlockOnSide(world, support, face, player, player.getHeldItemMainhand()));
        assertEquals(EnumActionResult.SUCCESS, use(player, support, face));
        Block block = WaxContent.block(name);
        IBlockState state = world.getBlockState(POS);
        assertSame(block, state.getBlock());
        if (face == EnumFacing.UP) assertEquals(meta, state.getValue(BlockStandingSign.ROTATION).intValue());
        else assertSame(face, state.getValue(BlockWallSign.FACING));
        assertEquals(meta, block.getMetaFromState(state));
        assertSame(state, block.getStateFromMeta(meta));
        assertEquals(1, player.getHeldItemMainhand().getCount());
        assertNotNull(player.edited);
        assertSame(world.getTileEntity(POS), player.edited);
        world.setBlockToAir(support);
        state.neighborChanged(world, POS, Blocks.STONE, support);
        assertSame(Blocks.AIR, world.getBlockState(POS).getBlock());
        assertSame(signItem(), world.dropped.getItem());
        assertEquals(1, world.dropped.getCount());
    }

    @Test
    public void predictionAndUseAgreeAboutSupportTargetAndPermissions() {
        TestWorld world = new TestWorld(false);
        TestPlayer player = new TestPlayer(world);
        assertRejected(player, POS, EnumFacing.UP); // no floor
        assertRejected(player, POS, EnumFacing.EAST); // no wall
        world.setBlockState(POS.up(), Blocks.STONE.getDefaultState());
        assertRejected(player, POS.up(), EnumFacing.DOWN);
        world.setBlockState(POS.down(), Blocks.STONE.getDefaultState());
        world.setBlockState(POS, Blocks.STONE.getDefaultState());
        assertRejected(player, POS.down(), EnumFacing.UP);
        world.setBlockState(POS, Blocks.TALLGRASS.getDefaultState());
        player.capabilities.allowEdit = false;
        assertRejected(player, POS, EnumFacing.UP);
        player.capabilities.allowEdit = true;
        player.capabilities.isCreativeMode = true;
        assertEquals(EnumActionResult.SUCCESS, use(player, POS, EnumFacing.UP));
        assertSame(WaxContent.block(SIGN), world.getBlockState(POS).getBlock());
        assertEquals(2, player.getHeldItemMainhand().getCount());

        TestWorld client = new TestWorld(true);
        TestPlayer clientPlayer = new TestPlayer(client);
        client.setBlockState(POS.west(), Blocks.STONE.getDefaultState());
        assertEquals(EnumActionResult.SUCCESS, use(clientPlayer, POS.west(), EnumFacing.EAST));
        assertSame(Blocks.AIR, client.getBlockState(POS).getBlock());
        assertEquals(2, clientPlayer.getHeldItemMainhand().getCount());
        assertNull(clientPlayer.edited);
    }

    private static void assertRejected(TestPlayer player, BlockPos clicked, EnumFacing face) {
        assertFalse(signItem().canPlaceBlockOnSide(player.world, clicked, face, player, player.getHeldItemMainhand()));
        assertEquals(EnumActionResult.FAIL, use(player, clicked, face));
        assertEquals(2, player.getHeldItemMainhand().getCount());
        assertNull(player.edited);
    }

    @Test
    public void bothFormsSaveNativeAndFfdSignTextWithoutStartingWaxed() {
        TestWorld world = new TestWorld(false);
        for (String name : new String[] {SIGN, WALL_SIGN}) {
            world.setBlockState(POS, WaxContent.block(name).getDefaultState());
            TileEntitySign tile = (TileEntitySign) world.getTileEntity(POS);
            assertTrue(tile instanceof BlockWaxedSign.Tile);
            assertFalse(FFDSignText.isWaxed(tile));
            assertTrue(tile.onlyOpsCanSetNbt());
            tile.signText[0] = new TextComponentString("front");
            FFDSignText.setBackText(tile, new ITextComponent[] {new TextComponentString("back")});
            FFDSignText.setWaxed(tile, true);
            NBTTagCompound tag = tile.writeToNBT(new NBTTagCompound());
            assertEquals(id(SIGN).toString(), tag.getString("id"));
            TileEntity restored = TileEntity.create(world, tag.copy());
            assertTrue(restored instanceof BlockWaxedSign.Tile);
            assertEquals(POS, restored.getPos());
            TileEntitySign sign = (TileEntitySign) restored;
            assertEquals("front", sign.signText[0].getUnformattedText());
            assertEquals("back", FFDSignText.getBackText(sign)[0].getUnformattedText());
            assertTrue(FFDSignText.isWaxed(sign));
            assertFalse(sign.getIsEditable());
        }
    }

    @Test
    public void headlessModelMappingsAndPackagedTexturesMatchArchive() throws IOException {
        LegacyModels.registerWaxSignStateMappers();
        BlockStateMapper mapper = new BlockModelShapes(null).getBlockStateMapper();
        for (String name : new String[] {SIGN, WALL_SIGN}) {
            Block block = WaxContent.block(name);
            try (Reader reader = resource("blockstates/" + name + ".json")) {
                ModelBlockDefinition states = ModelBlockDefinition.parseFromReader(reader, id(name));
                Map<IBlockState, ModelResourceLocation> variants = mapper.getVariants(block);
                assertEquals(SIGN.equals(name) ? 16 : 4, variants.size());
                for (Map.Entry<IBlockState, ModelResourceLocation> variant : variants.entrySet()) {
                    assertSame(EnumBlockRenderType.MODEL, variant.getKey().getRenderType());
                    assertEquals(new ModelResourceLocation(id(name), "normal"), variant.getValue());
                }
                assertEquals(id("block/" + name), states.getVariant("normal").getVariantList().get(0).getModelLocation());
            }
            try (Reader reader = resource("models/block/" + name + ".json")) {
                ModelBlock particleModel = ModelBlock.deserialize(reader);
                String originalName = SIGN.equals(name) ? "waxed_sign_rot_0" : name;
                String particle = archivedJson("generated", "assets/models/block/" + originalName + ".json")
                        .getAsJsonObject("textures").get("particle").getAsString();
                assertTrue(particleModel.getElements().isEmpty());
                assertEquals(particle, particleModel.resolveTextureName("particle"));
            }
        }
        try (Reader reader = resource("models/item/" + SIGN + ".json")) {
            assertEquals(archivedJson("generated", "assets/models/item/" + SIGN + ".json"), new JsonParser().parse(reader));
        }
        ResourceLocation signSkin = id("textures/entity/signs/waxed.png");
        assertEquals(signSkin, LegacyModels.waxSignTexture(new ResourceLocation("textures/entity/sign.png")));
        ResourceLocation damage = new ResourceLocation("textures/blocks/destroy_stage_0.png");
        assertSame(damage, LegacyModels.waxSignTexture(damage));
        for (String texture : new String[] {signSkin.getResourcePath(), "textures/item/waxed_sign.png"}) {
            try (InputStream stream = resourceStream(texture)) {
                byte[] archived = Files.readAllBytes(Paths.get("upstream", "26.3", "main", "assets", DOMAIN, texture));
                assertArrayEquals(texture, archived, ByteStreams.toByteArray(stream));
            }
        }
    }

    private static ResourceLocation id(String name) { return new ResourceLocation(DOMAIN, name); }

    private static ItemWaxedSign signItem() { return (ItemWaxedSign) ForgeRegistries.ITEMS.getValue(id(SIGN)); }

    private static EnumActionResult use(TestPlayer player, BlockPos clicked, EnumFacing face) {
        return signItem().onItemUse(player, player.world, clicked, EnumHand.MAIN_HAND, face, 0.5F, 0.5F, 0.5F);
    }

    private static JsonObject archivedJson(String root, String path) throws IOException {
        String[] parts = path.split("/", 2);
        try (Reader reader = Files.newBufferedReader(Paths.get("upstream", "26.3", root, parts[0], DOMAIN, parts[1]),
                StandardCharsets.UTF_8)) {
            return new JsonParser().parse(reader).getAsJsonObject();
        }
    }

    private static InputStream resourceStream(String path) {
        InputStream stream = WaxSignTest.class.getResourceAsStream("/assets/" + DOMAIN + "/" + path);
        assertNotNull(path, stream);
        return stream;
    }

    private static Reader resource(String path) { return new InputStreamReader(resourceStream(path), StandardCharsets.UTF_8); }

    private static final class TestPlayer extends EntityPlayer {
        private TileEntitySign edited;

        private TestPlayer(World world) {
            super(world, new GameProfile(UUID.randomUUID(), "SignTest"));
            setHeldItem(EnumHand.MAIN_HAND, new ItemStack(signItem(), 2));
        }

        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return capabilities.isCreativeMode; }
        @Override public void openEditSign(TileEntitySign sign) { edited = sign; }
    }

    /** In-memory placement and drop checks; not a chunk, packet or client test. */
    private static final class TestWorld extends World {
        private final Map<BlockPos, IBlockState> states = new HashMap<>();
        private final Map<BlockPos, TileEntity> tiles = new HashMap<>();
        private final GameRules rules = new GameRules();
        private ItemStack dropped = ItemStack.EMPTY;

        private TestWorld(boolean remote) { super(null, null, new WorldProviderSurface(), new Profiler(), remote); }
        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public TileEntity getTileEntity(BlockPos pos) { return tiles.get(pos); }
        @Override public GameRules getGameRules() { return rules; }
        @Override public BlockPos getSpawnPoint() { return POS; }
        @Override public boolean spawnEntity(Entity entity) { dropped = ((EntityItem) entity).getItem(); return true; }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }

        @Override
        public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            states.put(pos, state);
            TileEntity tile = state.getBlock().createTileEntity(this, state);
            if (tile == null) {
                tiles.remove(pos);
            } else {
                tile.setWorld(this);
                tile.setPos(pos);
                tiles.put(pos, tile);
            }
            return true;
        }
    }
}
