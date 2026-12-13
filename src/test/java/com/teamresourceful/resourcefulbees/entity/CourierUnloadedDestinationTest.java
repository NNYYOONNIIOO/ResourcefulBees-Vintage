package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.google.common.base.Predicate;
import com.teamresourceful.resourcefulbees.logistics.BlockColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierPorts;
import com.teamresourceful.resourcefulbees.logistics.CourierPorts.Cargo;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierRouteScheduler;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip.State;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.ServerCommandManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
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
import net.minecraftforge.common.util.Constants.NBT;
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
import java.lang.reflect.Method;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

public class CourierUnloadedDestinationTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;

    @BeforeClass public static void bootstrap() throws Throwable {
        // Forge registry and capability injection must not leak into other JUnit suites.
        URLClassLoader worker = (URLClassLoader) CourierUnloadedDestinationTest.class.getClassLoader();
        isolated = new URLClassLoader(worker.getURLs(), null);
        checks = isolated.loadClass(Checks.class.getName());
        invoke("bootstrap", null);
    }

    @AfterClass public static void close() throws IOException {
        if (isolated != null) isolated.close();
    }

    @Test public void assignedItemPicksUpWhileRemoteChunkIsGoneAndReturnsAfterDelivery() throws Throwable {
        invoke("deliverAfterReload", "ITEM");
    }

    @Test public void assignedFluidPicksUpWhileRemoteChunkIsGone() throws Throwable {
        invoke("deliverAfterReload", "FLUID");
    }

    @Test public void assignedEnergyPicksUpWhileRemoteChunkIsGone() throws Throwable {
        invoke("deliverAfterReload", "ENERGY");
    }

    @Test public void missingLoadedReceiverFaceStillCancelsEmptyTrip() throws Throwable {
        invoke("loadedWrongFace", null);
    }

    @Test public void anUnloadedSourceCannotBeReadEvenAfterAValidDispatch() throws Throwable {
        invoke("unloadedSource", null);
    }

    @Test public void savedPendingEditStillPrecedesPickupWithAnUnloadedReceiver() throws Throwable {
        invoke("savedPendingEdit", null);
    }

    private static void invoke(String name, @Nullable String resource) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            Method method = resource == null ? checks.getMethod(name) : checks.getMethod(name, String.class);
            if (resource == null) method.invoke(null);
            else method.invoke(null, resource);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final BlockPos HOME = new BlockPos(15, 64, 15);
        // Controller, source and receiver are all in different chunks, with both ports in range.
        private static final Endpoint FROM = new Endpoint(new BlockPos(17, 64, 8), EnumFacing.WEST);
        // This hover point remains in a loaded chunk even when the source chunk is absent.
        private static final BlockPos SOURCE_HOVER = FROM.pos.west(2);
        private static final Endpoint TO = new Endpoint(new BlockPos(8, 64, 22), EnumFacing.NORTH);
        private static final Endpoint EDITED_TO = new Endpoint(HOME.west(2), EnumFacing.UP);
        private static final UUID BEE_ID = new UUID(0, 8601), ROUTE_ID = new UUID(0, 8602);
        private static final ResourceLocation COURIER = new ResourceLocation("resourcefulbees", "courier_bee");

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
                if (COURIER.equals(id)) ForgeRegistries.ENTITIES.register(new EntityEntry(type, "courier_bee").setRegistryName(id));
            });
            DimensionManager.init();
        }

        private static void inject(ASMDataTable data, Class<?> owner, String field, Class<?> cap) {
            data.addASMData(null, CapabilityInject.class.getName(), owner.getName(), field,
                    Collections.<String, Object>singletonMap("value", Type.getType(cap)));
        }

        public static void deliverAfterReload(String name) throws IOException {
            Resource resource = Resource.valueOf(name);
            Fixture f = new Fixture(resource);
            // A newly recruited courier cannot get this route while the remote chunk is absent.
            f.world.unload(TO.pos);
            f.tickController();
            f.assertUnassigned();
            assertEquals(f.limit, f.source.amount());
            assertEquals(0, f.source.withdrawals);

            f.loadDestination();
            f.advance(CourierRouteScheduler.DEFAULT_INTERVAL - 1);
            f.dispatch();
            long dispatchedAt = f.world.getTotalWorldTime();
            f.world.unload(TO.pos);
            f.tickDelivery(); // Arrive at the already loaded source while the destination is absent.
            assertEquals(State.PICKING_UP, f.trip().state());
            f.reloadCourierAndController();
            assertEquals(State.PICKING_UP, f.trip().state());
            f.tickDelivery();
            long pickedUpAt = f.world.getTotalWorldTime();
            assertEquals("actual withdrawals at game time " + pickedUpAt + " with the destination unloaded", 1, f.source.withdrawals);
            assertEquals(0, f.source.amount());
            assertEquals(0, f.receiver.amount());
            assertEquals(State.TRAVELING_TO_DESTINATION, f.trip().state());
            f.assertCargo(f.limit);
            assertFalse(f.world.isBlockLoaded(TO.pos));

            // The fluid witness also queues a new destination while the bee still owns cargo.
            SidedPort replacement = null;
            if (resource == Resource.FLUID) {
                replacement = new SidedPort(EDITED_TO.side, resource, 0);
                f.world.place(EDITED_TO.pos, Blocks.FURNACE.getDefaultState(), replacement);
                assertTrue(f.colony.queueEndpoint(ROUTE_ID, EDITED_TO, false));
            }
            f.reloadCourierAndController();
            assertEquals(State.TRAVELING_TO_DESTINATION, f.trip().state());
            f.tickController();
            for (int i = 0; i < 22; ++i) f.tickDelivery();
            f.assertCargo(f.limit);
            assertEquals(1, f.source.withdrawals);
            assertEquals(0, f.receiver.amount());
            if (replacement != null) {
                assertTrue(f.colony.isPending(ROUTE_ID));
                assertEquals(TO, f.colony.routes().get(ROUTE_ID).destination);
            }

            f.receiver.side = TO.side.getOpposite();
            f.loadDestination();
            f.moveTo(TO.pos.offset(TO.side)); // The fixture controls arrivals, not the navigation between ports.
            f.tickDelivery();
            assertEquals(State.DELIVERING, f.trip().state());
            f.tickDelivery();
            long blockedAt = f.world.getTotalWorldTime();
            assertEquals(State.BLOCKED, f.trip().state());
            f.assertCargo(f.limit);
            assertEquals(0, f.receiver.deliveries);
            f.receiver.side = TO.side;
            for (int i = 0; i < 20; ++i) f.tickDelivery();
            assertEquals(State.BLOCKED, f.trip().state());
            assertEquals(0, f.receiver.amount());
            f.tickDelivery(); // The blocked retry re-arms delivery, but starts a fresh transfer cooldown.
            assertEquals(State.DELIVERING, f.trip().state());
            assertEquals(0, f.receiver.deliveries);
            for (int i = 0; i < 20; ++i) f.tickDelivery();
            assertEquals(State.DELIVERING, f.trip().state());
            assertEquals(0, f.receiver.deliveries);
            f.tickDelivery();
            long deliveredAt = f.world.getTotalWorldTime();
            assertEquals(blockedAt + 42, deliveredAt);
            f.receiver.assertContents(f.limit);
            assertFalse(f.trip().hasCargo());
            assertEquals(1, f.source.withdrawals);
            assertEquals(1, f.receiver.deliveries);
            assertEquals(State.RETURNING, f.trip().state());

            System.out.printf("R86_COURIER %s dispatch=%d pickup=%d delivery=%d amount=%d withdrawals=%d deliveries=%d%n",
                    resource, dispatchedAt, pickedUpAt, deliveredAt, f.receiver.amount(), f.source.withdrawals, f.receiver.deliveries);
            if (replacement != null) {
                f.tickDelivery();
                assertEquals(State.WAITING_FOR_ROUTE_UPDATE, f.trip().state());
                f.tickController();
                assertFalse(f.colony.isPending(ROUTE_ID));
                assertEquals(EDITED_TO, f.colony.routes().get(ROUTE_ID).destination);
                assertEquals(0, replacement.amount());
                System.out.printf("R86_COURIER FLUID editApplied=%d newDestinationAmount=%d%n",
                        f.world.getTotalWorldTime(), replacement.amount());
            }
            if (resource == Resource.ITEM) f.returnAndShelter();
        }

        public static void loadedWrongFace() {
            Fixture f = new Fixture(Resource.ITEM);
            f.dispatch();
            f.tickDelivery();
            f.receiver.side = TO.side.getOpposite();
            f.tickDelivery();
            f.assertUnassigned();
            assertEquals(f.limit, f.source.amount());
            assertEquals(0, f.source.withdrawals);
        }

        public static void unloadedSource() throws IOException {
            Fixture f = new Fixture(Resource.ITEM);
            f.dispatch();
            f.tickDelivery();
            f.world.unload(FROM.pos);
            f.world.unload(TO.pos);
            f.reloadCourierAndController();
            f.tickDelivery();
            assertEquals(State.PICKING_UP, f.trip().state());
            assertEquals(ROUTE_ID, f.trip().routeId());
            assertEquals(0, f.source.withdrawals);
            assertFalse(f.trip().hasCargo());

            f.source.side = FROM.side.getOpposite();
            f.loadSource();
            for (int i = 0; i < 21; ++i) f.tickDelivery();
            assertEquals(State.PICKING_UP, f.trip().state());
            assertEquals(0, f.source.withdrawals);
            assertFalse(f.trip().hasCargo());
        }

        public static void savedPendingEdit() throws IOException {
            Fixture f = new Fixture(Resource.ITEM);
            f.dispatch();
            f.tickDelivery();
            f.world.unload(TO.pos);
            assertTrue(f.colony.queueEndpoint(ROUTE_ID, EDITED_TO, false));
            f.reloadCourierAndController();
            f.tickDelivery();
            assertEquals(State.WAITING_FOR_ROUTE_UPDATE, f.trip().state());
            assertEquals(TO, f.colony.routes().get(ROUTE_ID).destination);
            assertEquals(0, f.source.withdrawals);
            f.reloadCourierAndController();
            assertEquals(State.WAITING_FOR_ROUTE_UPDATE, f.trip().state());
            f.tickController();
            assertFalse(f.colony.isPending(ROUTE_ID));
            assertEquals(EDITED_TO, f.colony.routes().get(ROUTE_ID).destination);
            long now = f.world.getTotalWorldTime();
            f.advance(20 - (int) (now % 20));
            f.world.bee.courier().tick(f.world.bee);
            assertEquals(State.TRAVELING_TO_SOURCE, f.trip().state());
            assertEquals(0, f.source.withdrawals);
        }

        private static final class Fixture {
            final MemoryWorld world = new MemoryWorld();
            final int limit;
            final SidedPort source, receiver;
            TileColonyController colony;
            CourierDeliveryGoal delivery;
            boolean deliveryRunning;

            Fixture(Resource type) {
                limit = CourierPorts.defaultLimit(type);
                source = new SidedPort(FROM.side, type, limit);
                receiver = new SidedPort(TO.side, type, 0);
                loadColony(new TileColonyController());
                loadSource();
                loadDestination();
                assertTrue(colony.addRoute(new CourierRoute(ROUTE_ID, type, FROM, TO, true, 0, Execution.COURIER, Filter.NONE)));
                world.bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(COURIER, world);
                assertNotNull(world.bee);
                world.bee.setUniqueId(BEE_ID);
                assertTrue(world.bee.hasCourierAbility());
                moveTo(SOURCE_HOVER);
                assertTrue(colony.couriers().recruitOrTransfer(world.bee));
                resetDelivery();
            }

            void dispatch() {
                tickController();
                assertEquals(ROUTE_ID, colony.couriers().assignment(BEE_ID));
                assertEquals(ROUTE_ID, trip().routeId());
                assertEquals(State.TRAVELING_TO_SOURCE, trip().state());
                assertEquals(0, source.withdrawals);
                assertEquals(0, receiver.deliveries);
            }

            void returnAndShelter() throws IOException {
                assertTrue(colony.couriers().setScheduling(BEE_ID, true, null));
                reloadCourierAndController();
                assertEquals(State.RETURNING, trip().state());
                assertTrue(colony.couriers().shouldReassign(BEE_ID, ROUTE_ID));
                world.unload(TO.pos);
                world.unload(FROM.pos);
                moveTo(SOURCE_HOVER);
                tickDelivery();
                assertEquals(State.RETURNING, trip().state());
                assertEquals(ROUTE_ID, colony.couriers().assignment(BEE_ID));
                loadSource();
                tickDelivery();
                long returnedAt = world.getTotalWorldTime();
                assertUnassigned();
                assertEquals(1, source.withdrawals);
                assertEquals(1, receiver.deliveries);

                moveTo(colony.couriers().entrance(world));
                CourierHomeGoal home = goal(CourierHomeGoal.class);
                advance(1);
                assertTrue(home.shouldExecute());
                home.startExecuting();
                home.updateTask();
                long shelteredAt = world.getTotalWorldTime();
                assertTrue(world.bee.isDead);
                assertEquals(1, colony.couriers().storedCount());
                NBTTagCompound occupant = storedBee(saveColony());
                assertEquals(BEE_ID, occupant.getCompoundTag("EntityData").getUniqueId("UUID"));
                int threshold = occupant.getInteger("Threshold");
                assertEquals(150, threshold); // The bundled courier uses 600 ticks, quartered in a controller.
                assertEquals(0, occupant.getInteger("Ticks"));
                tickController();
                NBTTagCompound saved = saveColony();
                assertEquals(1, storedBee(saved).getInteger("Ticks"));
                restoreColony(saved);
                world.bee = null;
                for (int i = 1; i < threshold - 1; ++i) tickController();
                assertEquals(threshold - 1, storedBee(saveColony()).getInteger("Ticks"));
                assertNull(world.bee);
                tickController();
                long releasedAt = world.getTotalWorldTime();
                assertEquals(0, colony.couriers().storedCount());
                assertNotNull(world.bee);
                assertEquals(BEE_ID, world.bee.getUniqueID());
                assertTrue(world.bee.courier().belongsTo(colony));
                assertFalse(world.bee.courier().canReturn());
                assertUnassigned();
                for (int i = 0; i < 99; ++i) tickCourier();
                assertFalse(world.bee.courier().canReturn());
                tickCourier();
                assertTrue(world.bee.courier().canReturn());
                System.out.printf("R86_COURIER ITEM return=%d shelter=%d release=%d graceExpired=%d uuid=%s%n",
                        returnedAt, shelteredAt, releasedAt, world.getTotalWorldTime(), world.bee.getUniqueID());
            }

            private static NBTTagCompound storedBee(NBTTagCompound tag) {
                NBTTagList occupants = tag.getCompoundTag("Couriers").getTagList("Occupants", NBT.TAG_COMPOUND);
                assertEquals(1, occupants.tagCount());
                return occupants.getCompoundTagAt(0);
            }

            void assertUnassigned() {
                assertNull(colony.couriers().assignment(BEE_ID));
                assertNull(trip().routeId());
                assertEquals(State.IDLE, trip().state());
                assertFalse(trip().hasCargo());
            }

            void assertCargo(int expected) {
                Cargo cargo = trip().cargo();
                assertEquals(expected, cargo.amount());
                assertEquals(source.type, cargo.resource());
                switch (source.type) {
                    case ITEM: assertTrue(ItemStack.areItemStacksEqual(items(expected), cargo.items())); break;
                    case FLUID: assertTrue(fluid(expected).isFluidStackIdentical(cargo.fluid())); break;
                    case ENERGY: assertEquals(expected, cargo.energy()); break;
                }
            }

            void loadSource() { world.place(FROM.pos, Blocks.FURNACE.getDefaultState(), source); }
            void loadDestination() { world.place(TO.pos, Blocks.FURNACE.getDefaultState(), receiver); }
            void moveTo(BlockPos pos) { world.bee.setPosition(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5); }
            CourierTrip trip() { return world.bee.courier().trip(); }
            void advance(int ticks) { world.getWorldInfo().setWorldTotalTime(world.getTotalWorldTime() + ticks); }
            void tickController() { advance(1); colony.update(); }
            void tickCourier() { advance(1); world.bee.courier().tick(world.bee); }
            void tickDelivery() {
                tickCourier();
                if (!deliveryRunning) {
                    assertTrue(delivery.shouldExecute());
                    delivery.startExecuting();
                    deliveryRunning = true;
                } else assertTrue(delivery.shouldContinueExecuting());
                delivery.updateTask();
            }

            void reloadCourierAndController() throws IOException {
                NBTTagCompound entity = new NBTTagCompound();
                assertTrue(world.bee.writeToNBTAtomically(entity));
                restoreColony(saveColony());
                world.bee = (EntityResourcefulBee) EntityList.createEntityFromNBT(roundTrip(entity), world);
                assertNotNull(world.bee);
                assertEquals(BEE_ID, world.bee.getUniqueID());
                assertTrue(world.bee.courier().belongsTo(colony));
                assertEquals(colony.couriers().assignment(BEE_ID), trip().routeId());
                resetDelivery();
            }

            private NBTTagCompound saveColony() throws IOException { return roundTrip(colony.writeToNBT(new NBTTagCompound())); }
            private void restoreColony(NBTTagCompound saved) {
                TileColonyController tile = new TileColonyController();
                tile.readFromNBT(saved);
                loadColony(tile);
            }
            private void loadColony(TileColonyController tile) {
                world.place(HOME, ColonyContent.CONTROLLER.getDefaultState().withProperty(BlockColonyController.FACING, EnumFacing.NORTH), tile);
                colony = tile;
            }
            private void resetDelivery() {
                delivery = goal(CourierDeliveryGoal.class);
                deliveryRunning = false;
            }
            private <G extends EntityAIBase> G goal(Class<G> type) {
                return world.bee.tasks.taskEntries.stream().map(entry -> entry.action).filter(type::isInstance)
                        .map(type::cast).findFirst().orElseThrow(() -> new AssertionError("Missing registered goal " + type));
            }
        }

        private static NBTTagCompound roundTrip(NBTTagCompound tag) throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            CompressedStreamTools.writeCompressed(tag, bytes);
            return CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray()));
        }

        private static NBTTagCompound marker() {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setString("courierR86", "only the original payload may reach the receiver");
            return tag;
        }

        private static ItemStack items(int amount) {
            if (amount == 0) return ItemStack.EMPTY;
            ItemStack items = new ItemStack(Items.DYE, amount, 4);
            items.setTagCompound(marker());
            return items;
        }

        private static FluidStack fluid(int amount) { return new FluidStack(FluidRegistry.WATER, amount, marker()); }

        private static final class SidedPort extends TileEntity {
            EnumFacing side;
            final Resource type;
            int withdrawals, deliveries;
            final ItemStackHandler items = new ItemStackHandler(1) {
                @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
                    ItemStack moved = super.extractItem(slot, amount, simulate);
                    if (!simulate && !moved.isEmpty()) ++withdrawals;
                    return moved;
                }
                @Override public ItemStack insertItem(int slot, ItemStack incoming, boolean simulate) {
                    ItemStack left = super.insertItem(slot, incoming, simulate);
                    if (!simulate && left.getCount() < incoming.getCount()) ++deliveries;
                    return left;
                }
            };
            final FluidTank tank = new FluidTank(2_000) {
                @Override public FluidStack drain(FluidStack requested, boolean commit) {
                    FluidStack moved = super.drain(requested, commit);
                    if (commit && moved != null && moved.amount > 0) ++withdrawals;
                    return moved;
                }
                @Override public int fill(FluidStack requested, boolean commit) {
                    int moved = super.fill(requested, commit);
                    if (commit && moved > 0) ++deliveries;
                    return moved;
                }
            };
            final EnergyStorage energy;

            SidedPort(EnumFacing side, Resource type, int initial) {
                this.side = side;
                this.type = type;
                if (type == Resource.ITEM) items.setStackInSlot(0, items(initial));
                if (type == Resource.FLUID && initial > 0) tank.setFluid(fluid(initial));
                energy = new EnergyStorage(2_000, 2_000, 2_000, type == Resource.ENERGY ? initial : 0) {
                    @Override public int extractEnergy(int amount, boolean simulate) {
                        int moved = super.extractEnergy(amount, simulate);
                        if (!simulate && moved > 0) ++withdrawals;
                        return moved;
                    }
                    @Override public int receiveEnergy(int amount, boolean simulate) {
                        int moved = super.receiveEnergy(amount, simulate);
                        if (!simulate && moved > 0) ++deliveries;
                        return moved;
                    }
                };
            }

            int amount() {
                switch (type) {
                    case ITEM: return items.getStackInSlot(0).getCount();
                    case FLUID: return tank.getFluidAmount();
                    case ENERGY: return energy.getEnergyStored();
                    default: throw new AssertionError(type);
                }
            }
            void assertContents(int expected) {
                assertEquals(expected, amount());
                if (type == Resource.ITEM) assertTrue(ItemStack.areItemStacksEqual(items(expected), items.getStackInSlot(0)));
                if (type == Resource.FLUID) assertTrue(fluid(expected).isFluidStackIdentical(tank.getFluid()));
            }
            @Nullable @Override public <T> T getCapability(Capability<T> cap, @Nullable EnumFacing face) {
                if (face != side) return null;
                switch (type) {
                    case ITEM: return cap == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY ? CapabilityItemHandler.ITEM_HANDLER_CAPABILITY.cast(items) : null;
                    case FLUID: return cap == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY ? CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY.cast(tank) : null;
                    case ENERGY: return cap == CapabilityEnergy.ENERGY ? CapabilityEnergy.ENERGY.cast(energy) : null;
                    default: throw new AssertionError(type);
                }
            }
        }

        private static final class MemoryWorld extends WorldServer {
            @Nullable EntityResourcefulBee bee;

            MemoryWorld() {
                super(new UnstartedServer(), new SaveHandlerMP(), new WorldInfo(new WorldSettings(0, GameType.CREATIVE,
                        false, false, WorldType.FLAT), "courier-unload-unit"), 0, new Profiler());
                mapStorage = new MapStorage(null);
                getWorldInfo().setWorldTotalTime(400L);
            }

            @Override protected IChunkProvider createChunkProvider() { return new GuardedChunks(this); }

            @Override public File getChunkSaveLocation() {
                // Forge's constructor probes <chunk-save>/data. A regular file cannot have children.
                File noSave = new File(System.getProperty("java.home"), "lib/rt.jar");
                if (!noSave.isFile()) throw new AssertionError("Expected Java 8");
                return noSave;
            }
            @Override public BlockPos getTopSolidOrLiquidBlock(BlockPos pos) { return HOME; }
            @Override public IBlockState getBlockState(BlockPos pos) { return chunk(pos).getBlockState(pos); }
            @Nullable @Override public TileEntity getTileEntity(BlockPos pos) {
                return chunk(pos).getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
            }
            @Override public <T extends Entity> List<T> getEntitiesWithinAABB(Class<? extends T> type, AxisAlignedBB box,
                    @Nullable Predicate<? super T> filter) {
                if (bee == null || bee.isDead || !type.isInstance(bee) || !box.intersects(bee.getEntityBoundingBox())) return Collections.emptyList();
                T candidate = type.cast(bee);
                return filter == null || filter.apply(candidate) ? Collections.singletonList(candidate) : Collections.emptyList();
            }
            @Nullable @Override public Entity getEntityFromUuid(UUID id) {
                return bee != null && id.equals(bee.getUniqueID()) ? bee : null;
            }
            @Override public boolean spawnEntity(Entity entity) {
                assertTrue(bee == null || bee.isDead);
                assertTrue(entity instanceof EntityResourcefulBee);
                bee = (EntityResourcefulBee) entity;
                return true;
            }
            @Override public void playSound(@Nullable EntityPlayer player, BlockPos pos, SoundEvent sound,
                    SoundCategory category, float volume, float pitch) { }
            @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }

            void place(BlockPos pos, IBlockState state, TileEntity tile) {
                GuardedChunks chunks = (GuardedChunks) getChunkProvider();
                TestChunk chunk = chunks.loaded.computeIfAbsent(key(pos), k -> new TestChunk(this, pos.getX() >> 4, pos.getZ() >> 4));
                chunk.states.put(pos, state);
                chunk.addTileEntity(pos, tile);
                assertSame(tile, getTileEntity(pos));
            }
            void unload(BlockPos pos) { assertNotNull(((GuardedChunks) getChunkProvider()).loaded.remove(key(pos))); }
            private TestChunk chunk(BlockPos pos) {
                return (TestChunk) getChunkProvider().provideChunk(pos.getX() >> 4, pos.getZ() >> 4);
            }
            private static long key(BlockPos pos) { return ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4); }
        }

        private static final class TestChunk extends Chunk {
            final Map<BlockPos, IBlockState> states = new HashMap<>();
            TestChunk(WorldServer world, int x, int z) { super(world, x, z); }
            @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        }

        private static final class GuardedChunks extends ChunkProviderServer {
            final Map<Long, TestChunk> loaded = new HashMap<>();
            GuardedChunks(WorldServer world) { super(world, null, null); }
            @Nullable @Override public TestChunk getLoadedChunk(int x, int z) { return loaded.get(ChunkPos.asLong(x, z)); }
            @Override public Chunk provideChunk(int x, int z) {
                Chunk chunk = getLoadedChunk(x, z);
                if (chunk == null) throw new AssertionError("Attempt to provide an unloaded chunk: " + x + "," + z);
                return chunk;
            }
            @Override public Chunk loadChunk(int x, int z) { throw new AssertionError("No chunk loading"); }
            @Override public Chunk loadChunk(int x, int z, Runnable callback) { throw new AssertionError("No chunk loading"); }
            @Override public String makeString() { return "Courier fixture, no world loop"; }
            @Override public boolean chunkExists(int x, int z) { return getLoadedChunk(x, z) != null; }
        }

        private static final class UnstartedServer extends MinecraftServer {
            UnstartedServer() {
                super(new File("."), Proxy.NO_PROXY, new DataFixer(0), null, null, null, null);
                setPlayerList(new PlayerList(this) {});
            }
            @Override public ServerCommandManager createCommandManager() { return null; }
            @Override public boolean init() { throw new AssertionError("Do not start a game server"); }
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
