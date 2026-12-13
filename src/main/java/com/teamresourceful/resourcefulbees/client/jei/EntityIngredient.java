package com.teamresourceful.resourcefulbees.client.jei;

import net.minecraft.client.resources.I18n;
import net.minecraft.entity.EntityList;
import net.minecraft.util.ResourceLocation;

/** JEI identity is the entity registry name, never an item or a world-owned entity instance. */
final class EntityIngredient {
    final ResourceLocation id;

    EntityIngredient(ResourceLocation id) { this.id = id; }

    String displayName() {
        String name = EntityList.getTranslationName(id);
        String key = "entity." + name + ".name";
        return name != null && I18n.hasKey(key) ? I18n.format(key) : id.toString();
    }

    @Override public boolean equals(Object other) {
        return other instanceof EntityIngredient && id.equals(((EntityIngredient) other).id);
    }

    @Override public int hashCode() { return id.hashCode(); }
    @Override public String toString() { return id.toString(); }
}
