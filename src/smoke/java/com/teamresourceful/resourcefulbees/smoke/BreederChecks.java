package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipes;
import com.teamresourceful.resourcefulbees.breeder.ContainerBreeder;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.client.GuiBreeder;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeeBoxContent;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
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
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.CapabilityItemHandler;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.List;

import static com.teamresourceful.resourcefulbees.registry.BreederContent.BREEDER;
import static com.teamresourceful.resourcefulbees.registry.BreederContent.TIME_UPGRADE;
import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class BreederChecks {
    private final BlockPos pos;
    private boolean opened;
    private boolean complete;
    private int initialElapsed = -1;
    private volatile boolean clientProgress;

    BreederChecks(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        this.pos = pos;
        GameType game = player.interactionManager.getGameType();
        ItemStack held = player.getHeldItemMainhand();
        player.setGameType(GameType.SURVIVAL);
        try { verify(world, player); }
        finally { player.setHeldItem(EnumHand.MAIN_HAND, held); player.setGameType(game); }
        FMLLog.log.info("[coal smoke] Verified 20 breeder recipes, captured-jar crafting, two independent rows, shorter timers, atomic rollback and portable inventory");
    }

    private void verify(WorldServer world, EntityPlayerMP player) {
        require(BreederRecipes.all().size() == 20, "Did not load all 20 source breeder recipes");
        ItemStack coal = capture(world, player, "coal_bee", "First parent");
        ItemStack quartz = capture(world, player, "nether_quartz_bee", "Second parent");
        ItemStack diamond1 = capture(world, player, "diamond_bee", "Diamond 1");
        ItemStack diamond2 = capture(world, player, "diamond_bee", "Diamond 2");
        ItemStack stairs = new ItemStack(WaxContent.block("waxed_stairs"));
        ItemStack house = new ItemStack(ApiaryContent.apiary(ApiaryTier.ONE));
        ItemStack box = new ItemStack(BeeBoxContent.REUSABLE);
        ItemStack empty = new ItemStack(BeeContainers.jar());
        ItemStack display = BeeContainers.jar().displayJar(PortContent.COAL_BEE, LegacyColor.WHITE);
        NestProgressionChecks.craft(world, "breeder", new ItemStack(BREEDER),
                coal, stairs, quartz, stairs, box, stairs, diamond1, house, diamond2);
        NestProgressionChecks.craft(world, "breed_time_upgrade", new ItemStack(TIME_UPGRADE),
                coal, quartz, diamond1, diamond2, new ItemStack(Items.CLOCK), coal, quartz, diamond1, diamond2);
        IRecipe recipe = ForgeRegistries.RECIPES.getValue(PortContent.id("breeder"));
        require(recipe != null && !recipe.matches(grid(display, stairs, quartz, stairs, box, stairs, diamond1, house, diamond2), world)
                && !recipe.matches(grid(empty, stairs, quartz, stairs, box, stairs, diamond1, house, diamond2), world),
                "Breeder crafting accepted jars without captured entity data");

        world.setBlockState(pos.down(), Blocks.STONE.getDefaultState());
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(BREEDER));
        place(world, player);
        TileBreeder tile = tile(world);
        require(tile.items().getSlots() == 29 && !tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.DOWN),
                "Incorrect breeder slot count or public automation interface");
        ItemStack poppies = new ItemStack(Blocks.RED_FLOWER, 6, 0);
        loadRow(tile, 0, display, poppies, quartz, new ItemStack(Blocks.RED_FLOWER, 2, 0), empty);
        advance(tile, 1);
        require(tile.end(0) == 0, "Machine accepted a type-only jar as a parent");
        // Upstream optional uses the plain item ingredient, so a filled jar also matches that slot.
        loadRow(tile, 0, coal, poppies, quartz, new ItemStack(Blocks.RED_FLOWER, 2, 0), display);
        advance(tile, 80);
        require(tile.end(0) == 2400 && tile.elapsed(0) == 80 && tile.end(1) == 0, "Default timing is wrong or rows are not independent");
        loadRow(tile, 1, diamond1, new ItemStack(Items.LAVA_BUCKET), diamond2, new ItemStack(Items.LAVA_BUCKET), empty);
        advance(tile, 10);
        require(tile.elapsed(0) == 90 && tile.elapsed(1) == 10 && tile.end(1) == 2400, "Rows did not retain independent progress");
        require(tile.items().insertItem(0, new ItemStack(TIME_UPGRADE, 9), false).getCount() == 1
                && tile.end(0) == 480 && tile.end(1) == 480, "Eight upgrades did not reduce both end times to 480 ticks");
        NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
        TileEntity restored = TileEntity.create(world, saved);
        require(restored instanceof TileBreeder && ((TileBreeder) restored).elapsed(0) == 90 && ((TileBreeder) restored).elapsed(1) == 10
                && ((TileBreeder) restored).inventoryTag().equals(tile.inventoryTag()), "Machine NBT lost a timer or an item");
        world.removeTileEntity(pos);
        world.setTileEntity(pos, restored);
        tile = (TileBreeder) restored;
        advance(tile, 389);
        require(tile.elapsed(0) == 479 && tile.elapsed(1) == 399 && tile.items().getStackInSlot(11).isEmpty(), "Recipe completed early after restoring");
        advance(tile, 1);
        require(PortContent.id("nether_quartz_bee").equals(ItemBeeJar.species(tile.items().getStackInSlot(11)))
                && !ItemBeeJar.hasCapturedBee(tile.items().getStackInSlot(11))
                && ItemStack.areItemStacksEqual(coal, tile.items().getStackInSlot(1))
                && ItemStack.areItemStacksEqual(quartz, tile.items().getStackInSlot(3))
                && tile.items().getStackInSlot(2).getCount() == 2 && tile.items().getStackInSlot(4).getCount() == 1
                && tile.items().getStackInSlot(5).isEmpty(), "Reversed cross-breed changed parents or consumed the wrong feed/optional jar");
        for (int i = 11; i < TileBreeder.SLOTS; i++) tile.items().setStackInSlot(i, new ItemStack(Blocks.COBBLESTONE, 64));
        tile.items().setStackInSlot(11, ItemStack.EMPTY);
        tile.items().setStackInSlot(12, new ItemStack(Items.BUCKET, 15));
        NBTTagCompound before = tile.inventoryTag();
        advance(tile, 80);
        require(before.equals(tile.inventoryTag()) && tile.elapsed(1) == 0, "One blocked return slot did not roll back child, feed and the first bucket");
        tile.items().setStackInSlot(13, ItemStack.EMPTY);
        advance(tile, 480);
        require(PortContent.id("diamond_bee").equals(ItemBeeJar.species(tile.items().getStackInSlot(11)))
                && tile.items().getStackInSlot(12).getCount() == 16 && tile.items().getStackInSlot(13).getItem() == Items.BUCKET
                && tile.items().getStackInSlot(13).getCount() == 1 && tile.items().getStackInSlot(7).isEmpty()
                && tile.items().getStackInSlot(9).isEmpty() && tile.items().getStackInSlot(10).isEmpty()
                && ItemStack.areItemStacksEqual(diamond1, tile.items().getStackInSlot(6))
                && ItemStack.areItemStacksEqual(diamond2, tile.items().getStackInSlot(8)), "Diamond recipe did not deliver child + two returned buckets");
        loadRow(tile, 0, coal, poppies, quartz, new ItemStack(Blocks.RED_FLOWER, 2, 0), empty);
        advance(tile, 15);
        NBTTagCompound inventory = tile.inventoryTag();
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.IRON_AXE));
        require(player.interactionManager.tryHarvestBlock(pos) && world.isAirBlock(pos.up()), "Base harvest did not remove the breeder roof");
        List<EntityItem> entities = world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(pos).grow(2),
                drop -> !drop.isDead && drop.getItem().getItem() == Item.getItemFromBlock(BREEDER));
        require(entities.size() == 1 && entities.get(0).getItem().hasTagCompound(), "Breeder did not drop one machine with contents");
        player.setHeldItem(EnumHand.MAIN_HAND, entities.get(0).getItem().copy());
        entities.get(0).setDead();
        place(world, player);
        require(tile(world).inventoryTag().equals(inventory) && tile(world).elapsed(0) == 0 && tile(world).elapsed(1) == 0,
                "Re-placed machine did not preserve inventory and reset progress");
    }

    private static void loadRow(TileBreeder tile, int row, ItemStack... items) {
        for (int i = 0; i < 5; i++) tile.items().setStackInSlot(TileBreeder.start(row) + i, items[i].copy());
    }

    private static void advance(TileBreeder tile, int ticks) { for (int i = 0; i < ticks; i++) tile.update(); }
    private TileBreeder tile(WorldServer world) { return (TileBreeder) world.getTileEntity(pos); }

    private void place(WorldServer world, EntityPlayerMP player) {
        require(player.interactionManager.processRightClickBlock(player, world, player.getHeldItemMainhand(), EnumHand.MAIN_HAND,
                pos.down(), EnumFacing.UP, .5F, 1F, .5F) == EnumActionResult.SUCCESS
                && world.getBlockState(pos).getBlock() == BREEDER && world.getBlockState(pos.up()).getBlock() == BeeHouseContent.ROOF,
                "Could not place both halves of the breeder");
    }

    static ItemStack capture(WorldServer world, EntityPlayerMP player, String species, String name) {
        return capture(world, player, PortContent.id(species), name);
    }

    static ItemStack capture(WorldServer world, EntityPlayerMP player, ResourceLocation species, String name) {
        EntityBee bee = (EntityBee) EntityList.createEntityByIDFromName(species, world);
        require(bee != null, "Missing breeder test species " + species);
        bee.setCustomNameTag(name);
        bee.setPosition(player.posX, player.posY, player.posZ);
        ItemStack stack = new ItemStack(BeeContainers.jar());
        player.setHeldItem(EnumHand.MAIN_HAND, stack);
        require(BeeContainers.jar().itemInteractionForEntity(stack, player, bee, EnumHand.MAIN_HAND)
                && ItemBeeJar.hasCapturedBee(stack), "Could not capture " + species);
        return stack;
    }

    private static InventoryCrafting grid(ItemStack... contents) {
        InventoryCrafting grid = new InventoryCrafting(new Container() {
            @Override public boolean canInteractWith(EntityPlayer player) { return true; }
        }, 3, 3);
        for (int i = 0; i < contents.length; i++) grid.setInventorySlotContents(i, contents[i].copy());
        return grid;
    }

    static void models(Minecraft client) {
        ModelManager models = client.getRenderItem().getItemModelMesher().getModelManager();
        for (Item item : new Item[] {Item.getItemFromBlock(BREEDER), TIME_UPGRADE}) {
            require(models.getModel(new ModelResourceLocation(item.getRegistryName(), "inventory")) != models.getMissingModel(), "Missing breeder item model");
        }
        for (IBlockState state : BREEDER.getBlockState().getValidStates()) require(client.getBlockRendererDispatcher().getModelForState(state)
                != models.getMissingModel(), "Missing breeder block model: " + state);
    }

    void tick(WorldServer world, EntityPlayerMP player, boolean available) {
        if (!available || complete) return;
        if (!opened) {
            ItemStack previous = player.getHeldItemMainhand();
            player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
            player.interactionManager.processRightClickBlock(player, world, ItemStack.EMPTY, EnumHand.MAIN_HAND, pos.up(), EnumFacing.UP, .5F, .5F, .5F);
            player.setHeldItem(EnumHand.MAIN_HAND, previous);
            require(player.openContainer instanceof ContainerBreeder && ((ContainerBreeder) player.openContainer).tile() == tile(world), "Breeder menu failed to open");
            opened = true;
        } else if (clientProgress) {
            player.closeScreen();
            complete = true;
            FMLLog.log.info("[coal smoke] Verified breeder client slot inventory and live 480-tick progress bar");
        }
    }

    void clientTick(Minecraft mc) {
        if (!(mc.currentScreen instanceof GuiBreeder) || !(mc.player.openContainer instanceof ContainerBreeder)) return;
        ContainerBreeder menu = (ContainerBreeder) mc.player.openContainer;
        if (menu.end(0) != 480 || menu.elapsed(0) <= 0 || !ItemBeeJar.hasCapturedBee(menu.getSlot(1).getStack())) return;
        if (initialElapsed >= 0 && initialElapsed != menu.elapsed(0) && menu.end(1) == 0) clientProgress = true;
        initialElapsed = menu.elapsed(0);
    }

    boolean isComplete() { return complete; }
}
