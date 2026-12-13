package com.teamresourceful.resourcefulbees.entity;

import com.google.common.base.Predicate;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.logistics.CourierPorts;
import com.teamresourceful.resourcefulbees.logistics.CourierPorts.Cargo;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip.State;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.ServerCommandManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityInject;
import net.minecraftforge.common.capabilities.CapabilityManager;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.EnergyStorage;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fml.common.discovery.ASMDataTable;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.ItemStackHandler;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import org.objectweb.asm.Type;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

/** Tests actual destination calls, including zero writes, rather than a copy of the cooldown logic. */
public class CourierBlockedDeliveryTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;

    @BeforeClass public static void bootstrap() throws Throwable {
        // Registry injection and DimensionManager are process-global inside each loader.
        URLClassLoader worker = (URLClassLoader) CourierBlockedDeliveryTest.class.getClassLoader();
        isolated = new URLClassLoader(worker.getURLs(), null);
        checks = isolated.loadClass(Checks.class.getName());
        invoke("bootstrap", "");
    }

    @AfterClass public static void close() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void itemWaitsBeforeWritingAgain() throws Throwable { invoke("inRange", "ITEM"); }
    @Test public void fluidWaitsBeforeWritingAgain() throws Throwable { invoke("inRange", "FLUID"); }
    @Test public void energyWaitsBeforeWritingAgain() throws Throwable { invoke("inRange", "ENERGY"); }
    @Test public void driftStopsNavigationUntilTheBlockedWaitExpires() throws Throwable { invoke("drift", ""); }
    @Test public void loadedBlockedCargoResumesWithAnArrivalNotTheOldCooldown() throws Throwable { invoke("reload", ""); }
    @Test public void recoveryCargoStillRetriesAtItsSourceWithoutDestinationRearm() throws Throwable { invoke("recovery", ""); }

    private static void invoke(String name, String resource) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            if (resource.isEmpty()) checks.getMethod(name).invoke(null);
            else checks.getMethod(name, String.class).invoke(null, resource);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final BlockPos HOME = new BlockPos(8, 64, 8);
        private static final Endpoint SOURCE = new Endpoint(HOME.west(2), EnumFacing.EAST);
        private static final Endpoint DESTINATION = new Endpoint(new BlockPos(18, 64, 8), EnumFacing.NORTH);
        private static final BlockPos DEST_HOVER = DESTINATION.pos.offset(DESTINATION.side);
        private static final UUID BEE = new UUID(0, 8701), ROUTE = new UUID(0, 8702);
        private static final ResourceLocation SPECIES = new ResourceLocation("resourcefulbees", "courier_bee");

        public static void bootstrap() throws IOException {
            Bootstrap.register();
            ASMDataTable data = new ASMDataTable();
            inject(data, CapabilityItemHandler.class, "ITEM_HANDLER_CAPABILITY", IItemHandler.class);
            inject(data, CapabilityFluidHandler.class, "FLUID_HANDLER_CAPABILITY", IFluidHandler.class);
            inject(data, CapabilityEnergy.class, "ENERGY", IEnergyStorage.class);
            CapabilityManager.INSTANCE.injectCapabilities(data);
            CapabilityItemHandler.register();
            CapabilityFluidHandler.register();
            CapabilityEnergy.register();
            ColonyContent.registerTile();
            BeeContent.load(BundledDefaults.load(false, false));
            BeeContent.forEachType((id, discriminator, type) -> {
                if (SPECIES.equals(id)) ForgeRegistries.ENTITIES.register(new EntityEntry(type, "courier_bee").setRegistryName(id));
            });
            DimensionManager.init();
        }

        private static void inject(ASMDataTable data, Class<?> owner, String field, Class<?> cap) {
            data.addASMData(null, CapabilityInject.class.getName(), owner.getName(), field,
                    Collections.<String, Object>singletonMap("value", Type.getType(cap)));
        }

        public static void inRange(String name) {
            try (Fixture f = new Fixture(Resource.valueOf(name), false)) {
                long blockedAt = f.blockAtDestination();
                int firstReceipt = f.limit / 2;
                f.destination.accept = firstReceipt;
                for (int offset = 1; offset <= 20; offset++) f.tickAndExpect(offset, State.BLOCKED, 1);

                f.tickGoal();
                assertEquals("retry boundary +21 must not write", 1, f.destination.writes);
                assertEquals(State.DELIVERING, f.trip().state());
                f.checkOffset(blockedAt, 21);
                for (int offset = 22; offset <= 41; offset++) f.tickAndExpect(offset, State.DELIVERING, 1);
                f.checkCargo(f.limit);
                f.tickGoal();
                f.checkOffset(blockedAt, 42);
                assertEquals(2, f.destination.writes);
                assertEquals(State.DELIVERING, f.trip().state());
                f.destination.checkContents(firstReceipt);
                f.checkCargo(f.limit - firstReceipt);

                f.destination.accept = f.limit;
                for (int offset = 43; offset <= 62; offset++) f.tickAndExpect(offset, State.DELIVERING, 2);
                f.tickGoal();
                f.checkOffset(blockedAt, 63);
                f.checkDelivered(3);
                System.out.printf("R87_COURIER %s block=%d arm=+21 partial=+42 final=+63 writes=%d amount=%d%n",
                        name, blockedAt, f.destination.writes, f.destination.amount());
            }
        }

        public static void drift() {
            try (Fixture f = new Fixture(Resource.ITEM, false)) {
                long blockedAt = f.blockAtDestination();
                f.destination.accept = f.limit;
                f.moveTo(DESTINATION.pos.east(4));
                // A nonempty real navigator path proves that the goal stops navigation while waiting.
                for (int offset = 1; offset <= 21; offset++) {
                    assertTrue(f.bee().getNavigator().setPath(new Path(new PathPoint[]{new PathPoint(21, 64, 8)}), 1D));
                    f.tickGoal();
                    State expected = offset <= 20 ? State.BLOCKED : State.TRAVELING_TO_DESTINATION;
                    assertEquals("drift state at +" + offset, expected, f.trip().state());
                    assertTrue("navigation still active at +" + offset, f.bee().getNavigator().noPath());
                    assertEquals(1, f.destination.writes);
                }
                f.checkOffset(blockedAt, 21);
                f.checkCargo(f.limit);
                f.moveTo(DEST_HOVER);
                f.tickAndExpect(22, State.DELIVERING, 1); // Loaded arrival, not the transfer itself.
                f.tickGoal();
                f.checkOffset(blockedAt, 23);
                f.checkDelivered(2);
                System.out.printf("R87_COURIER DRIFT block=%d travel=+21 arrival=+22 commit=+23 writes=%d%n",
                        blockedAt, f.destination.writes);
            }
        }

        public static void reload() throws IOException {
            try (Fixture f = new Fixture(Resource.FLUID, false)) {
                long blockedAt = f.blockAtDestination();
                f.destination.accept = f.limit;
                for (int offset = 1; offset <= 5; offset++) f.tickAndExpect(offset, State.BLOCKED, 1);
                NBTTagCompound saved = f.reloadCourierAndController();
                assertEquals("BLOCKED", saved.getCompoundTag("Courier").getString("State"));
                assertEquals(State.TRAVELING_TO_DESTINATION, f.trip().state());
                f.checkCargo(f.limit);
                f.tickAndExpect(6, State.DELIVERING, 1);
                f.tickGoal();
                f.checkOffset(blockedAt, 7);
                f.checkDelivered(2);
                System.out.printf("R87_COURIER NBT block=%d reload=+5 arrival=+6 commit=+7 writes=%d%n",
                        blockedAt, f.destination.writes);
            }
        }

        public static void recovery() throws IOException {
            try (Fixture f = new Fixture(Resource.ITEM, true)) {
                f.pickUp();
                assertEquals(State.BLOCKED, f.trip().state());
                assertTrue(f.trip().isRecovery());
                f.checkCargo(f.limit + 1);
                // Overdrawn cargo goes back to the source. It is not a blocked delivery.
                f.reloadCourierAndController();
                assertEquals(SOURCE, f.trip().recoveryEndpoint(f.world));
                f.tickGoal();
                long firstReturnedAt = f.world.getTotalWorldTime();
                assertEquals(1, f.source.writes);
                f.source.checkContents(f.limit);
                f.checkCargo(1);
                for (int i = 0; i < 20; i++) f.tickGoal();
                assertTrue(f.trip().isRecovery());
                assertEquals(1, f.source.writes);
                f.tickGoal();
                f.checkOffset(firstReturnedAt, 21);
                assertEquals(2, f.source.writes);
                assertEquals(1, f.source.withdrawals);
                f.source.checkContents(f.limit + 1);
                assertFalse(f.trip().hasCargo());
                assertFalse(f.trip().isRecovery());
                assertEquals(State.TRAVELING_TO_SOURCE, f.trip().state());
                assertEquals(0, f.destination.writes);
                System.out.printf("R87_COURIER RECOVERY firstReturn=%d lastReturn=+21 source=%d destinationWrites=0%n",
                        firstReturnedAt, f.source.amount());
            }
        }

        private static final class Fixture implements AutoCloseable {
            final MemoryWorld world = new MemoryWorld();
            final Port source, destination;
            final int limit;
            TileColonyController colony;
            CourierDeliveryGoal goal;
            boolean running;

            Fixture(Resource resource, boolean overdraw) {
                limit = CourierPorts.defaultLimit(resource);
                source = new Port(resource, SOURCE, overdraw ? limit + 1 : limit, overdraw);
                destination = new Port(resource, DESTINATION, 0, false);
                install(new TileColonyController());
                world.put(SOURCE.pos, Blocks.FURNACE.getDefaultState(), source);
                world.put(DESTINATION.pos, Blocks.FURNACE.getDefaultState(), destination);
                assertTrue(colony.addRoute(new CourierRoute(ROUTE, resource, SOURCE, DESTINATION, true, 0, Execution.COURIER, Filter.NONE)));
                world.bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(SPECIES, world);
                assertNotNull(world.bee);
                bee().setUniqueId(BEE);
                moveTo(SOURCE.pos.offset(SOURCE.side));
                assertTrue(colony.couriers().recruitOrTransfer(bee()));
                colony.update();
                assertEquals(ROUTE, colony.couriers().assignment(BEE));
                assertEquals(ROUTE, trip().routeId());
                assertEquals(State.TRAVELING_TO_SOURCE, trip().state());
                assertEquals(0, source.withdrawals);
                assertEquals(0, destination.writes);
                bindGoal();
            }

            void pickUp() {
                tickGoal();
                assertEquals(State.PICKING_UP, trip().state());
                tickGoal();
                assertEquals(1, source.withdrawals);
                assertEquals(0, source.amount());
            }

            long blockAtDestination() {
                pickUp();
                assertEquals(State.TRAVELING_TO_DESTINATION, trip().state());
                checkCargo(limit);
                destination.accept = 0;
                moveTo(DEST_HOVER);
                tickAndExpect(-1, State.DELIVERING, 0);
                tickAndExpect(0, State.BLOCKED, 1);
                assertEquals(0, destination.amount());
                checkCargo(limit);
                return world.getTotalWorldTime();
            }

            void tickAndExpect(int offset, State state, int writes) {
                tickGoal();
                assertEquals("state at +" + offset, state, trip().state());
                assertEquals("writes at +" + offset, writes, destination.writes);
            }

            void checkOffset(long start, int offset) { assertEquals(start + offset, world.getTotalWorldTime()); }
            void checkDelivered(int attempts) {
                assertEquals(attempts, destination.writes);
                destination.checkContents(limit);
                assertFalse(trip().hasCargo());
                assertEquals(State.RETURNING, trip().state());
                assertEquals(1, source.withdrawals);
                assertEquals(0, source.amount());
            }

            void checkCargo(int amount) {
                Cargo cargo = trip().cargo();
                assertEquals(source.resource, cargo.resource());
                assertEquals(amount, cargo.amount());
                if (source.resource == Resource.ITEM) assertTrue(ItemStack.areItemStacksEqual(item(amount), cargo.items()));
                if (source.resource == Resource.FLUID) assertTrue(fluid(amount).isFluidStackIdentical(cargo.fluid()));
            }

            EntityResourcefulBee bee() { return world.bee; }
            CourierTrip trip() { return bee().courier().trip(); }
            void moveTo(BlockPos p) { bee().setPosition(p.getX() + .5D, p.getY() + .5D, p.getZ() + .5D); }
            void tickGoal() {
                world.getWorldInfo().setWorldTotalTime(world.getTotalWorldTime() + 1);
                bee().courier().tick(bee());
                if (running) assertTrue(goal.shouldContinueExecuting());
                else {
                    assertTrue(goal.shouldExecute());
                    goal.startExecuting();
                    running = true;
                }
                goal.updateTask();
            }

            NBTTagCompound reloadCourierAndController() throws IOException {
                NBTTagCompound saved = new NBTTagCompound();
                assertTrue(bee().writeToNBTAtomically(saved));
                saved = roundTrip(saved);
                TileColonyController copy = new TileColonyController();
                copy.readFromNBT(roundTrip(colony.writeToNBT(new NBTTagCompound())));
                install(copy);
                world.bee = (EntityResourcefulBee) EntityList.createEntityFromNBT(saved, world);
                assertNotNull(world.bee);
                assertEquals(BEE, bee().getUniqueID());
                assertEquals(ROUTE, trip().routeId());
                assertEquals(ROUTE, colony.couriers().assignment(BEE));
                bindGoal();
                return saved;
            }

            private void install(TileColonyController tile) {
                world.put(HOME, ColonyContent.CONTROLLER.getDefaultState(), tile);
                colony = tile;
            }
            private void bindGoal() {
                goal = bee().tasks.taskEntries.stream().map(entry -> entry.action).filter(CourierDeliveryGoal.class::isInstance)
                        .map(CourierDeliveryGoal.class::cast).findFirst().orElseThrow(() -> new AssertionError("No registered courier goal"));
                running = false;
            }
            @Override public void close() { DimensionManager.setWorld(0, null, world.getMinecraftServer()); }
        }

        private static NBTTagCompound roundTrip(NBTTagCompound tag) throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            CompressedStreamTools.writeCompressed(tag, bytes);
            return CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray()));
        }

        private static NBTTagCompound tag() {
            NBTTagCompound result = new NBTTagCompound();
            result.setString("r87", "exact cargo, including on partial receipt");
            return result;
        }
        private static ItemStack item(int amount) {
            if (amount == 0) return ItemStack.EMPTY;
            ItemStack result = new ItemStack(Items.DYE, amount, 4);
            result.setTagCompound(tag());
            return result;
        }
        private static FluidStack fluid(int amount) { return new FluidStack(FluidRegistry.WATER, amount, tag()); }

        private static final class Port extends TileEntity {
            final Resource resource;
            final EnumFacing side;
            final boolean overdraw;
            final ItemStackHandler items;
            final FluidTank tank;
            final EnergyStorage energy;
            int accept = Integer.MAX_VALUE, writes, withdrawals;

            Port(Resource resource, Endpoint at, int initial, boolean overdraw) {
                this.resource = resource;
                this.side = at.side;
                this.overdraw = overdraw;
                items = new ItemStackHandler(1) {
                    @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
                        ItemStack taken = super.extractItem(slot, !simulate && Port.this.overdraw ? amount + 1 : amount, simulate);
                        if (!simulate && !taken.isEmpty()) withdrawals++;
                        return taken;
                    }
                    @Override public ItemStack insertItem(int slot, ItemStack requested, boolean simulate) {
                        if (!simulate) writes++;
                        if (accept == 0) return requested;
                        ItemStack offer = ItemHandlerHelper.copyStackWithSize(requested, Math.min(accept, requested.getCount()));
                        ItemStack remainder = super.insertItem(slot, offer, simulate);
                        return ItemHandlerHelper.copyStackWithSize(requested, requested.getCount() - (offer.getCount() - remainder.getCount()));
                    }
                };
                if (resource == Resource.ITEM) items.setStackInSlot(0, item(initial));
                tank = new FluidTank(2_000) {
                    @Override public FluidStack drain(FluidStack request, boolean commit) {
                        FluidStack taken = super.drain(request, commit);
                        if (commit && taken != null && taken.amount > 0) withdrawals++;
                        return taken;
                    }
                    @Override public int fill(FluidStack request, boolean commit) {
                        if (commit) writes++;
                        return accept == 0 ? 0 : super.fill(new FluidStack(request, Math.min(accept, request.amount)), commit);
                    }
                };
                if (resource == Resource.FLUID && initial > 0) tank.setFluid(fluid(initial));
                energy = new EnergyStorage(2_000, 2_000, 2_000, resource == Resource.ENERGY ? initial : 0) {
                    @Override public int extractEnergy(int amount, boolean simulate) {
                        int taken = super.extractEnergy(amount, simulate);
                        if (!simulate && taken > 0) withdrawals++;
                        return taken;
                    }
                    @Override public int receiveEnergy(int amount, boolean simulate) {
                        if (!simulate) writes++;
                        return super.receiveEnergy(Math.min(accept, amount), simulate);
                    }
                };
            }

            int amount() {
                switch (resource) {
                    case ITEM: return items.getStackInSlot(0).getCount();
                    case FLUID: return tank.getFluidAmount();
                    case ENERGY: return energy.getEnergyStored();
                    default: throw new AssertionError(resource);
                }
            }
            void checkContents(int expected) {
                assertEquals(expected, amount());
                if (resource == Resource.ITEM) assertTrue(ItemStack.areItemStacksEqual(item(expected), items.getStackInSlot(0)));
                if (resource == Resource.FLUID) assertTrue(fluid(expected).isFluidStackIdentical(tank.getFluid()));
            }
            @Nullable @Override public <T> T getCapability(Capability<T> cap, @Nullable EnumFacing face) {
                if (face != side) return null;
                if (resource == Resource.ITEM && cap == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) return CapabilityItemHandler.ITEM_HANDLER_CAPABILITY.cast(items);
                if (resource == Resource.FLUID && cap == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY) return CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY.cast(tank);
                if (resource == Resource.ENERGY && cap == CapabilityEnergy.ENERGY) return CapabilityEnergy.ENERGY.cast(energy);
                return null;
            }
        }

        private static final class MemoryWorld extends WorldServer {
            EntityResourcefulBee bee;

            MemoryWorld() {
                super(new UnstartedServer(), new SaveHandlerMP(), new WorldInfo(new WorldSettings(0, GameType.CREATIVE,
                        false, false, WorldType.FLAT), "courier-blocked-unit"), 0, new Profiler());
                mapStorage = new MapStorage(null);
                getWorldInfo().setWorldTotalTime(500L);
            }

            @Override protected IChunkProvider createChunkProvider() { return new LoadedChunks(this); }
            @Override public File getChunkSaveLocation() {
                // Forge probes <chunk-save>/data during construction, but cannot write under a file.
                File noSave = new File(System.getProperty("java.home"), "lib/rt.jar");
                if (!noSave.isFile()) throw new AssertionError("Expected Java 8");
                return noSave;
            }
            @Override public BlockPos getTopSolidOrLiquidBlock(BlockPos pos) { return HOME; }
            @Override public IBlockState getBlockState(BlockPos pos) { return chunk(pos).getBlockState(pos); }
            @Override public TileEntity getTileEntity(BlockPos pos) { return chunk(pos).getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK); }
            @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
            @Override public <T extends Entity> List<T> getEntitiesWithinAABB(Class<? extends T> type, AxisAlignedBB box,
                    @Nullable Predicate<? super T> filter) {
                if (bee == null || !type.isInstance(bee) || !box.intersects(bee.getEntityBoundingBox())) return Collections.emptyList();
                T candidate = type.cast(bee);
                return filter == null || filter.apply(candidate) ? Collections.singletonList(candidate) : Collections.emptyList();
            }
            void put(BlockPos pos, IBlockState state, TileEntity tile) {
                LoadedChunks chunks = (LoadedChunks) getChunkProvider();
                int x = pos.getX() >> 4, z = pos.getZ() >> 4;
                MemoryChunk chunk = chunks.loaded.computeIfAbsent(ChunkPos.asLong(x, z), key -> new MemoryChunk(this, x, z));
                chunk.states.put(pos, state);
                chunk.addTileEntity(pos, tile);
                assertSame(tile, getTileEntity(pos));
            }
            private Chunk chunk(BlockPos pos) { return getChunkProvider().provideChunk(pos.getX() >> 4, pos.getZ() >> 4); }
        }

        private static final class MemoryChunk extends Chunk {
            final Map<BlockPos, IBlockState> states = new HashMap<>();
            MemoryChunk(WorldServer world, int x, int z) { super(world, x, z); }
            @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        }

        private static final class LoadedChunks extends ChunkProviderServer {
            final Map<Long, MemoryChunk> loaded = new HashMap<>();
            LoadedChunks(WorldServer world) { super(world, null, null); }
            @Override public Chunk getLoadedChunk(int x, int z) { return loaded.get(ChunkPos.asLong(x, z)); }
            @Override public boolean chunkExists(int x, int z) { return getLoadedChunk(x, z) != null; }
            @Override public Chunk provideChunk(int x, int z) {
                Chunk chunk = getLoadedChunk(x, z);
                if (chunk == null) throw new AssertionError("Attempted access to unloaded chunk " + x + "," + z);
                return chunk;
            }
            @Override public Chunk loadChunk(int x, int z, Runnable callback) { throw new AssertionError("No chunk loads"); }
        }

        private static final class UnstartedServer extends MinecraftServer {
            UnstartedServer() {
                super(new File("."), Proxy.NO_PROXY, new DataFixer(0), null, null, null, null);
                setPlayerList(new PlayerList(this) {});
            }
            @Override public ServerCommandManager createCommandManager() { return null; }
            @Override public boolean init() { throw new AssertionError("Do not start a server"); }
            @Override public boolean canStructuresSpawn() { return false; }
            @Override public GameType getGameType() { return GameType.CREATIVE; }
            @Override public EnumDifficulty getDifficulty() { return EnumDifficulty.NORMAL; }
            @Override public boolean isHardcore() { return false; }
            @Override public int getOpPermissionLevel() { return 0; }
            @Override public boolean shouldBroadcastRconToOps() { return false; }
            @Override public boolean shouldBroadcastConsoleToOps() { return false; }
            @Override public boolean isDedicatedServer() { return false; }
            @Override public boolean shouldUseNativeTransport() { return false; }
            @Override public boolean isCommandBlockEnabled() { return false; }
            @Override public String shareToLAN(GameType mode, boolean commands) { throw new AssertionError("No network"); }
        }
    }
}
