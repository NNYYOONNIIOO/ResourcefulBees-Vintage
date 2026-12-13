package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.client.GuiEntityPreview;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionView;
import mezz.jei.api.ingredients.IIngredientRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.passive.EntityMooshroom;
import net.minecraft.nbt.NBTTagCompound;
import xy177.farmersfuturedelight.common.entity.FFDMooshroomData;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.List;

/** Only a mutation slot with entity state needs a special preview; focus still uses the base entity ID. */
final class MutationEntityRenderer implements IIngredientRenderer<EntityIngredient> {
    private static final EntityIngredientRenderer BASE = new EntityIngredientRenderer();
    private final ActionView action;
    private WeakReference<EntityLivingBase> preview = new WeakReference<>(null);

    MutationEntityRenderer(ActionView action) { this.action = action; }

    @Nullable private EntityLivingBase preview(Minecraft mc, EntityIngredient ingredient) {
        if (mc.world == null) return null;
        EntityLivingBase cached = preview.get();
        if (cached != null && cached.world == mc.world) return cached;
        NBTTagCompound tag = action.entityData();
        if (tag == null) tag = new NBTTagCompound();
        tag.setString("id", ingredient.id.toString());
        Entity created = EntityList.createEntityFromNBT(tag, mc.world);
        if (!(created instanceof EntityLivingBase)) return null;
        if (action.brownMooshroom && created instanceof EntityMooshroom) {
            FFDMooshroomData.setBrown((EntityMooshroom) created, true);
        }
        EntityLivingBase entity = (EntityLivingBase) created;
        GuiEntityPreview.prepare(entity);
        preview = new WeakReference<>(entity);
        return entity;
    }

    @Override public void render(Minecraft mc, int x, int y, EntityIngredient ingredient) {
        if (ingredient == null) return;
        EntityLivingBase entity = preview(mc, ingredient);
        if (entity == null) return;
        GuiEntityPreview.draw(mc, x, y, entity);
    }

    @Override public List<String> getTooltip(Minecraft mc, EntityIngredient ingredient, ITooltipFlag flag) {
        return BASE.getTooltip(mc, ingredient, flag);
    }
}
