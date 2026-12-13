package com.teamresourceful.resourcefulbees.client;

import com.google.common.io.ByteStreams;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.item.WaxAxeInteraction;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import com.teamresourceful.resourcefulbees.testing.WaxTestRegistries;
import net.minecraft.block.Block;
import net.minecraft.block.BlockRotatedPillar;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BlockModelShapes;
import net.minecraft.client.renderer.block.model.ModelBlockDefinition;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.ModelRotation;
import net.minecraft.client.renderer.block.model.Variant;
import net.minecraft.client.renderer.block.statemap.BlockStateMapper;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.item.EnumAction;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.profiler.Profiler;
import net.minecraft.stats.StatBase;
import net.minecraft.stats.StatList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.JsonUtils;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Rotation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.entity.player.PlayerDestroyItemEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.furnace.FurnaceFuelBurnTimeEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.IEventListener;
import net.minecraftforge.fml.common.eventhandler.ListenerList;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.oredict.OreDictionary;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static net.minecraft.block.BlockRotatedPillar.AXIS;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class WaxLogTest {
    private static final String DOMAIN = "resourcefulbees";
    private static final String LOG = "waxed_log";
    private static final String STRIPPED = "stripped_waxed_log";
    private static final BlockPos POS = new BlockPos(3, 64, 5);

    @BeforeClass
    public static void registerWax() { WaxTestRegistries.register(); }

    @Test
    public void originalIdsHaveSelfDropsButNoCreativeEntriesFuelsOrItemTags() {
        for (String name : new String[] {LOG, STRIPPED}) {
            ResourceLocation id = new ResourceLocation(DOMAIN, name);
            Block block = WaxContent.block(name);
            Item item = Item.getItemFromBlock(block);
            assertSame(block, ForgeRegistries.BLOCKS.getValue(id));
            assertSame(item, ForgeRegistries.ITEMS.getValue(id));
            assertSame(block, ((ItemBlock) item).getBlock());
            assertTrue(WaxContent.items().contains(item)); // Existing inventory-model registration loop.
            assertNull(item.getCreativeTab());
            NonNullList<ItemStack> stacks = NonNullList.create();
            item.getSubItems(CreativeTabs.SEARCH, stacks);
            item.getSubItems(CreativeTabs.BUILDING_BLOCKS, stacks);
            assertTrue(stacks.isEmpty());
            assertEquals(0, OreDictionary.getOreIDs(new ItemStack(item)).length);
            FurnaceFuelBurnTimeEvent fuel = new FurnaceFuelBurnTimeEvent(new ItemStack(item), 300) {
                @Override public boolean isCancelable() { return true; }
            };
            WaxContent.furnaceFuel(fuel);
            assertEquals(0, fuel.getBurnTime());
            assertNull(WaxLogTest.class.getResource(asset("recipes/" + name + ".json")));

            TestWorld world = new TestWorld(false);
            for (IBlockState state : block.getBlockState().getValidStates()) {
                assertSame(SoundType.WOOD, block.getSoundType(state, world, POS, null));
                assertSame(MapColor.WOOD, state.getMapColor(world, POS));
                assertEquals(2.0F, state.getBlockHardness(world, POS), 0.0F);
                assertEquals(3.0F, block.getExplosionResistance(world, POS, null, null), 0.0F);
                assertEquals("axe", block.getHarvestTool(state));
                NonNullList<ItemStack> drops = NonNullList.create();
                block.getDrops(drops, world, POS, state, 3);
                assertEquals(1, drops.size());
                assertSame(item, drops.get(0).getItem());
                assertEquals(1, drops.get(0).getCount());
                assertEquals(0, drops.get(0).getMetadata());
            }
        }
    }

    @Test
    public void placementRotationAndMetadataPreserveTheThreeAxes() {
        for (String name : new String[] {LOG, STRIPPED}) {
            BlockRotatedPillar block = (BlockRotatedPillar) WaxContent.block(name);
            assertEquals(EnumFacing.Axis.Y, block.getDefaultState().getValue(AXIS));
            for (EnumFacing face : EnumFacing.values()) {
                IBlockState placed = block.getStateForPlacement(null, POS, face, 0.5F, 0.5F, 0.5F, 0, null);
                EnumFacing.Axis axis = face.getAxis();
                assertEquals(axis, placed.getValue(AXIS));
                int meta = axis == EnumFacing.Axis.Y ? 0 : axis == EnumFacing.Axis.X ? 4 : 8;
                assertEquals(meta, block.getMetaFromState(placed));
                assertEquals(placed, block.getStateFromMeta(meta));
                EnumFacing.Axis rotated = axis == EnumFacing.Axis.X ? EnumFacing.Axis.Z
                        : axis == EnumFacing.Axis.Z ? EnumFacing.Axis.X : axis;
                assertEquals(rotated, block.withRotation(placed, Rotation.CLOCKWISE_90).getValue(AXIS));
            }
        }
    }

    @Test
    public void strippingEveryFacePreservesTheSourceAxisSpendsOneAndPlaysOneSound() {
        for (EnumFacing.Axis axis : EnumFacing.Axis.values()) {
            for (EnumFacing face : EnumFacing.values()) {
                Click click = new Click();
                click.world.state = state(LOG, axis);
                success(click.use(click.event(EnumHand.MAIN_HAND, face)));
                assertEquals(state(STRIPPED, axis), click.world.state);
                assertEquals(11, click.world.updateFlags);
                assertEquals(1, click.axe.getItemDamage());
                assertEquals(1, click.player.uses);
                assertEquals(1, click.world.sounds);
                assertSame(FFDSounds.AXE_STRIP, click.world.sound);
                assertEquals(new ResourceLocation("farmers_future_delight", "item.axe.strip"), click.world.sound.getRegistryName());
                assertFalse(click.use(click.event(EnumHand.MAIN_HAND, face)).isCanceled());
                assertEquals(1, click.axe.getItemDamage());
                assertEquals(1, click.world.sounds);
            }
        }
    }

    @Test
    public void mainHandYieldsToAShieldUnlessSneakingButOffhandAxeCanStrip() {
        Click click = new Click();
        ItemStack shield = new ItemStack(Items.SHIELD);
        click.player.setHeldItem(EnumHand.OFF_HAND, shield);
        click.pass(click.event(EnumHand.MAIN_HAND, EnumFacing.UP));
        click.player.setHeldItem(EnumHand.OFF_HAND, new ItemStack(new Item() {
            @Override public EnumAction getItemUseAction(ItemStack stack) { return EnumAction.BLOCK; }
        }));
        click.pass(click.event(EnumHand.MAIN_HAND, EnumFacing.UP));
        click.player.setHeldItem(EnumHand.OFF_HAND, shield);
        click.player.setSneaking(true);
        success(click.use(click.event(EnumHand.MAIN_HAND, EnumFacing.UP)));

        Click offhand = new Click();
        offhand.player.setHeldItem(EnumHand.MAIN_HAND, shield);
        offhand.player.setHeldItem(EnumHand.OFF_HAND, offhand.axe);
        success(offhand.use(offhand.event(EnumHand.OFF_HAND, EnumFacing.UP)));
        assertEquals(1, offhand.axe.getItemDamage());
        assertSame(shield, offhand.player.getHeldItemMainhand());
        assertEquals(0, shield.getItemDamage());
    }

    @Test
    public void adventureCanPlaceOnTestsClickedLogNotTheAdjacentBlockOrCanDestroy() {
        Click click = new Click();
        click.player.capabilities.allowEdit = false;
        click.pass(click.event(EnumHand.MAIN_HAND, EnumFacing.UP));
        // Separate stacks: 1.12 ItemStack caches CanPlaceOn for the last queried block.
        for (NBTTagCompound rule : new NBTTagCompound[] {blockRule("CanPlaceOn", "minecraft:stone"),
                blockRule("CanDestroy", DOMAIN + ":" + LOG)}) {
            ItemStack denied = new ItemStack(Items.IRON_AXE);
            denied.setTagCompound(rule);
            click.player.setHeldItem(EnumHand.MAIN_HAND, denied);
            click.pass(click.event(EnumHand.MAIN_HAND, EnumFacing.UP));
            assertEquals(0, denied.getItemDamage());
        }
        ItemStack allowed = new ItemStack(Items.IRON_AXE);
        allowed.setTagCompound(blockRule("CanPlaceOn", DOMAIN + ":" + LOG));
        click.player.setHeldItem(EnumHand.MAIN_HAND, allowed);
        success(click.use(click.event(EnumHand.MAIN_HAND, EnumFacing.UP)));
        assertEquals(1, allowed.getItemDamage());
    }

    @Test
    public void nonTargetsNonAxesAndDeniedUsesPassWithoutMutation() {
        Click click = new Click();
        click.world.state = Blocks.LOG.getDefaultState();
        click.pass(click.event(EnumHand.MAIN_HAND, EnumFacing.UP));
        click.world.state = state(LOG, EnumFacing.Axis.Y);
        click.player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
        click.pass(click.event(EnumHand.MAIN_HAND, EnumFacing.UP));
        click.player.setHeldItem(EnumHand.MAIN_HAND, click.axe);
        click.player.spectator = true;
        click.pass(click.event(EnumHand.MAIN_HAND, EnumFacing.UP));
        click.player.spectator = false;
        click.world.modifiable = false;
        click.pass(click.event(EnumHand.MAIN_HAND, EnumFacing.UP));
        click.world.modifiable = true;
        click.world.rejectWrite = true;
        click.pass(click.event(EnumHand.MAIN_HAND, EnumFacing.UP));
        click.world.rejectWrite = false;

        PlayerInteractEvent.RightClickBlock denied = click.event(EnumHand.MAIN_HAND, EnumFacing.UP);
        denied.setUseItem(Event.Result.DENY);
        click.pass(denied);
        PlayerInteractEvent.RightClickBlock cancelled = click.event(EnumHand.MAIN_HAND, EnumFacing.UP);
        cancelled.setCanceled(true);
        assertEquals(EnumActionResult.PASS, click.use(cancelled).getCancellationResult());
        assertEquals(0, click.world.updateFlags);

        click.player.getCooldownTracker().setCooldown(Items.IRON_AXE, 10);
        click.pass(click.event(EnumHand.MAIN_HAND, EnumFacing.UP));
        PlayerInteractEvent.RightClickBlock allowed = click.event(EnumHand.MAIN_HAND, EnumFacing.UP);
        allowed.setUseBlock(Event.Result.DENY); // This is an item use, not a block activation.
        allowed.setUseItem(Event.Result.ALLOW);
        success(click.use(allowed));
    }

    @Test
    public void clientConsumesTheClickWithoutPredictingChangesDamageOrSound() {
        Click click = new Click(true);
        success(click.use(click.event(EnumHand.MAIN_HAND, EnumFacing.UP)));
        assertEquals(state(LOG, EnumFacing.Axis.Y), click.world.state);
        assertEquals(0, click.world.updateFlags);
        assertEquals(0, click.axe.getItemDamage());
        assertEquals(0, click.player.uses);
        assertEquals(0, click.world.sounds);
    }

    @Test
    public void creativeAndUnbreakingKeepTheirDurabilityRules() {
        Click creative = new Click();
        creative.player.capabilities.isCreativeMode = true;
        creative.axe.setItemDamage(creative.axe.getMaxDamage() - 1);
        success(creative.use(creative.event(EnumHand.MAIN_HAND, EnumFacing.UP)));
        assertEquals(creative.axe.getMaxDamage() - 1, creative.axe.getItemDamage());
        assertEquals(0, creative.player.broken);

        Click enchanted = new Click();
        enchanted.axe.setItemDamage(enchanted.axe.getMaxDamage() - 1);
        enchanted.axe.addEnchantment(Enchantments.UNBREAKING, 1);
        enchanted.player.getRNG().setSeed(0); // First nextInt(2) is 1, so Unbreaking negates the point.
        success(enchanted.use(enchanted.event(EnumHand.MAIN_HAND, EnumFacing.UP)));
        assertEquals(enchanted.axe.getMaxDamage() - 1, enchanted.axe.getItemDamage());
        assertEquals(0, enchanted.player.broken);
    }

    @Test
    public void lastDurabilityBreaksTheActualHandAndFiresTheDestroyNotification() throws Exception {
        Click click = new Click();
        ItemStack other = new ItemStack(Items.IRON_AXE);
        click.player.setHeldItem(EnumHand.MAIN_HAND, other);
        click.player.setHeldItem(EnumHand.OFF_HAND, click.axe);
        int lastUse = click.axe.getMaxDamage() - 1;
        click.axe.setItemDamage(lastUse);
        NonNullList<ItemStack> destroyed = NonNullList.create();
        observeForgeEvent(PlayerDestroyItemEvent.class, event -> {
            assertSame(click.player, event.getEntityPlayer());
            assertSame(EnumHand.OFF_HAND, event.getHand());
            destroyed.add(event.getOriginal());
        }, () -> success(click.use(click.event(EnumHand.OFF_HAND, EnumFacing.UP))));
        assertEquals(state(STRIPPED, EnumFacing.Axis.Y), click.world.state);
        assertTrue(click.player.getHeldItemOffhand().isEmpty());
        assertSame(other, click.player.getHeldItemMainhand());
        assertEquals(1, click.player.broken);
        assertEquals(1, click.player.breakStats);
        assertEquals(1, click.player.uses);
        assertEquals(1, destroyed.size());
        assertSame(Items.IRON_AXE, destroyed.get(0).getItem());
        assertEquals(lastUse, destroyed.get(0).getItemDamage());
    }

    @Test
    public void aPlacementVetoRestoresTheOriginalStateWithoutDamageOrSound() throws Exception {
        Click click = new Click();
        IBlockState original = state(LOG, EnumFacing.Axis.X);
        click.world.state = original;
        PlayerInteractEvent.RightClickBlock use = click.event(EnumHand.MAIN_HAND, EnumFacing.SOUTH);
        Field canceled = Event.class.getDeclaredField("isCanceled");
        canceled.setAccessible(true);
        observeForgeEvent(BlockEvent.PlaceEvent.class, event -> {
            assertSame(original, event.getBlockSnapshot().getReplacedBlock());
            assertSame(state(STRIPPED, EnumFacing.Axis.X), event.getPlacedBlock());
            assertSame(event.getPlacedBlock(), click.world.getBlockState(POS));
            assertEquals(0, click.world.updateFlags);
            // Forge's core transformer supplies isCancelable in a real launch, not this test JVM.
            try {
                canceled.setBoolean(event, true);
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        }, () -> click.use(use));
        assertTrue(use.isCanceled());
        assertEquals(EnumActionResult.FAIL, use.getCancellationResult());
        assertSame(original, click.world.state);
        assertEquals(0, click.axe.getItemDamage());
        assertEquals(0, click.player.uses);
        assertEquals(0, click.world.sounds);
        assertTrue(click.world.capturedBlockSnapshots.isEmpty());
        assertFalse(click.world.captureBlockSnapshots);
        assertFalse(click.world.restoringBlockSnapshots);
    }

    @Test
    public void defaultModelKeysUseTheArchivedRotationsItemModelsAndTextures() throws IOException {
        BlockStateMapper mapper = new BlockModelShapes(null).getBlockStateMapper();
        for (String name : new String[] {LOG, STRIPPED}) {
            ResourceLocation id = new ResourceLocation(DOMAIN, name);
            String path = "blockstates/" + name + ".json";
            JsonObject original = archived(path).getAsJsonObject("variants");
            try (Reader reader = new InputStreamReader(resource(path), StandardCharsets.UTF_8)) {
                ModelBlockDefinition models = ModelBlockDefinition.parseFromReader(reader, id);
                Map<IBlockState, ModelResourceLocation> variants = mapper.getVariants(WaxContent.block(name));
                assertEquals(original.size(), variants.size());
                for (Map.Entry<IBlockState, ModelResourceLocation> entry : variants.entrySet()) {
                    String key = entry.getValue().getVariant();
                    assertEquals("axis=" + entry.getKey().getValue(AXIS).getName(), key);
                    Variant model = models.getVariant(key).getVariantList().get(0);
                    JsonObject app = original.getAsJsonObject(key);
                    assertEquals(new ResourceLocation(app.get("model").getAsString()), model.getModelLocation());
                    assertEquals(ModelRotation.getModelRotation(JsonUtils.getInt(app, "x", 0), JsonUtils.getInt(app, "y", 0)), model.getRotation());
                }
            }
            assertEquals(archived("items/" + name + ".json").getAsJsonObject("model").get("model"),
                    packaged("models/item/" + name + ".json").get("parent"));
            for (String form : new String[] {name, name + "_horizontal"}) {
                String model = "models/block/" + form + ".json";
                assertEquals(archived(model).get("textures"), packaged(model).get("textures"));
                assertEquals(form.equals(name) ? "minecraft:block/cube_column" : DOMAIN + ":block/waxed_log_column_horizontal",
                        packaged(model).get("parent").getAsString());
            }
            for (String texture : new String[] {name, name + "_top"}) {
                String file = "textures/block/" + texture + ".png";
                try (InputStream stream = resource(file)) {
                    assertArrayEquals(Files.readAllBytes(Paths.get("upstream", "26.3", "main", "assets", DOMAIN, file)),
                            ByteStreams.toByteArray(stream));
                }
            }
        }
        JsonObject horizontal = packaged("models/block/waxed_log_column_horizontal.json");
        assertEquals("minecraft:block/cube_column", horizontal.get("parent").getAsString());
        JsonObject faces = horizontal.getAsJsonArray("elements").get(0).getAsJsonObject().getAsJsonObject("faces");
        assertEquals(6, faces.size());
        assertEquals(180, faces.getAsJsonObject("up").get("rotation").getAsInt());
    }

    private static NBTTagCompound blockRule(String key, String block) {
        NBTTagCompound tag = new NBTTagCompound();
        NBTTagList ids = new NBTTagList();
        ids.appendTag(new NBTTagString(block));
        tag.setTag(key, ids);
        return tag;
    }

    private static void success(PlayerInteractEvent.RightClickBlock event) {
        assertTrue(event.isCanceled());
        assertEquals(EnumActionResult.SUCCESS, event.getCancellationResult());
    }

    private static IBlockState state(String name, EnumFacing.Axis axis) {
        return WaxContent.block(name).getDefaultState().withProperty(AXIS, axis);
    }

    private static String asset(String path) { return "/assets/" + DOMAIN + "/" + path; }

    private static InputStream resource(String path) {
        InputStream stream = WaxLogTest.class.getResourceAsStream(asset(path));
        assertNotNull(path, stream);
        return stream;
    }

    private static JsonObject packaged(String path) throws IOException {
        try (Reader reader = new InputStreamReader(resource(path), StandardCharsets.UTF_8)) {
            return new JsonParser().parse(reader).getAsJsonObject();
        }
    }

    private static JsonObject archived(String path) throws IOException {
        try (Reader reader = Files.newBufferedReader(Paths.get("upstream", "26.3", "generated", "assets", DOMAIN, path))) {
            return new JsonParser().parse(reader).getAsJsonObject();
        }
    }

    private static <T extends Event> void observeForgeEvent(Class<T> type, Consumer<T> onEvent, Runnable action) throws Exception {
        // Plain JUnit lacks the generated event constructors used by EventBus.register(Object).
        Field bus = EventBus.class.getDeclaredField("busID");
        bus.setAccessible(true);
        int id = bus.getInt(MinecraftForge.EVENT_BUS);
        ListenerList list = new Event().getListenerList();
        IEventListener listener = event -> { if (type.isInstance(event)) onEvent.accept(type.cast(event)); };
        list.register(id, EventPriority.NORMAL, listener);
        try {
            action.run();
        } finally {
            list.unregister(id, listener);
        }
    }

    private static final class Click {
        private final TestWorld world;
        private final TestPlayer player;
        private final ItemStack axe = new ItemStack(Items.IRON_AXE);

        private Click() { this(false); }
        private Click(boolean remote) {
            world = new TestWorld(remote);
            player = new TestPlayer(world);
            player.setHeldItem(EnumHand.MAIN_HAND, axe);
        }

        private PlayerInteractEvent.RightClickBlock event(EnumHand hand, EnumFacing face) {
            // Plain JUnit does not load Forge's event class transformer.
            return new PlayerInteractEvent.RightClickBlock(player, hand, POS, face, new Vec3d(POS)) {
                @Override public boolean isCancelable() { return true; }
            };
        }

        private PlayerInteractEvent.RightClickBlock use(PlayerInteractEvent.RightClickBlock event) {
            WaxAxeInteraction.onAxeUse(event);
            return event;
        }

        private void pass(PlayerInteractEvent.RightClickBlock event) {
            IBlockState before = world.state;
            assertFalse(use(event).isCanceled());
            assertSame(before, world.state);
            assertEquals(0, world.updateFlags);
            assertEquals(0, axe.getItemDamage());
            assertEquals(0, world.sounds);
        }
    }

    private static final class TestPlayer extends EntityPlayer {
        private boolean spectator;
        private int uses;
        private int broken;
        private int breakStats;

        private TestPlayer(World world) { super(world, new GameProfile(UUID.randomUUID(), "WaxLogTest")); }
        @Override public boolean isSpectator() { return spectator; }
        @Override public boolean isCreative() { return capabilities.isCreativeMode; }
        @Override public void renderBrokenItemStack(ItemStack stack) { broken++; }
        @Override public void addStat(StatBase stat, int amount) {
            if (stat == StatList.getObjectUseStats(Items.IRON_AXE)) uses += amount;
            if (stat == StatList.getObjectBreakStats(Items.IRON_AXE)) breakStats += amount;
        }
    }

    private static final class TestWorld extends World {
        private IBlockState state = state(LOG, EnumFacing.Axis.Y);
        private boolean modifiable = true;
        private boolean rejectWrite;
        private int updateFlags;
        private int sounds;
        private SoundEvent sound;

        private TestWorld(boolean remote) { super(null, null, new WorldProviderSurface(), new Profiler(), remote); }
        @Override public IBlockState getBlockState(BlockPos pos) { return POS.equals(pos) ? state : Blocks.STONE.getDefaultState(); }
        @Override public BlockPos getSpawnPoint() { return POS; }
        @Override public TileEntity getTileEntity(BlockPos pos) { return null; }
        @Override public boolean isBlockModifiable(EntityPlayer player, BlockPos pos) { return modifiable; }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            assertEquals(POS, pos);
            if (rejectWrite) return false;
            if (captureBlockSnapshots) capturedBlockSnapshots.add(new BlockSnapshot(this, pos, this.state, flags));
            this.state = state;
            return true;
        }
        @Override public void markAndNotifyBlock(BlockPos pos, Chunk chunk, IBlockState oldState, IBlockState newState, int flags) {
            updateFlags = flags;
        }
        @Override public void playSound(EntityPlayer player, BlockPos pos, SoundEvent sound, SoundCategory category, float volume, float pitch) {
            assertNull(player);
            assertEquals(POS, pos);
            assertSame(SoundCategory.BLOCKS, category);
            assertEquals(1.0F, volume, 0.0F);
            assertEquals(1.0F, pitch, 0.0F);
            this.sound = sound;
            sounds++;
        }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
