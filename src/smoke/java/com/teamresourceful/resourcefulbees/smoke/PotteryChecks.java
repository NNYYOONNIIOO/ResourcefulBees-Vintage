package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.registry.PotteryContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.common.block.BlockDecoratedPot;
import xy177.farmersfuturedelight.common.registry.FFDItems;
import xy177.farmersfuturedelight.common.registry.RecipeDecoratedPot;
import xy177.farmersfuturedelight.common.tile.TileEntityDecoratedPot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class PotteryChecks {
    private static final Path RECEIPT = Paths.get("pottery-position.txt");
    private PotteryChecks() {}

    static void models(Minecraft client) {
        RenderItem renderer = client.getRenderItem();
        ModelManager models = renderer.getItemModelMesher().getModelManager();
        for (Item item : new Item[]{PotteryContent.BEE, PotteryContent.HONEYCOMB, nativeSherd()}) {
            ModelResourceLocation key = new ModelResourceLocation(item.getRegistryName(), "inventory");
            // Resolve through the stack render path, not just the existence of a baked model at key.
            IBakedModel actual = renderer.getItemModelWithOverrides(new ItemStack(item), null, null);
            Set<String> sprites = actual.getQuads(null, null, 0L).stream().map(BakedQuad::getSprite)
                    .map(sprite -> sprite.getIconName()).collect(Collectors.toSet());
            require(actual != models.getMissingModel() && actual == models.getModel(key),
                    "The renderer did not select " + key + "; quad sprites: " + sprites);
            if (item == PotteryContent.BEE || item == PotteryContent.HONEYCOMB) {
                require(sprites.size() == 1 && sprites.contains("resourcefulbees:item/" + item.getRegistryName().getResourcePath()),
                        "Wrong rendered sprites for " + key + ": " + sprites);
            } else {
                require(!sprites.isEmpty() && sprites.stream().allMatch(name -> name.startsWith("farmers_future_delight:")),
                        "Wrong rendered sprites for the native FFD sherd: " + sprites);
            }
            FMLLog.log.info("[pottery smoke] PASS: stack renderer selected {} with quad sprites {}", key, sprites);
        }
    }

    static void world(WorldServer world, EntityPlayerMP player, boolean read) throws IOException {
        Item[] sides = sides();
        if (read) {
            BlockPos pos = BlockPos.fromLong(Long.parseLong(new String(Files.readAllBytes(RECEIPT), StandardCharsets.UTF_8).trim()));
            world.getChunkFromBlockCoords(pos);
            TileEntity reopened = world.getTileEntity(pos);
            require(reopened instanceof TileEntityDecoratedPot, "The saved FFD decorated pot was not restored");
            verifySides(((TileEntityDecoratedPot) reopened).getDecorations(), sides, "reopened world");
            verifyDrops(world, pos, sides);
            FMLLog.log.info("[pottery smoke] PASS: reopened FFD pot at {} with all four faces and both drop forms", pos);
            return;
        }
        require(Files.notExists(RECEIPT), "Pottery needs a fresh write phase");
        InventoryCrafting grid = new InventoryCrafting(new Container() {
            @Override public boolean canInteractWith(EntityPlayer owner) { return true; }
        }, 3, 3);
        int[] slots = {1, 3, 5, 7};
        for (int i = 0; i < sides.length; i++) grid.setInventorySlotContents(slots[i], new ItemStack(sides[i]));
        IRecipe recipe = CraftingManager.findMatchingRecipe(grid, world);
        require(recipe instanceof RecipeDecoratedPot && RecipeDecoratedPot.ID.equals(recipe.getRegistryName()),
                "Mixed sherds were not accepted by the existing FFD decorated pot crafting recipe");
        ItemStack crafted = recipe.getCraftingResult(grid);
        require(crafted.getItem() == FFDItems.DECORATED_POT, "Mixed sherd recipe returned a replacement pot");
        verifySides(TileEntityDecoratedPot.decorationsFromStack(crafted), sides, "crafted stack");

        BlockPos pos = player.getPosition().west(10).up(2);
        require(world.isAirBlock(pos) && world.isAirBlock(pos.down()), "Pottery fixture needs a clear space");
        ItemStack previous = player.getHeldItemMainhand();
        boolean retainForReopen = false;
        try {
            world.setBlockState(pos.down(), Blocks.STONE.getDefaultState());
            player.setHeldItem(EnumHand.MAIN_HAND, crafted);
            require(player.interactionManager.processRightClickBlock(player, world, crafted, EnumHand.MAIN_HAND,
                    pos.down(), EnumFacing.UP, 0.5F, 1, 0.5F) == EnumActionResult.SUCCESS, "Pot placement failed");
            TileEntity tile = world.getTileEntity(pos);
            require(tile instanceof TileEntityDecoratedPot, "Pot placement did not use FFD's tile");
            verifySides(((TileEntityDecoratedPot) tile).getDecorations(), sides, "placed tile");
            TileEntity copy = TileEntity.create(world, tile.writeToNBT(new NBTTagCompound()));
            require(copy instanceof TileEntityDecoratedPot, "Could not round-trip FFD's pottery tile");
            verifySides(((TileEntityDecoratedPot) copy).getDecorations(), sides, "world NBT");
            verifyDrops(world, pos, sides);
            Files.write(RECEIPT, Long.toString(pos.toLong()).getBytes(StandardCharsets.UTF_8));
            retainForReopen = true;
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, previous);
            if (!retainForReopen) {
                world.setBlockToAir(pos);
                world.setBlockToAir(pos.down());
            }
        }
        FMLLog.log.info("[pottery smoke] PASS: FFD's unchanged native recipe, mixed sherds, tile NBT and both drop forms");
    }

    private static void verifyDrops(WorldServer world, BlockPos pos, Item[] sides) {
        NonNullList<ItemStack> whole = NonNullList.create(), cracked = NonNullList.create();
        IBlockState state = world.getBlockState(pos);
        BlockDecoratedPot pot = (BlockDecoratedPot) state.getBlock();
        pot.getDrops(whole, world, pos, state, 0);
        require(whole.size() == 1 && whole.get(0).getItem() == FFDItems.DECORATED_POT, "Uncracked pot did not drop as an item");
        verifySides(TileEntityDecoratedPot.decorationsFromStack(whole.get(0)), sides, "intact drop");
        pot.getDrops(cracked, world, pos, state.withProperty(BlockDecoratedPot.CRACKED, true), 0);
        verifySides(cracked, sides, "shattered drops");
    }

    private static Item nativeSherd() {
        return Arrays.stream(FFDItems.POTTERY_SHERDS)
                .filter(FFDItems::isItemRegistered)
                .filter(item -> "farmers_future_delight".equals(item.getRegistryName().getResourceDomain()))
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing native FFD sherd"));
    }

    private static Item[] sides() {
        require(FFDItems.isPotterySherd(PotteryContent.BEE) && FFDItems.isPotterySherd(PotteryContent.HONEYCOMB),
                "FFD did not extend the native sherd list");
        return new Item[]{PotteryContent.BEE, nativeSherd(), Items.BRICK, PotteryContent.HONEYCOMB};
    }

    private static void verifySides(List<ItemStack> actual, Item[] sides, String stage) {
        require(actual.size() == sides.length, "Wrong sherd count in " + stage);
        for (int i = 0; i < sides.length; i++) {
            require(actual.get(i).getItem() == sides[i] && actual.get(i).getCount() == 1,
                    "Wrong sherd at side " + i + " in " + stage);
        }
    }
}
