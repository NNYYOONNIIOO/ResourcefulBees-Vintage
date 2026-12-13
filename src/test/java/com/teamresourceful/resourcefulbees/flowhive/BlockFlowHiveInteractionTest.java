package com.teamresourceful.resourcefulbees.flowhive;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.honey.HoneyTransfers;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.ForgeModContainer;
import net.minecraftforge.common.capabilities.CapabilityInject;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.discovery.ASMDataTable;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.objectweb.asm.Type;
import sun.reflect.ReflectionFactory;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.util.Collections;
import java.util.UUID;

import static org.junit.Assert.*;

public class BlockFlowHiveInteractionTest {
    private static URLClassLoader forge;
    private static Class<?> checks;

    @BeforeClass public static void bootstrap() throws Throwable {
        // Real Forge capability and honey registry setup must not mutate other test fixtures.
        forge = new URLClassLoader(((URLClassLoader) BlockFlowHiveInteractionTest.class.getClassLoader()).getURLs(), null);
        checks = forge.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void close() throws IOException { if (forge != null) forge.close(); }

    @Test public void creativeHoneyBucketKeepsOffhandAndAddsOnlyOneResult() throws Throwable { run("creativeHoney"); }
    @Test public void creativeForgeBucketAlsoGetsTheFilledResult() throws Throwable { run("creativeWater"); }
    @Test public void shortTankDoesNotFillACreativeBucket() throws Throwable { run("shortTank"); }
    @Test public void fullCreativeInventoryDoesNotDropAResult() throws Throwable { run("fullInventory"); }
    @Test public void survivalEmptyBucketStillBecomesFilledBucket() throws Throwable { run("survival"); }
    @Test public void filledBucketCannotDepositAndNoFluidCapabilityIsExposed() throws Throwable { run("noInput"); }
    @Test public void taggedWaterReplacesASurvivalOffhandBucket() throws Throwable { run("taggedWater"); }
    @Test public void taggedLavaFillsACreativeBucketWithoutDuplicateResults() throws Throwable { run("taggedLava"); }
    @Test public void taggedWaterOverflowsToOneFilledBucketInSurvival() throws Throwable { run("taggedWaterOverflow"); }

    private static void run(String method) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(forge);
        try {
            checks.getMethod(method).invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final BlockPos POS = new BlockPos(2, 64, 2);
        private static BlockFlowHive block;
        private static Fluid honey;
        private static Item honeyBucket;

        public static void register() throws Exception {
            Bootstrap.register();
            installFfdReflectionMapping();
            ASMDataTable data = new ASMDataTable();
            capField(data, CapabilityItemHandler.class, "ITEM_HANDLER_CAPABILITY", IItemHandler.class);
            capField(data, CapabilityFluidHandler.class, "FLUID_HANDLER_CAPABILITY", IFluidHandler.class);
            capField(data, CapabilityFluidHandler.class, "FLUID_HANDLER_ITEM_CAPABILITY", IFluidHandlerItem.class);
            CapabilityManager.INSTANCE.injectCapabilities(data);
            CapabilityItemHandler.register();
            CapabilityFluidHandler.register();
            assertNotNull(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY);
            assertNotNull(CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY);

            // FluidBucketWrapper looks up the singleton even without a Universal Bucket.
            Field instance = ForgeModContainer.class.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            instance.set(null, ReflectionFactory.getReflectionFactory().newConstructorForSerialization(
                    ForgeModContainer.class, Object.class.getDeclaredConstructor()).newInstance());

            HoneyContent.load(BundledDefaults.load(false, false));
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            HoneyContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            honey = HoneyContent.fromUpstream(new ResourceLocation("resourcefulbees", "honey_fluid_source"));
            assertNotNull(honey);
            honeyBucket = HoneyTransfers.variant(honey).bucket();
            assertNotNull(honeyBucket);
            FlowHiveContent.blocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            block = FlowHiveContent.FLOW_HIVE;
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "native_fixture").setRegistryName(FFDEntities.BEE_ID));
        }

        public static void creativeHoney() {
            TestWorld world = new TestWorld(honey, 2250, true);
            world.player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.STICK));
            world.player.setHeldItem(EnumHand.OFF_HAND, new ItemStack(Items.BUCKET, 2));
            assertTrue(world.use(EnumHand.OFF_HAND));
            assertEquals(1250, world.amount());
            assertSame(Items.STICK, world.player.getHeldItemMainhand().getItem());
            assertSame(Items.BUCKET, world.player.getHeldItemOffhand().getItem());
            assertEquals(2, world.player.getHeldItemOffhand().getCount());
            assertEquals("creative pickup should give the missing full bucket", 1, world.count(honeyBucket));
            assertTrue(world.use(EnumHand.OFF_HAND));
            assertEquals("already owning the result does not stop extraction", 250, world.amount());
            assertEquals("do not duplicate a full bucket already in main inventory", 1, world.count(honeyBucket));
            assertEquals(2, world.sounds);
            assertEquals(0, world.player.drops);
        }

        public static void creativeWater() {
            TestWorld world = new TestWorld(FluidRegistry.WATER, 1000, true);
            world.player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.BUCKET));
            assertTrue(world.use(EnumHand.MAIN_HAND));
            assertEquals(0, world.amount());
            assertSame(Items.BUCKET, world.player.getHeldItemMainhand().getItem());
            assertEquals("keep Forge's filled result too", 1, world.count(Items.WATER_BUCKET));
            assertEquals(1, world.sounds);
        }

        public static void shortTank() {
            TestWorld world = new TestWorld(honey, 999, true);
            world.player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.BUCKET));
            assertFalse(world.use(EnumHand.MAIN_HAND));
            assertEquals(999, world.amount());
            assertSame(Items.BUCKET, world.player.getHeldItemMainhand().getItem());
            assertEquals(0, world.count(honeyBucket));
            assertEquals(0, world.sounds);
            assertEquals(0, world.player.drops);
        }

        public static void fullInventory() {
            TestWorld world = new TestWorld(honey, 1000, true);
            for (int i = 0; i < world.player.inventory.mainInventory.size(); i++) {
                world.player.inventory.mainInventory.set(i, new ItemStack(Items.STICK, 64));
            }
            world.player.setHeldItem(EnumHand.OFF_HAND, new ItemStack(Items.BUCKET));
            assertTrue(world.use(EnumHand.OFF_HAND));
            assertEquals(0, world.amount());
            assertSame(Items.BUCKET, world.player.getHeldItemOffhand().getItem());
            assertEquals(36 * 64, world.count(Items.STICK));
            assertEquals(0, world.count(honeyBucket));
            assertEquals(0, world.player.drops);
            assertEquals(1, world.sounds);
        }

        public static void survival() {
            TestWorld world = new TestWorld(honey, 1000, false);
            world.player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.BUCKET));
            assertTrue(world.use(EnumHand.MAIN_HAND));
            assertEquals(0, world.amount());
            assertSame(honeyBucket, world.player.getHeldItemMainhand().getItem());
            assertEquals(1, world.count(honeyBucket));
            assertEquals(1, world.sounds);
        }

        public static void noInput() {
            TestWorld world = new TestWorld(honey, 250, true);
            world.player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(honeyBucket));
            assertFalse(world.use(EnumHand.MAIN_HAND));
            assertSame(honeyBucket, world.player.getHeldItemMainhand().getItem());
            assertEquals(250, world.amount());
            assertEquals(0, world.sounds);
            for (EnumFacing face : EnumFacing.values()) assertNoFluidPort(world.tile, face);
            assertNoFluidPort(world.tile, null);
        }

        public static void taggedWater() throws Exception {
            TestWorld world = producedBatch(FluidRegistry.WATER, 1250, false);
            world.player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.STICK));
            world.player.setHeldItem(EnumHand.OFF_HAND, new ItemStack(Items.BUCKET));
            assertTrue(world.use(EnumHand.OFF_HAND));
            assertBatch(world, FluidRegistry.WATER, 250);
            assertPlainBucket(world.player.getHeldItemOffhand(), Items.WATER_BUCKET);
            assertSame(Items.STICK, world.player.getHeldItemMainhand().getItem());
            assertEquals(1, world.sounds);
            assertEquals(0, world.player.drops);

            world.player.setHeldItem(EnumHand.OFF_HAND, new ItemStack(Items.BUCKET));
            assertFalse(world.use(EnumHand.OFF_HAND));
            assertBatch(world, FluidRegistry.WATER, 250);
            assertSame(Items.BUCKET, world.player.getHeldItemOffhand().getItem());
            assertEquals(1, world.sounds);
        }

        public static void taggedLava() throws Exception {
            TestWorld world = producedBatch(FluidRegistry.LAVA, 2250, true);
            ItemStack empty = new ItemStack(Items.BUCKET, 2);
            world.player.setHeldItem(EnumHand.OFF_HAND, empty);
            assertTrue(world.use(EnumHand.OFF_HAND));
            assertBatch(world, FluidRegistry.LAVA, 1250);
            assertEquals("successful extraction must give one lava bucket", 1, world.count(Items.LAVA_BUCKET));
            ItemStack filled = world.player.inventory.mainInventory.stream()
                    .filter(stack -> stack.getItem() == Items.LAVA_BUCKET).findFirst().get();
            assertPlainBucket(filled, Items.LAVA_BUCKET);
            assertTrue(world.use(EnumHand.OFF_HAND));
            assertBatch(world, FluidRegistry.LAVA, 250);
            assertEquals(1, world.count(Items.LAVA_BUCKET));
            assertSame(empty, world.player.getHeldItemOffhand());
            assertEquals(2, empty.getCount());
            assertEquals(2, world.lavaSounds);
            assertEquals(0, world.sounds);
            assertEquals(0, world.player.drops);
        }

        public static void taggedWaterOverflow() throws Exception {
            TestWorld world = producedBatch(FluidRegistry.WATER, 1000, false);
            for (int i = 0; i < world.player.inventory.mainInventory.size(); i++) {
                world.player.inventory.mainInventory.set(i, new ItemStack(Items.STICK, 64));
            }
            world.player.setHeldItem(EnumHand.OFF_HAND, new ItemStack(Items.BUCKET, 2));
            assertTrue(world.use(EnumHand.OFF_HAND));
            assertEquals(0, world.amount());
            assertSame(Items.BUCKET, world.player.getHeldItemOffhand().getItem());
            assertEquals(1, world.player.getHeldItemOffhand().getCount());
            assertEquals(0, world.count(Items.WATER_BUCKET));
            assertEquals("stacked survival pickup should drop the full bucket if there is no space", 1, world.player.drops);
            assertPlainBucket(world.player.lastDrop, Items.WATER_BUCKET);
            assertEquals(1, world.sounds);
        }

        private static TestWorld producedBatch(Fluid fluid, int amount, boolean creative) throws Exception {
            TestWorld world = new TestWorld(creative);
            ResourceLocation recipeId = new ResourceLocation("resourcefulbees", "flowhive/honey");
            JsonObject recipe = new JsonParser().parse("{\"type\":\"resourcefulbees:flow_hive\",\"bees\":\"minecraft:bee\","
                    + "\"fluid\":{\"id\":\"minecraft:" + fluid.getName() + "\",\"amount\":" + amount
                    + ",\"components\":{\"minecraft:custom_data\":\"{batch:amber}\"}}}").getAsJsonObject();
            EntityBee bee = (EntityBee) EntityList.createEntityByIDFromName(FFDEntities.BEE_ID, world);
            assertNotNull(bee);
            assertEquals(FFDEntities.BEE_ID, EntityList.getKey(bee));

            FlowHiveRecipes.Snapshot bundled = FlowHiveRecipes.prepare(Collections.emptyMap());
            FlowHiveRecipes.publish(FlowHiveRecipes.prepare(Collections.singletonMap(recipeId, recipe)));
            try {
                // Use the native release's real delivery callback, not a tank prefill or a world tick.
                Method deliver = TileFlowHive.class.getDeclaredMethod("fillFromBee", EntityBee.class);
                deliver.setAccessible(true);
                deliver.invoke(world.tile, bee);
                assertBatch(world, fluid, amount);
                return world;
            } finally {
                FlowHiveRecipes.publish(bundled);
            }
        }

        private static void assertBatch(TestWorld world, Fluid fluid, int amount) {
            FluidStack stack = world.tile.tank().getTankProperties()[0].getContents();
            assertNotNull(stack);
            assertSame(fluid, stack.getFluid());
            assertEquals(amount, stack.amount);
            assertNotNull(stack.tag);
            assertEquals("amber", stack.tag.getCompoundTag("minecraft:custom_data").getString("batch"));
        }

        private static void assertPlainBucket(ItemStack stack, Item bucket) {
            assertSame("successful extraction must give the vanilla filled bucket", bucket, stack.getItem());
            assertEquals(1, stack.getCount());
            assertFalse(stack.hasTagCompound());
        }

        private static void assertNoFluidPort(TileFlowHive tile, EnumFacing face) {
            assertFalse(tile.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, face));
            assertNull(tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, face));
        }

        private static void installFfdReflectionMapping() throws ReflectiveOperationException {
            // A failed bucket use reaches FFD's bottle lookup; its SRG reflection string has not been mapped by FG.
            String owner = "net/minecraft/creativetab/CreativeTabs";
            remapperField("classNameBiMap", ImmutableBiMap.of(owner, owner));
            remapperField("fieldNameMaps", ImmutableMap.of(owner, ImmutableMap.of("field_78033_n:null", "tabIndex")));
        }

        private static void remapperField(String name, Object value) throws ReflectiveOperationException {
            Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(FMLDeobfuscatingRemapper.INSTANCE, value);
        }

        private static void capField(ASMDataTable data, Class<?> owner, String field, Class<?> type) {
            data.addASMData(null, CapabilityInject.class.getName(), owner.getName(), field,
                    Collections.singletonMap("value", Type.getType(type)));
        }

        private static final class TestWorld extends World {
            private final TileFlowHive tile = (TileFlowHive) block.createTileEntity(this, block.getDefaultState());
            private final TestPlayer player = new TestPlayer(this);
            private int sounds;
            private int lavaSounds;

            TestWorld(Fluid fluid, int amount, boolean creative) {
                this(creative);
                assertEquals(amount, ((FluidTank) tile.tank()).fillInternal(new FluidStack(fluid, amount), true));
            }

            TestWorld(boolean creative) {
                super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "flow"),
                        new WorldProviderSurface(), new Profiler(), false);
                player.capabilities.isCreativeMode = creative;
            }

            int amount() {
                FluidStack contents = tile.tank().getTankProperties()[0].getContents();
                return contents == null ? 0 : contents.amount;
            }

            int count(Item item) {
                return player.inventory.mainInventory.stream().filter(stack -> stack.getItem() == item)
                        .mapToInt(ItemStack::getCount).sum();
            }

            boolean use(EnumHand hand) {
                return block.onBlockActivated(this, POS, getBlockState(POS), player, hand, EnumFacing.NORTH, .5F, .5F, .5F);
            }

            @Override public IBlockState getBlockState(BlockPos pos) { return block.getDefaultState(); }
            @Override public TileEntity getTileEntity(BlockPos pos) { return POS.equals(pos) ? tile : null; }
            @Override public BlockPos getSpawnPoint() { return POS; }
            @Override public void playSound(EntityPlayer player, double x, double y, double z, SoundEvent sound,
                                            SoundCategory channel, float volume, float pitch) {
                if (sound == SoundEvents.ITEM_BUCKET_FILL) sounds++;
                if (sound == SoundEvents.ITEM_BUCKET_FILL_LAVA) lavaSounds++;
            }
            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        }

        private static final class TestPlayer extends EntityPlayer {
            private int drops;
            private ItemStack lastDrop = ItemStack.EMPTY;
            TestPlayer(World world) { super(world, new GameProfile(new UUID(0, 1), "FlowBucket")); }
            @Override public boolean isSpectator() { return false; }
            @Override public boolean isCreative() { return capabilities.isCreativeMode; }
            @Override public EntityItem dropItem(ItemStack stack, boolean around) {
                drops++;
                lastDrop = stack.copy();
                return null;
            }
        }
    }
}
