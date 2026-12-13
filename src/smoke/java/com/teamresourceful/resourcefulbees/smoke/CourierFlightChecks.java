package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.FilterMode;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip.State;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.EnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.GameRegistry;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.UUID;

final class CourierFlightChecks {
    private final WorldServer world;
    private final Way items, fluids, power;
    private final TileEntityChest itemSource, itemDestination;
    private final FluidTank fluidSource, fluidDestination;
    private final EnergyStorage energySource, energyReplacement;
    private final PartialReceiver energyDestination;
    private final Endpoint replacement;
    private final NBTTagCompound mark = new NBTTagCompound();
    private int time, rfStage, itemStage;
    private boolean fluidPickup, fluidDone;

    static void registerFixture() { GameRegistry.registerTileEntity(Port.class, new net.minecraft.util.ResourceLocation("rbcoal_smoke", "courier_flight_port")); }

    CourierFlightChecks(WorldServer world, BlockPos pos) {
        this.world = world;
        mark.setString("Fixture", "legacy flight");
        items = new Way(world, pos, Resource.ITEM, new Filter(FilterMode.WHITELIST, Collections.singletonList(Items.COAL.getRegistryName())));
        itemSource = chest(world, items.route.source.pos);
        itemDestination = chest(world, items.route.destination.pos);
        ItemStack cargo = new ItemStack(Items.COAL, 25, 1);
        cargo.setTagCompound(mark.copy());
        itemSource.setInventorySlotContents(0, new ItemStack(Items.STICK, 31));
        itemSource.setInventorySlotContents(1, cargo);

        fluids = new Way(world, pos.up(34), Resource.FLUID, Filter.NONE);
        fluidSource = new FluidTank(new FluidStack(FluidRegistry.WATER, 625, mark.copy()), 4000);
        fluidDestination = new FluidTank(4000);
        putPort(world, fluids.route.source, fluidSource, null);
        putPort(world, fluids.route.destination, fluidDestination, null);

        power = new Way(world, pos.up(68), Resource.ENERGY, Filter.NONE);
        replacement = new Endpoint(power.base.east(11).south(7), EnumFacing.NORTH);
        energySource = new EnergyStorage(6000, 4000, 4000, 0);
        energyDestination = new PartialReceiver();
        energyReplacement = new EnergyStorage(6000);
        putPort(world, power.route.source, null, energySource);
        putPort(world, power.route.destination, null, energyDestination);
        putPort(world, replacement, null, energyReplacement);
        require(power.colony.couriers().setScheduling(power.bee.getUniqueID(), true, null), "could not set manual idle scheduling");
        require(power.colony.couriers().store(power.bee), "could not place the idle courier in storage");
    }

    boolean tick() {
        if (++time >= 1200) throw new IllegalStateException("Courier flight timed out: item stage=" + itemStage + " fluid=" + fluidDone
                + " RF stage=" + rfStage + " [" + items + "] [" + fluids + "] [" + power + "]");
        if (itemStage < 3) checkItems();
        if (!fluidDone) checkFluid();
        if (rfStage < 4) checkPower();
        if (itemStage < 3 || !fluidDone || rfStage < 4) return false;
        FMLLog.log.info("[coal smoke] Verified physical ITEM/FLUID/ENERGY flights, checked exact cargo, manual scheduling, worker wake, partial delivery, pending edit, NBT restore and item death drop");
        return true;
    }

    private void checkItems() {
        int stored = itemSource.getStackInSlot(1).getCount(), delivered = itemDestination.getStackInSlot(0).getCount(), carried = items.amount();
        require(itemSource.getStackInSlot(0).getCount() == 31, "an ITEM trip ignored the whitelist");
        require(stored + delivered + carried == 25, "an ITEM trip changed the total cargo");
        switch (itemStage) {
            case 0:
                if (carried == 0) return;
                require(carried == 16 && stored == 9 && delivered == 0 && near(items, items.route.source), "ITEM cargo did not board at the source");
                require(mark.equals(items.bee.courier().trip().cargo().items().getTagCompound()), "ITEM pickup lost metadata tag");
                break;
            case 1:
                if (delivered == 0) return;
                require(delivered == 16 && near(items, items.route.destination) && itemDestination.getStackInSlot(0).getMetadata() == 1
                        && mark.equals(itemDestination.getStackInSlot(0).getTagCompound()), "ITEM delivery changed cargo or occurred away from the destination");
                break;
            case 2:
                if (carried == 0) return;
                require(carried == 9 && stored == 0 && near(items, items.route.source), "returning courier took the wrong second load");
                items.bee.attackEntityFrom(DamageSource.OUT_OF_WORLD, 1000F);
                int dropped = world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(items.bee.getPosition()).grow(2),
                        item -> item.getItem().getItem() == Items.COAL && item.getItem().getMetadata() == 1
                                && mark.equals(item.getItem().getTagCompound())).stream().mapToInt(item -> item.getItem().getCount()).sum();
                require(dropped == 9 && !items.colony.couriers().contains(items.bee.getUniqueID())
                        && !items.colony.couriers().isActive(items.route.id), "death duplicated/lost the drop or left an assignment behind");
                break;
            default: throw new AssertionError(itemStage);
        }
        ++itemStage;
    }

    private void checkFluid() {
        int carried = fluids.amount(), delivered = fluidDestination.getFluidAmount();
        require(fluidSource.getFluidAmount() + delivered + carried == 625, "FLUID trip changed the total cargo");
        if (carried != 0 && !fluidPickup) {
            FluidStack stack = fluids.bee.courier().trip().cargo().fluid();
            require(near(fluids, fluids.route.source) && stack.getFluid() == FluidRegistry.WATER && mark.equals(stack.tag), "FLUID pickup lost the exact variant or missed the source");
            fluidPickup = true;
        }
        if (delivered == 625) {
            require(fluidPickup && near(fluids, fluids.route.destination) && mark.equals(fluidDestination.getFluid().tag), "FLUID delivery changed the variant or missed the destination");
            fluidDone = true;
        }
    }

    private void checkPower() {
        if (rfStage > 0 && power.colony.couriers().storedCount() == 0) power.resolve();
        int original = energyDestination.getEnergyStored();
        switch (rfStage) {
            case 0:
                if (time < 30) return;
                require(power.colony.couriers().storedCount() == 1 && !power.colony.couriers().isActive(power.route.id), "idle courier woke without work");
                energySource.receiveEnergy(1500, false);
                require(power.colony.couriers().setScheduling(power.bee.getUniqueID(), true, power.route.id), "could not assign the preferred route");
                break;
            case 1:
                if (original < 100 || power.bee.courier().trip().state() != State.BLOCKED) return;
                require(original == 100 && energySource.getEnergyStored() == 500 && power.amount() == 900 && near(power, power.route.destination),
                        "partial ENERGY delivery failed to retain exact remainder or was not physically at destination");
                require(!power.colony.removeRoute(power.route.id) && !power.colony.updateRoute(power.route.withSettings(Resource.ENERGY, false, 0, Execution.COURIER, Filter.NONE)),
                        "an assigned route could be removed or disabled");
                require(power.colony.queueEndpoint(power.route.id, replacement, false), "could not queue a loaded courier's endpoint edit");
                power.restore(world);
                require(power.amount() == 900 && power.colony.couriers().isActive(power.route.id) && power.colony.isPending(power.route.id)
                        && power.colony.couriers().isManual(power.bee.getUniqueID())
                        && power.route.id.equals(power.colony.couriers().preferredRoute(power.bee.getUniqueID())),
                        "reload lost cargo, assignment, pending edit or manual preference");
                break;
            case 2:
                require(power.colony.isPending(power.route.id) && power.colony.routes().get(power.route.id).destination.equals(power.route.destination)
                        && energyReplacement.getEnergyStored() == 0 && original == 100 && energySource.getEnergyStored() == 500 && power.amount() == 900,
                        "route changed before drain or RF was re-extracted after reload");
                if (time - power.restoredAt < 65) return;
                energyDestination.quota = 5000;
                break;
            case 3:
                if (energyReplacement.getEnergyStored() != 500) return;
                require(original == 1000 && power.amount() == 0 && energySource.getEnergyStored() == 0 && near(power, replacement)
                        && !power.colony.isPending(power.route.id) && power.colony.routes().get(power.route.id).destination.equals(replacement),
                        "drained RF delivery or new endpoint took the wrong quantity");
                break;
            default: throw new AssertionError(rfStage);
        }
        ++rfStage;
        if (rfStage == 2) power.restoredAt = time;
    }

    private static boolean near(Way way, Endpoint endpoint) { return way.bee.getDistanceSqToCenter(endpoint.pos) <= 5; }

    private static TileEntityChest chest(WorldServer world, BlockPos pos) {
        world.setBlockState(pos, Blocks.CHEST.getDefaultState());
        return (TileEntityChest) world.getTileEntity(pos);
    }

    private static void putPort(WorldServer world, Endpoint at, @Nullable FluidTank fluid, @Nullable EnergyStorage energy) {
        world.setBlockState(at.pos, Blocks.FURNACE.getDefaultState());
        world.setTileEntity(at.pos, new Port(at.side, fluid, energy));
    }

    private static void require(boolean condition, String message) { CoalSmokeMod.require(condition, "Courier flight: " + message); }

    private static final class Way {
        final BlockPos base;
        final CourierRoute route;
        TileColonyController colony;
        EntityResourcefulBee bee;
        int restoredAt;

        Way(WorldServer world, BlockPos base, Resource type, Filter filter) {
            this.base = base;
            route = new CourierRoute(UUID.randomUUID(), type, new Endpoint(base.east(4).south(4), EnumFacing.WEST),
                    new Endpoint(base.east(11).south(4), EnumFacing.WEST), true, 0, Execution.COURIER, filter);
            world.setBlockState(base, ColonyContent.CONTROLLER.getDefaultState());
            colony = (TileColonyController) world.getTileEntity(base);
            require(colony.addRoute(route), "could not install fixture route");
            bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.id("courier_bee"), world);
            bee.setPosition(base.getX() + 1.5D, base.getY() + .5D, base.getZ() + 2.5D);
            bee.setNoGravity(true);
            require(world.spawnEntity(bee) && colony.couriers().recruitOrTransfer(bee), "could not recruit a live test courier");
        }

        void resolve() {
            if (!bee.isDead) return;
            EntityResourcefulBee live = (EntityResourcefulBee) colony.getWorld().getMinecraftServer()
                    .getWorld(colony.getWorld().provider.getDimension()).getEntityFromUuid(bee.getUniqueID());
            require(live != null && live != bee && live.isEntityAlive(), "woken courier did not retain the stored UUID");
            bee = live;
        }

        void restore(WorldServer world) {
            NBTTagCompound entity = new NBTTagCompound(), controller = colony.writeToNBT(new NBTTagCompound());
            require(bee.writeToNBTAtomically(entity), "could not serialize loaded courier");
            world.removeEntityDangerously(bee);
            colony = new TileColonyController();
            colony.readFromNBT(controller);
            world.setTileEntity(base, colony);
            bee = (EntityResourcefulBee) EntityList.createEntityFromNBT(entity, world);
            require(bee != null && bee.courier().belongsTo(colony) && world.spawnEntity(bee), "could not restore loaded courier");
        }

        int amount() { return bee.courier().trip().cargo().amount(); }
        @Override public String toString() {
            return route.resource + ": " + bee.getPositionVector() + ", " + bee.courier().trip().state() + ", cargo=" + amount()
                    + ", collision=" + bee.collidedHorizontally + ", source=" + route.source.pos + ", destination=" + route.destination.pos;
        }
    }

    private static final class PartialReceiver extends EnergyStorage {
        int quota = 100;
        PartialReceiver() { super(6000); }
        @Override public int receiveEnergy(int amount, boolean simulated) {
            int moved = super.receiveEnergy(simulated ? amount : Math.min(quota, amount), simulated);
            if (!simulated) quota -= moved;
            return moved;
        }
    }

    public static final class Port extends TileEntity {
        final EnumFacing side;
        @Nullable final FluidTank fluid;
        @Nullable final EnergyStorage energy;
        public Port() { this(EnumFacing.WEST, null, null); }
        Port(EnumFacing side, @Nullable FluidTank fluid, @Nullable EnergyStorage energy) { this.side = side; this.fluid = fluid; this.energy = energy; }
        @Override @Nullable public <T> T getCapability(Capability<T> capability, @Nullable EnumFacing face) {
            if (side == face) {
                if (fluid != null && capability == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY) return CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY.cast(fluid);
                if (energy != null && capability == CapabilityEnergy.ENERGY) return CapabilityEnergy.ENERGY.cast(energy);
            }
            return super.getCapability(capability, face);
        }
    }
}
