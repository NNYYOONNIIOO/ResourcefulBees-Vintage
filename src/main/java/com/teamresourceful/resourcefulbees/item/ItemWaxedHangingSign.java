package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.hive.BlockWaxedHangingSign;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.block.BlockStandingSign;
import net.minecraft.block.SoundType;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.core.FFDGameplayHooks;

import javax.annotation.Nullable;
import java.util.Arrays;

/** One BlockItem for two differently supported blocks; no separate wall item. */
public final class ItemWaxedHangingSign extends ItemBlock {
    private final BlockWaxedHangingSign.Ceiling ceiling;
    private final BlockWaxedHangingSign.Wall wall;

    public ItemWaxedHangingSign(BlockWaxedHangingSign.Ceiling ceiling, BlockWaxedHangingSign.Wall wall) {
        super(ceiling); // 26.3 uses the default 64, unlike the FFD sign item's 16.
        this.ceiling = ceiling;
        this.wall = wall;
    }

    @Nullable
    IBlockState placementState(IBlockAccess world, BlockPos target, EnumFacing face, boolean replaceClicked,
                               float yaw, float pitch, boolean sneaking) {
        // BlockPlaceContext prioritizes the clicked support when placing into its neighbor.
        // Otherwise try the real look directions in nearest-first order. DOWN is never a support direction.
        EnumFacing[] directions = nearestDirections(yaw, pitch);
        if (!replaceClicked) {
            EnumFacing support = face.getOpposite();
            int index = Arrays.asList(directions).indexOf(support);
            System.arraycopy(directions, 0, directions, 1, index);
            directions[0] = support;
        }
        IBlockState lateral = null;
        for (EnumFacing direction : directions) {
            if (direction.getAxis().isHorizontal() && direction.getAxis() != face.getAxis()
                    && wall.hasLateralSupport(world, target, direction.getOpposite())) {
                lateral = wall.getDefaultState().withProperty(BlockWaxedHangingSign.Wall.FACING, direction.getOpposite());
                break;
            }
        }
        for (EnumFacing support : directions) {
            if (support.getAxis().isHorizontal() && lateral != null) return lateral;
            if (support == EnumFacing.UP && ceiling.hasSupport(world, target)) {
                EnumFacing forward = EnumFacing.fromAngle(yaw).getOpposite();
                boolean attached = ceiling.useCenterChain(world, target, forward, sneaking);
                int rotation = attached ? MathHelper.floor((yaw + 180F) / 22.5F + 0.5D) & 15
                        : forward.getHorizontalIndex() * 4;
                return ceiling.getDefaultState().withProperty(BlockStandingSign.ROTATION, rotation)
                        .withProperty(BlockWaxedHangingSign.Ceiling.ATTACHED, attached);
            }
        }
        return null;
    }

    private static EnumFacing[] nearestDirections(float yaw, float pitch) {
        float y = -pitch * ((float) Math.PI / 180F);
        float a = -yaw * ((float) Math.PI / 180F);
        float x = MathHelper.sin(a), z = MathHelper.cos(a), vertical = MathHelper.sin(y);
        float horizontal = MathHelper.cos(y);
        // Modern ties favor Z over Y over X; only the nearest sign of each axis precedes its opposite.
        EnumFacing[] directions = {z > 0F ? EnumFacing.SOUTH : EnumFacing.NORTH,
                vertical > 0F ? EnumFacing.UP : EnumFacing.DOWN, x > 0F ? EnumFacing.EAST : EnumFacing.WEST};
        double[] scores = {Math.abs(z) * horizontal, Math.abs(vertical), Math.abs(x) * horizontal};
        for (int i = 1; i < directions.length; i++) {
            for (int j = i; j > 0 && scores[j] > scores[j - 1]; j--) {
                double score = scores[j]; scores[j] = scores[j - 1]; scores[j - 1] = score;
                EnumFacing direction = directions[j]; directions[j] = directions[j - 1]; directions[j - 1] = direction;
            }
        }
        return new EnumFacing[] {directions[0], directions[1], directions[2], directions[2].getOpposite(),
                directions[1].getOpposite(), directions[0].getOpposite()};
    }

    @Nullable
    private IBlockState stateForUse(World world, BlockPos clicked, BlockPos target, EnumFacing face,
                                    EntityPlayer player, ItemStack stack) {
        if (stack.isEmpty() || !player.canPlayerEdit(target, face, stack) || !world.isBlockModifiable(player, target)) return null;
        IBlockState state = placementState(world, target, face, clicked.equals(target), player.rotationYaw,
                player.rotationPitch, player.isSneaking());
        if (state == null || !world.mayPlace(state.getBlock(), target, true, face, player)) return null;
        // World.mayPlace checks the default orientation; check the chosen beam's collision instead.
        AxisAlignedBB box = state.getCollisionBoundingBox(world, target);
        return box == null || world.checkNoEntityCollision(box.offset(target)) ? state : null;
    }

    private static BlockPos placementPos(World world, BlockPos clicked, EnumFacing face) {
        return world.getBlockState(clicked).getBlock().isReplaceable(world, clicked) ? clicked : clicked.offset(face);
    }

    @Override
    public boolean canPlaceBlockOnSide(World world, BlockPos clicked, EnumFacing face, EntityPlayer player, ItemStack stack) {
        return stateForUse(world, clicked, placementPos(world, clicked, face), face, player, stack) != null;
    }

    @Override
    public EnumActionResult onItemUse(EntityPlayer player, World world, BlockPos clicked, EnumHand hand,
                                      EnumFacing face, float hitX, float hitY, float hitZ) {
        BlockPos target = placementPos(world, clicked, face);
        ItemStack stack = player.getHeldItem(hand);
        IBlockState state = stateForUse(world, clicked, target, face, player, stack);
        if (state == null) return EnumActionResult.FAIL;
        if (world.isRemote) return EnumActionResult.SUCCESS;

        boolean attached = state.getBlock() == ceiling && state.getValue(BlockWaxedHangingSign.Ceiling.ATTACHED);
        if (WaterloggedBlockApi.isWaterSource(world, target)) {
            state = FFDGameplayHooks.waterlogPlacedBlockState(state, world, target);
        }
        if (!world.setBlockState(target, state, 11)) return EnumActionResult.FAIL;
        SoundType sound = state.getBlock().getSoundType(state, world, target, player);
        world.playSound(null, target, sound.getPlaceSound(), SoundCategory.BLOCKS, (sound.getVolume() + 1F) / 2F, sound.getPitch() * 0.8F);
        if (player instanceof EntityPlayerMP) CriteriaTriggers.PLACED_BLOCK.trigger((EntityPlayerMP) player, target, stack);
        boolean loadedText = setTileEntityNBT(world, player, target, stack);
        TileEntity tile = world.getTileEntity(target);
        if (tile instanceof BlockWaxedHangingSign.Tile) {
            BlockWaxedHangingSign.Tile sign = (BlockWaxedHangingSign.Tile) tile;
            sign.setAttached(attached);
            if (!loadedText) BlockWaxedHangingSign.openEditor(player, sign);
        }
        if (!player.capabilities.isCreativeMode) stack.shrink(1);
        return EnumActionResult.SUCCESS;
    }
}
