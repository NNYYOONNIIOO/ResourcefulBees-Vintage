package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.client.GuiHoneyPot;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyPot;
import com.teamresourceful.resourcefulbees.honey.ContainerHoneyPot;
import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.item.ItemHoneyDipper;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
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
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.CapabilityItemHandler;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;
import static com.teamresourceful.resourcefulbees.smoke.NestProgressionChecks.craft;

final class HoneyPotChecks {
    private static final BlockHoneyPot POT = HoneyPotContent.POT;
    private static final ItemHoneyDipper DIPPER = HoneyPotContent.DIPPER;
    private final BlockPos pos;
    private final TileHoneyPot pot;
    private final HoneyContent.Variant honey = HoneyContent.variants().get(0), rainbow = HoneyChecks.rainbow();
    private final long start;
    private volatile boolean initialSync, updatedSync;
    private boolean complete;
    private int ticks;

    HoneyPotChecks(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        this.pos = pos;
        start = world.getTotalWorldTime();
        verifyCrafts(world);
        ItemStack held = player.getHeldItemMainhand();
        GameType mode = player.interactionManager.getGameType();
        boolean sneak = player.isSneaking();
        player.setGameType(GameType.SURVIVAL);
        player.setSneaking(false);
        try {
            verifyDipper(world, player, pos.west(25));
            pot = verifyPot(world, player);
        } finally {
            player.setGameType(mode);
            player.setHeldItem(EnumHand.MAIN_HAND, held);
            player.setSneaking(sneak);
        }
    }

    private void verifyCrafts(WorldServer world) {
        ItemStack honeyBottle = FFDItems.effectiveStack(FFDItems.HONEY_BOTTLE);
        ItemStack colouredBottle = new ItemStack(rainbow.bottle());
        ItemStack comb = FFDItems.effectiveStack(FFDItems.HONEYCOMB), coalComb = new ItemStack(PortContent.coalComb());
        craft(world, "honey_pot", new ItemStack(POT), honeyBottle, comb, colouredBottle, coalComb, new ItemStack(Items.BUCKET),
                comb, colouredBottle, coalComb, honeyBottle);
        ItemStack stick = new ItemStack(Items.STICK);
        craft(world, "honey_dipper", new ItemStack(DIPPER), ItemStack.EMPTY, comb, new ItemStack(WaxContent.wax()),
                ItemStack.EMPTY, stick, coalComb, stick, ItemStack.EMPTY, ItemStack.EMPTY);
    }

    private static void verifyDipper(WorldServer world, EntityPlayerMP player, BlockPos base) {
        BlockPos flower = base.east(), wrong = base.west(), hive = base.south(), nativeFlower = base.north();
        world.setBlockState(flower, Blocks.COAL_BLOCK.getDefaultState());
        world.setBlockState(wrong, Blocks.IRON_BLOCK.getDefaultState());
        world.setBlockState(hive, PortContent.nest(NestMaterial.OAK, HiveTier.ONE).getDefaultState());
        world.setBlockState(nativeFlower.down(), Blocks.GRASS.getDefaultState());
        world.setBlockState(nativeFlower, Blocks.RED_FLOWER.getDefaultState());
        EntityBee coal = bee(world, base, PortContent.id("coal_bee"));
        EntityBee vanilla = bee(world, base.east(2), new ResourceLocation("farmers_future_delight", "bee"));
        try {
            ItemStack dipper = new ItemStack(DIPPER);
            player.setHeldItem(EnumHand.MAIN_HAND, dipper);
            require(player.interactOn(coal, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS
                    && coal.getUniqueID().equals(ItemHoneyDipper.selectedId(player.getHeldItemMainhand())), "Dipper did not select Coal Bee");
            dipper = new ItemStack(dipper.writeToNBT(new NBTTagCompound()));
            player.setHeldItem(EnumHand.MAIN_HAND, dipper);
            require(player.interactOn(vanilla, EnumHand.MAIN_HAND) != EnumActionResult.SUCCESS
                    && coal.getUniqueID().equals(ItemHoneyDipper.selectedId(dipper)), "Dipper replaced a loaded selection");
            require(click(world, player, wrong) != EnumActionResult.SUCCESS && ItemHoneyDipper.selectedId(dipper) != null,
                    "Dipper set an incompatible flower or lost selection on a miss");
            require(click(world, player, flower) == EnumActionResult.SUCCESS && flower.equals(coal.getFlowerPos())
                    && ItemHoneyDipper.selectedId(dipper) == null, "Dipper did not set a resource flower");
            require(player.interactOn(coal, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS && click(world, player, hive) == EnumActionResult.SUCCESS
                    && hive.equals(coal.getHivePos()) && ItemHoneyDipper.selectedId(dipper) == null, "Dipper did not set a resource hive");
            require(player.interactOn(vanilla, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS
                    && click(world, player, nativeFlower) == EnumActionResult.SUCCESS && nativeFlower.equals(vanilla.getFlowerPos())
                    && ItemHoneyDipper.selectedId(dipper) == null, "Dipper did not set an FFD bee's flower");
            Block ffdHive = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("farmers_future_delight", "beehive"));
            BlockPos nativeHive = hive.south(2);
            require(ffdHive != null && world.setBlockState(nativeHive, ffdHive.getDefaultState()), "Could not place FFD hive for dipper check");
            require(player.interactOn(vanilla, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS
                    && click(world, player, nativeHive) == EnumActionResult.SUCCESS && nativeHive.equals(vanilla.getHivePos())
                    && ItemHoneyDipper.selectedId(dipper) == null, "Dipper did not set an FFD bee's hive");
            require(player.interactOn(coal, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS, "Could not reselect a bee");
            player.setSneaking(true);
            require(DIPPER.onItemRightClick(world, player, EnumHand.MAIN_HAND).getType() == EnumActionResult.SUCCESS
                    && ItemHoneyDipper.selectedId(dipper) == null, "Dipper did not clear its selection");
        } finally {
            player.setSneaking(false);
            coal.setDead();
            vanilla.setDead();
        }
    }

    private TileHoneyPot verifyPot(WorldServer world, EntityPlayerMP player) {
        world.setBlockState(pos.down(), Blocks.STONE.getDefaultState());
        world.setBlockState(pos, POT.getDefaultState());
        TileHoneyPot first = (TileHoneyPot) world.getTileEntity(pos);
        require(first.tank().getCapacity() == 1_024_000 && first.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.SOUTH)
                && !first.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.SOUTH), "Wrong Honey Pot capacity or capabilities");
        require(first.tank().fill(new FluidStack(FluidRegistry.WATER, 1000), true) == 0, "Honey Pot accepted water");
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(honey.bucket()));
        click(world, player, pos);
        require(first.tank().getFluidAmount() == 1000
                && player.getHeldItemMainhand().getItem() == Items.BUCKET, "Honey Pot did not accept a full bucket");
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.GLASS_BOTTLE));
        click(world, player, pos);
        require(first.tank().getFluidAmount() == 750
                && player.getHeldItemMainhand().getItem() == FFDItems.effectiveStack(FFDItems.HONEY_BOTTLE).getItem(),
                "Honey Pot did not fill the ordinary bottle");
        click(world, player, pos);
        require(first.tank().getFluidAmount() == 1000
                && player.getHeldItemMainhand().getItem() == Items.GLASS_BOTTLE, "Honey Pot did not empty the FFD bottle");
        require(first.tank().fill(new FluidStack(rainbow.fluid(), 1000), true) == 0, "Honey Pot mixed different honey fluids");
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.BUCKET));
        click(world, player, pos);
        require(first.tank().getFluidAmount() == 0
                && player.getHeldItemMainhand().getItem() == honey.bucket(), "Honey Pot did not dispense an exact bucket");
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(rainbow.bottle()));
        click(world, player, pos);
        require(first.tank().getFluid().getFluid() == rainbow.fluid()
                && first.tank().getFluidAmount() == 250 && player.getHeldItemMainhand().getItem() == Items.GLASS_BOTTLE,
                "Honey Pot did not empty a Rainbow bottle");
        require(first.tank().fill(new FluidStack(rainbow.fluid(), 2_000_000), true) == TileHoneyPot.CAPACITY - 250, "Honey Pot overflowed");
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(DIPPER));
        require(click(world, player, pos) == EnumActionResult.SUCCESS && world.getBlockState(pos).getValue(BlockHoneyPot.LID) == BlockHoneyPot.Lid.OPEN
                && world.getTileEntity(pos) == first && first.tank().getFluidAmount() == TileHoneyPot.CAPACITY, "Opening the pot lost its tile or fluid");
        require(click(world, player, pos) == EnumActionResult.SUCCESS && world.getBlockState(pos).getValue(BlockHoneyPot.LID) == BlockHoneyPot.Lid.CLOSED,
                "Dipper could not close the pot");
        TileHoneyPot restored = (TileHoneyPot) TileEntity.create(world, first.writeToNBT(new NBTTagCompound()));
        require(restored != null && restored.tank().getFluidAmount() == TileHoneyPot.CAPACITY && restored.tank().getFluid().getFluid() == rainbow.fluid(),
                "Honey Pot tile NBT lost the stored fluid");
        world.removeTileEntity(pos);
        world.setTileEntity(pos, restored);
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.WOODEN_PICKAXE));
        require(player.interactionManager.tryHarvestBlock(pos) && world.isAirBlock(pos), "Survival pot harvest failed");
        EntityItem drop = world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(pos).grow(1),
                e -> !e.isDead && e.getItem().getItem() == Item.getItemFromBlock(POT)).stream().findFirst().orElse(null);
        require(drop != null && drop.getItem().hasTagCompound(), "Honey Pot drop lost its tank component");
        ItemStack kept = drop.getItem().copy();
        FluidStack snapshot = FluidStack.loadFluidStackFromNBT(kept.getTagCompound().getCompoundTag("single_tank_data"));
        require(snapshot != null && snapshot.getFluid() == rainbow.fluid() && snapshot.amount == TileHoneyPot.CAPACITY,
                "Honey Pot item snapshot does not match the placed tank");
        drop.setDead();
        player.setHeldItem(EnumHand.MAIN_HAND, kept);
        require(click(world, player, pos.down()) == EnumActionResult.SUCCESS && world.getTileEntity(pos) instanceof TileHoneyPot,
                "Could not re-place the Honey Pot");
        TileHoneyPot placed = (TileHoneyPot) world.getTileEntity(pos);
        require(placed.tank().getFluidAmount() == 0, "Modern display-only component unexpectedly refilled the live tank on placement");
        require(placed.tank().fill(new FluidStack(rainbow.fluid(), 102400), true) == 102400, "Could not seed Pot GUI check");
        return placed;
    }

    void clientTick(Minecraft client) {
        if (updatedSync || !(client.currentScreen instanceof GuiHoneyPot)) return;
        TileEntity tile = client.world.getTileEntity(pos);
        if (!(tile instanceof TileHoneyPot)) return;
        FluidStack fluid = ((TileHoneyPot) tile).tank().getFluid();
        if (fluid != null && fluid.getFluid() == rainbow.fluid() && fluid.amount == 102400) initialSync = true;
        if (initialSync && fluid != null && fluid.getFluid() == rainbow.fluid() && fluid.amount == 102150) updatedSync = true;
    }

    void tick(WorldServer world, EntityPlayerMP player) {
        if (complete || world.getTotalWorldTime() - start < 80) return;
        require(++ticks < 240, "Honey Pot GUI did not receive a tank update (initial=" + initialSync + ")");
        if (ticks == 1) {
            ItemStack stack = player.getHeldItemMainhand();
            boolean sneak = player.isSneaking();
            try {
                player.setSneaking(false);
                player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
                click(world, player, pos);
                require(player.openContainer instanceof ContainerHoneyPot && player.openContainer.inventorySlots.size() == 36,
                        "Honey Pot did not open a player-inventory-only menu");
            } finally {
                player.setHeldItem(EnumHand.MAIN_HAND, stack);
                player.setSneaking(sneak);
            }
        }
        if (initialSync && pot.tank().getFluidAmount() == 102400) pot.tank().drain(250, true);
        if (updatedSync) {
            player.closeScreen();
            complete = true;
            FMLLog.log.info("[coal smoke] Verified Honey Pot and Honey Dipper: recipes, fluid transfer/GUI, lid, loot data, UUID selection and bee targets");
        }
    }

    boolean isComplete() { return complete; }

    static void models(Minecraft client) {
        ModelManager models = client.getRenderItem().getItemModelMesher().getModelManager();
        for (Item item : new Item[]{Item.getItemFromBlock(POT), DIPPER}) {
            require(models.getModel(new ModelResourceLocation(item.getRegistryName(), "inventory")) != models.getMissingModel(),
                    "Missing item model for " + item.getRegistryName());
        }
        for (BlockHoneyPot.Lid lid : BlockHoneyPot.Lid.values()) {
            IBlockState state = POT.getDefaultState().withProperty(BlockHoneyPot.LID, lid);
            require(POT.getStateFromMeta(POT.getMetaFromState(state)) == state
                    && client.getBlockRendererDispatcher().getModelForState(state) != models.getMissingModel(), "Missing Pot lid variant " + lid);
        }
    }

    private static EnumActionResult click(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        return player.interactionManager.processRightClickBlock(player, world, player.getHeldItemMainhand(), EnumHand.MAIN_HAND,
                pos, EnumFacing.UP, 0.5F, 1F, 0.5F);
    }

    private static EntityBee bee(WorldServer world, BlockPos pos, ResourceLocation id) {
        Entity entity = EntityList.createEntityByIDFromName(id, world);
        require(entity instanceof EntityBee, "Missing fixture " + id);
        entity.setPosition(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5);
        require(world.spawnEntity(entity), "Could not spawn " + id);
        return (EntityBee) entity;
    }
}
