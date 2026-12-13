package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.client.GuiEntityPreview;
import mezz.jei.api.ingredients.IIngredientRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextFormatting;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class EntityIngredientRenderer implements IIngredientRenderer<EntityIngredient> {
    // Keep previews out of the world entity list. Weak values do not retain a disconnected world.
    private final Map<ResourceLocation, WeakReference<EntityLivingBase>> previews = new HashMap<>();

    @Override
    public void render(Minecraft mc, int x, int y, @Nullable EntityIngredient ingredient) {
        if (ingredient == null || mc.world == null) return;
        WeakReference<EntityLivingBase> cached = previews.get(ingredient.id);
        EntityLivingBase entity = cached == null ? null : cached.get();
        if (entity == null || entity.world != mc.world) {
            Entity created = EntityList.createEntityByIDFromName(ingredient.id, mc.world);
            if (!(created instanceof EntityLivingBase)) return;
            entity = (EntityLivingBase) created;
            GuiEntityPreview.prepare(entity);
            previews.put(ingredient.id, new WeakReference<>(entity));
        }

        GuiEntityPreview.draw(mc, x, y, entity);
    }

    @Override
    public List<String> getTooltip(Minecraft mc, EntityIngredient ingredient, ITooltipFlag flag) {
        return flag.isAdvanced() ? Arrays.asList(ingredient.displayName(), TextFormatting.DARK_GRAY + ingredient.toString())
                : Collections.singletonList(ingredient.displayName());
    }
}
