package com.teamresourceful.resourcefulbees.breeder;

import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.oredict.OreDictionary;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/** A common-side catalog and resolver scoped to a single snapshot projection. */
final class BreederDisplayProjection {
    private final Set<ResourceLocation> bees = BeeJarIngredient.registeredBeeIds();
    private final Map<ResourceLocation, ItemStack> jarExamples = new HashMap<>();
    private List<ItemStack> itemExamples;

    ResolvedIngredient resolve(Predicate<ItemStack> match, int amount) {
        if (match instanceof BeeJarIngredient) return captured((BeeJarIngredient) match, amount);

        List<ItemStack> stacks = new ArrayList<>();
        boolean ordinaryJar = false;
        int count = ResolvedIngredient.exampleCount(amount);
        for (ItemStack sample : itemExamples()) {
            if (!match.test(sample) || sample.getMaxStackSize() < count) continue;
            ItemStack example = sized(sample, count);
            if (stacks.stream().noneMatch(old -> ItemStack.areItemStacksEqual(old, example))) stacks.add(example);
            // Direct item/array and resolved item-tag matches for a plain jar do not inspect its occupant.
            if (example.getItem() instanceof ItemBeeJar) ordinaryJar = true;
        }
        return new ResolvedIngredient(amount, stacks,
                ordinaryJar ? ResolvedIngredient.JarMatch.ANY_JAR : ResolvedIngredient.JarMatch.NONE, Collections.emptyList());
    }

    private ResolvedIngredient captured(BeeJarIngredient match, int amount) {
        ResourceLocation required = match.requiredSpecies();
        List<ItemStack> stacks = new ArrayList<>();
        // Type-only exemplars are intentionally not valid captured inputs. Never forge EntityData
        // to derive the species: the decoded ingredient already records the actual restriction.
        List<ResourceLocation> species = new ArrayList<>();
        if (required != null) {
            if (bees.contains(required)) addJar(required, amount, stacks, species);
        } else {
            for (ResourceLocation bee : bees) addJar(bee, amount, stacks, species);
        }
        return new ResolvedIngredient(amount, stacks,
                required == null ? ResolvedIngredient.JarMatch.ANY_CAPTURE : ResolvedIngredient.JarMatch.EXACT_CAPTURE, species);
    }

    private void addJar(ResourceLocation bee, int amount, List<ItemStack> stacks, List<ResourceLocation> species) {
        ItemStack example = jarExamples.computeIfAbsent(bee, BreederDisplayProjection::displayJar);
        int count = ResolvedIngredient.exampleCount(amount);
        if (example.getMaxStackSize() >= count) {
            stacks.add(sized(example, count));
            species.add(bee);
        }
    }

    private static ItemStack displayJar(ResourceLocation bee) {
        LegacyColor color = BeeContent.isDefined(bee) ? BeeContent.definition(bee).jarColor() : LegacyColor.solid(15582019);
        return BeeContainers.jar().displayJar(bee, color);
    }

    static ItemStack sized(ItemStack stack, int amount) {
        if (stack.isEmpty()) return ItemStack.EMPTY;
        ItemStack copy = stack.copy();
        copy.setCount(amount);
        return copy;
    }

    @Nullable ResourceLocation childBee(ItemStack stack) {
        ResourceLocation species = BeeJarIngredient.jarSpecies(stack);
        return species != null && bees.contains(species) ? species : null;
    }

    private List<ItemStack> itemExamples() {
        if (itemExamples != null) return itemExamples;
        List<ItemStack> examples = new ArrayList<>();
        Map<ResourceLocation, Item> items = new TreeMap<>();
        for (Item item : ForgeRegistries.ITEMS.getValuesCollection()) items.put(item.getRegistryName(), item);
        for (Item item : items.values()) {
            if (item == Items.AIR) continue;
            NonNullList<ItemStack> variants = NonNullList.create();
            // Forge Ingredient itself uses this common Item API. Some variants differ only in
            // NBT (e.g. potions and species-specific eggs), even when getHasSubtypes is false.
            try {
                item.getSubItems(CreativeTabs.SEARCH, variants);
            } catch (RuntimeException | LinkageError failure) {
                FMLLog.log.warn("Could not enumerate breeder display variants for {}", item.getRegistryName(), failure);
            }
            if (variants.isEmpty() || !item.getHasSubtypes()) variants.add(new ItemStack(item));
            for (ItemStack variant : variants) {
                if (usable(variant)) examples.add(variant);
            }
        }
        itemExamples = examples;
        return examples;
    }

    private static boolean usable(ItemStack example) {
        return !example.isEmpty() && example.getMetadata() != OreDictionary.WILDCARD_VALUE && !ItemBeeJar.isFilled(example);
    }
}
