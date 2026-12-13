package com.teamresourceful.resourcefulbees.item;

import com.google.common.io.ByteStreams;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedHangingSign;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import com.teamresourceful.resourcefulbees.testing.WaxTestRegistries;
import net.minecraft.block.BlockSlab;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelBlockDefinition;
import net.minecraft.client.renderer.block.model.Variant;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.Mirror;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Rotation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameRules;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraftforge.event.furnace.FurnaceFuelBurnTimeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.block.BlockHangingSign;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import javax.vecmath.Vector3f;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;

import static org.junit.Assert.*;

public class WaxHangingSignTest {
    private static final String CEILING = "waxed_hanging_sign";
    private static final String WALL = "waxed_wall_hanging_sign";
    private static final String DOMAIN = "resourcefulbees";
    private static final BlockPos POS = new BlockPos(0, 64, 0);

    @BeforeClass public static void registerWax() { WaxTestRegistries.register(); }

    @Test public void bothRegisteredBlocksPickAndDropTheOneNonFuelItem() throws Exception {
        assertSame(item(), Item.getItemFromBlock(ceiling()));
        assertFalse(ForgeRegistries.ITEMS.containsKey(id(WALL)));
        assertNull(wall().getCreativeTabToDisplayOn());
        assertSame(CreativeTabs.DECORATIONS, item().getCreativeTab());
        assertEquals(64, item().getItemStackLimit());
        for (String name : new String[] {CEILING, WALL}) {
            BlockWaxedHangingSign block = (BlockWaxedHangingSign) ForgeRegistries.BLOCKS.getValue(id(name));
            IBlockState state = block.getDefaultState();
            assertEquals(id(name), block.getRegistryName());
            assertEquals(2F, state.getBlockHardness(null, POS), 0F);
            assertEquals(3F, block.getExplosionResistance(null, POS, null, null), 0F);
            assertSame(FFDSounds.HANGING_SIGN, block.getSoundType(state, null, POS, null));
            assertSame(EnumBlockRenderType.MODEL, state.getRenderType());
            assertFalse(block.hasCustomBreakingProgress(state));
            JsonObject pool = archived("data", "loot_table/blocks/" + name + ".json")
                    .getAsJsonArray("pools").get(0).getAsJsonObject();
            assertEquals(1, pool.get("rolls").getAsInt());
            assertEquals("minecraft:survives_explosion", pool.getAsJsonObject("condition").get("type").getAsString());
            assertEquals(pool.getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString(),
                    block.getItemDropped(state, new Random(0), 0).getRegistryName().toString());
            assertSame(item(), block.getPickBlock(state, null, null, POS, null).getItem());
        }
        FurnaceFuelBurnTimeEvent fuel = new FurnaceFuelBurnTimeEvent(new ItemStack(item()), -1) {
            @Override public boolean isCancelable() { return true; }
        };
        WaxContent.furnaceFuel(fuel);
        assertEquals(0, fuel.getBurnTime());
    }

    @Test public void supportAndMechanicalStateMatchTheTwoForms() {
        assertTrue(ceiling().isPassable(null, POS));
        assertFalse(wall().isPassable(null, POS));
        assertEquals(8, ceiling().rotationSegment(ceiling().getDefaultState()));
        assertFalse(ceiling().getDefaultState().getValue(BlockWaxedHangingSign.Ceiling.ATTACHED));
        assertEquals(EnumFacing.NORTH, wall().getDefaultState().getValue(BlockWaxedHangingSign.Wall.FACING));
        for (int i = 0; i < 16; i++) {
            IBlockState state = ceiling().getStateFromMeta(i);
            assertEquals(i, ceiling().getMetaFromState(state));
            assertEquals((i + 4) % 16, ceiling().rotationSegment(state.withRotation(Rotation.CLOCKWISE_90)));
            assertEquals(Mirror.FRONT_BACK.mirrorRotation(i, 16), ceiling().rotationSegment(state.withMirror(Mirror.FRONT_BACK)));
            assertNull(state.getCollisionBoundingBox(null, POS));
        }
        SignWorld world = new SignWorld(false);
        assertNull(placement(world, EnumFacing.DOWN, 25, 0, false));
        world.setBlockState(POS.up(), Blocks.STONE.getDefaultState(), 3);
        IBlockState full = placement(world, EnumFacing.DOWN, 25, 0, false);
        assertSame(ceiling(), full.getBlock());
        assertFalse(full.getValue(BlockWaxedHangingSign.Ceiling.ATTACHED));
        assertEquals(8, ceiling().rotationSegment(full));
        IBlockState sneaking = placement(world, EnumFacing.DOWN, 25, 0, true);
        assertTrue(sneaking.getValue(BlockWaxedHangingSign.Ceiling.ATTACHED));
        assertEquals(9, ceiling().rotationSegment(sneaking));
        IBlockState slab = Blocks.STONE_SLAB.getDefaultState();
        world.setBlockState(POS.up(), slab.withProperty(BlockSlab.HALF, BlockSlab.EnumBlockHalf.TOP), 3);
        assertNull(placement(world, EnumFacing.DOWN, 0, 0, false));
        world.setBlockState(POS.up(), slab.withProperty(BlockSlab.HALF, BlockSlab.EnumBlockHalf.BOTTOM), 3);
        assertSame(ceiling(), placement(world, EnumFacing.DOWN, 0, 0, false).getBlock());
        world.setBlockToAir(POS.up());
        world.setBlockState(POS.north(), Blocks.STONE.getDefaultState(), 3);
        assertSame(wall(), placement(world, EnumFacing.UP, 0, 0, false).getBlock());
        IBlockState lateral = placement(world, EnumFacing.SOUTH, 0, 0, false);
        assertSame(wall(), lateral.getBlock());
        assertEquals(EnumFacing.EAST, lateral.getValue(BlockWaxedHangingSign.Wall.FACING));
        assertEquals(new AxisAlignedBB(6 / 16.0, 14 / 16.0, 0, 10 / 16.0, 1, 1), lateral.getCollisionBoundingBox(world, POS));
        assertNull(lateral.collisionRayTrace(world, POS, new Vec3d(-1, POS.getY() + 0.75, 0.5), new Vec3d(2, POS.getY() + 0.75, 0.5)));
        assertNotNull(lateral.collisionRayTrace(world, POS, new Vec3d(-1, POS.getY() + 0.4, 0.5), new Vec3d(2, POS.getY() + 0.4, 0.5)));
    }

    @Test public void matchingAxesChainAndNearestDirectionsCanFallBack() {
        SignWorld world = new SignWorld(false);
        world.setBlockState(POS.up(), ceiling().getDefaultState(), 3);
        assertFalse(placement(world, EnumFacing.DOWN, 25, 0, false).getValue(BlockWaxedHangingSign.Ceiling.ATTACHED));
        assertTrue(placement(world, EnumFacing.DOWN, 90, 0, false).getValue(BlockWaxedHangingSign.Ceiling.ATTACHED));
        world.setBlockState(POS.up(), ceiling().getStateFromMeta(1), 3);
        assertTrue(placement(world, EnumFacing.DOWN, 0, 0, false).getValue(BlockWaxedHangingSign.Ceiling.ATTACHED));
        world.setBlockState(POS.north(), wall().getStateFromMeta(EnumFacing.EAST.getHorizontalIndex()), 3);
        assertSame(wall(), placement(world, EnumFacing.SOUTH, 0, 0, false).getBlock());
        world.setBlockState(POS.north(), wall().getDefaultState(), 3);
        assertSame(ceiling(), placement(world, EnumFacing.SOUTH, 0, 0, false).getBlock());
        world.setBlockToAir(POS.up());
        assertNull(placement(world, EnumFacing.SOUTH, 0, 0, false));

        // Concrete FFD geometry fixture, not a claim about a Forge-registered FFD installation.
        BlockHangingSign nativeWall = new BlockHangingSign.Wall("wax_chain_fixture", FFDSounds.HANGING_SIGN);
        world.setBlockState(POS.north(), nativeWall.getStateFromMeta(EnumFacing.EAST.getHorizontalIndex()), 3);
        assertSame(wall(), placement(world, EnumFacing.SOUTH, 0, 0, false).getBlock());
        world.setBlockState(POS.up(), nativeWall.getStateFromMeta(EnumFacing.EAST.getHorizontalIndex()), 3);
        assertFalse(placement(world, EnumFacing.DOWN, 90, 0, false).getValue(BlockWaxedHangingSign.Ceiling.ATTACHED));
    }

    @Test public void itemPlacesAndConsumesWhileCeilingButNotWallNeedsOngoingSupport() {
        SignWorld world = new SignWorld(false);
        SignPlayer player = new SignPlayer(world);
        world.setBlockState(POS.up(), Blocks.STONE.getDefaultState(), 3);
        player.rotationYaw = 25;
        player.setSneaking(true);
        assertTrue(item().canPlaceBlockOnSide(world, POS.up(), EnumFacing.DOWN, player, player.getHeldItemMainhand()));
        assertEquals(EnumActionResult.SUCCESS, use(player, POS.up(), EnumFacing.DOWN));
        assertEquals(1, player.getHeldItemMainhand().getCount());
        IBlockState sign = world.getBlockState(POS);
        assertSame(ceiling(), sign.getBlock());
        assertEquals(9, ceiling().rotationSegment(sign));
        assertTrue(ceiling().getActualState(ceiling().getStateFromMeta(9), world, POS).getValue(BlockWaxedHangingSign.Ceiling.ATTACHED));
        world.setBlockToAir(POS.up());
        ceiling().neighborChanged(sign, world, POS, Blocks.STONE, POS.east());
        assertSame(sign, world.getBlockState(POS));
        ceiling().neighborChanged(sign, world, POS, Blocks.STONE, POS.up());
        assertSame(Blocks.AIR, world.getBlockState(POS).getBlock());
        assertSame(item(), world.dropped.getItem());

        player.setSneaking(false);
        world.setBlockState(POS.east(), Blocks.STONE.getDefaultState(), 3);
        world.obstructed = true;
        assertEquals(EnumActionResult.FAIL, use(player, POS.east(), EnumFacing.WEST));
        assertEquals(1, player.getHeldItemMainhand().getCount());
        world.obstructed = false;
        assertEquals(EnumActionResult.SUCCESS, use(player, POS.east(), EnumFacing.WEST));
        assertTrue(player.getHeldItemMainhand().isEmpty());
        IBlockState lateral = world.getBlockState(POS);
        assertSame(wall(), lateral.getBlock());
        world.setBlockToAir(POS.east());
        wall().neighborChanged(lateral, world, POS, Blocks.STONE, POS.east());
        assertSame(lateral, world.getBlockState(POS));
    }

    @Test public void signTileSurvivesStateChangesAndOnlyKeepsTheCurrentEditorInRange() {
        SignWorld world = new SignWorld(false);
        IBlockState state = ceiling().getDefaultState();
        world.setBlockState(POS, state, 3);
        BlockWaxedHangingSign.Tile sign = (BlockWaxedHangingSign.Tile) world.getTileEntity(POS);
        assertFalse(sign.shouldRefresh(world, POS, state, state.withRotation(Rotation.CLOCKWISE_90)));
        assertTrue(sign.shouldRefresh(world, POS, state, wall().getDefaultState()));
        SignPlayer editor = new SignPlayer(world);
        editor.setPosition(.5, POS.getY(), 1.5);
        sign.setPlayer(editor);
        assertSame(editor, sign.getPlayer());
        editor.setPosition(.5, POS.getY(), 20.5);
        assertNull(sign.getPlayer());
        editor.setPosition(.5, POS.getY(), 1.5);
        assertNull(sign.getPlayer());
        sign.setPlayer(editor);
        editor.capabilities.allowEdit = false;
        assertNull(sign.getPlayer());
    }

    @Test public void facingTheBoardSelectsASeparateTextSideAtEveryRotation() {
        for (int rotation = 0; rotation < 16; rotation++) {
            IBlockState state = ceiling().getStateFromMeta(rotation);
            double angle = Math.toRadians(rotation * 22.5);
            double x = Math.sin(angle), z = Math.cos(angle);
            assertFalse(ceiling().isBackSide(state, POS, 0.5 - x, 0.5 + z));
            assertTrue(ceiling().isBackSide(state, POS, 0.5 + x, 0.5 - z));
        }
        IBlockState north = wall().getDefaultState();
        assertFalse(wall().isBackSide(north, POS, 0.5, -0.5));
        assertTrue(wall().isBackSide(north, POS, 0.5, 1.5));
        assertFalse(wall().allowsChaining(north, EnumFacing.NORTH));
        assertTrue(wall().allowsChaining(north, EnumFacing.EAST));
        assertTrue(ceiling().allowsChaining(ceiling().getDefaultState(), EnumFacing.DOWN));
        assertFalse(ceiling().allowsChaining(ceiling().getDefaultState(), EnumFacing.UP));
    }

    @Test public void forgeParsesEveryOriginalVariantAndRotatesTheFfdPanelWithItsText() throws Exception {
        for (String id : new String[] {CEILING, WALL}) {
            JsonObject archived = archived("assets", "blockstates/" + id + ".json").getAsJsonObject("variants");
            JsonObject generated = resourceJson("blockstates/" + id + ".json").getAsJsonObject("variants");
            assertEquals(archived.entrySet().size(), generated.entrySet().size());
            try (Reader reader = new InputStreamReader(resource(DOMAIN, "blockstates/" + id + ".json"), StandardCharsets.UTF_8)) {
                ModelBlockDefinition parsed = ModelBlockDefinition.parseFromReader(reader, id(id));
                for (Map.Entry<String, JsonElement> entry : archived.entrySet()) {
                    String key = entry.getKey();
                    assertTrue(key, generated.has(key));
                    Variant variant = parsed.getVariant(key).getVariantList().get(0);
                    int rotation = id.equals(CEILING) ? Integer.parseInt(key.substring(key.indexOf("rotation=") + 9))
                            : EnumFacing.byName(key.substring(7)).getHorizontalIndex() * 4;
                    Vector3f front = new Vector3f(0, 0, 1);
                    variant.getState().apply(Optional.empty()).ifPresent(transform -> transform.getMatrix().transform(front));
                    assertEquals(key, -Math.sin(rotation * Math.PI / 8), front.x, 1e-5);
                    assertEquals(key, Math.cos(rotation * Math.PI / 8), front.z, 1e-5);
                    String path = "models/" + variant.getModelLocation().getResourcePath() + ".json";
                    ModelBlock model;
                    try (Reader wrapper = new InputStreamReader(resource(DOMAIN, path), StandardCharsets.UTF_8)) {
                        model = ModelBlock.deserialize(wrapper);
                    }
                    ResourceLocation parent = model.getParentLocation();
                    assertEquals("farmers_future_delight", parent.getResourceDomain());
                    try (Reader template = new InputStreamReader(resource(parent.getResourceDomain(),
                            "models/" + parent.getResourcePath() + ".json"), StandardCharsets.UTF_8)) {
                        int elements = id.equals(WALL) ? 6 : key.startsWith("attached=true") ? 2 : 5;
                        assertEquals(elements, ModelBlock.deserialize(template).getElements().size());
                    }
                    assertEquals(DOMAIN + ":block/waxed_hanging_sign", model.resolveTextureName("all"));
                    assertEquals(DOMAIN + ":block/stripped_waxed_log", model.resolveTextureName("particle"));
                }
            }
        }
        assertEquals(archived("assets", "models/item/" + CEILING + ".json"), resourceJson("models/item/" + CEILING + ".json"));
        for (String tex : new String[] {"block/waxed_hanging_sign", "item/waxed_hanging_sign", "gui/hanging_signs/waxed"}) {
            String path = "textures/" + tex + ".png";
            try (InputStream bytes = resource(DOMAIN, path)) {
                assertArrayEquals(path, Files.readAllBytes(Paths.get("upstream", "26.3", "main", "assets", DOMAIN, path)),
                        ByteStreams.toByteArray(bytes));
            }
        }
    }

    private static ResourceLocation id(String key) { return new ResourceLocation(DOMAIN, key); }
    private static BlockWaxedHangingSign.Ceiling ceiling() { return (BlockWaxedHangingSign.Ceiling) WaxContent.block(CEILING); }
    private static BlockWaxedHangingSign.Wall wall() { return (BlockWaxedHangingSign.Wall) WaxContent.block(WALL); }
    private static ItemWaxedHangingSign item() { return (ItemWaxedHangingSign) ForgeRegistries.ITEMS.getValue(id(CEILING)); }
    private static IBlockState placement(SignWorld world, EnumFacing face, float yaw, float pitch, boolean sneak) {
        return item().placementState(world, POS, face, false, yaw, pitch, sneak);
    }
    private static EnumActionResult use(SignPlayer player, BlockPos clicked, EnumFacing face) {
        return item().onItemUse(player, player.world, clicked, EnumHand.MAIN_HAND, face, .5F, .5F, .5F);
    }
    private static JsonObject archived(String source, String file) throws IOException {
        Path path = Paths.get("upstream", "26.3", "generated", source, DOMAIN, file);
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            return new JsonParser().parse(reader).getAsJsonObject();
        }
    }
    private static JsonObject resourceJson(String file) throws IOException {
        try (Reader reader = new InputStreamReader(resource(DOMAIN, file), StandardCharsets.UTF_8)) {
            return new JsonParser().parse(reader).getAsJsonObject();
        }
    }
    private static InputStream resource(String domain, String path) {
        InputStream stream = WaxHangingSignTest.class.getResourceAsStream("/assets/" + domain + "/" + path);
        assertNotNull(domain + ':' + path, stream);
        return stream;
    }

    private static final class SignPlayer extends EntityPlayer {
        private SignPlayer(World world) {
            super(world, new GameProfile(UUID.randomUUID(), "HangingSignTest"));
            setHeldItem(EnumHand.MAIN_HAND, new ItemStack(item(), 2));
        }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return capabilities.isCreativeMode; }
    }

    private static final class SignWorld extends World {
        private final Map<BlockPos, IBlockState> states = new HashMap<>();
        private final Map<BlockPos, TileEntity> tiles = new HashMap<>();
        private final GameRules rules = new GameRules();
        private ItemStack dropped = ItemStack.EMPTY;
        private boolean obstructed;

        private SignWorld(boolean remote) { super(null, null, new WorldProviderSurface(), new Profiler(), remote); }
        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public TileEntity getTileEntity(BlockPos pos) { return tiles.get(pos); }
        @Override public GameRules getGameRules() { return rules; }
        @Override public BlockPos getSpawnPoint() { return POS; }
        @Override public boolean spawnEntity(Entity entity) { dropped = ((EntityItem) entity).getItem(); return true; }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override public boolean isBlockModifiable(EntityPlayer player, BlockPos pos) { return true; }
        @Override public boolean checkNoEntityCollision(AxisAlignedBB box) { return !obstructed; }
        @Override public void playSound(EntityPlayer except, BlockPos pos, SoundEvent sound, SoundCategory cat, float volume, float pitch) {}

        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            states.put(pos, state);
            TileEntity tile = state.getBlock().createTileEntity(this, state);
            if (tile == null) tiles.remove(pos);
            else {
                tile.setWorld(this);
                tile.setPos(pos);
                tiles.put(pos, tile);
            }
            return true;
        }
    }
}
