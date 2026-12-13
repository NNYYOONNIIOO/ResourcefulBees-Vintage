package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.centrifuge.BlockCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeRecipes;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.centrifuge.ContainerCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifuge;
import com.teamresourceful.resourcefulbees.client.GuiCentrifuge;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.CapabilityItemHandler;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;
import static com.teamresourceful.resourcefulbees.smoke.NestProgressionChecks.craft;

final class CentrifugeChecks {
    private static final BlockCentrifuge MACHINE = CentrifugeContent.CENTRIFUGE;
    private static final Block CRANK = CentrifugeContent.CRANK;
    private final BlockPos machinePos;
    private final HoneyContent.Variant honey = HoneyContent.variants().get(0);
    private final HoneyContent.Variant rainbow = HoneyChecks.rainbow();
    private volatile boolean guiRequested;
    private volatile boolean initialSync;
    private volatile boolean updatedSync;
    private boolean drained;
    private int guiTicks;

    CentrifugeChecks(WorldServer world, EntityPlayerMP player, BlockPos machinePos) {
        this.machinePos = machinePos;
        verifyMachine(world, player, machinePos.add(0, 0, -7));
        install(world, machinePos);
        // The flat-world surface is far below the fixture: keep the player within GUI reach.
        world.setBlockState(machinePos.south(2).down(), Blocks.STONE.getDefaultState());
    }

    static void models(Minecraft client) {
        ModelManager models = client.getRenderItem().getItemModelMesher().getModelManager();
        for (Block block : new Block[]{MACHINE, CRANK}) {
            Item item = Item.getItemFromBlock(block);
            require(models.getModel(new ModelResourceLocation(item.getRegistryName(), "inventory")).isBuiltInRenderer(),
                    "Missing original-renderer item model for " + item.getRegistryName());
            require(item.getTileEntityItemStackRenderer() != null, "Centrifuge inventory renderer was not registered");
            TileEntity tile = block.createTileEntity(null, block.getDefaultState());
            require(TileEntityRendererDispatcher.instance.getRenderer(tile) != null, "Centrifuge world renderer was not registered");
        }
    }

    private void verifyMachine(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        int expected = PortConfig.enableDevBees ? 36 : 34;
        require(CentrifugeRecipes.activeCount() == expected, "Wrong centrifuge recipe count: " + CentrifugeRecipes.activeCount());
        GameType oldMode = player.interactionManager.getGameType();
        ItemStack oldHand = player.getHeldItemMainhand();
        boolean flying = player.capabilities.isFlying;
        player.setGameType(GameType.SURVIVAL);
        player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
        try {
            verifyCrafts(world);
            require(!CRANK.canPlaceBlockAt(world, pos.up()), "Crank may be placed without a centrifuge");
            TileCentrifuge tile = install(world, pos);
            require(tile.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.DOWN)
                    && !tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.DOWN),
                    "Centrifuge did not preserve fluid-only automation exposure");
            require(tile.tanks().getTankProperties().length == 6, "Centrifuge should have six tanks");
            require(tile.tanks().fill(new FluidStack(honey.fluid(), 1000), true) == 0, "External fill was not rejected");
            ContainerCentrifuge menu = menu(player, tile);
            require(menu.inventorySlots.size() == 49 && !menu.getSlot(1).isItemValid(new ItemStack(Items.COAL)), "Wrong slot layout/permissions");
            menu.getSlot(0).putStack(new ItemStack(ForgeRegistries.ITEMS.getValue(PortContent.id("diamond_honeycomb")), 2));
            require(!turn(world, player, pos) && menu.getSlot(0).getStack().getCount() == 2, "Crank incorrectly selected a two-item recipe");
            menu.getSlot(0).putStack(new ItemStack(PortContent.coalComb(), 10));
            turns(world, player, pos, 15);
            require(tile == world.getTileEntity(pos) && rotation(world, pos) == 8 && amount(tile, 0) == 0,
                    "Crank changed tile contents or finished before two full turns");
            turns(world, player, pos, 1);
            require(amount(tile, 0) == 100 && menu.getSlot(0).getStack().getCount() == 9 && rotation(world, pos) == 1,
                    "Two revolutions did not process exactly one comb and deliver 100 mB");
            turns(world, player, pos, 9);
            NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
            require(saved.getInteger("rotations") == 1 && rotation(world, pos) == 2, "Partial rotations were not saved");
            tile = reload(world, pos, saved);
            menu = menu(player, tile);
            require(tile.writeToNBT(new NBTTagCompound()).getInteger("rotations") == 1 && amount(tile, 0) == 100
                    && menu.getSlot(0).getStack().getCount() == 9, "Centrifuge inventory/tanks/rotations did not round-trip");
            turns(world, player, pos, 1);
            require(tile.writeToNBT(new NBTTagCompound()).getInteger("rotations") == 0 && rotation(world, pos) == 2,
                    "First crank after loading did not reselect and reset the cached recipe");
            turns(world, player, pos, 9 * 16 - 1);
            require(amount(tile, 0) == 1000 && !menu.getSlot(0).getHasStack(), "Queued combs did not process individually");
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.BUCKET));
            require(MACHINE.onBlockActivated(world, pos, world.getBlockState(pos), player, EnumHand.MAIN_HAND, EnumFacing.NORTH, 0.5F, 0.5F, 0.5F)
                    && player.getHeldItemMainhand().getItem() == honey.bucket() && amount(tile, 0) == 0,
                    "Empty bucket did not recover one full bucket of centrifuge honey");
            player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
            menu.getSlot(0).putStack(new ItemStack(PortContent.coalComb()));
            for (int i = 1; i < 13; i++) menu.getSlot(i).putStack(new ItemStack(Items.STICK));
            turns(world, player, pos, 17);
            require(menu.getSlot(0).getHasStack() && amount(tile, 0) == 0 && rotation(world, pos) == 1,
                    "Machine ran with every output slot occupied (even if not full stacks)");
            for (int i = 1; i < 13; i++) menu.getSlot(i).putStack(ItemStack.EMPTY);
            NBTTagCompound occupied = tile.writeToNBT(new NBTTagCompound());
            NBTTagCompound fluids = occupied.getCompoundTag("fluids");
            for (int i = 0; i < 6; i++) fluids.setTag("tank" + i, new FluidStack(honey.fluid(), 1).writeToNBT(new NBTTagCompound()));
            tile = reload(world, pos, occupied);
            menu = menu(player, tile);
            turns(world, player, pos, 17);
            require(menu.getSlot(0).getHasStack() && amount(tile, 0) == 1 && rotation(world, pos) == 1,
                    "Machine ran with all six tanks occupied");
            require(tile.tanks().drain(1, true).amount == 1 && amount(tile, 0) == 0, "Output tank drain did not free the first tank");
            turns(world, player, pos, 16);
            require(!menu.getSlot(0).getHasStack() && amount(tile, 0) == 100, "Processing did not resume after draining one tank");
            verifyPortableRemoval(world, player, pos, tile, menu, true);
            require(world.setBlockToAir(pos), "Could not clear the empty re-placed machine");
            tile = install(world, pos);
            menu = menu(player, tile);
            menu.getSlot(0).putStack(new ItemStack(PortContent.coalComb()));
            turns(world, player, pos, 16);
            require(amount(tile, 0) == 100, "World-destroy fixture did not produce liquid");
            verifyPortableRemoval(world, player, pos, tile, menu, false);
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, oldHand);
            player.setGameType(oldMode);
            player.capabilities.isFlying = flying;
        }
        FMLLog.log.info("[coal smoke] Verified {} mapped recipes, crafting, crank timing, NBT, buckets and both portable removal routes", expected);
    }

    private static void verifyPortableRemoval(WorldServer world, EntityPlayerMP player, BlockPos pos, TileCentrifuge tile,
                                               ContainerCentrifuge menu, boolean survival) {
        menu.getSlot(0).putStack(new ItemStack(PortContent.coalComb(), 2));
        ItemStack marker = new ItemStack(Items.GOLD_INGOT, 3).setStackDisplayName("Portable test output");
        menu.getSlot(12).putStack(marker.copy());
        // The crank checks above already produced coal and may have produced other outputs.
        // Compare the loose drops against every pre-break slot, not just the two inserted markers.
        List<ItemStack> expectedLoose = new ArrayList<>();
        for (int slot = 0; slot < 13; slot++) {
            ItemStack stack = menu.getSlot(slot).getStack();
            if (!stack.isEmpty()) expectedLoose.add(stack.copy());
        }
        NBTTagCompound before = tile.writeToNBT(new NBTTagCompound()).copy();
        DropLog log = new DropLog(world, pos);
        MinecraftForge.EVENT_BUS.register(log);
        try {
            boolean removed = survival ? player.interactionManager.tryHarvestBlock(pos) : world.destroyBlock(pos, true);
            require(removed && world.isAirBlock(pos) && world.isAirBlock(pos.up()) && world.getTileEntity(pos) == null,
                    "Removing the centrifuge did not detach the crank/tile");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(log);
        }
        List<EntityItem> present = world.getEntitiesWithinAABB(EntityItem.class, log.area, e -> !e.isDead);
        require(present.containsAll(log.drops), "An observed centrifuge drop did not enter the world");
        Item crankItem = Item.getItemFromBlock(CRANK);
        require(log.drops.stream().filter(e -> e.getItem().getItem() == crankItem)
                        .mapToInt(e -> e.getItem().getCount()).sum() == 1, "The crank did not drop independently");
        List<EntityItem> main = log.drops.stream().filter(e -> e.getItem().getItem() != crankItem).collect(Collectors.toList());
        require(!main.isEmpty(), "Missing centrifuge drops");
        EntityItem machine = main.remove(survival ? main.size() - 1 : 0);
        ItemStack packed = machine.getItem().copy();
        require(packed.getItem() == Item.getItemFromBlock(MACHINE) && packed.getCount() == 1,
                "The centrifuge must drop after inventory in survival and before inventory in world destroy");
        for (EntityItem entity : main) {
            ItemStack dropped = entity.getItem();
            int unmatched = dropped.getCount();
            for (ItemStack expected : expectedLoose) {
                if (expected.isEmpty() || !ItemStack.areItemsEqual(dropped, expected)
                        || !ItemStack.areItemStackTagsEqual(dropped, expected)) continue;
                int matched = Math.min(unmatched, expected.getCount());
                expected.shrink(matched);
                unmatched -= matched;
                if (unmatched == 0) break;
            }
            require(unmatched == 0, "Unexpected or duplicated loose drop: " + dropped);
        }
        require(expectedLoose.stream().allMatch(ItemStack::isEmpty), "The centrifuge did not scatter its entire original inventory");
        NBTTagCompound removed = tile.writeToNBT(new NBTTagCompound());
        NBTTagCompound emptyItems = removed.getCompoundTag("items");
        NBTTagCompound fluidRecord = before.getCompoundTag("fluids");
        require(tile.isInvalid() && emptyItems.getTagList("Items", Constants.NBT.TAG_COMPOUND).tagCount() == 0
                && removed.getCompoundTag("fluids").equals(fluidRecord), "The removed tile must lose items but keep its tanks");
        NBTTagCompound payload = packed.getSubCompound("BlockEntityTag");
        NBTTagCompound expectedItems = survival ? emptyItems : before.getCompoundTag("items");
        require(payload != null && payload.getKeySet().size() == 2 && payload.getCompoundTag("items").equals(expectedItems)
                && payload.getCompoundTag("multi_tank_data").equals(fluidRecord), "Wrong portable inventory or tank record");
        log.drops.forEach(EntityItem::setDead);
        player.setHeldItem(EnumHand.MAIN_HAND, packed);
        require(player.interactionManager.processRightClickBlock(player, world, packed, EnumHand.MAIN_HAND,
                pos.down(), EnumFacing.UP, .5F, 1F, .5F) == EnumActionResult.SUCCESS && player.getHeldItemMainhand().isEmpty(),
                "Putting down the packed centrifuge did not consume the item");
        TileCentrifuge restored = (TileCentrifuge) world.getTileEntity(pos);
        require(restored != null && restored != tile && world.isAirBlock(pos.up()) && rotation(world, pos) == 1,
                "Placement retained the crank or progress");
        require(world.getBlockState(pos).getValue(BlockCentrifuge.USABLE) == !survival,
                "Only world destruction should restore input and rearm the crank");
        NBTTagCompound after = restored.writeToNBT(new NBTTagCompound());
        require(after.getCompoundTag("items").equals(expectedItems) && after.getInteger("rotations") == 0
                && restored.portableTankData().equals(fluidRecord) && !after.hasKey("multi_tank_data"),
                "Placement lost the in-memory record or persisted it into the block NBT");
        IFluidHandler handler = restored.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.DOWN);
        require(handler != null && handler.drain(Integer.MAX_VALUE, true) == null, "Portable fluid was extractable");
        IFluidTankProperties[] live = handler.getTankProperties();
        NBTTagCompound saved = after.getCompoundTag("fluids");
        require(live.length == 6 && saved.getKeySet().size() == 6, "Wrong live/saved tank count after placement");
        for (int i = 0; i < live.length; i++) {
            NBTTagCompound entry = saved.getCompoundTag("tank" + i);
            require(live[i].getContents() == null && entry.hasKey("Empty") && !entry.hasKey("FluidName"),
                    "Expected empty live and saved tank " + i);
        }
    }

    public static final class DropLog {
        private final WorldServer world;
        private final AxisAlignedBB area;
        private final List<EntityItem> drops = new ArrayList<>();

        private DropLog(WorldServer world, BlockPos pos) {
            this.world = world;
            area = new AxisAlignedBB(pos).grow(2);
        }

        @SubscribeEvent
        public void onJoin(EntityJoinWorldEvent event) {
            if (event.getWorld() == world && event.getEntity() instanceof EntityItem
                    && area.contains(event.getEntity().getPositionVector())) drops.add((EntityItem) event.getEntity());
        }
    }

    private static void verifyCrafts(WorldServer world) {
        ItemStack waxed = new ItemStack(ForgeRegistries.ITEMS.getValue(PortContent.id("waxed_machine_block")));
        ItemStack combBlock = FFDItems.effectiveStack(FFDItems.HONEYCOMB_BLOCK);
        ItemStack redstone = new ItemStack(Blocks.REDSTONE_BLOCK), stick = new ItemStack(Items.STICK), empty = ItemStack.EMPTY;
        craft(world, "centrifuge", new ItemStack(MACHINE), waxed, combBlock, waxed, combBlock, redstone, combBlock, waxed, combBlock, waxed);
        craft(world, "centrifuge_crank", new ItemStack(CRANK), stick, empty, empty, stick, stick, stick, empty, empty, waxed);
    }

    void requestGui(WorldServer world, EntityPlayerMP player) {
        if (guiRequested) return;
        TileCentrifuge tile = (TileCentrifuge) world.getTileEntity(machinePos);
        NBTTagCompound data = tile.writeToNBT(new NBTTagCompound());
        NBTTagCompound fluids = data.getCompoundTag("fluids");
        fluids.setTag("tank0", new FluidStack(honey.fluid(), 2700).writeToNBT(new NBTTagCompound()));
        fluids.setTag("tank1", new FluidStack(rainbow.fluid(), 1300).writeToNBT(new NBTTagCompound()));
        reload(world, machinePos, data);
        ItemStack old = player.getHeldItemMainhand();
        player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
        require(MACHINE.onBlockActivated(world, machinePos, world.getBlockState(machinePos), player, EnumHand.MAIN_HAND,
                EnumFacing.NORTH, 0.5F, 0.5F, 0.5F) && player.openContainer instanceof ContainerCentrifuge,
                "Right-click did not open server-side centrifuge GUI");
        player.setHeldItem(EnumHand.MAIN_HAND, old);
        guiRequested = true;
    }

    void clientTick(Minecraft client) {
        if (!guiRequested || updatedSync || !(client.currentScreen instanceof GuiCentrifuge)) return;
        ContainerCentrifuge menu = (ContainerCentrifuge) client.player.openContainer;
        FluidStack first = menu.displayedFluid(0), second = menu.displayedFluid(1);
        if (!initialSync && first != null && first.getFluid() == honey.fluid() && first.amount == 2700
                && second != null && second.getFluid() == rainbow.fluid() && second.amount == 1300) {
            initialSync = true;
        } else if (initialSync && first != null && first.getFluid() == honey.fluid() && first.amount == 2600) {
            updatedSync = true;
        }
    }

    void tick(WorldServer world, EntityPlayerMP player) {
        if (!guiRequested) return;
        if (updatedSync) {
            if (player.openContainer instanceof ContainerCentrifuge) player.closeScreen();
            return;
        }
        require(++guiTicks < 240, "Client did not receive machine tank values (initial=" + initialSync + ", open=" + (player.openContainer instanceof ContainerCentrifuge) + ", distance=" + player.getDistanceSqToCenter(machinePos) + ")");
        if (initialSync && !drained) {
            TileCentrifuge tile = (TileCentrifuge) world.getTileEntity(machinePos);
            require(tile.tanks().drain(100, true).amount == 100, "GUI drain fixture failed");
            drained = true;
        }
    }

    TileCentrifuge processHarvest(WorldServer world, EntityPlayerMP player, ItemStack actuallyHarvested) {
        require(updatedSync, "Centrifuge GUI sync checks were not completed");
        TileCentrifuge tile = (TileCentrifuge) world.getTileEntity(machinePos);
        ContainerCentrifuge menu = menu(player, tile);
        player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
        require(tile.tanks().drain(1700, true).amount == 1700, "Could not reserve 900 mB for the end-to-end fixture");
        ItemStack input = actuallyHarvested.splitStack(1);
        require(input.getItem() == PortContent.coalComb(), "Did not supply comb from the natural harvest");
        menu.getSlot(0).putStack(input);
        turns(world, player, machinePos, 16);
        require(!menu.getSlot(0).getHasStack() && amount(tile, 0) == 1000 && amount(tile, 1) == 1300,
                "Natural coal comb did not produce 100 mB without changing the rainbow tank");
        return tile;
    }

    private static TileCentrifuge install(WorldServer world, BlockPos pos) {
        world.setBlockState(pos.down(), Blocks.STONE.getDefaultState());
        world.setBlockState(pos, MACHINE.getDefaultState());
        require(CRANK.canPlaceBlockAt(world, pos.up()), "Crank could not be placed over centrifuge");
        world.setBlockState(pos.up(), CRANK.getDefaultState());
        return (TileCentrifuge) world.getTileEntity(pos);
    }

    private static TileCentrifuge reload(WorldServer world, BlockPos pos, NBTTagCompound data) {
        TileEntity restored = TileEntity.create(world, data);
        require(restored instanceof TileCentrifuge, "Centrifuge NBT tile type missing");
        world.removeTileEntity(pos);
        world.setTileEntity(pos, restored);
        return (TileCentrifuge) restored;
    }

    private static int amount(TileCentrifuge tile, int index) {
        FluidStack stack = tile.tanks().getTankProperties()[index].getContents();
        return stack == null ? 0 : stack.amount;
    }

    private static ContainerCentrifuge menu(EntityPlayerMP player, TileCentrifuge tile) { return new ContainerCentrifuge(player.inventory, tile); }
    private static int rotation(WorldServer world, BlockPos pos) { return world.getBlockState(pos).getValue(BlockCentrifuge.ROTATION); }

    private static void turns(WorldServer world, EntityPlayerMP player, BlockPos pos, int count) {
        for (int i = 0; i < count; i++) require(turn(world, player, pos), "Usable crank did not accept click " + i);
    }

    private static boolean turn(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        BlockPos crank = pos.up();
        return CRANK.onBlockActivated(world, crank, world.getBlockState(crank), player, EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 0.5F, 0.5F);
    }
}
