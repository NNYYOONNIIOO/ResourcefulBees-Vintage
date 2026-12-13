package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifuge;
import com.teamresourceful.resourcefulbees.client.GuiSolidification;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import com.teamresourceful.resourcefulbees.solidification.BlockSolidificationChamber;
import com.teamresourceful.resourcefulbees.solidification.ContainerSolidification;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.CapabilityItemHandler;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;
import static com.teamresourceful.resourcefulbees.smoke.NestProgressionChecks.craft;

final class SolidificationChecks {
    private static final BlockSolidificationChamber BLOCK = SolidificationContent.CHAMBER;
    private static final int DEFAULT_BATCH_TICKS = 201; // The bundled time=200 compares before incrementing.
    private final BlockPos chainPos;
    private final HoneyContent.Variant honey = HoneyContent.variants().get(0), rainbow = HoneyChecks.rainbow();
    private final ItemStack plainBlock = FFDItems.effectiveStack(FFDItems.HONEY_BLOCK);
    private volatile boolean running;
    private volatile boolean sawFluid, sawOutput;
    private int ticks;

    SolidificationChecks(WorldServer world, EntityPlayerMP player, BlockPos chainPos) {
        this.chainPos = chainPos;
        verify(world, player, chainPos.add(0, 0, -5));
        install(world, chainPos);
    }

    static void models(Minecraft client) {
        ModelManager models = client.getRenderItem().getItemModelMesher().getModelManager();
        require(models.getModel(new ModelResourceLocation(BLOCK.getRegistryName(), "inventory")) != models.getMissingModel(),
                "Solidification item model is missing");
        require(client.getBlockRendererDispatcher().getModelForState(BLOCK.getDefaultState()) != models.getMissingModel(),
                "Solidification block model is missing");
        require(TileEntityRendererDispatcher.instance.getRenderer(new TileSolidificationChamber()) != null,
                "Solidification fluid renderer is missing");
    }

    private void verify(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        verifyCraft(world, new ItemStack(Blocks.COBBLESTONE), new ItemStack(Blocks.GLASS_PANE));
        verifyCraft(world, FFDItems.effectiveStack(FFDItems.BLACKSTONE), new ItemStack(Blocks.STAINED_GLASS_PANE, 1, 3));
        verifyCraft(world, FFDItems.effectiveStack(FFDItems.COBBLED_DEEPSLATE), new ItemStack(Blocks.GLASS_PANE));
        TileSolidificationChamber tile = install(world, pos);
        require(tile.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.NORTH)
                && !tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.NORTH)
                && tile.tank().getCapacity() == 64000, "Wrong solidification capabilities or capacity");
        require(tile.tank().fill(new FluidStack(FluidRegistry.WATER, 1000), true) == 0, "Solidification accepted water");
        GameType prev = player.interactionManager.getGameType();
        ItemStack held = player.getHeldItemMainhand();
        boolean flying = player.capabilities.isFlying;
        player.setGameType(GameType.SURVIVAL);
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(honey.bucket()));
            require(use(world, player, pos) && player.getHeldItemMainhand().getItem() == Items.BUCKET && tile.tank().getFluidAmount() == 1000,
                    "Bucket deposit was not exactly 1000 mB");
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.GLASS_BOTTLE));
            require(use(world, player, pos) && player.getHeldItemMainhand().getItem() == FFDItems.effectiveStack(FFDItems.HONEY_BOTTLE).getItem()
                    && tile.tank().getFluidAmount() == 750, "Bottle pickup was not 250 mB of the FFD product");
            require(use(world, player, pos) && player.getHeldItemMainhand().getItem() == Items.GLASS_BOTTLE && tile.tank().getFluidAmount() == 1000,
                    "Honey bottle did not return 250 mB and a glass bottle");
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, held);
            player.setGameType(prev);
            player.capabilities.isFlying = flying;
        }
        tick(tile, DEFAULT_BATCH_TICKS - 1);
        require(tile.output().getStackInSlot(0).isEmpty() && tile.tank().getFluidAmount() == 1000, "Honey solidified before tick 201");
        tick(tile, 1);
        require(tile.output().getStackInSlot(0).isItemEqual(plainBlock) && tile.tank().getFluidAmount() == 0, "Plain fluid solidified into wrong output");
        require(tile.tank().fill(new FluidStack(rainbow.fluid(), 1000), true) == 1000, "Rainbow fluid was rejected");
        tick(tile, 201);
        require(tile.tank().getFluidAmount() == 1000, "Machine consumed Rainbow Honey despite incompatible output");
        ContainerSolidification menu = new ContainerSolidification(player.inventory, tile);
        require(!menu.getSlot(0).isItemValid(new ItemStack(Items.COAL)) && menu.transferStackInSlot(player, 0).isItemEqual(plainBlock),
                "Machine output was not take-only/shift-clickable");
        tick(tile, DEFAULT_BATCH_TICKS);
        require(tile.output().getStackInSlot(0).getItem() == rainbow.solidItem() && tile.tank().getFluidAmount() == 0,
                "Rainbow Honey did not solidify to its original colored block");
        tile.output().setStackInSlot(0, ItemStack.EMPTY);
        tile.tank().fill(new FluidStack(honey.fluid(), 750), true);
        tick(tile, 1);
        tile.tank().fill(new FluidStack(honey.fluid(), 250), true);
        tick(tile, 201);
        require(tile.output().getStackInSlot(0).isEmpty() && tile.tank().getFluidAmount() == 1000,
                "The first undersized lookup should remain cached until an empty tank or tile reload");
        tile = reload(world, pos, tile);
        tick(tile, 100);
        tile = reload(world, pos, tile);
        require(tile.tank().getFluidAmount() == 1000, "Solidification tank lost its honey in NBT");
        tick(tile, 100);
        require(tile.output().getStackInSlot(0).isEmpty(), "Unpersisted progress did not reset on restore");
        tick(tile, DEFAULT_BATCH_TICKS - 100);
        tile = reload(world, pos, tile);
        require(tile.output().getStackInSlot(0).isItemEqual(plainBlock), "Solidification output did not survive NBT");
        for (HoneyContent.Variant variant : HoneyContent.variants()) {
            if (!PortContent.id("catnip_honey").equals(variant.stem) && !PortContent.id("starry_honey").equals(variant.stem)) continue;
            tile.output().setStackInSlot(0, ItemStack.EMPTY);
            require(tile.tank().fill(new FluidStack(variant.fluid(), 1000), true) == 1000, variant.stem + " was rejected");
            tick(tile, DEFAULT_BATCH_TICKS - 1);
            require(tile.output().getStackInSlot(0).isEmpty(), variant.stem + " solidified early");
            tick(tile, 1);
            require(tile.output().getStackInSlot(0).getItem() == variant.solidItem() && tile.tank().getFluidAmount() == 0,
                    variant.stem + " did not solidify into its registered block");
        }
        FMLLog.log.info("[coal smoke] Verified chamber recipe alternatives, bucket/bottles, tick-201 output, blocked output, cache and NBT");
    }

    void beginChain(WorldServer world, EntityPlayerMP player, TileCentrifuge centrifuge) {
        TileSolidificationChamber tile = (TileSolidificationChamber) world.getTileEntity(chainPos);
        FluidStack moved = FluidUtil.tryFluidTransfer(tile.tank(), centrifuge.tanks(), 1000, true);
        require(moved != null && moved.getFluid() == honey.fluid() && moved.amount == 1000, "Centrifuge honey did not transfer to chamber");
        player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
        require(use(world, player, chainPos) && player.openContainer instanceof ContainerSolidification, "Solidification GUI did not open");
        running = true;
    }

    void clientTick(Minecraft client) {
        if (!running || sawOutput || !(client.currentScreen instanceof GuiSolidification)) return;
        TileEntity tile = client.world.getTileEntity(chainPos);
        if (!(tile instanceof TileSolidificationChamber)) return;
        int fluid = ((TileSolidificationChamber) tile).tank().getFluidAmount();
        if (fluid == 1000) sawFluid = true;
        if (sawFluid && fluid == 0 && client.player.openContainer.getSlot(0).getStack().isItemEqual(plainBlock)) sawOutput = true;
    }

    boolean waitingForChain(WorldServer world) {
        TileSolidificationChamber tile = (TileSolidificationChamber) world.getTileEntity(chainPos);
        if (++ticks < DEFAULT_BATCH_TICKS) {
            require(tile.output().getStackInSlot(0).isEmpty() && tile.tank().getFluidAmount() == 1000,
                    "Solidification completed early on real world ticks");
            return true;
        }
        require(tile.tank().getFluidAmount() == 0 && tile.output().getStackInSlot(0).isItemEqual(plainBlock),
                "Real world ticks did not produce a honey block at tick " + DEFAULT_BATCH_TICKS);
        require(ticks < 300, "Solidification GUI did not receive the initial/empty tank and output sync");
        return !sawOutput;
    }

    private static void verifyCraft(WorldServer world, ItemStack stone, ItemStack panes) {
        ItemStack iron = new ItemStack(Items.IRON_INGOT), empty = ItemStack.EMPTY;
        craft(world, "solidification_chamber", new ItemStack(BLOCK), empty, panes, empty, iron, panes, iron,
                stone, new ItemStack(ForgeRegistries.ITEMS.getValue(PortContent.id("wax"))), stone);
    }

    private static TileSolidificationChamber install(WorldServer world, BlockPos pos) {
        world.setBlockState(pos.down(), Blocks.STONE.getDefaultState());
        world.setBlockState(pos, BLOCK.getDefaultState());
        return (TileSolidificationChamber) world.getTileEntity(pos);
    }

    private static TileSolidificationChamber reload(WorldServer world, BlockPos pos, TileSolidificationChamber tile) {
        TileEntity restored = TileEntity.create(world, tile.writeToNBT(new NBTTagCompound()));
        require(restored instanceof TileSolidificationChamber, "Solidification tile ID was not restored");
        world.removeTileEntity(pos);
        world.setTileEntity(pos, restored);
        return (TileSolidificationChamber) restored;
    }

    private static void tick(TileSolidificationChamber tile, int ticks) { for (int i = 0; i < ticks; i++) tile.update(); }

    private static boolean use(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        return BLOCK.onBlockActivated(world, pos, world.getBlockState(pos), player, EnumHand.MAIN_HAND, EnumFacing.NORTH, 0.5F, 0.5F, 0.5F);
    }
}
