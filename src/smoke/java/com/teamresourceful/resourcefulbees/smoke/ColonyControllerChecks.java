package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.EnergyStorage;
import net.minecraftforge.fml.common.FMLLog;

import javax.annotation.Nullable;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class ColonyControllerChecks {
    private ColonyControllerChecks() {}

    static void verify(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        IBlockState placed = ColonyContent.CONTROLLER.getStateForPlacement(world, pos, EnumFacing.UP, .5F, .5F, .5F, 0, player, EnumHand.MAIN_HAND);
        EnumFacing expected = player.isSneaking() ? player.getHorizontalFacing() : player.getHorizontalFacing().getOpposite();
        require(placed.getValue(BlockHorizontal.FACING) == expected, "Controller faces the wrong way");
        for (EnumFacing facing : EnumFacing.HORIZONTALS) {
            IBlockState state = placed.withProperty(BlockHorizontal.FACING, facing);
            require(ColonyContent.CONTROLLER.getStateFromMeta(ColonyContent.CONTROLLER.getMetaFromState(state)) == state,
                    "Controller lost facing in save metadata");
        }
        upgradesAndRoutes(world, pos);
        instantItem(world, pos);
        savedRecovery(world, player, pos);
        FMLLog.log.info("[coal smoke] Verified Colony Controller placement, tiers and downgrade guards, queued route NBT, scheduling and escrow recovery");
    }

    private static void upgradesAndRoutes(WorldServer world, BlockPos pos) {
        IBlockState before = world.getBlockState(pos);
        try {
            TileColonyController controller = place(world, pos);
            require(controller.upgrades().insertItem(0, new ItemStack(Items.STICK), false).getItem() == Items.STICK,
                    "Unrelated item entered upgrade slot");
            int[] radius = {16, 32, 40, 48, 64}, capacity = {2, 4, 8, 12, 16};
            for (int tier = 0; tier < radius.length; tier++) {
                require(controller.radius() == radius[tier] && controller.maxRoutes() == capacity[tier] && controller.maxBees() == capacity[tier],
                        "Wrong capacity at colony tier " + tier);
                if (tier == 4) break;
                for (int slot = 0; slot < 3; ++slot) {
                    require(controller.upgrades().insertItem(slot, new ItemStack(ColonyContent.upgrade(slot)), false).isEmpty(), "Valid upgrade rejected");
                }
            }
            require(controller.upgrades().insertItem(0, new ItemStack(ColonyContent.upgrade(0)), false).getCount() == 1, "Upgrade stack exceeded four");
            for (int slot = 0; slot < 3; ++slot) require(controller.upgrades().extractItem(slot, 4, false).getCount() == 4, "Could not downgrade empty controller");

            CourierRoute outside = route(Resource.ITEM, pos.add(12, 12, 0), pos.east(3), Execution.COURIER);
            require(controller.withinRange(pos.up(16)) && !controller.withinRange(pos.up(17)) && !controller.addRoute(outside), "Colony radius was not an inclusive 3D sphere");
            CourierRoute one = route(Resource.ITEM, pos.east(), pos.east(3), Execution.COURIER);
            CourierRoute two = route(Resource.ITEM, pos.west(), pos.west(3), Execution.COURIER);
            require(controller.addRoute(one) && !controller.addRoute(one) && controller.addRoute(two) && !controller.addRoute(outside), "Duplicate or excess route accepted");
            ItemStack routes = new ItemStack(ColonyContent.upgrade(1));
            require(controller.upgrades().insertItem(1, routes, false).isEmpty(), "Route upgrade could not be installed");
            require(!controller.addRoute(outside), "Route upgrade also changed the radius");
            require(controller.upgrades().insertItem(0, new ItemStack(ColonyContent.upgrade(0), 2), false).isEmpty(), "Radius upgrade could not be installed");
            require(controller.addRoute(outside), "16+ range was not available after upgrading");
            require(controller.upgrades().extractItem(0, 2, false).getCount() == 1 && controller.radius() == 32,
                    "Radius downgrade did not extract only the safe amount");
            require(controller.upgrades().extractItem(1, 1, false).isEmpty(), "Route upgrade removed despite existing routes");
            Endpoint replacement = new Endpoint(pos.east(16), EnumFacing.SOUTH);
            require(!controller.updateRoute(one.withEndpoints(replacement, one.destination)), "Route settings bypassed the endpoint edit queue");
            require(controller.queueEndpoint(one.id, replacement, true) && controller.isPending(one.id) && !controller.removeRoute(one.id),
                    "Endpoint edit did not enter the queue");
            long revision = controller.routeRevision();
            NBTTagCompound saved = controller.writeToNBT(new NBTTagCompound());
            controller.readFromNBT(saved);
            require(controller.colonyId().equals(saved.getUniqueId("ColonyId")) && controller.routes().size() == 3 && controller.isPending(one.id)
                    && controller.upgrades().getStackInSlot(0).getItem() == ColonyContent.upgrade(0) && controller.radius() == 32,
                    "Colony upgrades, id, routes or pending edit did not survive NBT");
            controller.update();
            require(!controller.isPending(one.id) && controller.routes().get(one.id).source.equals(replacement)
                    && controller.routeRevision() > revision && controller.removeRoute(outside.id)
                    && !controller.upgrades().extractItem(1, 1, false).isEmpty() && !controller.upgrades().extractItem(0, 1, false).isEmpty(),
                    "Queued update or valid capacity downgrade failed");
        } finally { world.setBlockState(pos, before); }
    }

    private static void instantItem(WorldServer world, BlockPos pos) {
        BlockPos from = pos.east(3), to = pos.east(5);
        IBlockState start = world.getBlockState(pos), beforeFrom = world.getBlockState(from), beforeTo = world.getBlockState(to);
        try {
            TileColonyController controller = place(world, pos);
            world.setBlockState(from, Blocks.CHEST.getDefaultState());
            world.setBlockState(to, Blocks.CHEST.getDefaultState());
            TileEntityChest source = (TileEntityChest) world.getTileEntity(from), dest = (TileEntityChest) world.getTileEntity(to);
            source.setInventorySlotContents(0, new ItemStack(Items.APPLE, 43));
            require(controller.addRoute(route(Resource.ITEM, from, to, Execution.INSTANT)), "Near route rejected");
            controller.update();
            controller.update(); // Same real server tick must not execute twice.
            require(source.getStackInSlot(0).getCount() == 27 && dest.getStackInSlot(0).getCount() == 16,
                    "Controller did not run one instant batch with the original item limit");
        } finally {
            world.setBlockState(pos, start);
            world.setBlockState(from, beforeFrom);
            world.setBlockState(to, beforeTo);
        }
    }

    private static void savedRecovery(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        BlockPos from = pos.east(3), to = pos.east(5);
        IBlockState start = world.getBlockState(pos), beforeFrom = world.getBlockState(from), beforeTo = world.getBlockState(to);
        EnergyStorage source = new EnergyStorage(6000, 0, 2000, 3000);
        VariableReceiver dest = new VariableReceiver();
        try {
            TileColonyController controller = place(world, pos);
            world.setBlockState(from, Blocks.FURNACE.getDefaultState());
            world.setBlockState(to, Blocks.FURNACE.getDefaultState());
            world.setTileEntity(from, new PowerTile(EnumFacing.UP, source));
            world.setTileEntity(to, new PowerTile(EnumFacing.WEST, dest));
            CourierRoute route = route(Resource.ENERGY, from, to, Execution.INSTANT);
            require(controller.addRoute(route), "Expected RF route to be installed");
            controller.update();
            require(source.getEnergyStored() == 2000 && dest.getEnergyStored() == 100 && controller.hasRecovery(), "Controller lost rejected RF");
            NBTTagCompound saved = controller.writeToNBT(new NBTTagCompound());
            controller = new TileColonyController();
            controller.readFromNBT(saved);
            world.setTileEntity(pos, controller);
            controller.update();
            require(source.getEnergyStored() == 2000 && dest.getEnergyStored() == 100 && controller.hasRecovery(),
                    "Reading controller NBT re-extracted RF or lost escrow");
            require(controller.removeRoute(route.id), "Route should be editable while independent recovery exists");
            NonNullList<ItemStack> drops = NonNullList.create();
            ColonyContent.CONTROLLER.getDrops(drops, world, pos, world.getBlockState(pos), 0);
            world.setBlockToAir(pos);
            controller = place(world, pos);
            require(drops.size() == 1 && ItemBlock.setTileEntityNBT(world, player, pos, drops.get(0)) && controller.hasRecovery(),
                    "Controller drop and placement did not preserve escrow");
            dest.quota = 400;
            controller.update();
            require(controller.hasRecovery() && source.getEnergyStored() == 2000 && dest.getEnergyStored() == 500,
                    "Partial retry had an incorrect remainder");
            controller.readFromNBT(controller.writeToNBT(new NBTTagCompound()));
            dest.quota = 1000;
            controller.update();
            require(!controller.hasRecovery() && source.getEnergyStored() == 2000 && dest.getEnergyStored() == 1000,
                    "Recovered RF was changed or sent more than once");
        } finally {
            world.setBlockState(pos, start);
            world.setBlockState(from, beforeFrom);
            world.setBlockState(to, beforeTo);
        }
    }

    private static TileColonyController place(WorldServer world, BlockPos pos) {
        world.setBlockState(pos, ColonyContent.CONTROLLER.getDefaultState());
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileColonyController, "Missing registered colony tile");
        return (TileColonyController) tile;
    }

    private static CourierRoute route(Resource type, BlockPos from, BlockPos to, Execution execution) {
        return new CourierRoute(UUID.randomUUID(), type, new Endpoint(from, EnumFacing.UP), new Endpoint(to, EnumFacing.WEST), true, 0, execution, Filter.NONE);
    }

    private static final class VariableReceiver extends EnergyStorage {
        int quota = 100;
        VariableReceiver() { super(6000); }
        @Override public int receiveEnergy(int amount, boolean simulate) {
            int accepted = super.receiveEnergy(simulate ? amount : Math.min(quota, amount), simulate);
            if (!simulate) quota -= accepted;
            return accepted;
        }
    }

    private static final class PowerTile extends TileEntity {
        private final EnumFacing side;
        private final EnergyStorage storage;
        PowerTile(EnumFacing side, EnergyStorage storage) { this.side = side; this.storage = storage; }
        @Override @Nullable public <T> T getCapability(Capability<T> capability, @Nullable EnumFacing face) {
            return capability == CapabilityEnergy.ENERGY && face == side ? CapabilityEnergy.ENERGY.cast(storage) : super.getCapability(capability, face);
        }
    }
}
