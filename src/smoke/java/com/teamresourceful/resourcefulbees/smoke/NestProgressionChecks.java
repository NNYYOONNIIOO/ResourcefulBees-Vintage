package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.entity.EntityCoalBee;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.item.ItemHiveUpgrade;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class NestProgressionChecks {
    private NestProgressionChecks() {}

    static void verify(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        GameType gameType = player.interactionManager.getGameType();
        ItemStack held = player.getHeldItemMainhand();
        player.setGameType(GameType.SURVIVAL);
        try {
            checkCrafting(world);
            checkWaxing(world, player, pos);
            checkUpgrade(world, player, pos.up());
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, held);
            player.setGameType(gameType);
        }
        FMLLog.log.info("[coal smoke] Verified 17 tier-one recipes, wax recipes/fuel/use and in-place upgrades with stored bees/combs");
    }

    private static void checkCrafting(WorldServer world) {
        ItemStack hive = FFDItems.effectiveStack(FFDItems.BEEHIVE);
        ItemStack plank = block("waxed_planks");
        for (NestMaterial material : NestMaterial.values()) {
            BlockResourcefulNest nest = PortContent.nest(material, HiveTier.ONE);
            IRecipe recipe = recipe(nest.getRegistryName().getResourcePath());
            ItemStack wood = material(material);
            InventoryCrafting input = grid(plank, wood, plank, wood, hive, wood, plank, wood, plank);
            require(recipe.matches(input, world), "Correct nest materials do not match " + nest.getRegistryName());
            compare(recipe.getCraftingResult(input), new ItemStack(nest), nest.getRegistryName().toString());
            input.setInventorySlotContents(1, new ItemStack(Blocks.COBBLESTONE));
            require(!recipe.matches(input, world), "Nest recipe accepts wrong material " + nest.getRegistryName());
        }
        ItemStack wax = new ItemStack(WaxContent.wax());
        ItemStack waxBlock = block("wax_block");
        ItemStack oak = new ItemStack(Blocks.PLANKS);
        ItemStack warped = FFDItems.effectiveStack(FFDItems.WARPED_PLANKS);
        ItemStack comb = FFDItems.effectiveStack(FFDItems.HONEYCOMB);
        craft(world, "wax_block", waxBlock, wax, wax, wax, wax, wax, wax, wax, wax, wax);
        craft(world, "wax", new ItemStack(WaxContent.wax(), 9), waxBlock);
        craft(world, "waxed_planks", new ItemStack(plank.getItem(), 4), wax, oak, wax, warped, wax, oak, wax, oak, wax);
        craft(world, "trimmed_waxed_planks", new ItemStack(block("trimmed_waxed_planks").getItem(), 4), plank, plank, plank, plank);
        ItemStack redstone = new ItemStack(Blocks.REDSTONE_BLOCK);
        craft(world, "waxed_machine_block", new ItemStack(block("waxed_machine_block").getItem(), 2),
                redstone, comb, redstone, comb, plank, comb, redstone, comb, redstone);
        craft(world, "t2_nest_upgrade", new ItemStack(PortContent.upgradeFor(HiveTier.TWO)),
                oak, oak, oak, oak, new ItemStack(Blocks.GRASS), oak, oak, oak, oak);
        craft(world, "t3_nest_upgrade", new ItemStack(PortContent.upgradeFor(HiveTier.THREE)),
                oak, wax, oak, wax, new ItemStack(PortContent.coalComb()), wax, oak, wax, oak);
        craft(world, "t4_nest_upgrade", new ItemStack(PortContent.upgradeFor(HiveTier.FOUR)),
                oak, waxBlock, oak, waxBlock, FFDItems.effectiveStack(FFDItems.HONEYCOMB_BLOCK), waxBlock, oak, waxBlock, oak);
        require(!recipe("t3_nest_upgrade").matches(grid(oak, comb, oak, comb, comb, comb, oak, comb, oak), world),
                "FFD honeycomb is not equivalent to #c:wax");
        require(TileEntityFurnace.getItemBurnTime(wax) == 400 && TileEntityFurnace.getItemBurnTime(waxBlock) == 4000,
                "Incorrect wax fuel values");
    }

    private static void checkWaxing(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        world.setBlockState(pos, Blocks.PLANKS.getDefaultState());
        ItemStack wax = new ItemStack(WaxContent.wax(), 2);
        player.setHeldItem(EnumHand.MAIN_HAND, wax);
        require(use(world, player, pos) == EnumActionResult.SUCCESS && wax.getCount() == 1
                && world.getBlockState(pos).getBlock() == WaxContent.block("waxed_planks"), "Oak wax application failed");
        ItemStack comb = FFDItems.effectiveStack(FFDItems.HONEYCOMB);
        player.setHeldItem(EnumHand.MAIN_HAND, comb);
        require(use(world, player, pos) == EnumActionResult.SUCCESS && comb.isEmpty()
                && world.getBlockState(pos).getBlock() == WaxContent.block("trimmed_waxed_planks"), "Ordinary honeycomb could not trim waxed planks");
        player.setHeldItem(EnumHand.MAIN_HAND, wax);
        require(use(world, player, pos) == EnumActionResult.SUCCESS && wax.isEmpty()
                && world.getBlockState(pos).getBlock() == WaxContent.block("waxed_machine_block"), "Machine block wax application failed");
    }

    private static void checkUpgrade(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        EnumFacing orientation = EnumFacing.WEST;
        NestMaterial material = NestMaterial.WARPED_NYLIUM;
        world.setBlockState(pos, PortContent.nest(material, HiveTier.ONE).getDefaultState().withProperty(BlockResourcefulNest.FACING, orientation));
        TileResourcefulNest before = (TileResourcefulNest) world.getTileEntity(pos);
        EntityCoalBee bee = (EntityCoalBee) EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
        bee.setCustomNameTag("Upgrade Fixture");
        bee.setHasNectar(true);
        require(before.tryEnter(bee), "Could not create an occupied hive for the upgrade fixture");
        NBTTagCompound snapshot = before.writeToNBT(new NBTTagCompound());
        NBTTagList bees = snapshot.getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        bees.getCompoundTagAt(0).setInteger("TicksInHive", 241);
        NBTTagList output = snapshot.getTagList("Honeycombs", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < 4; i++) output.appendTag(new ItemStack(PortContent.coalComb()).writeToNBT(new NBTTagCompound()));
        before.readFromNBT(snapshot);
        require(before.honeyLevel() == 5, "Full tier-one comparison fixture failed");
        ItemStack invalid = new ItemStack(PortContent.upgradeFor(HiveTier.FOUR));
        player.setHeldItem(EnumHand.MAIN_HAND, invalid);
        require(use(world, player, pos) == EnumActionResult.PASS && invalid.getCount() == 1 && world.getTileEntity(pos) == before,
                "A nest accepted a skipped-tier upgrade");
        boolean original = PortConfig.consumeHiveUpgrade;
        try {
            for (HiveTier tier : new HiveTier[] {HiveTier.TWO, HiveTier.THREE, HiveTier.FOUR}) {
                PortConfig.consumeHiveUpgrade = tier != HiveTier.THREE;
                ItemHiveUpgrade item = PortContent.upgradeFor(tier);
                ItemStack stack = new ItemStack(item, 2);
                player.setHeldItem(EnumHand.MAIN_HAND, stack);
                require(use(world, player, pos) == EnumActionResult.SUCCESS && stack.getCount() == (PortConfig.consumeHiveUpgrade ? 1 : 2),
                        "Upgrade or consumption failed at tier " + tier.number());
                IBlockState state = world.getBlockState(pos);
                require(state.getBlock() == PortContent.nest(material, tier) && state.getValue(BlockResourcefulNest.FACING) == orientation,
                        "Upgrade lost hive material, tier or facing");
                TileResourcefulNest tile = (TileResourcefulNest) world.getTileEntity(pos);
                NBTTagCompound after = tile.writeToNBT(new NBTTagCompound());
                require(after.getTag("Bees").equals(bees) && after.getTag("Honeycombs").equals(output),
                        "Upgrade lost occupant identity, timers or comb contents");
                require(tile.honeyLevel() == 20 / tier.maxCombs(), "Upgrade failed to recalculate fullness");
            }
        } finally {
            PortConfig.consumeHiveUpgrade = original;
        }
    }

    private static EnumActionResult use(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        return player.interactionManager.processRightClickBlock(player, world, player.getHeldItemMainhand(),
                EnumHand.MAIN_HAND, pos, EnumFacing.UP, 0.5F, 1.0F, 0.5F);
    }

    private static ItemStack block(String name) { return new ItemStack(WaxContent.block(name)); }

    private static ItemStack material(NestMaterial material) {
        switch (material) {
            case ACACIA: return new ItemStack(Blocks.PLANKS, 1, 4);
            case BIRCH: return new ItemStack(Blocks.PLANKS, 1, 2);
            case BROWN_MUSHROOM: return new ItemStack(Blocks.BROWN_MUSHROOM_BLOCK);
            case CHORUS: return new ItemStack(Blocks.PURPUR_BLOCK);
            case CRIMSON: return FFDItems.effectiveStack(FFDItems.CRIMSON_PLANKS);
            case CRIMSON_NYLIUM: return FFDItems.effectiveStack(FFDItems.CRIMSON_NYLIUM);
            case DARK_OAK: return new ItemStack(Blocks.PLANKS, 1, 5);
            case GRASS: return new ItemStack(Blocks.GRASS);
            case JUNGLE: return new ItemStack(Blocks.PLANKS, 1, 3);
            case NETHERRACK: return new ItemStack(Blocks.NETHERRACK);
            case OAK: return new ItemStack(Blocks.PLANKS, 1, 0);
            case PRISMARINE: return new ItemStack(Blocks.PRISMARINE, 1, 0);
            case RED_MUSHROOM: return new ItemStack(Blocks.RED_MUSHROOM_BLOCK);
            case SPRUCE: return new ItemStack(Blocks.PLANKS, 1, 1);
            case WARPED: return FFDItems.effectiveStack(FFDItems.WARPED_PLANKS);
            case WARPED_NYLIUM: return FFDItems.effectiveStack(FFDItems.WARPED_NYLIUM);
            case WITHER: return new ItemStack(Items.SKULL, 1, 1);
            default: throw new IllegalArgumentException("Unknown " + material);
        }
    }

    private static IRecipe recipe(String path) {
        IRecipe recipe = ForgeRegistries.RECIPES.getValue(PortContent.id(path));
        require(recipe != null, "Missing resourcefulbees:" + path + " recipe");
        return recipe;
    }

    static void craft(WorldServer world, String path, ItemStack expected, ItemStack... ingredients) {
        InventoryCrafting input = grid(ingredients);
        IRecipe recipe = recipe(path);
        require(recipe.matches(input, world), "Crafting grid did not match " + path);
        compare(recipe.getCraftingResult(input), expected, path);
    }

    private static void compare(ItemStack actual, ItemStack expected, String recipe) {
        require(ItemStack.areItemStacksEqual(actual, expected), "Incorrect result for " + recipe + ": " + actual);
    }

    private static InventoryCrafting grid(ItemStack... ingredients) {
        InventoryCrafting input = new InventoryCrafting(new Container() {
            @Override
            public boolean canInteractWith(EntityPlayer player) { return true; }
        }, 3, 3);
        for (int i = 0; i < ingredients.length; i++) input.setInventorySlotContents(i, ingredients[i].copy());
        return input;
    }
}
