package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.item.ItemPollen;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.projectile.EntityThrowable;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.datasync.DataSerializers;
import net.minecraft.network.datasync.EntityDataManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

public final class EntityThrownPollen extends EntityThrowable {
    private static final DataParameter<ItemStack> STACK = EntityDataManager.createKey(EntityThrownPollen.class, DataSerializers.ITEM_STACK);

    public EntityThrownPollen(World world) { super(world); setSize(.25F, .25F); }
    public EntityThrownPollen(World world, EntityLivingBase shooter, ItemStack stack) {
        super(world, shooter);
        setSize(.25F, .25F);
        setPosition(shooter.posX, shooter.posY + shooter.getEyeHeight(), shooter.posZ);
        setPollen(stack);
    }

    @Override protected void entityInit() { dataManager.register(STACK, ItemStack.EMPTY); }

    public ItemStack pollen() {
        ItemStack stack = dataManager.get(STACK);
        return stack.isEmpty() ? new ItemStack(ApiaryContent.POLLEN) : stack;
    }

    public void setPollen(ItemStack source) {
        ItemStack stack = source.getItem() == ApiaryContent.POLLEN ? source.copy() : ItemStack.EMPTY;
        if (!stack.isEmpty()) stack.setCount(1);
        dataManager.set(STACK, stack);
    }

    @Override public void writeEntityToNBT(NBTTagCompound tag) {
        super.writeEntityToNBT(tag);
        tag.setTag("Pollen", pollen().writeToNBT(new NBTTagCompound()));
    }

    @Override public void readEntityFromNBT(NBTTagCompound tag) {
        super.readEntityFromNBT(tag);
        setPollen(new ItemStack(tag.getCompoundTag("Pollen")));
    }

    @Override protected void onImpact(RayTraceResult hit) {
        if (!(world instanceof WorldServer) || hit.entityHit instanceof EntityPlayer) return;
        BlockPos target = hit.entityHit == null ? hit.getBlockPos() : hit.entityHit.getPosition();
        if (target == null) return;
        WorldServer server = (WorldServer) world;
        BeeMutationGoal.particles(server, this, rand);
        setDead();
        MutationRecipes.Recipe recipe = ItemPollen.recipe(pollen());
        if (recipe != null) recipe.apply(server, target.up());
    }
}
