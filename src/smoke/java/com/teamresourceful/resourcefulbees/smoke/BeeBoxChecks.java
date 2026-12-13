package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.beebox.BeeBoxOccupants;
import com.teamresourceful.resourcefulbees.beebox.BlockBeeBox;
import com.teamresourceful.resourcefulbees.beebox.TileBeeBox;
import com.teamresourceful.resourcefulbees.registry.BeeBoxContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.nbt.CompressedStreamTools;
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
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class BeeBoxChecks {
    private static final ResourceLocation COAL = PortContent.id("coal_bee");
    private static final ResourceLocation NATIVE = new ResourceLocation("farmers_future_delight", "bee");
    private final BlockPos pos;
    private final BlockPos flower;
    private final List<UUID> ids = new ArrayList<>();
    private final ItemStack saved;
    private final long inserted;
    private boolean complete;

    BeeBoxChecks(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        this.pos = pos;
        flower = pos.east(2);
        world.setBlockState(pos.down(), Blocks.STONE.getDefaultState());
        world.setBlockState(flower, Blocks.COAL_BLOCK.getDefaultState());
        checkRecipe(world);
        GameType oldMode = player.interactionManager.getGameType();
        ItemStack oldHeld = player.getHeldItemMainhand();
        player.setGameType(GameType.SURVIVAL);
        try {
            ItemStack temp = new ItemStack(BeeBoxContent.TEMPORARY);
            ItemStack box = new ItemStack(BeeBoxContent.REUSABLE);
            require(temp.getMaxStackSize() == 1 && box.getMaxStackSize() == 1, "Bee boxes must not stack");
            player.setHeldItem(EnumHand.MAIN_HAND, temp);
            EntityBee first = spawn(world, COAL);
            require(player.interactOn(first, EnumHand.MAIN_HAND) != EnumActionResult.SUCCESS && !first.isDead,
                    "Temporary box captured a bee");
            player.setHeldItem(EnumHand.MAIN_HAND, box);
            for (int i = 0; i < BeeBoxOccupants.CAPACITY; i++) {
                EntityBee bee = i == 0 ? first : spawn(world, i % 2 == 0 ? COAL : NATIVE);
                if (i == 0) {
                    bee.setGrowingAge(-2400);
                    bee.setFlowerPos(flower);
                    bee.setHivePos(pos.west(2));
                    bee.setHasNectar(true);
                    bee.setCustomNameTag("First bee in box");
                } else if (i == 1) bee.setGrowingAge(1200);
                ids.add(bee.getUniqueID());
                require(player.interactOn(bee, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS && bee.isDead
                        && BeeBoxOccupants.read(box).tagCount() == i + 1, "Box failed capture " + i);
            }
            EntityBee extra = spawn(world, COAL);
            require(player.interactOn(extra, EnumHand.MAIN_HAND) != EnumActionResult.SUCCESS && !extra.isDead
                    && BeeBoxOccupants.read(box).tagCount() == 10, "An eleventh bee entered a full box");
            extra.setDead();
            saved = new ItemStack(box.writeToNBT(new NBTTagCompound()));
            inserted = world.getTotalWorldTime();
            place(world, player, box, BeeBoxContent.REUSABLE, 10);
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, oldHeld);
            player.setGameType(oldMode);
        }
    }

    void tick(WorldServer world, EntityPlayerMP player) throws IOException {
        long elapsed = world.getTotalWorldTime() - inserted;
        if (complete || elapsed < 40) return;
        GameType oldMode = player.interactionManager.getGameType();
        ItemStack oldHeld = player.getHeldItemMainhand();
        boolean oldSneak = player.isSneaking();
        boolean oldDrops = world.getGameRules().getBoolean("doTileDrops");
        try {
            player.setGameType(GameType.SURVIVAL);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            CompressedStreamTools.writeCompressed(world.getTileEntity(pos).writeToNBT(new NBTTagCompound()), bytes);
            world.removeTileEntity(pos);
            TileEntity restored = TileEntity.create(world, CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray())));
            require(restored instanceof TileBeeBox && ((TileBeeBox) restored).beeCount() == 10, "Tile save lost Bee Box occupants");
            world.setTileEntity(pos, restored);
            ItemStack kept = harvest(world, player, true, BeeBoxContent.REUSABLE, 10);
            checkNotReleased(world);

            player.setGameType(GameType.CREATIVE);
            EntityBee picked = spawn(world, NATIVE);
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(BeeBoxContent.REUSABLE));
            require(player.interactOn(picked, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS && picked.isDead
                    && BeeBoxOccupants.read(player.getHeldItemMainhand()).tagCount() == 1,
                    "Creative capture discarded the occupied box copy");
            place(world, player, kept.copy(), BeeBoxContent.REUSABLE, 10);
            ItemStack creative = harvest(world, player, false, BeeBoxContent.REUSABLE, 10);
            require(BeeBoxOccupants.read(kept).equals(BeeBoxOccupants.read(creative)), "Creative break changed occupant data");
            checkNotReleased(world);
            world.getGameRules().setOrCreateGameRule("doTileDrops", "false");
            place(world, player, kept.copy(), BeeBoxContent.REUSABLE, 10);
            harvest(world, player, false, null, 0);
            checkNotReleased(world);
            world.getGameRules().setOrCreateGameRule("doTileDrops", "true");
            place(world, player, new ItemStack(BeeBoxContent.TEMPORARY), BeeBoxContent.TEMPORARY, 0);
            harvest(world, player, true, null, 0);

            player.setGameType(GameType.SURVIVAL);
            ItemStack temporary = new ItemStack(BeeBoxContent.TEMPORARY);
            temporary.setTagCompound(kept.getTagCompound().copy());
            place(world, player, temporary, BeeBoxContent.TEMPORARY, 10);
            ItemStack temporaryKept = harvest(world, player, true, BeeBoxContent.TEMPORARY, 10);
            checkNotReleased(world);

            place(world, player, kept, BeeBoxContent.REUSABLE, 10);
            harvest(world, player, false, BeeBoxContent.REUSABLE, 0);
            List<EntityBee> released = new ArrayList<>();
            for (int i = 0; i < ids.size(); i++) {
                Entity entity = world.getEntityFromUuid(ids.get(i));
                ResourceLocation expected = i % 2 == 0 ? COAL : NATIVE;
                require(entity instanceof EntityBee && expected.equals(EntityList.getKey(entity)), "Released bee has wrong UUID or species " + i);
                EntityBee bee = (EntityBee) entity;
                require(!bee.isDead && bee.hasNoGravity() && bee.posX == pos.getX() + 0.5D
                        && bee.posY == pos.getY() + 0.5D && bee.posZ == pos.getZ() + 0.5D,
                        "Bee was not released in the broken box's center");
                if (i == 0) {
                    require(bee.getGrowingAge() == -2400 + elapsed && bee.getCustomNameTag().equals("First bee in box")
                            && bee.hasNectar() && flower.equals(bee.getFlowerPos()) && bee.getHivePos() == null,
                            "Box lost baby age, name, flower or nectar, or kept the old hive");
                } else if (i == 1) require(bee.getGrowingAge() == 1200 - elapsed, "Adult breeding cooldown did not elapse");
                // Keep the original UUIDs loaded, but let the player place another full block at the test position.
                bee.setPositionAndUpdate(pos.getX() + 0.5D, pos.getY() + 3.5D, pos.getZ() + 0.5D);
                released.add(bee);
            }

            place(world, player, saved.copy(), BeeBoxContent.REUSABLE, 10);
            harvest(world, player, false, BeeBoxContent.REUSABLE, 0);
            require(world.getEntitiesWithinAABB(EntityBee.class, new AxisAlignedBB(pos).grow(1), bee -> !bee.isDead).isEmpty()
                    && released.stream().allMatch(bee -> world.getEntityFromUuid(bee.getUniqueID()) == bee && !bee.isDead),
                    "Replaying the same NBT duplicated or replaced a live bee");
            place(world, player, temporaryKept, BeeBoxContent.TEMPORARY, 10);
            harvest(world, player, false, null, 0);
            place(world, player, new ItemStack(BeeBoxContent.TEMPORARY), BeeBoxContent.TEMPORARY, 0);
            EntityBee lost = (EntityBee) EntityList.createEntityByIDFromName(COAL, world);
            require(lost != null && ((TileBeeBox) world.getTileEntity(pos)).storeBee(lost), "Could not seed the lost box fixture");
            harvest(world, player, false, null, 0);
            Entity found = world.getEntityFromUuid(lost.getUniqueID());
            require(found instanceof EntityBee, "Ordinary survival harvest did not release the lost bee");
            found.setDead();
            for (EntityBee bee : released) bee.setDead();
        } finally {
            player.setGameType(oldMode);
            player.setHeldItem(EnumHand.MAIN_HAND, oldHeld);
            player.setSneaking(oldSneak);
            world.getGameRules().setOrCreateGameRule("doTileDrops", Boolean.toString(oldDrops));
        }
        complete = true;
        FMLLog.log.info("[coal smoke] Verified reusable and temporary Bee Boxes: recipe, both bee families, capacity, saved occupants, survival/creative harvest and UUID replay");
    }

    boolean isComplete() { return complete; }

    private void checkNotReleased(WorldServer world) {
        for (UUID id : ids) require(world.getEntityFromUuid(id) == null, "Keeping the box also released " + id);
    }

    private void place(WorldServer world, EntityPlayerMP player, ItemStack stack, BlockBeeBox block, int count) {
        player.setSneaking(false);
        player.setHeldItem(EnumHand.MAIN_HAND, stack);
        require(player.interactionManager.processRightClickBlock(player, world, stack, EnumHand.MAIN_HAND, pos.down(),
                EnumFacing.UP, 0.5F, 1F, 0.5F) == EnumActionResult.SUCCESS, "Could not place " + block.getRegistryName());
        TileEntity tile = world.getTileEntity(pos);
        require(world.getBlockState(pos).getBlock() == block && tile instanceof TileBeeBox && ((TileBeeBox) tile).beeCount() == count,
                "Placed Bee Box did not inherit " + count + " occupants");
    }

    private ItemStack harvest(WorldServer world, EntityPlayerMP player, boolean sneak, Block dropBlock, int count) {
        player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
        player.setSneaking(sneak);
        require(player.interactionManager.tryHarvestBlock(pos) && world.isAirBlock(pos), "Could not harvest Bee Box");
        List<EntityItem> drops = world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(pos).grow(1), item -> !item.isDead);
        if (dropBlock == null) {
            require(drops.isEmpty(), "Expected no dropped Bee Box");
            return ItemStack.EMPTY;
        }
        require(drops.size() == 1, "Harvest dropped " + drops.size() + " Bee Boxes instead of one");
        EntityItem drop = drops.get(0);
        ItemStack stack = drop.getItem().copy();
        drop.setDead();
        require(stack.getCount() == 1 && stack.getItem() == Item.getItemFromBlock(dropBlock)
                && BeeBoxOccupants.read(stack).tagCount() == count, "Wrong Bee Box harvest data");
        return stack;
    }

    private EntityBee spawn(WorldServer world, ResourceLocation id) {
        Entity entity = EntityList.createEntityByIDFromName(id, world);
        require(entity instanceof EntityBee, "No entity for " + id);
        entity.setPosition(pos.getX() + 0.5D, pos.getY() + 1.5D, pos.getZ() + 0.5D);
        require(world.spawnEntity(entity), "Could not spawn " + id);
        return (EntityBee) entity;
    }

    private static void checkRecipe(WorldServer world) {
        IRecipe recipe = ForgeRegistries.RECIPES.getValue(PortContent.id("bee_box"));
        require(recipe != null && ForgeRegistries.RECIPES.getValue(PortContent.id("bee_box_temp")) == null,
                "Wrong Bee Box recipes");
        InventoryCrafting grid = new InventoryCrafting(new Container() {
            @Override public boolean canInteractWith(EntityPlayer player) { return true; }
        }, 3, 3);
        for (int i = 0; i < 9; i++) grid.setInventorySlotContents(i, new ItemStack(Blocks.PLANKS, 1, i % 2));
        grid.setInventorySlotContents(2, FFDItems.effectiveStack(FFDItems.WARPED_PLANKS));
        grid.setInventorySlotContents(3, new ItemStack(WaxContent.wax()));
        grid.setInventorySlotContents(4, new ItemStack(Items.IRON_INGOT));
        grid.setInventorySlotContents(5, new ItemStack(WaxContent.wax()));
        require(recipe.matches(grid, world) && recipe.getCraftingResult(grid).getItem() == Item.getItemFromBlock(BeeBoxContent.REUSABLE),
                "Bee Box recipe did not accept mixed vanilla and FFD planks with wax");
        grid.setInventorySlotContents(5, FFDItems.effectiveStack(FFDItems.HONEYCOMB));
        require(!recipe.matches(grid, world), "Base honeycomb was treated as wax in the Bee Box recipe");
    }

    static void models(Minecraft client) {
        ModelManager models = client.getRenderItem().getItemModelMesher().getModelManager();
        for (Block block : new Block[]{BeeBoxContent.REUSABLE, BeeBoxContent.TEMPORARY}) {
            ItemStack stack = new ItemStack(block);
            require(models.getModel(new ModelResourceLocation(block.getRegistryName(), "inventory")) != models.getMissingModel(),
                    "Missing inventory model for " + block.getRegistryName());
            require(client.getBlockRendererDispatcher().getModelForState(block.getDefaultState()) != models.getMissingModel(),
                    "Missing world model for " + block.getDefaultState());
            require(block.getCreativeTabToDisplayOn() != null, "Missing creative tab for " + block.getRegistryName());
            require(!stack.getDisplayName().endsWith(".name"), "Missing Bee Box name: " + stack.getDisplayName());
            List<String> tooltip = new ArrayList<>();
            stack.getItem().addInformation(stack, null, tooltip, ITooltipFlag.TooltipFlags.NORMAL);
            require(tooltip.size() == (block == BeeBoxContent.REUSABLE ? 2 : 0), "Wrong empty box tooltip");
        }
    }
}
