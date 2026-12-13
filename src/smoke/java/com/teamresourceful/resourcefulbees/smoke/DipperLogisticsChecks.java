package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.client.GuiCourierType;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.DipperLogistics;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.EnergyStorage;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.ItemStackHandler;

import javax.annotation.Nullable;
import java.lang.reflect.Method;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class DipperLogisticsChecks {
    private final WorldServer world;
    private final TileColonyController colony;
    private final BlockPos source, destination;
    private volatile boolean clicked;
    private int ticks;

    static void registerFixture() {
        GameRegistry.registerTileEntity(DualPort.class, new ResourceLocation("rbcoal_smoke", "dual_port"));
    }

    static void verifySingle(WorldServer world, EntityPlayerMP player, BlockPos base) {
        BlockPos source = base.east(3), destination = base.east(5), replacement = base.east(7);
        BlockPos followUp = base.east(9), invalid = base.up(3);
        BlockPos[] fixtures = {base, source, destination, replacement, followUp, invalid};
        IBlockState[] previous = new IBlockState[fixtures.length];
        for (int i = 0; i < fixtures.length; ++i) previous[i] = world.getBlockState(fixtures[i]);
        ItemStack old = player.getHeldItemMainhand();
        ItemStack dipper = new ItemStack(HoneyPotContent.DIPPER);
        player.setHeldItem(EnumHand.MAIN_HAND, dipper);
        try {
            world.setBlockState(base, ColonyContent.CONTROLLER.getDefaultState());
            world.setBlockState(source, Blocks.CHEST.getDefaultState());
            world.setBlockState(destination, Blocks.CHEST.getDefaultState());
            world.setBlockState(replacement, Blocks.FURNACE.getDefaultState());
            world.setBlockState(followUp, Blocks.FURNACE.getDefaultState());
            world.setBlockToAir(invalid);
            TileColonyController colony = (TileColonyController) world.getTileEntity(base);
            require(click(world, player, base, EnumFacing.NORTH, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS
                    && DipperLogistics.hasSelection(dipper), "Dipper did not bind to the controller");
            require(click(world, player, invalid, EnumFacing.UP, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS,
                    "Invalid source click did not stay in logistics mode");
            click(world, player, source, EnumFacing.UP, EnumHand.MAIN_HAND);
            click(world, player, source, EnumFacing.UP, EnumHand.MAIN_HAND);
            require(colony.routes().isEmpty(), "Identical endpoint became a route");
            click(world, player, destination, EnumFacing.WEST, EnumHand.MAIN_HAND);
            require(colony.routes().size() == 1 && DipperLogistics.hasSelection(dipper), "Dipper did not preserve controller binding after route creation");
            CourierRoute route = colony.routes().values().iterator().next();
            require(route.source.pos.equals(source) && route.source.side == EnumFacing.UP && route.destination.pos.equals(destination)
                    && route.destination.side == EnumFacing.WEST && route.resource == Resource.ITEM && route.execution == CourierRoute.Execution.COURIER
                    && route.enabled && route.priority == 0 && route.filter.equals(CourierRoute.Filter.NONE), "Wrong default route or selected face");
            require(DipperLogistics.beginEdit(player, colony, route.id, false), "Route could not enter destination edit mode");
            require(click(world, player, invalid, EnumFacing.UP, EnumHand.MAIN_HAND) == EnumActionResult.FAIL
                    && DipperLogistics.hasSelection(dipper) && !colony.isPending(route.id), "Edit consumed an invalid endpoint");
            require(click(world, player, replacement, EnumFacing.DOWN, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS
                    && !DipperLogistics.hasSelection(dipper) && colony.isPending(route.id), "Endpoint was not queued by the dipper");
            long firstQueued = colony.routeRevision();
            require(DipperLogistics.beginEdit(player, colony, route.id, true) && DipperLogistics.hasSelection(dipper),
                    "A pending destination edit blocked arming the source edit");
            NBTTagCompound armed = dipper.getTagCompound().getCompoundTag("DipperLogistics").copy();
            require(route.id.equals(armed.getUniqueId("EditRoute")) && armed.getBoolean("EditSource"), "Wrong follow-up edit selection");
            require(click(world, player, followUp, EnumFacing.UP, EnumHand.MAIN_HAND) == EnumActionResult.FAIL
                    && DipperLogistics.hasSelection(dipper) && armed.equals(dipper.getTagCompound().getCompoundTag("DipperLogistics"))
                    && colony.isPending(route.id) && colony.routeRevision() == firstQueued,
                    "A second submission was queued or the held edit was lost while pending");
            colony.update();
            require(!colony.isPending(route.id) && colony.routes().get(route.id).source.equals(route.source)
                    && colony.routes().get(route.id).destination.pos.equals(replacement)
                    && colony.routes().get(route.id).destination.side == EnumFacing.DOWN, "The queued destination edit did not apply unchanged");
            long firstApplied = colony.routeRevision();
            require(click(world, player, followUp, EnumFacing.UP, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS
                    && !DipperLogistics.hasSelection(dipper) && colony.isPending(route.id)
                    && colony.routeRevision() == firstApplied + 1, "The armed source edit did not queue on retry");
            require(click(world, player, followUp, EnumFacing.UP, EnumHand.MAIN_HAND) == EnumActionResult.PASS
                    && colony.routeRevision() == firstApplied + 1, "The consumed edit submitted twice");
            colony.update();
            require(!colony.isPending(route.id) && colony.routes().get(route.id).source.pos.equals(followUp)
                    && colony.routes().get(route.id).source.side == EnumFacing.UP
                    && colony.routes().get(route.id).destination.pos.equals(replacement), "Retry did not preserve the first edit");

            click(world, player, base, EnumFacing.NORTH, EnumHand.MAIN_HAND);
            world.setBlockToAir(base);
            world.setBlockState(base, ColonyContent.CONTROLLER.getDefaultState());
            click(world, player, source, EnumFacing.UP, EnumHand.MAIN_HAND);
            require(!DipperLogistics.hasSelection(dipper), "An absent colony UUID was accepted at an old position");
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, old);
            for (int i = 0; i < fixtures.length; ++i) world.setBlockState(fixtures[i], previous[i]);
        }
        FMLLog.log.info("[coal smoke] Verified Honey Dipper selects sided ports, preserves source, rejects stale colonies and queues endpoint edits;"
                + " pending submission rejected, selection retained, retry queued once");
    }

    DipperLogisticsChecks(WorldServer world, EntityPlayerMP player, BlockPos base) {
        this.world = world;
        source = base.east(3);
        destination = base.east(5);
        world.setBlockState(base, ColonyContent.CONTROLLER.getDefaultState());
        colony = (TileColonyController) world.getTileEntity(base);
        for (BlockPos port : new BlockPos[] {source, destination}) {
            world.setBlockState(port, Blocks.FURNACE.getDefaultState());
            world.setTileEntity(port, new DualPort());
        }
        world.setBlockState(base.east(4).down(), Blocks.STONE.getDefaultState());
        player.connection.setPlayerLocation(base.getX() + 4.5, base.getY(), base.getZ() + .5, 0, 0);
        player.setHeldItem(EnumHand.OFF_HAND, new ItemStack(HoneyPotContent.DIPPER));
        click(world, player, base, EnumFacing.NORTH, EnumHand.OFF_HAND);
        click(world, player, source, EnumFacing.UP, EnumHand.OFF_HAND);
        click(world, player, destination, EnumFacing.WEST, EnumHand.OFF_HAND);
        DipperLogistics.confirm(player, EnumHand.OFF_HAND, UUID.randomUUID(), Resource.ENERGY);
        require(colony.routes().isEmpty(), "Bad token created a route or ambiguity was ignored");
    }

    boolean tick(EntityPlayerMP player) {
        require(++ticks < 160, "Waiting for the client to choose a logistics resource type");
        if (colony.routes().isEmpty()) return false;
        require(world == player.getServerWorld() && clicked && colony.routes().size() == 1, "Unexpected route choice state");
        CourierRoute route = colony.routes().values().iterator().next();
        require(route.source.pos.equals(source) && route.destination.pos.equals(destination) && route.resource == Resource.ENERGY,
                "The real ENERGY button submitted a different route");
        FMLLog.log.info("[coal smoke] Verified client route-type popup and bound off-hand confirmation packet");
        return true;
    }

    void clientTick(Minecraft client) {
        if (clicked || !(client.currentScreen instanceof GuiCourierType)) return;
        GuiCourierType screen = (GuiCourierType) client.currentScreen;
        int left = (screen.width - GuiCourierType.PANEL_WIDTH) / 2, top = (screen.height - GuiCourierType.PANEL_HEIGHT) / 2;
        try {
            Method click = GuiScreen.class.getDeclaredMethod("mouseClicked", int.class, int.class, int.class);
            click.setAccessible(true);
            clicked = true;
            click.invoke(screen, left + 20, top + 26 + 25 + 10, 0); // ITEM, then ENERGY (no fluid cap).
        } catch (ReflectiveOperationException e) { throw new IllegalStateException("Could not click the route type popup", e); }
    }

    private static EnumActionResult click(WorldServer world, EntityPlayerMP player, BlockPos pos, EnumFacing face, EnumHand hand) {
        return HoneyPotContent.DIPPER.onItemUseFirst(player, world, pos, face, .5F, .5F, .5F, hand);
    }

    public static final class DualPort extends TileEntity {
        private final ItemStackHandler items = new ItemStackHandler(1);
        private final EnergyStorage power = new EnergyStorage(1000);
        @Override @Nullable public <T> T getCapability(Capability<T> capability, @Nullable EnumFacing facing) {
            if (capability == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) return CapabilityItemHandler.ITEM_HANDLER_CAPABILITY.cast(items);
            if (capability == CapabilityEnergy.ENERGY) return CapabilityEnergy.ENERGY.cast(power);
            return super.getCapability(capability, facing);
        }
    }
}
