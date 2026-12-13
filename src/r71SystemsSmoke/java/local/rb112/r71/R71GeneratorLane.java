package local.rb112.r71;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.generator.BlockHoneyGenerator;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.nio.file.Path;

/** Observes real tile ticks on either side of a synchronous activation/charge boundary. */
public final class R71GeneratorLane {
    private static final ResourceLocation HONEY = new ResourceLocation("resourcefulbees", "honey_fluid_source");
    private static final EnumFacing LINK = EnumFacing.NORTH;
    private static final int CAPACITY_RF = 100_000;
    private static final int TOP_OFF_RF = 125;
    private static final int INITIAL_RF = CAPACITY_RF - TOP_OFF_RF;
    private static final int INITIAL_MB = 25;
    private static final int PUSH_RF = 100;
    private static final int ENDPOINT_PUSH_RF = 150;
    private static final int TRANSFER_SLOT = 2;

    private final WorldServer world;
    private final long startTick;
    private final Pair positive;
    private final Pair negative;
    private boolean watching;
    private int sampledOffset;

    public static void writeFixtures(Path pack) throws Exception {
        // Exercise the bundled 125 RF / 5 mB recipe after the controller's reload.
    }

    public R71GeneratorLane(WorldServer world, EntityPlayerMP player, BlockPos site) throws Exception {
        this.world = world;
        startTick = world.getTotalWorldTime();
        Fluid honey = HoneyContent.fromUpstream(HONEY);
        require(honey != null, "missing built-in honey");
        BlockPos left = site.add(-3, 1, 0);
        BlockPos right = site.add(3, 1, 0);
        for (BlockPos pos : new BlockPos[]{left, left.offset(LINK), right, right.offset(LINK)}) {
            require(world.isBlockLoaded(pos) && world.isAirBlock(pos), "need loaded air at " + pos);
            for (EnumFacing side : EnumFacing.values()) {
                BlockPos neighbor = pos.offset(side);
                require(world.isBlockLoaded(neighbor) && world.getTileEntity(neighbor) == null,
                        "need loaded, tile-free clearance at " + neighbor);
            }
        }
        positive = new Pair(left, honey, false);
        negative = new Pair(right, honey, true);
        MinecraftForge.EVENT_BUS.register(this);
        watching = true;
    }

    @SubscribeEvent
    public void onNeighborNotify(BlockEvent.NeighborNotifyEvent event) {
        if (!watching || event.getWorld() != world || world.getTotalWorldTime() != startTick + 1
                || event.getState().getBlock() != GeneratorContent.GENERATOR
                || !event.getState().getValue(BlockHoneyGenerator.ACTIVE)
                || !event.getNotifiedSides().contains(LINK)) return;
        if (event.getPos().equals(positive.pos)) positive.charge();
        else if (event.getPos().equals(negative.pos)) negative.charge();
    }

    public void tick(int offset) throws Exception {
        stopWatching();
        if (offset > 3 && sampledOffset == 3) return;
        require(offset == sampledOffset + 1 && world.getTotalWorldTime() == startTick + offset,
                "missed native tick sample +" + (sampledOffset + 1) + ", got +" + offset);
        if (offset == 1) {
            positive.firstTick(INITIAL_MB, CAPACITY_RF - PUSH_RF, false, INITIAL_RF + PUSH_RF);
            negative.firstTick(20, CAPACITY_RF, true, CAPACITY_RF);
            positive.disconnect();
            negative.disconnect();
        } else if (offset == 2) {
            positive.disconnectedTick(INITIAL_MB, CAPACITY_RF - PUSH_RF);
            negative.disconnectedTick(20, CAPACITY_RF);
            positive.makeRoom();
            negative.makeRoom();
        } else if (offset == 3) {
            positive.resumedTick(20);
            negative.resumedTick(15);
        }
        sampledOffset = offset;
    }

    public JsonObject evidence() throws Exception {
        stopWatching();
        require(sampledOffset == 3, "missing activation, disconnection or resume sample");
        JsonObject report = new JsonObject();
        report.addProperty("fluid", HONEY.toString());
        report.addProperty("initial_mb", INITIAL_MB);
        report.addProperty("initial_rf", INITIAL_RF);
        report.addProperty("endpoint_initial_rf", CAPACITY_RF);
        report.addProperty("endpoint_transfer_limit_rf", ENDPOINT_PUSH_RF);
        report.add("positive", positive.report);
        report.add("negative", negative.report);
        return report;
    }

    private void stopWatching() {
        if (!watching) return;
        watching = false;
        MinecraftForge.EVENT_BUS.unregister(this);
    }

    private TileHoneyGenerator place(BlockPos pos) {
        require(world.setBlockState(pos, GeneratorContent.GENERATOR.getDefaultState()), "could not place generator at " + pos);
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileHoneyGenerator, "missing generator Tile at " + pos);
        return (TileHoneyGenerator) tile;
    }

    private static IEnergyStorage energy(TileHoneyGenerator tile, EnumFacing face) {
        IEnergyStorage storage = tile.getCapability(CapabilityEnergy.ENERGY, face);
        require(storage != null && storage.getMaxEnergyStored() == CAPACITY_RF, "unexpected battery at " + tile.getPos());
        return storage;
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new IllegalStateException("R71 generator: " + detail);
    }

    private final class Pair {
        private final BlockPos pos;
        private final BlockPos endpointPos;
        private final boolean simulate;
        private final TileHoneyGenerator generator;
        private final TileHoneyGenerator endpoint;
        private final Fluid honey;
        private final JsonObject report = new JsonObject();
        private int notices;
        private int pulled;
        private int accepted;
        private int rfAfterCallback;
        private int endpointRfAfterCallback;

        Pair(BlockPos pos, Fluid honey, boolean simulate) {
            this.pos = pos;
            this.honey = honey;
            this.simulate = simulate;
            endpointPos = pos.offset(LINK);
            generator = place(pos);
            endpoint = place(endpointPos);
            report.addProperty("simulate", simulate);

            // The endpoint's native 150 RF push is too large for the available room in the generator,
            // both before activation (125 RF free) and after the positive case pushes back (100 RF free).
            endpoint.upgrades().setStackInSlot(TRANSFER_SLOT, new ItemStack(GeneratorContent.upgrade(TRANSFER_SLOT)));
            require(generator.transferRate() == PUSH_RF && endpoint.transferRate() == ENDPOINT_PUSH_RF,
                    "unexpected default or upgraded transfer rate at " + pos);
            require(energy(endpoint, LINK.getOpposite()).receiveEnergy(CAPACITY_RF, false) == CAPACITY_RF,
                    "could not charge endpoint at " + endpointPos);
            require(energy(generator, LINK).receiveEnergy(INITIAL_RF, false) == INITIAL_RF,
                    "could not prime generator at " + pos);
            IFluidHandler intake = generator.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, LINK);
            require(intake != null && intake.fill(new FluidStack(honey, INITIAL_MB), true) == INITIAL_MB,
                    "could not fill generator from the north face at " + pos);
        }

        void charge() {
            if (++notices != 1) return;
            require(world.getTileEntity(pos) == generator && world.getTileEntity(endpointPos) == endpoint,
                    "neighbor notification did not come from the live pair at " + pos);
            IEnergyStorage source = energy(endpoint, LINK.getOpposite());
            IEnergyStorage target = energy(generator, LINK);
            require(source.getEnergyStored() == CAPACITY_RF && target.getEnergyStored() == INITIAL_RF,
                    "endpoints changed before activation at " + pos);
            pulled = source.extractEnergy(TOP_OFF_RF, simulate);
            accepted = target.receiveEnergy(pulled, simulate);
            rfAfterCallback = target.getEnergyStored();
            endpointRfAfterCallback = source.getEnergyStored();
        }

        void firstTick(int mb, int rf, boolean active, int endpointRf) {
            require(notices == 1 && pulled == TOP_OFF_RF && accepted == TOP_OFF_RF,
                    "wrong activation callback at " + pos + ": notices=" + notices + ", pulled=" + pulled + ", accepted=" + accepted);
            require(rfAfterCallback == (simulate ? INITIAL_RF : CAPACITY_RF)
                    && endpointRfAfterCallback == (simulate ? CAPACITY_RF : INITIAL_RF),
                    "wrong commit/simulation result during activation at " + pos);
            require(world.getTileEntity(endpointPos) == endpoint && endpoint.tank().getFluidAmount() == 0,
                    "endpoint did not remain a dry generator at " + endpointPos);
            report.addProperty("activation_notifications", notices);
            report.addProperty("pulled_rf", pulled);
            report.addProperty("accepted_rf", accepted);
            JsonObject callback = new JsonObject();
            callback.addProperty("energy_rf", rfAfterCallback);
            callback.addProperty("endpoint_rf", endpointRfAfterCallback);
            report.add("after_callback", callback);
            JsonObject result = observe("tick_1", mb, rf, active);
            int observedEndpointRf = energy(endpoint, LINK.getOpposite()).getEnergyStored();
            require(observedEndpointRf == endpointRf, "wrong endpoint RF at +1 near " + pos + ": " + observedEndpointRf);
            result.addProperty("endpoint_rf", observedEndpointRf);
        }

        void disconnect() {
            require(world.setBlockToAir(endpointPos), "could not disconnect endpoint at " + endpointPos);
        }

        void disconnectedTick(int mb, int rf) {
            require(world.isBlockLoaded(endpointPos) && world.isAirBlock(endpointPos) && world.getTileEntity(endpointPos) == null,
                    "endpoint still present at +2: " + endpointPos);
            observe("tick_2_disconnected", mb, rf, false);
        }

        void makeRoom() {
            IEnergyStorage battery = energy(generator, LINK);
            for (int excess = battery.getEnergyStored() - INITIAL_RF; excess > 0; ) {
                int extracted = battery.extractEnergy(excess, false);
                require(extracted == Math.min(excess, PUSH_RF), "could not make one recipe's room at " + pos);
                excess -= extracted;
            }
            require(battery.getEnergyStored() == INITIAL_RF, "wrong open headroom at " + pos);
        }

        void resumedTick(int mb) {
            observe("tick_3_resumed", mb, CAPACITY_RF, true);
        }

        private JsonObject observe(String sample, int mb, int rf, boolean active) {
            require(world.isBlockLoaded(pos) && world.getTileEntity(pos) == generator, "lost live generator at " + pos);
            IBlockState state = world.getBlockState(pos);
            require(state.getBlock() == GeneratorContent.GENERATOR, "lost generator block at " + pos);
            FluidStack fuel = generator.tank().getFluid();
            int tankMb = generator.tank().getFluidAmount();
            int energyRf = energy(generator, LINK).getEnergyStored();
            boolean activeState = state.getValue(BlockHoneyGenerator.ACTIVE);
            JsonObject result = new JsonObject();
            result.addProperty("remaining_mb", tankMb);
            result.addProperty("energy_rf", energyRf);
            result.addProperty("active", activeState);
            require(fuel != null && fuel.getFluid() == honey && tankMb == mb && energyRf == rf && activeState == active,
                    sample + " at " + pos + " expected " + mb + " mB / " + rf + " RF / ACTIVE=" + active + ", got " + result);
            report.add(sample, result);
            return result;
        }
    }
}
