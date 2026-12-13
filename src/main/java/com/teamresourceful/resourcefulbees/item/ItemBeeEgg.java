package com.teamresourceful.resourcefulbees.item;

import net.minecraft.block.BlockDispenser;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.dispenser.BehaviorDefaultDispenseItem;
import net.minecraft.dispenser.IBlockSource;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityAgeable;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemMonsterPlacer;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.StatList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityMobSpawner;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.text.translation.I18n;
import net.minecraft.world.World;
import net.minecraftforge.event.ForgeEventFactory;

import javax.annotation.Nullable;

/** Dedicated item ID, without creating an additional entry in minecraft:spawn_egg. */
public final class ItemBeeEgg extends ItemMonsterPlacer {
    private final ResourceLocation bee;

    public ItemBeeEgg(ResourceLocation bee) {
        this.bee = bee;
    }

    public ResourceLocation beeId() { return bee; }

    @Override
    public String getItemStackDisplayName(ItemStack stack) {
        return I18n.translateToLocal(getUnlocalizedName() + ".name");
    }

    @Override
    public void getSubItems(CreativeTabs tab, NonNullList<ItemStack> items) {
        if (isInCreativeTab(tab)) items.add(new ItemStack(this));
    }

    @Override
    public EnumActionResult onItemUse(EntityPlayer player, World world, BlockPos pos, EnumHand hand,
                                      EnumFacing face, float hitX, float hitY, float hitZ) {
        ItemStack stack = player.getHeldItem(hand);
        BlockPos spawn = pos.offset(face);
        if (!player.canPlayerEdit(spawn, face, stack)) return EnumActionResult.FAIL;
        if (world.isRemote) return EnumActionResult.SUCCESS;

        IBlockState state = world.getBlockState(pos);
        if (state.getBlock() == Blocks.MOB_SPAWNER) {
            TileEntity tile = world.getTileEntity(pos);
            if (tile instanceof TileEntityMobSpawner) {
                ((TileEntityMobSpawner) tile).getSpawnerBaseLogic().setEntityId(bee);
                tile.markDirty();
                world.notifyBlockUpdate(pos, state, state, 3);
                consume(player, stack);
                return EnumActionResult.SUCCESS;
            }
        }

        return spawn(world, player, stack, spawn, getYOffset(world, spawn))
                ? EnumActionResult.SUCCESS : EnumActionResult.FAIL;
    }

    @Override
    public ActionResult<ItemStack> onItemRightClick(World world, EntityPlayer player, EnumHand hand) {
        ItemStack stack = player.getHeldItem(hand);
        RayTraceResult result = rayTrace(world, player, true);
        if (result == null || result.typeOfHit != RayTraceResult.Type.BLOCK
                || !(world.getBlockState(result.getBlockPos()).getBlock() instanceof BlockLiquid)) {
            return new ActionResult<>(EnumActionResult.PASS, stack);
        }
        BlockPos pos = result.getBlockPos();
        if (!world.isBlockModifiable(player, pos) || !player.canPlayerEdit(pos, result.sideHit, stack)) {
            return new ActionResult<>(EnumActionResult.FAIL, stack);
        }
        return new ActionResult<>(world.isRemote || spawn(world, player, stack, pos, 0)
                ? EnumActionResult.SUCCESS : EnumActionResult.FAIL, stack);
    }

    @Override
    public boolean itemInteractionForEntity(ItemStack stack, EntityPlayer player, EntityLivingBase target, EnumHand hand) {
        if (!bee.equals(EntityList.getKey(target)) || !player.canPlayerEdit(target.getPosition(), EnumFacing.UP, stack)) return false;
        if (player.world.isRemote) return true;
        EntityLiving child = create(player.world, player, stack, target.posX, target.posY, target.posZ);
        if (!(child instanceof EntityAgeable)) return false;
        ((EntityAgeable) child).setGrowingAge(-24000);
        if (!player.world.spawnEntity(child)) return false;
        child.playLivingSound();
        consume(player, stack);
        return true;
    }

    public void registerDispenser() {
        BlockDispenser.DISPENSE_BEHAVIOR_REGISTRY.putObject(this, new BehaviorDefaultDispenseItem() {
            @Override
            protected ItemStack dispenseStack(IBlockSource source, ItemStack stack) {
                BlockPos pos = source.getBlockPos().offset(source.getBlockState().getValue(BlockDispenser.FACING));
                if (spawn(source.getWorld(), null, stack, pos, 0)) stack.shrink(1);
                return stack;
            }
        });
    }

    private boolean spawn(World world, @Nullable EntityPlayer player, ItemStack stack, BlockPos pos, double offset) {
        EntityLiving entity = create(world, player, stack, pos.getX() + 0.5, pos.getY() + offset, pos.getZ() + 0.5);
        if (entity == null || !world.spawnEntity(entity)) return false;
        entity.playLivingSound();
        if (player != null) consume(player, stack);
        return true;
    }

    @Nullable
    private EntityLiving create(World world, @Nullable EntityPlayer player, ItemStack stack, double x, double y, double z) {
        Entity created = EntityList.createEntityByIDFromName(bee, world);
        if (!(created instanceof EntityLiving)) return null;
        EntityLiving entity = (EntityLiving) created;
        entity.setLocationAndAngles(x, y, z, MathHelper.wrapDegrees(world.rand.nextFloat() * 360.0F), 0.0F);
        entity.rotationYawHead = entity.renderYawOffset = entity.rotationYaw;
        if (ForgeEventFactory.doSpecialSpawn(entity, world, (float) x, (float) y, (float) z, null)) return null;
        entity.onInitialSpawn(world.getDifficultyForLocation(new BlockPos(entity)), null);
        if (stack.hasDisplayName()) entity.setCustomNameTag(stack.getDisplayName());
        applyItemEntityDataToEntity(world, player, stack, entity);
        return entity;
    }

    private void consume(EntityPlayer player, ItemStack stack) {
        if (!player.capabilities.isCreativeMode) stack.shrink(1);
        player.addStat(StatList.getObjectUseStats(this));
    }
}
