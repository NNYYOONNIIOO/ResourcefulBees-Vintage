package com.teamresourceful.resourcefulbees.generator;

import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.CommandBlockData;
import net.minecraft.command.ICommandSender;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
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
import net.minecraftforge.common.capabilities.CapabilityInject;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fml.common.discovery.ASMDataTable;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.objectweb.asm.Type;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Collections;

import static org.junit.Assert.*;

public class HoneyGeneratorEnergyTest {
    private static URLClassLoader forge;
    private static Class<?> checks;

    @BeforeClass public static void register() throws Throwable {
        // Capability injection and registry fixtures must not leak into other tests.
        forge = new URLClassLoader(((URLClassLoader) HoneyGeneratorEnergyTest.class.getClassLoader()).getURLs(), null);
        checks = forge.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void close() throws IOException { if (forge != null) forge.close(); }

    @Test public void upgradedBatteryCommitsOnlyAWholeRecipeTick() throws Throwable { run("wholeTick"); }
    @Test public void fullChargeDuringActivationStopsProcessingInTheSameTick() throws Throwable { run("activationCharge"); }
    @Test public void simulatedActivationChargeLeavesRoomForAnExactFill() throws Throwable { run("activationSimulation"); }
    @Test public void allSidesShareTheBaseInsertLimitAndAllowSeparatePulls() throws Throwable { run("sides"); }
    @Test public void transferClampChangesWithItsSlotOrReopenNotWithStorageUpgrade() throws Throwable { run("transferOrder"); }
    @Test public void firstTickAfterNbtReopenUsesCurrentFuelWithoutReplayingPreviousTick() throws Throwable { run("restartFuel"); }
    @Test public void attachingAReopenedTilePinsFuelBeforeItsFirstTick() throws Throwable { run("fuelSelectedOnLoad"); }
    @Test public void liveBlockDataMergeKeepsTheChosenFuelUntilTheTankEmpties() throws Throwable { run("liveFuelBlockData"); }
    @Test public void holderSetUnionUsesPackRatesOnTheFirstTick() throws Throwable { run("holderUnionTick"); }
    @Test public void partialComponentFuelBurnsOnlyItsTaggedHoneyAtPackRates() throws Throwable { run("partialComponentTick"); }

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
        private static final int BASE = 100_000;
        private static final ResourceLocation SOURCE = new ResourceLocation("resourcefulbees", "honey_fluid_source");
        private static final ResourceLocation FUEL = new ResourceLocation("resourcefulbees", "honeygen/rbee_honey");
        private static Fluid honey;

        public static void register() throws IOException {
            Bootstrap.register();
            ASMDataTable capabilities = new ASMDataTable();
            capField(capabilities, CapabilityEnergy.class, "ENERGY", IEnergyStorage.class);
            capField(capabilities, CapabilityFluidHandler.class, "FLUID_HANDLER_CAPABILITY", IFluidHandler.class);
            capField(capabilities, CapabilityItemHandler.class, "ITEM_HANDLER_CAPABILITY", IItemHandler.class);
            CapabilityManager.INSTANCE.injectCapabilities(capabilities);
            CapabilityEnergy.register();
            CapabilityFluidHandler.register();
            CapabilityItemHandler.register();
            assertNotNull(CapabilityEnergy.ENERGY);
            assertNotNull(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY);
            assertNotNull(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY);

            HoneyContent.load(BundledDefaults.load(true, false));
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            GeneratorContent.blocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            GeneratorContent.items(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            GeneratorContent.registerTile();
            honey = HoneyContent.fromUpstream(SOURCE);
            assertNotNull(honey);
        }

        public static void wholeTick() throws IOException {
            TileHoneyGenerator tile = new TileHoneyGenerator();
            new TickWorld(tile);
            upgrade(tile, 1, 1);
            assertEquals(325_000, tile.energy().getMaxEnergyStored());
            fuel(BASE + 1, 7);
            assertEquals(40, tile.tank().fill(new FluidStack(honey, 40), true));
            tile.update();
            assertEquals("oversized insertion must not spend honey", 40, tile.tank().getFluidAmount());
            assertEquals("oversized insertion must not generate a partial batch", 0, tile.energy().getEnergyStored());

            tile.tank().drain(40, true); // Deliberately clear the live tile's cached fuel before changing the rate.
            fuel(BASE, 7);
            assertEquals(40, tile.tank().fill(new FluidStack(honey, 40), true));
            tile.update();
            assertEquals(33, tile.tank().getFluidAmount());
            assertEquals(BASE, tile.energy().getEnergyStored());
        }

        public static void activationCharge() throws IOException { checkActivation(false); }
        public static void activationSimulation() throws IOException { checkActivation(true); }

        private static void checkActivation(boolean simulate) throws IOException {
            HoneyGeneratorRecipes.load();
            TileHoneyGenerator tile = new TileHoneyGenerator();
            ActivationCharge charge = new ActivationCharge(simulate);
            TickWorld world = new TickWorld(tile, charge);
            IEnergyStorage input = tile.getCapability(CapabilityEnergy.ENERGY, EnumFacing.NORTH);
            assertNotNull(input);
            assertEquals(BASE - 125, input.receiveEnergy(BASE - 125, false));
            assertEquals(25, tile.tank().fill(new FluidStack(honey, 25), true));
            assertFalse(world.getBlockState(TickWorld.POS).getValue(BlockHoneyGenerator.ACTIVE));

            tile.update();
            assertEquals("one native activation notification", 1, charge.calls);
            assertEquals("the charging callback could accept exactly the open room", 125, charge.accepted);
            assertEquals(BASE, input.getEnergyStored());
            assertEquals(simulate ? 20 : 25, tile.tank().getFluidAmount());
            assertEquals("ACTIVE at the end of the activation tick", simulate,
                    world.getBlockState(TickWorld.POS).getValue(BlockHoneyGenerator.ACTIVE).booleanValue());
        }

        public static void sides() {
            TileHoneyGenerator tile = new TileHoneyGenerator();
            upgrade(tile, 1, 1);
            upgrade(tile, 2, 1);
            for (EnumFacing side : EnumFacing.values()) assertPorts(tile, side);
            assertPorts(tile, null);
            IEnergyStorage north = tile.getCapability(CapabilityEnergy.ENERGY, EnumFacing.NORTH);
            IEnergyStorage south = tile.getCapability(CapabilityEnergy.ENERGY, EnumFacing.SOUTH);
            assertNotNull(north);
            assertNotNull(south);
            assertEquals(BASE, north.receiveEnergy(250_000, true));
            assertEquals(0, south.getEnergyStored());
            assertEquals(BASE, north.receiveEnergy(250_000, false));
            assertEquals(BASE, south.receiveEnergy(250_000, false));
            assertEquals(200_000, north.getEnergyStored());
            assertEquals(150, south.extractEnergy(1_000, true));
            assertEquals(200_000, north.getEnergyStored());
            assertEquals(150, south.extractEnergy(1_000, false));
            assertEquals(150, north.extractEnergy(1_000, false));
            assertEquals(199_700, south.getEnergyStored());
        }

        public static void transferOrder() {
            PortConfig.HoneyGenerator settings = PortConfig.honeyGenerator;
            int previous = settings.maxEnergyCapacity;
            settings.maxEnergyCapacity = 10_000; // Legal config; twelve transfer upgrades exceed base storage.
            try {
                TileHoneyGenerator tile = new TileHoneyGenerator();
                upgrade(tile, 2, 12);
                assertEquals(10_000, tile.transferRate());
                upgrade(tile, 1, 1);
                assertEquals(32_500, tile.energy().getMaxEnergyStored());
                assertEquals("capacity slot is not a transfer refresh", 10_000, tile.transferRate());
                assertEquals(10_000, tile.energy().receiveEnergy(10_000, false));
                assertEquals(10_000, tile.energy().receiveEnergy(10_000, false));
                assertEquals(10_000, tile.energy().extractEnergy(20_000, true));

                TileHoneyGenerator reopened = restore(tile);
                assertEquals(20_000, reopened.energy().getEnergyStored());
                assertEquals(32_500, reopened.energy().getMaxEnergyStored());
                assertEquals(12, reopened.upgrades().getStackInSlot(2).getCount());
                assertEquals("load recalculates storage before transfer", 12_974, reopened.transferRate());
                assertEquals(12_974, reopened.energy().extractEnergy(20_000, true));
                assertEquals(10_000, reopened.energy().receiveEnergy(12_500, true));

                tile.upgrades().setStackInSlot(2, ItemStack.EMPTY);
                upgrade(tile, 2, 12);
                assertEquals("changing the transfer slot also recomputes the limit", 12_974, tile.transferRate());
            } finally {
                settings.maxEnergyCapacity = previous;
            }
        }

        public static void restartFuel() throws IOException {
            HoneyGeneratorRecipes.load();
            TileHoneyGenerator prior = new TileHoneyGenerator();
            new TickWorld(prior);
            upgrade(prior, 3, 1);
            assertEquals(100, prior.tank().fill(new FluidStack(honey, 100), true));
            prior.update(); // 125 * 1.25 RF and 5 * (1 + 2.75) mB, each truncated.
            assertEquals(82, prior.tank().getFluidAmount());
            assertEquals(156, prior.energy().getEnergyStored());

            fuel(200, 7);
            TileHoneyGenerator reopened = restore(prior);
            new TickWorld(reopened);
            assertEquals(82, reopened.tank().getFluidAmount());
            assertEquals(156, reopened.energy().getEnergyStored());
            reopened.update();
            assertEquals(56, reopened.tank().getFluidAmount()); // one new tick at 26 mB
            assertEquals(406, reopened.energy().getEnergyStored()); // one new tick at 250 RF

            prior.update(); // An uninterrupted, nonempty tank retains its chosen recipe, as in 26.3.
            assertEquals(64, prior.tank().getFluidAmount());
            assertEquals(312, prior.energy().getEnergyStored());
        }

        public static void fuelSelectedOnLoad() throws IOException {
            fuel(125, 5);
            TileHoneyGenerator original = new TileHoneyGenerator();
            new TickWorld(original);
            assertEquals(25, original.tank().fill(new FluidStack(honey, 25), true));
            TileHoneyGenerator loadedBeforeReload = restore(original);
            new TickWorld(loadedBeforeReload); // World.addTileEntity invokes the Forge onLoad hook.

            fuel(200, 7);
            TileHoneyGenerator loadedAfterReload = restore(original);
            new TickWorld(loadedAfterReload);
            loadedBeforeReload.update();
            loadedAfterReload.update();
            assertEquals("fuel present at onLoad", 20, loadedBeforeReload.tank().getFluidAmount());
            assertEquals(125, loadedBeforeReload.energy().getEnergyStored());
            assertEquals("a later load uses the replacement", 18, loadedAfterReload.tank().getFluidAmount());
            assertEquals(200, loadedAfterReload.energy().getEnergyStored());
        }

        public static void liveFuelBlockData() throws Exception {
            fuel(125, 5);
            TileHoneyGenerator tile = new TileHoneyGenerator();
            World world = new TickWorld(tile);
            assertEquals(25, tile.tank().fill(new FluidStack(honey, 25), true));
            tile.update();
            assertEquals(20, tile.tank().getFluidAmount());
            assertEquals(125, tile.energy().getEnergyStored());
            assertTrue(world.getBlockState(tile.getPos()).getValue(BlockHoneyGenerator.ACTIVE));

            fuel(200, 7);
            NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
            new CommandBlockData().execute(null, new ICommandSender() {
                @Override public String getName() { return "generator-test"; }
                @Override public boolean canUseCommand(int level, String command) { return true; }
                @Override public World getEntityWorld() { return world; }
                @Override public MinecraftServer getServer() { return null; }
            }, new String[] {"0", "64", "0", "{r97_witness:1b}"});
            assertSame(tile, world.getTileEntity(tile.getPos()));
            assertEquals(saved, tile.writeToNBT(new NBTTagCompound()));
            tile.update();
            assertEquals(15, tile.tank().getFluidAmount());
            assertEquals(250, tile.energy().getEnergyStored());

            assertEquals(15, tile.tank().drain(15, true).amount);
            assertEquals(25, tile.tank().fill(new FluidStack(honey, 25), true));
            tile.update();
            assertEquals(18, tile.tank().getFluidAmount());
            assertEquals(450, tile.energy().getEnergyStored());
        }

        public static void holderUnionTick() throws IOException {
            ResourceLocation recipe = new ResourceLocation("r67", "honeygen/aaa_holder_union");
            ResourceLocation tag = new ResourceLocation("r67", "base_fuels");
            String json = "{\"type\":\"resourcefulbees:honey_gen\",\"honey\":{\"type\":\"neoforge:or\",\"values\":["
                    + "\"#r67:base_fuels\",{\"type\":\"neoforge:or\",\"values\":[[\"resourcefulbees:rainbow_honey_fluid_source\"],"
                    + "\"resourcefulbees:catnip_honey_fluid_source\"]}]},\"energyFillRate\":340,\"honeyDrainRate\":7}";
            HoneyGeneratorRecipes.publish(HoneyGeneratorRecipes.prepare(
                    Collections.singletonMap(recipe, new JsonParser().parse(json).getAsJsonObject()),
                    Collections.singletonMap(tag, Collections.singleton(honey))));

            assertFirstTick("honey", 18, 340);
            assertFirstTick("rainbow_honey", 18, 340);
            assertFirstTick("catnip_honey", 18, 340);
            assertFirstTick("starry_honey", 5, 1500); // Not in the union: keep the bundled recipe.
        }

        public static void partialComponentTick() throws IOException {
            ResourceLocation recipe = new ResourceLocation("r69", "honeygen/aaa_partial_fuel");
            ResourceLocation eligible = new ResourceLocation("r69", "eligible_fuels");
            String json = "{\"type\":\"resourcefulbees:honey_gen\",\"honey\":{\"neoforge:ingredient_type\":\"neoforge:components\","
                    + "\"fluids\":\"#r69:eligible_fuels\",\"components\":{}},\"energyFillRate\":460,\"honeyDrainRate\":9}";
            HoneyGeneratorRecipes.publish(HoneyGeneratorRecipes.prepare(
                    Collections.singletonMap(recipe, new JsonParser().parse(json).getAsJsonObject()),
                    Collections.singletonMap(eligible, Collections.singleton(honey))));

            assertFirstTick("honey", 16, 460);
            assertFirstTick("rainbow_honey", 20, 125); // Admitted by the tank, but not selected by this fuel.
        }

        private static void assertFirstTick(String stem, int remaining, int energy) {
            Fluid fluid = HoneyContent.fromUpstream(new ResourceLocation("resourcefulbees", stem + "_fluid_source"));
            assertNotNull(stem, fluid);
            TileHoneyGenerator tile = new TileHoneyGenerator();
            new TickWorld(tile);
            IFluidHandler intake = tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.NORTH);
            assertNotNull(stem, intake);
            assertEquals(stem, 25, intake.fill(new FluidStack(fluid, 25), true));
            tile.update();
            assertEquals(stem, remaining, tile.tank().getFluidAmount());
            assertEquals(stem, energy, tile.energy().getEnergyStored());
        }

        private static void assertPorts(TileHoneyGenerator tile, EnumFacing side) {
            assertTrue(tile.hasCapability(CapabilityEnergy.ENERGY, side));
            assertSame(tile.energy(), tile.getCapability(CapabilityEnergy.ENERGY, side));
            assertTrue(tile.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, side));
            assertSame(tile.tank(), tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, side));
            assertFalse(tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, side));
            assertNull(tile.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, side));
        }

        private static void capField(ASMDataTable capabilities, Class<?> owner, String field, Class<?> type) {
            capabilities.addASMData(null, CapabilityInject.class.getName(), owner.getName(), field,
                    Collections.singletonMap("value", Type.getType(type)));
        }

        private static void upgrade(TileHoneyGenerator tile, int slot, int count) {
            ItemStack stack = new ItemStack(GeneratorContent.upgrade(slot), count);
            assertTrue(tile.upgrades().isItemValid(slot, stack));
            assertTrue(count <= tile.upgrades().getSlotLimit(slot));
            tile.upgrades().setStackInSlot(slot, stack);
        }

        private static TileHoneyGenerator restore(TileHoneyGenerator tile) {
            NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
            TileEntity reopened = TileEntity.create(null, saved);
            assertTrue(reopened instanceof TileHoneyGenerator);
            return (TileHoneyGenerator) reopened;
        }

        private static void fuel(int rf, int mb) throws IOException {
            String json = "{\"type\":\"resourcefulbees:honey_gen\",\"honey\":\"" + SOURCE + "\",\"energyFillRate\":" + rf
                    + ",\"honeyDrainRate\":" + mb + "}";
            HoneyGeneratorRecipes.publish(HoneyGeneratorRecipes.prepare(Collections.singletonMap(FUEL,
                    new JsonParser().parse(json).getAsJsonObject())));
        }
    }

    private static final class ActivationCharge extends Block {
        private final boolean simulate;
        private int calls;
        private int accepted;

        ActivationCharge(boolean simulate) {
            super(Material.ROCK);
            this.simulate = simulate;
        }

        @Override public void neighborChanged(IBlockState state, World world, BlockPos pos, Block block, BlockPos fromPos) {
            if (!TickWorld.POS.equals(fromPos) || !world.getBlockState(fromPos).getValue(BlockHoneyGenerator.ACTIVE)) return;
            calls++;
            IEnergyStorage input = world.getTileEntity(fromPos).getCapability(CapabilityEnergy.ENERGY, EnumFacing.NORTH);
            assertNotNull(input);
            accepted = input.receiveEnergy(125, simulate);
        }
    }

    /** Logical-server fixture with a real generator block state and tile, no client or chunk IO. */
    private static final class TickWorld extends World {
        private static final BlockPos POS = new BlockPos(0, 64, 0);
        private final TileHoneyGenerator tile;
        private final ActivationCharge charger;
        private IBlockState state = GeneratorContent.GENERATOR.getDefaultState();

        TickWorld(TileHoneyGenerator tile) { this(tile, null); }

        TickWorld(TileHoneyGenerator tile, ActivationCharge charger) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "generator"),
                    new WorldProviderSurface(), new Profiler(), false);
            this.tile = tile;
            this.charger = charger;
            provider.setWorld(this);
            tile.setPos(POS);
            assertTrue(addTileEntity(tile));
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            if (POS.equals(pos)) return state;
            return charger != null && POS.north().equals(pos) ? charger.getDefaultState() : Blocks.AIR.getDefaultState();
        }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            assertEquals(POS, pos);
            IBlockState previous = this.state;
            this.state = state;
            // Swap the in-memory state, then run the real Forge notification path without a chunk.
            markAndNotifyBlock(pos, null, previous, state, flags);
            return true;
        }
        @Override public TileEntity getTileEntity(BlockPos pos) {
            assertTrue("generator must not query an unloaded neighbor", isBlockLoaded(pos));
            return POS.equals(pos) ? tile : null;
        }
        @Override public boolean isBlockLoaded(BlockPos pos) { return POS.equals(pos) || (charger != null && POS.north().equals(pos)); }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
        @Override public void notifyBlockUpdate(BlockPos pos, IBlockState before, IBlockState after, int flags) { }
        @Override public void updateComparatorOutputLevel(BlockPos pos, Block block) { }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
