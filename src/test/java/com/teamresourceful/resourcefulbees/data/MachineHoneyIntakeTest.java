package com.teamresourceful.resourcefulbees.data;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.beecon.BeeconEffect;
import com.teamresourceful.resourcefulbees.beecon.TileBeecon;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.honey.TileHoneyTank;
import com.teamresourceful.resourcefulbees.registry.BeeconContent;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import io.netty.buffer.Unpooled;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.MobEffects;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.ResourceLocation;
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
import net.minecraftforge.fluids.FluidActionResult;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.discovery.ASMDataTable;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.objectweb.asm.Type;
import sun.reflect.ReflectionFactory;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public final class MachineHoneyIntakeTest {
    private static URLClassLoader forge;
    private static Class<?> checks;

    @BeforeClass public static void register() throws Throwable {
        forge = new URLClassLoader(((URLClassLoader) MachineHoneyIntakeTest.class.getClassLoader()).getURLs(), null);
        checks = forge.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void close() throws IOException { if (forge != null) forge.close(); }

    @Test public void defaultHoneysRemainAllowed() throws Throwable { run("defaults"); }
    @Test public void beeconUsesTheReloadedTagAndPreservesEffectsOfStoredFluid() throws Throwable { run("beeconTag"); }
    @Test public void appendedTagAdmitsVanillaWaterBucketAndAutomation() throws Throwable { run("append"); }
    @Test public void honeyPotUsesReloadableHoneyTagAndRejectsUntaggedFluids() throws Throwable { run("honeyPotTag"); }
    @Test public void honeyPotTagChangesSyncToTrackingAndJoiningClients() throws Throwable { run("honeyPotTrackedClient"); }
    @Test public void worldReplaceAndLaterAppendDetermineIntake() throws Throwable { run("replaceAndAppend"); }
    @Test public void aTrackedIdleMachineUpdatesRemoteBucketSimulationOnTagChange() throws Throwable { run("trackedClient"); }
    @Test public void removingThePackRejectsNewWaterButDoesNotDeleteStoredWater() throws Throwable { run("removeAndDrain"); }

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
        private static final BlockPos POS = new BlockPos(0, 64, 0);
        private static Fluid honey, rainbow;
        private static Path root;

        public static void register() throws Exception {
            Bootstrap.register();
            CalmingContent.effects(new RegistryEvent.Register<>(new ResourceLocation("potions"), ForgeRegistries.POTIONS));
            CalmingContent.types(new RegistryEvent.Register<>(new ResourceLocation("potion_types"), ForgeRegistries.POTION_TYPES));
            // Match the existing solidification fixture: no Forge tweaker or compat discovery in plain JUnit.
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            setMapping("classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            setMapping("fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            setMapping("methodNameMaps", ImmutableMap.of());
            Field mods = Loader.class.getDeclaredField("namedMods");
            mods.setAccessible(true);
            mods.set(Loader.instance(), Collections.emptyMap());
            ForgeRegistries.BLOCKS.register(FFDBlocks.HONEY_BLOCK);
            ForgeRegistries.ITEMS.register(FFDItems.HONEY_BLOCK);

            ASMDataTable caps = new ASMDataTable();
            capField(caps, "FLUID_HANDLER_CAPABILITY", IFluidHandler.class);
            capField(caps, "FLUID_HANDLER_ITEM_CAPABILITY", IFluidHandlerItem.class);
            CapabilityManager.INSTANCE.injectCapabilities(caps);
            CapabilityFluidHandler.register();
            // Supply the stock default (no universal bucket) without constructing FML or reading its config.
            Field instance = ForgeModContainer.class.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            instance.set(null, ReflectionFactory.getReflectionFactory().newConstructorForSerialization(
                    ForgeModContainer.class, Object.class.getDeclaredConstructor()).newInstance());
            assertNotNull(FluidUtil.getFluidHandler(new ItemStack(Items.WATER_BUCKET)));

            BundledDefaults defaults = BundledDefaults.load(true, false);
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            BeeContent.load(defaults);
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
            HoneyContent.load(defaults);
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            HoneyContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            GeneratorContent.blocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            SolidificationContent.registerBlock(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            GeneratorContent.registerTile();
            HoneyPotContent.registerTile();
            BeeconContent.registerTile();
            SolidificationContent.registerTile();
            honey = HoneyContent.fromUpstream(new ResourceLocation("resourcefulbees", "honey_fluid_source"));
            rainbow = HoneyContent.fromUpstream(new ResourceLocation("resourcefulbees", "rainbow_honey_fluid_source"));
            assertNotNull(honey);
            assertNotNull(rainbow);
            root = Paths.get(Checks.class.getResource("/machine-honey-intake").toURI());
            MachineRecipeRuntime.initialize();
        }

        public static void defaults() {
            MachineRecipeRuntime.reset();
            try {
                for (boolean generator : new boolean[]{false, true}) {
                    TileHoneyTank machine = machine(generator);
                    for (HoneyContent.Variant variant : HoneyContent.variants()) {
                        if (variant.fluid() != null) expectIntake(machine, variant.fluid(), true);
                    }
                    expectIntake(machine, FluidRegistry.WATER, false);
                }
                TileBeecon beecon = new TileBeecon();
                expectIntake(beecon, honey, true);
                expectIntake(beecon, rainbow, true);
                expectIntake(beecon, FluidRegistry.WATER, false);
                expectIntake(beecon, FluidRegistry.LAVA, false);
                assertTrue(beecon.availableEffects().isEmpty());
                assertEquals(1000, port(beecon).fill(new FluidStack(rainbow, 1000), true));
                assertTrue(beecon.availableEffects().stream().anyMatch(e -> e.potion == MobEffects.SPEED && e.cost == 15F));
            } finally {
                MachineRecipeRuntime.reset();
            }
        }

        public static void beeconTag() throws IOException {
            MachineRecipeRuntime.reset();
            try {
                TestWorld server = new TestWorld(new TileBeecon(), Blocks.AIR.getDefaultState(), false);
                TestWorld client = new TestWorld(new TileBeecon(), Blocks.AIR.getDefaultState(), true);
                server.setTotalWorldTime(1L);
                client.tile.handleUpdateTag(server.tile.getUpdateTag());
                server.watch = client;
                server.tickMachine();
                int updates = server.updates;

                MachineRecipeRuntime.Snapshot append = prepare("append", "none");
                expectIntake(server.tile, FluidRegistry.WATER, false);
                append.publish();
                expectIntake(server.tile, FluidRegistry.WATER, true);
                expectIntake(client.tile, FluidRegistry.WATER, false);
                TestWorld joining = new TestWorld(new TileBeecon(), Blocks.AIR.getDefaultState(), true);
                joining.tile.handleUpdateTag(server.tile.getUpdateTag());
                assertTrue(canEmptyWater(joining.tile));
                server.tickMachine();
                assertEquals(updates + 1, server.updates);
                assertTrue(canEmptyWater(server.tile));
                assertTrue(canEmptyWater(client.tile));
                server.tickMachine();
                prepare("append", "none").publish();
                server.tickMachine();
                assertEquals(updates + 1, server.updates);
                expectIntake(server.tile, FluidRegistry.LAVA, false);

                putWater(server.tile);
                server.setTotalWorldTime(5L); // Includes the ordinary content update.
                server.tickMachine();
                assertEquals(updates + 2, server.updates);
                assertWater(client.tile.tank().getFluid());
                assertBeeconCalming(server.tile);
                assertBeeconCalming(client.tile);
                assertEquals(0, port(server.tile).fill(new FluidStack(honey, 250), true));

                prepare("stack/10-replace", "none").publish();
                server.tickMachine();
                assertEquals(updates + 3, server.updates);
                expectIntake(server.tile, FluidRegistry.WATER, false);
                expectIntake(client.tile, honey, false);
                assertWater(server.tile.tank().getFluid());
                assertBeeconCalming(client.tile);
                assertWater(port(server.tile).drain(new FluidStack(FluidRegistry.WATER, 1000), true));
                assertTrue(((TileBeecon) server.tile).availableEffects().isEmpty());
            } finally {
                MachineRecipeRuntime.reset();
            }
        }

        private static void assertBeeconCalming(TileHoneyTank tile) {
            List<BeeconEffect> effects = ((TileBeecon) tile).availableEffects();
            assertEquals(1, effects.size());
            assertSame(CalmingContent.CALMING, effects.get(0).potion);
            assertEquals(10F, effects.get(0).cost, 0F);
        }

        public static void append() throws IOException {
            try {
                MachineRecipeRuntime.Snapshot candidate = prepare("append", "none");
                // Preparing is not publishing. Water has no machine recipe in this input.
                expectIntake(machine(false), FluidRegistry.WATER, false);
                candidate.publish();
                for (boolean generator : new boolean[]{false, true}) {
                    TileHoneyTank machine = machine(generator);
                    expectIntake(machine, honey, true);
                    expectIntake(machine, rainbow, true);
                    expectIntake(machine, FluidRegistry.WATER, true);
                    expectIntake(machine, FluidRegistry.LAVA, false);
                    putWater(machine);
                    assertEquals("A valid tag member does not bypass the single-fluid rule", 0,
                            port(machine).fill(new FluidStack(honey, 250), true));
                }
            } finally {
                MachineRecipeRuntime.reset();
            }
        }

        public static void honeyPotTag() throws IOException {
            MachineRecipeRuntime.reset();
            try {
                TileHoneyPot pot = new TileHoneyPot();
                expectIntake(pot, honey, true);
                expectIntake(pot, rainbow, true);
                expectIntake(pot, FluidRegistry.WATER, false);
                expectIntake(pot, FluidRegistry.LAVA, false);
                assertEquals(0, port(pot).fill(new FluidStack(FluidRegistry.LAVA, 250), false));
                assertEquals("An untagged fluid must be rejected by a real empty-tank insertion", 0,
                        port(pot).fill(new FluidStack(FluidRegistry.LAVA, 250), true));
                assertNull(pot.tank().getFluid());

                MachineRecipeRuntime.Snapshot appended = prepare("append", "none");
                expectIntake(pot, FluidRegistry.WATER, false);
                appended.publish();
                expectIntake(pot, FluidRegistry.WATER, true);
                expectIntake(pot, FluidRegistry.LAVA, false);
                putWater(pot);
                assertEquals("The tag does not bypass the pot's one-fluid constraint", 0,
                        port(pot).fill(new FluidStack(honey, 250), false));
                assertEquals(0, port(pot).fill(new FluidStack(honey, 250), true));
                assertWater(pot.tank().getFluid());

                MachineRecipeRuntime.reset();
                expectIntake(pot, FluidRegistry.WATER, false);
                assertWater(pot.tank().getFluid());
                assertWater(port(pot).drain(new FluidStack(FluidRegistry.WATER, 1000), false));
                FluidStack removed = port(pot).drain(new FluidStack(FluidRegistry.WATER, 1000), true);
                assertWater(removed);
                assertEquals(0, pot.tank().getFluidAmount());
            } finally {
                MachineRecipeRuntime.reset();
            }
        }

        public static void honeyPotTrackedClient() throws IOException {
            MachineRecipeRuntime.reset();
            try {
                TestWorld server = honeyPotWorld(false);
                TestWorld client = honeyPotWorld(true);
                client.tile.handleUpdateTag(server.tile.getUpdateTag());
                server.watch = client;
                server.tickMachine();
                int priorUpdates = server.updates;
                assertFalse(canEmptyWater(client.tile));

                prepare("append", "none").publish();
                assertFalse("Tracked clients wait for the server policy packet", canEmptyWater(client.tile));
                TestWorld joining = honeyPotWorld(true);
                joining.tile.handleUpdateTag(server.tile.getUpdateTag());
                assertTrue("A joining client reads the current chunk update tag", canEmptyWater(joining.tile));

                server.tickMachine();
                assertEquals("Reloaded intake policy must update tracking clients", priorUpdates + 1, server.updates);
                assertTrue(canEmptyWater(server.tile));
                assertTrue(canEmptyWater(client.tile));
                assertTrue(canEmptyWater(joining.tile));
                server.tickMachine();
                assertEquals("An unchanged policy must not resend its update", priorUpdates + 1, server.updates);

                prepare("stack/10-replace", "none").publish();
                server.tickMachine();
                assertEquals(priorUpdates + 2, server.updates);
                assertFalse(canEmptyWater(server.tile));
                assertFalse(canEmptyWater(client.tile));
                TestWorld laterJoining = honeyPotWorld(true);
                laterJoining.tile.handleUpdateTag(server.tile.getUpdateTag());
                assertFalse(canEmptyWater(laterJoining.tile));
            } finally {
                MachineRecipeRuntime.reset();
            }
        }

        public static void replaceAndAppend() throws IOException {
            try {
                prepare("stack/10-replace", "none").publish();
                for (boolean generator : new boolean[]{false, true}) {
                    TileHoneyTank machine = machine(generator);
                    expectIntake(machine, honey, false);
                    expectIntake(machine, rainbow, false);
                    expectIntake(machine, FluidRegistry.LAVA, false);
                }
                prepare("append", "stack").publish();
                for (boolean generator : new boolean[]{false, true}) {
                    TileHoneyTank machine = machine(generator);
                    expectIntake(machine, honey, false);
                    expectIntake(machine, rainbow, false);
                    expectIntake(machine, FluidRegistry.WATER, false);
                    expectIntake(machine, FluidRegistry.LAVA, true);
                }
            } finally {
                MachineRecipeRuntime.reset();
            }
        }

        public static void trackedClient() throws IOException {
            for (boolean generator : new boolean[]{false, true}) {
                MachineRecipeRuntime.reset();
                try {
                    TestWorld server = new TestWorld(generator, false), client = new TestWorld(generator, true);
                    client.tile.handleUpdateTag(server.tile.getUpdateTag()); // initial chunk update
                    server.watch = client;
                    server.tickMachine();
                    int priorUpdates = server.updates;
                    assertFalse(canEmptyWater(client.tile));

                    prepare("append", "none").publish();
                    assertFalse("The client must not read integrated-server statics", canEmptyWater(client.tile));
                    TestWorld joining = new TestWorld(generator, true);
                    joining.tile.handleUpdateTag(server.tile.getUpdateTag());
                    // Serving this chunk tag must not suppress the update for clients already tracking it.
                    server.tickMachine();
                    assertEquals("An idle, empty machine has to notify tracking clients", priorUpdates + 1, server.updates);
                    assertTrue(canEmptyWater(server.tile));
                    assertTrue("Updated actual bucket simulation", canEmptyWater(client.tile));
                    assertTrue("Initial chunk update includes the active policy", canEmptyWater(joining.tile));
                    assertEquals(0, client.tile.tank().getFluidAmount());
                    server.tickMachine();
                    assertEquals("Do not send the same intake policy every tick", priorUpdates + 1, server.updates);
                    prepare("append", "none").publish();
                    server.tickMachine();
                    assertEquals("Republishing equal contents does not resync", priorUpdates + 1, server.updates);

                    prepare("stack/10-replace", "none").publish();
                    server.tickMachine();
                    assertEquals(priorUpdates + 2, server.updates);
                    assertFalse(canEmptyWater(server.tile));
                    assertFalse(canEmptyWater(client.tile));
                    expectIntake(client.tile, honey, false);
                    TestWorld newcomer = new TestWorld(generator, true);
                    newcomer.tile.handleUpdateTag(server.tile.getUpdateTag());
                    expectIntake(newcomer.tile, rainbow, false); // explicit empty is not the default policy
                } finally {
                    MachineRecipeRuntime.reset();
                }
            }
        }

        public static void removeAndDrain() throws IOException {
            for (boolean generator : new boolean[]{false, true}) {
                try {
                    prepare("append", "none").publish();
                    TileHoneyTank machine = machine(generator);
                    putWater(machine);
                    NBTTagCompound saved = machine.writeToNBT(new NBTTagCompound());
                    assertFalse(saved.hasKey("machineHoneyIntake"));
                    MachineRecipeRuntime.reset();
                    TileHoneyTank reopened = machine(generator);
                    reopened.readFromNBT(saved);
                    for (TileHoneyTank tile : new TileHoneyTank[]{machine, reopened}) {
                        expectIntake(tile, FluidRegistry.WATER, false);
                        assertWater(port(tile).drain(new FluidStack(FluidRegistry.WATER, 1000), false));
                        assertWater(tile.tank().getFluid());
                        FluidActionResult bucket = FluidUtil.tryFillContainer(new ItemStack(Items.BUCKET), port(tile), 1000, null, true);
                        assertTrue(bucket.isSuccess());
                        assertSame(Items.WATER_BUCKET, bucket.getResult().getItem());
                        assertEquals(0, tile.tank().getFluidAmount());
                        expectIntake(tile, honey, true);
                    }
                } finally {
                    MachineRecipeRuntime.reset();
                }
            }
        }

        private static MachineRecipeRuntime.Snapshot prepare(String mod, String worldPacks) throws IOException {
            LegacyDataPacks.Snapshot source = LegacyDataPacks.scan(Collections.singletonList(root.resolve(mod)),
                    root.resolve(worldPacks), Collections.singleton(MachineRecipeRuntime.FLUID_TAGS));
            return MachineRecipeRuntime.prepare(Collections.emptyMap(), source.layers(MachineRecipeRuntime.FLUID_TAGS),
                    RecipeItemTags.none(), Collections.emptyMap(), LegacyRecipeOrder.FILE_ORDER);
        }

        private static TileHoneyTank machine(boolean generator) {
            return generator ? new TileHoneyGenerator() : new TileSolidificationChamber();
        }

        private static TestWorld honeyPotWorld(boolean remote) {
            return new TestWorld(new TileHoneyPot(), HoneyPotContent.POT.getDefaultState(), remote);
        }

        private static void expectIntake(TileHoneyTank machine, Fluid fluid, boolean allowed) {
            IFluidHandler handler = port(machine);
            FluidStack stack = new FluidStack(fluid, 250);
            String context = machine.getClass().getSimpleName() + " / " + fluid.getName();
            assertEquals(context + " advertised type", allowed, handler.getTankProperties()[0].canFillFluidType(stack));
            assertEquals(context + " simulated insertion", allowed ? 250 : 0, handler.fill(stack, false));
        }

        private static boolean canEmptyWater(TileHoneyTank machine) {
            return FluidUtil.tryEmptyContainer(new ItemStack(Items.WATER_BUCKET), port(machine), 1000, null, false).isSuccess();
        }

        private static void putWater(TileHoneyTank machine) {
            FluidActionResult bucket = FluidUtil.tryEmptyContainer(new ItemStack(Items.WATER_BUCKET), port(machine), 1000, null, true);
            assertTrue(machine.getClass().getSimpleName() + " refused a tagged water bucket", bucket.isSuccess());
            assertSame(Items.BUCKET, bucket.getResult().getItem());
            assertWater(machine.tank().getFluid());
        }

        private static void assertWater(FluidStack fluid) {
            assertNotNull(fluid);
            assertSame(FluidRegistry.WATER, fluid.getFluid());
            assertEquals(1000, fluid.amount);
        }

        private static IFluidHandler port(TileHoneyTank tile) {
            IFluidHandler handler = tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.NORTH);
            assertNotNull(handler);
            return handler;
        }

        private static void setMapping(String name, Object value) throws ReflectiveOperationException {
            Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(FMLDeobfuscatingRemapper.INSTANCE, value);
        }

        private static void capField(ASMDataTable caps, String name, Class<?> type) {
            caps.addASMData(null, CapabilityInject.class.getName(), CapabilityFluidHandler.class.getName(), name,
                    Collections.singletonMap("value", Type.getType(type)));
        }

        private static final class TestWorld extends World {
            final TileHoneyTank tile;
            final IBlockState state;
            int updates;
            TestWorld watch;

            TestWorld(boolean generator, boolean remote) {
                this(machine(generator),
                        (generator ? GeneratorContent.GENERATOR : SolidificationContent.CHAMBER).getDefaultState(), remote);
            }

            TestWorld(TileHoneyTank tile, IBlockState state, boolean remote) {
                super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "machine intake"),
                        new WorldProviderSurface(), new Profiler(), remote);
                this.tile = tile;
                this.state = state;
                tile.setWorld(this);
                tile.setPos(POS);
            }

            void tickMachine() { ((ITickable) tile).update(); }

            @Override public void notifyBlockUpdate(BlockPos pos, IBlockState old, IBlockState next, int flags) {
                assertEquals(POS, pos);
                assertEquals(2, flags);
                updates++;
                if (watch != null) {
                    PacketBuffer bytes = new PacketBuffer(Unpooled.buffer());
                    try {
                        tile.getUpdatePacket().writePacketData(bytes);
                        SPacketUpdateTileEntity received = new SPacketUpdateTileEntity();
                        received.readPacketData(bytes);
                        watch.tile.onDataPacket(null, received);
                    } catch (IOException invalid) {
                        throw new AssertionError(invalid);
                    } finally {
                        bytes.release();
                    }
                }
            }
            @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
            @Override public IBlockState getBlockState(BlockPos pos) { return state; }
            @Override public TileEntity getTileEntity(BlockPos pos) { return POS.equals(pos) ? tile : null; }
            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        }
    }
}
