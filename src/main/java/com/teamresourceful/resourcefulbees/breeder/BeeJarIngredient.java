package com.teamresourceful.resourcefulbees.breeder;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.crafting.IIngredientFactory;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

/** The original ingredient only accepts captured bees, not display-only jars. */
public final class BeeJarIngredient extends Ingredient {
    @Nullable private final ResourceLocation species;
    @Nullable private final String speciesKey;

    public BeeJarIngredient(@Nullable ResourceLocation species) {
        super(new ItemStack(BeeContainers.jar()));
        this.species = species;
        this.speciesKey = species == null ? null : species.toString();
    }

    @Override public boolean apply(@Nullable ItemStack stack) {
        // Compare canonical IDs as stored; do not reinterpret one-letter namespaces in jar NBT.
        return stack != null && ItemBeeJar.hasCapturedBee(stack) && (speciesKey == null || speciesKey.equals(storedSpecies(stack)));
    }

    @Override public boolean isSimple() { return false; }

    @Nullable ResourceLocation requiredSpecies() { return species; }

    /** Includes FFD's ordinary bee and other registered, capturable bee types, not just RB definitions. */
    public static Set<ResourceLocation> registeredBeeIds() {
        Set<ResourceLocation> bees = new TreeSet<>();
        for (EntityEntry entry : ForgeRegistries.ENTITIES.getValuesCollection()) {
            if (EntityBee.class.isAssignableFrom(entry.getEntityClass())) bees.add(entry.getRegistryName());
        }
        return Collections.unmodifiableSet(bees);
    }

    @Nullable public static ResourceLocation jarSpecies(ItemStack stack) {
        return ItemBeeJar.species(stack);
    }

    private static String storedSpecies(ItemStack stack) {
        return stack.getTagCompound().getCompoundTag("JarBee").getString("EntityType");
    }

    private static ResourceLocation parseSpecies(String id) {
        int colon = id.indexOf(':');
        // The one-argument 1.12 constructor drops one-letter namespaces.
        return colon < 0 ? new ResourceLocation(id) : new ResourceLocation(id.substring(0, colon), id.substring(colon + 1));
    }

    public static final class Factory implements IIngredientFactory {
        @Override public Ingredient parse(JsonContext context, JsonObject json) {
            return new BeeJarIngredient(json.has("id") ? parseSpecies(json.get("id").getAsString()) : null);
        }
    }
}
