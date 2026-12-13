package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.entity.EntityThrownPollen;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.common.util.Constants;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Random;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.StatList;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.world.World;

public final class ItemPollen extends LegacyNamedItem {
    private static final String RECIPE = "PollenRecipe";

    public static ItemStack random(Random rng) { return create(MutationRecipes.random(rng)); }

    public static ItemStack apiaryOutput(Random rng) {
        MutationRecipes.Recipe recipe = MutationRecipes.random(rng);
        return recipe == null ? ItemStack.EMPTY : create(recipe);
    }

    public static ItemStack create(@Nullable MutationRecipes.Recipe recipe) {
        ItemStack stack = new ItemStack(ApiaryContent.POLLEN);
        if (recipe != null) {
            NBTTagCompound data = new NBTTagCompound();
            data.setString("Id", recipe.id.toString());
            data.setInteger("BaseColor", recipe.baseColor);
            data.setInteger("TopColor", recipe.topColor);
            stack.setTagInfo(RECIPE, data);
        }
        return stack;
    }

    @Nullable private static ResourceLocation recipeId(ItemStack stack) {
        NBTTagCompound data = stack.getSubCompound(RECIPE);
        if (stack.getItem() != ApiaryContent.POLLEN || data == null || !data.hasKey("Id", Constants.NBT.TAG_STRING)) return null;
        try { return new ResourceLocation(data.getString("Id")); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    @Nullable public static MutationRecipes.Recipe recipe(ItemStack stack) {
        ResourceLocation id = recipeId(stack);
        return id == null ? null : MutationRecipes.get(id);
    }

    public static int color(ItemStack stack, int index) {
        if (index < 0 || index > 1) return -1;
        NBTTagCompound data = stack.getSubCompound(RECIPE);
        String key = index == 0 ? "BaseColor" : "TopColor";
        return data != null && data.hasKey(key, Constants.NBT.TAG_INT) ? data.getInteger(key) & 0xFFFFFF
                : index == 0 ? MutationRecipes.DEFAULT_BASE : MutationRecipes.DEFAULT_TOP;
    }

    @Override public void addInformation(ItemStack stack, @Nullable World world, List<String> tooltip, ITooltipFlag flags) {
        ResourceLocation id = recipeId(stack);
        if (id != null) tooltip.add(TextFormatting.DARK_PURPLE + new TextComponentTranslation("mutation." + id.getResourceDomain()
                + "." + id.getResourcePath().replace('/', '.')).getUnformattedText());
    }

    @Override public ActionResult<ItemStack> onItemRightClick(World world, EntityPlayer player, EnumHand hand) {
        ItemStack held = player.getHeldItem(hand);
        world.playSound(null, player.posX, player.posY, player.posZ, SoundEvents.ENTITY_SNOWBALL_THROW, SoundCategory.NEUTRAL,
                .5F, .4F / (world.rand.nextFloat() * .4F + .8F));
        player.getCooldownTracker().setCooldown(this, 5);
        if (!world.isRemote) {
            EntityThrownPollen pollen = new EntityThrownPollen(world, player, held);
            pollen.shoot(player, player.rotationPitch, player.rotationYaw, 0F, 1.5F, 1F);
            world.spawnEntity(pollen);
            player.addStat(StatList.getObjectUseStats(this));
        }
        if (!player.capabilities.isCreativeMode) held.shrink(1);
        return new ActionResult<>(EnumActionResult.SUCCESS, held);
    }
}
