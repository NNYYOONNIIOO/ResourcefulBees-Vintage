package com.teamresourceful.resourcefulbees.centrifuge;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.honey.HoneyTransfers;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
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
import net.minecraftforge.fluids.UniversalBucket;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;
import net.minecraftforge.fml.common.discovery.ASMDataTable;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.objectweb.asm.Type;
import sun.reflect.ReflectionFactory;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Collections;
import java.util.UUID;

import static org.junit.Assert.*;

public class CentrifugeBucketTest {
    private static URLClassLoader forge;
    private static Class<?> checks;

    @BeforeClass public static void register() throws Throwable {
        // Honey registries and Forge's real capability injection must not leak into other tests.
        forge = new URLClassLoader(((URLClassLoader) CentrifugeBucketTest.class.getClassLoader()).getURLs(), null);
        checks = forge.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void close() throws IOException { if (forge != null) forge.close(); }

    @Test public void everyHoneyHasAForgeBucketForJei() throws Throwable { run("jeiBuckets"); }
    @Test public void oldHoneyTankSurvivesRename() throws Throwable { run("migrate"); }
    @Test public void earlyShortTankDoesNotHideAnotherFullHoney() throws Throwable { run("laterDifferent"); }
    @Test public void anOffhandStackDrawsOnlyFromTheFirstFullSlotOfTheSameHoney() throws Throwable { run("laterSame"); }
    @Test public void twoShortTanksCannotBeCombinedIntoOneBucket() throws Throwable { run("split"); }
    @Test public void thePipeCapabilityStaysOutputOnlyAndKeepsItsDrainContract() throws Throwable { run("automation"); }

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
        private static BlockCentrifuge block;
        private static Fluid honey, rainbow;

        public static void register() throws Exception {
            Bootstrap.register();
            ASMDataTable data = new ASMDataTable();
            capField(data, CapabilityItemHandler.class, "ITEM_HANDLER_CAPABILITY", IItemHandler.class);
            capField(data, CapabilityFluidHandler.class, "FLUID_HANDLER_CAPABILITY", IFluidHandler.class);
            capField(data, CapabilityFluidHandler.class, "FLUID_HANDLER_ITEM_CAPABILITY", IFluidHandlerItem.class);
            CapabilityManager.INSTANCE.injectCapabilities(data);
            CapabilityItemHandler.register();
            CapabilityFluidHandler.register();
            installForgeBucketContext();
            assertNotNull(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY);
            assertNotNull(FluidUtil.getFluidHandler(new ItemStack(Items.BUCKET)));

            HoneyContent.load(BundledDefaults.load(false, false));
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            HoneyContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            honey = HoneyContent.fromUpstream(new ResourceLocation("resourcefulbees", "honey_fluid_source"));
            rainbow = HoneyContent.fromUpstream(new ResourceLocation("resourcefulbees", "rainbow_honey_fluid_source"));
            assertNotNull(honey);
            assertNotNull(rainbow);
            block = new BlockCentrifuge();
        }

        public static void jeiBuckets() {
            assertSame(honey, FluidRegistry.getFluid("honey"));
            assertNull(FluidRegistry.getFluid("resourcefulbees_honey"));
            assertSame(rainbow, FluidRegistry.getFluid("resourcefulbees_rainbow_honey"));
            for (HoneyContent.Variant variant : HoneyContent.variants()) {
                if (variant.fluid() == null) continue;
                assertTrue(FluidRegistry.hasBucket(variant.fluid()));
                FluidStack icon = new FluidStack(variant.fluid(), 250);
                ItemStack bucket = FluidUtil.getFilledBucket(icon);
                assertFalse(bucket.isEmpty());
                FluidStack contained = FluidUtil.getFluidContained(bucket);
                assertNotNull(contained);
                assertTrue(contained.isFluidEqual(icon));
                assertEquals(Fluid.BUCKET_VOLUME, contained.amount);
            }
        }

        public static void migrate() {
            NBTTagCompound old = new NBTTagCompound();
            old.setString("FluidName", "resourcefulbees_honey");
            old.setInteger("Amount", 725);
            NBTTagCompound save = new NBTTagCompound();
            save.setTag("tank0", old);
            CentrifugeTanks tanks = new CentrifugeTanks(() -> {});
            tanks.read(save);
            assertSame(honey, tanks.contents(0).getFluid());
            assertEquals(725, tanks.contents(0).amount);
            assertEquals("honey", tanks.write().getCompoundTag("tank0").getString("FluidName"));
        }

        public static void laterDifferent() {
            TestWorld world = new TestWorld();
            world.produce(honey, 100);
            world.produce(rainbow, 1000);
            EntityPlayer player = new TestPlayer(world);
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.BUCKET));

            assertTrue("right-click must reach the second tank", world.use(player, EnumHand.MAIN_HAND));
            assertHoneyBucket(rainbow, player.getHeldItemMainhand());
            assertEquals(100, world.amount(0));
            assertEquals(0, world.amount(1));
            assertEquals(1, world.sounds);
        }

        public static void laterSame() {
            TestWorld world = new TestWorld();
            world.produce(honey, CentrifugeTanks.CAPACITY + 1500);
            assertEquals(31500, world.port().drain(31500, true).amount);
            world.produce(rainbow, 2000);
            EntityPlayer player = new TestPlayer(world);
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.STICK));
            player.setHeldItem(EnumHand.OFF_HAND, new ItemStack(Items.BUCKET, 2));

            assertTrue(world.use(player, EnumHand.OFF_HAND));
            assertSame(Items.STICK, player.getHeldItemMainhand().getItem());
            assertSame(Items.BUCKET, player.getHeldItemOffhand().getItem());
            assertEquals(1, player.getHeldItemOffhand().getCount());
            int stowed = 0;
            for (ItemStack stack : player.inventory.mainInventory) {
                if (stack.isEmpty() || stack.getItem() != HoneyTransfers.variant(honey).bucket()) continue;
                assertHoneyBucket(honey, stack);
                stowed++;
            }
            assertEquals(1, stowed);
            assertEquals("do not take the short first slot, even for the same fluid", 500, world.amount(0));
            assertEquals(500, world.amount(1));
            assertEquals(2000, world.amount(2));
            assertEquals(1, world.sounds);
        }

        public static void split() {
            TestWorld world = new TestWorld();
            world.produce(honey, CentrifugeTanks.CAPACITY + 500);
            assertEquals(31500, world.port().drain(31500, true).amount);
            EntityPlayer player = new TestPlayer(world);
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.BUCKET));

            assertFalse("two partial tanks must not make a bucket", world.use(player, EnumHand.MAIN_HAND));
            assertSame(Items.BUCKET, player.getHeldItemMainhand().getItem());
            assertEquals(1, player.getHeldItemMainhand().getCount());
            assertEquals(500, world.amount(0));
            assertEquals(500, world.amount(1));
            assertEquals(0, world.sounds);
        }

        public static void automation() {
            TestWorld world = new TestWorld();
            world.produce(honey, CentrifugeTanks.CAPACITY + 1500);
            IFluidHandler port = world.port();
            assertSame(world.tile.tanks(), port);
            assertSame(port, world.tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, null));
            assertEquals(0, port.fill(new FluidStack(honey, 1000), true));
            assertFalse(port.getTankProperties()[0].canFill());
            assertTrue(port.getTankProperties()[0].canDrain());
            assertEquals(31500, port.drain(31500, true).amount);
            assertEquals(1000, port.drain(new FluidStack(honey, 1000), false).amount);
            assertEquals(500, world.amount(0));
            assertEquals(1500, world.amount(1));
            assertEquals(1000, port.drain(1000, true).amount);
            assertEquals(0, world.amount(0));
            assertEquals(1000, world.amount(1));
        }

        private static void assertHoneyBucket(Fluid expected, ItemStack stack) {
            assertSame(HoneyTransfers.variant(expected).bucket(), stack.getItem());
            assertEquals(1, stack.getCount());
            FluidStack fluid = FluidUtil.getFluidHandler(stack).drain(1000, false);
            assertNotNull(fluid);
            assertSame(expected, fluid.getFluid());
            assertEquals(1000, fluid.amount);
        }

        private static void installForgeBucketContext() throws ReflectiveOperationException {
            // Mirror Forge construction without booting FML in the isolated test loader.
            Field enabled = FluidRegistry.class.getDeclaredField("universalBucketEnabled");
            enabled.setAccessible(true);
            enabled.setBoolean(null, true);
            Field instance = ForgeModContainer.class.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            instance.set(null, ReflectionFactory.getReflectionFactory().newConstructorForSerialization(
                    ForgeModContainer.class, Object.class.getDeclaredConstructor()).newInstance());
            UniversalBucket bucket = new UniversalBucket();
            bucket.setRegistryName("forge", "bucketfilled");
            ForgeRegistries.ITEMS.register(bucket);
            ForgeModContainer.getInstance().universalBucket = bucket;
        }

        private static void capField(ASMDataTable data, Class<?> owner, String field, Class<?> type) {
            data.addASMData(null, CapabilityInject.class.getName(), owner.getName(), field,
                    Collections.singletonMap("value", Type.getType(type)));
        }

        private static final class TestWorld extends World {
            private final TileCentrifuge tile = new TileCentrifuge();
            private int sounds;

            TestWorld() {
                super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "buckets"),
                        new WorldProviderSurface(), new Profiler(), false);
            }

            IFluidHandler port() { return tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.NORTH); }
            void produce(Fluid fluid, int amount) { ((CentrifugeTanks) tile.tanks()).insertOutput(new FluidStack(fluid, amount)); }
            int amount(int index) {
                FluidStack contents = port().getTankProperties()[index].getContents();
                return contents == null ? 0 : contents.amount;
            }

            boolean use(EntityPlayer player, EnumHand hand) {
                return block.onBlockActivated(this, POS, getBlockState(POS), player, hand, EnumFacing.NORTH, 0.5F, 0.5F, 0.5F);
            }

            @Override public IBlockState getBlockState(BlockPos pos) { return block.getDefaultState(); }
            @Override public TileEntity getTileEntity(BlockPos pos) { return POS.equals(pos) ? tile : null; }
            @Override public BlockPos getSpawnPoint() { return POS; }
            @Override public void playSound(EntityPlayer player, BlockPos pos, SoundEvent sound, SoundCategory channel,
                                            float volume, float pitch) { sounds++; }
            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        }

        private static final class TestPlayer extends EntityPlayer {
            TestPlayer(World world) { super(world, new GameProfile(new UUID(0, 1), "CentrifugeBucket")); }
            @Override public boolean isSpectator() { return false; }
            @Override public boolean isCreative() { return false; }
        }
    }
}
