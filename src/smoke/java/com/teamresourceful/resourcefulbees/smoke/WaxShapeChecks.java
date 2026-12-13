package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockSlab;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class WaxShapeChecks {
    private WaxShapeChecks() {}

    static void models(Minecraft client) {
        BlockRendererDispatcher renderer = client.getBlockRendererDispatcher();
        for (String id : new String[] {"waxed_stairs", "waxed_slab", "double_waxed_slab"}) {
            for (IBlockState state : WaxContent.block(id).getBlockState().getValidStates()) {
                require(renderer.getModelForState(state) != renderer.getBlockModelShapes().getModelManager().getMissingModel(),
                        "Missing waxed shape model " + state);
            }
        }
    }

    static void verify(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        Block stairs = WaxContent.block("waxed_stairs");
        Block slab = WaxContent.block("waxed_slab");
        Block doubled = WaxContent.block("double_waxed_slab");
        ItemStack plank = new ItemStack(WaxContent.block("waxed_planks"));
        ItemStack empty = ItemStack.EMPTY;
        NestProgressionChecks.craft(world, "waxed_stairs", new ItemStack(stairs, 4),
                plank, empty, empty, plank, plank, empty, plank, plank, plank);
        NestProgressionChecks.craft(world, "waxed_slab", new ItemStack(slab, 6), plank, plank, plank);
        for (String id : new String[] {"waxed_planks", "trimmed_waxed_planks", "waxed_machine_block", "waxed_stairs", "waxed_slab"}) {
            require(TileEntityFurnace.getItemBurnTime(new ItemStack(WaxContent.block(id))) == 0, "Unexpected waxed wood fuel: " + id);
        }
        IBlockState south = stairs.getDefaultState().withProperty(BlockStairs.FACING, EnumFacing.SOUTH);
        world.setBlockState(pos, south);
        world.setBlockState(pos.south(), south.withProperty(BlockStairs.FACING, EnumFacing.EAST));
        require(stairs.getActualState(south, world, pos).getValue(BlockStairs.SHAPE) == BlockStairs.EnumShape.OUTER_LEFT,
                "Waxed stair did not form an outer corner");
        world.setBlockToAir(pos.south());
        world.setBlockState(pos.north(), south.withProperty(BlockStairs.FACING, EnumFacing.WEST));
        require(stairs.getActualState(south, world, pos).getValue(BlockStairs.SHAPE) == BlockStairs.EnumShape.INNER_RIGHT,
                "Waxed stair did not form an inner corner");
        world.setBlockToAir(pos.north());
        world.setBlockToAir(pos);

        GameType gameType = player.interactionManager.getGameType();
        ItemStack held = player.getHeldItemMainhand();
        player.setGameType(GameType.SURVIVAL);
        try {
            world.setBlockState(pos.down(), Blocks.STONE.getDefaultState());
            world.setBlockState(pos.east(), Blocks.STONE.getDefaultState());
            ItemStack slabs = new ItemStack(slab, 4);
            player.setHeldItem(EnumHand.MAIN_HAND, slabs);
            require(place(world, player, pos.east(), EnumFacing.WEST, .75F) == EnumActionResult.SUCCESS
                            && world.getBlockState(pos).getValue(BlockSlab.HALF) == BlockSlab.EnumBlockHalf.TOP,
                    "Could not place an upper waxed slab");
            require(slab.getStateFromMeta(slab.getMetaFromState(world.getBlockState(pos))).getValue(BlockSlab.HALF)
                    == BlockSlab.EnumBlockHalf.TOP, "Upper slab lost its half in metadata");
            world.setBlockToAir(pos);
            require(place(world, player, pos.down(), EnumFacing.UP, 1F) == EnumActionResult.SUCCESS
                            && world.getBlockState(pos).getValue(BlockSlab.HALF) == BlockSlab.EnumBlockHalf.BOTTOM,
                    "Could not place a bottom waxed slab");
            require(place(world, player, pos, EnumFacing.UP, .5F) == EnumActionResult.SUCCESS
                            && world.getBlockState(pos).getBlock() == doubled && slabs.getCount() == 1,
                    "Slab did not combine or consumed the wrong amount");
            NonNullList<ItemStack> drops = NonNullList.create();
            doubled.getDrops(drops, world, pos, world.getBlockState(pos), 0);
            require(drops.stream().allMatch(drop -> drop.getItem() == slabs.getItem() && drop.getMetadata() == 0)
                    && drops.stream().mapToInt(ItemStack::getCount).sum() == 2, "Double slab did not drop two half slabs");

            world.setBlockState(pos, Blocks.WATER.getDefaultState());
            require(place(world, player, pos.down(), EnumFacing.UP, 1F) == EnumActionResult.SUCCESS
                            && world.getBlockState(pos).getBlock() == slab && WaterloggedBlockApi.isWaterlogged(world, pos),
                    "FFD did not preserve water when a half slab was placed into its source");
            require(Block.getStateById(Block.getStateId(world.getBlockState(pos))) == world.getBlockState(pos),
                    "Wet slab did not survive the legacy state-ID round trip");
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, held);
            player.setGameType(gameType);
            world.setBlockToAir(pos);
            world.setBlockToAir(pos.down());
            world.setBlockToAir(pos.east());
        }
        FMLLog.log.info("[coal smoke] Verified waxed stair and slab recipes, corners, slab stacking/drops, cooking fuel and FFD waterlogging");
    }

    private static EnumActionResult place(WorldServer world, EntityPlayerMP player, BlockPos clicked, EnumFacing side, float height) {
        return player.getHeldItemMainhand().onItemUse(player, world, clicked, EnumHand.MAIN_HAND, side, .5F, height, .5F);
    }
}
