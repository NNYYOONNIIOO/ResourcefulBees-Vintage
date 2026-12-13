package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.breeder.BeeJarIngredient;
import com.teamresourceful.resourcefulbees.solidification.MachineRecipeData;
import net.minecraft.init.PotionTypes;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.potion.PotionType;
import net.minecraft.potion.PotionUtils;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

import static com.teamresourceful.resourcefulbees.solidification.MachineRecipeData.absent;
import static com.teamresourceful.resourcefulbees.solidification.MachineRecipeData.identifier;
import static com.teamresourceful.resourcefulbees.solidification.MachineRecipeData.object;
import static com.teamresourceful.resourcefulbees.solidification.MachineRecipeData.optionalInt;

/** The portions of PotionsPredicate, Ingredient and PotionContents representable on Forge 1.12.2. */
final class BrewingRecipeData {
    private static final int MAX_INGREDIENT_DEPTH = 32;

    private BrewingRecipeData() {}

    @Nullable static BrewingRecipeRuntime.Rule decode(MachineRecipeData recipe, RecipeItemTags items, Map<ResourceLocation, Set<PotionType>> tags) {
        // Standalone resource readers may not project the bundled honey tag. Do not require it
        // from them, but an active pack recipe must resolve every tag it explicitly references.
        if (recipe.bundled && !items.contains(RecipeItemTags.HONEY_BOTTLES)) return null;
        JsonObject input = object(recipe.json.get("input"), "input");
        Collection<PotionType> potions = potionSet(input.get("potions"), tags);
        Predicate<List<PotionEffect>> effects = effects(input.get("effects"));
        return new BrewingRecipeRuntime.Rule(recipe.id, potions, stack -> {
            if (potions != null && !potions.contains(PotionUtils.getPotionFromItem(stack))) return false;
            return effects == null || effects.test(PotionUtils.getEffectsFromStack(stack));
        }, reagent(recipe.json.get("reagent"), items, 0), output(recipe.json.get("output")));
    }

    @Nullable static PotionType resolvePotion(ResourceLocation id) {
        if (!ForgeRegistries.POTION_TYPES.containsKey(id)) return null;
        PotionType potion = ForgeRegistries.POTION_TYPES.getValue(id);
        // EMPTY is a 1.12 fallback for no Potion NBT, not a modern registry holder.
        return potion == PotionTypes.EMPTY ? null : potion;
    }

    private static PotionType requirePotion(JsonElement json, String path) {
        ResourceLocation id = identifier(json, path);
        PotionType potion = resolvePotion(id);
        if (potion == null) throw new IllegalArgumentException("Unknown potion " + id + " in " + path);
        return potion;
    }

    @Nullable private static Collection<PotionType> potionSet(@Nullable JsonElement value, Map<ResourceLocation, Set<PotionType>> tags) {
        if (absent(value)) return null;
        if (value.isJsonArray()) {
            Set<PotionType> potions = new LinkedHashSet<>();
            for (JsonElement child : value.getAsJsonArray()) potions.add(requirePotion(child, "input.potions"));
            return Collections.unmodifiableSet(potions);
        }
        String name = string(value, "input.potions");
        if (name.startsWith("#")) {
            ResourceLocation id = identifier(new JsonPrimitive(name.substring(1)), "input.potions tag");
            Set<PotionType> tag = tags.get(id);
            if (tag == null) throw new IllegalArgumentException("Unknown potion tag #" + id);
            return tag;
        }
        return Collections.singleton(requirePotion(value, "input.potions"));
    }

    private static Reagent reagent(JsonElement raw, RecipeItemTags tags, int depth) {
        if (depth >= MAX_INGREDIENT_DEPTH) throw new IllegalArgumentException("Reagent nesting is too deep");
        if (raw != null && raw.isJsonObject()) {
            JsonObject obj = raw.getAsJsonObject();
            ResourceLocation type = identifier(obj.get("neoforge:ingredient_type"), "reagent ingredient type");
            switch (type.toString()) {
                case "neoforge:compound":
                case "neoforge:intersection":
                    boolean intersection = "intersection".equals(type.getResourcePath());
                    JsonElement children = obj.get("children");
                    // The legacy alias is also used when the primary field is not a nonempty list.
                    if (!intersection && (children == null || !children.isJsonArray() || children.getAsJsonArray().size() == 0)) {
                        children = obj.get("ingredients");
                    }
                    List<Reagent> parsed = new ArrayList<>();
                    List<ItemStack> samples = new ArrayList<>();
                    for (JsonElement child : array(children, "reagent.children")) {
                        Reagent ingredient = reagent(child, tags, depth + 1);
                        parsed.add(ingredient);
                        samples.addAll(ingredient.samples);
                    }
                    if (parsed.isEmpty()) throw new IllegalArgumentException("Expected at least one reagent child");
                    return new Reagent(samples, stack -> intersection ? parsed.stream().allMatch(i -> i.test.test(stack))
                            : parsed.stream().anyMatch(i -> i.test.test(stack)));
                case "neoforge:difference":
                    Reagent base = reagent(obj.get("base"), tags, depth + 1);
                    Reagent subtracted = reagent(obj.get("subtracted"), tags, depth + 1);
                    return new Reagent(base.samples, stack -> base.test.test(stack) && !subtracted.test.test(stack));
                case "resourcefulbees:bee_jar":
                    ResourceLocation species = absent(obj.get("id")) ? null
                            : RecipeEntityTags.legacyId(identifier(obj.get("id"), "bee jar ingredient id"));
                    if (species != null && !ForgeRegistries.ENTITIES.containsKey(species)) {
                        return new Reagent(Collections.emptyList(), stack -> false);
                    }
                    // Upstream items() is empty. A different reagent can admit the jar item,
                    // but neither the slot index nor a JEI example should be invented here.
                    return new Reagent(Collections.emptyList(), new BeeJarIngredient(species)::apply);
                default: throw new IllegalArgumentException("Unsupported brewing reagent type " + type);
            }
        }
        if (raw != null && raw.isJsonArray()) {
            List<ItemStack> stacks = new ArrayList<>();
            for (JsonElement child : raw.getAsJsonArray()) {
                stacks.add(LegacyItemIds.requireItem(identifier(child, "reagent item")));
            }
            if (stacks.isEmpty()) throw new IllegalArgumentException("An item-list reagent cannot be empty");
            return Reagent.items(stacks);
        }
        String name = string(raw, "reagent");
        if (name.startsWith("#")) {
            ResourceLocation tag = identifier(new JsonPrimitive(name.substring(1)), "reagent tag");
            return new Reagent(tags.displayStacks(tag), tags.ingredient(tag));
        }
        return Reagent.items(Collections.singletonList(LegacyItemIds.requireItem(identifier(raw, "reagent item"))));
    }

    @Nullable private static Predicate<List<PotionEffect>> effects(@Nullable JsonElement raw) {
        if (absent(raw)) return null;
        JsonObject args = object(raw, "input.effects");
        List<Predicate<PotionEffect>> contains = new ArrayList<>();
        List<Predicate<List<PotionEffect>>> count = new ArrayList<>();
        if (!absent(args.get("contains"))) {
            for (JsonElement entry : array(args.get("contains"), "input.effects.contains")) contains.add(effectTest(entry));
        }
        if (!absent(args.get("count"))) {
            for (JsonElement entry : array(args.get("count"), "input.effects.count")) {
                JsonObject term = object(entry, "effect count entry");
                Predicate<PotionEffect> test = effectTest(term.get("test"));
                IntPredicate bounds = bounds(term.get("count"), "effect count", false);
                count.add(effects -> bounds.test((int) effects.stream().filter(test).count()));
            }
        }
        IntPredicate size = bounds(args.get("size"), "input.effects.size", true);
        return all -> size.test(all.size()) && contains.stream().allMatch(test -> all.stream().anyMatch(test))
                && count.stream().allMatch(test -> test.test(all));
    }

    private static Predicate<PotionEffect> effectTest(JsonElement raw) {
        List<Predicate<PotionEffect>> entries = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : object(raw, "effect predicate").entrySet()) {
            Potion potion = requireEffect(new JsonPrimitive(entry.getKey()));
            JsonObject details = object(entry.getValue(), "effect predicate " + entry.getKey());
            IntPredicate amplifier = bounds(details.get("amplifier"), "effect amplifier", true);
            IntPredicate duration = bounds(details.get("duration"), "effect duration", true);
            Boolean ambient = optionalBool(details, "ambient");
            Boolean visible = optionalBool(details, "visible");
            entries.add(effect -> potion == effect.getPotion() && amplifier.test(effect.getAmplifier())
                    && duration.test(effect.getDuration()) && (ambient == null || ambient == effect.getIsAmbient())
                    && (visible == null || visible == effect.doesShowParticles()));
        }
        // The collection tests individual effect instances, not an entity's map of active effects.
        return effect -> entries.stream().anyMatch(predicate -> predicate.test(effect));
    }

    private static Output output(JsonElement raw) {
        if (raw != null && raw.isJsonPrimitive()) return new Output(requirePotion(raw, "output"), null, Collections.emptyList());
        JsonObject data = object(raw, "output");
        if (!absent(data.get("custom_name"))) throw new IllegalArgumentException("output.custom_name has no independent 1.12 potion name component");
        PotionType potion = absent(data.get("potion")) ? PotionTypes.EMPTY : requirePotion(data.get("potion"), "output.potion");
        Integer color = absent(data.get("custom_color")) ? null : integer(data.get("custom_color"), "output.custom_color");
        List<PotionEffect> effects = new ArrayList<>();
        if (!absent(data.get("custom_effects"))) {
            for (JsonElement rawEffect : array(data.get("custom_effects"), "output.custom_effects")) {
                JsonObject effect = object(rawEffect, "custom effect");
                Potion id = requireEffect(effect.get("id"));
                int number = Potion.getIdFromPotion(id);
                if (number < 0 || number > 255) throw new IllegalArgumentException("Custom effect ID cannot fit legacy potion NBT");
                int amplifier = optionalInt(effect, "amplifier", 0, 127, 0);
                int duration = optionalInt(effect, "duration", 0, Integer.MAX_VALUE, 0);
                boolean ambient = Boolean.TRUE.equals(optionalBool(effect, "ambient"));
                boolean particles = !Boolean.FALSE.equals(optionalBool(effect, "show_particles"));
                Boolean icon = optionalBool(effect, "show_icon");
                if (!absent(effect.get("hidden_effect")) || (icon != null && icon != particles)) {
                    throw new IllegalArgumentException("Independent show_icon or hidden_effect is not representable in 1.12 potion NBT");
                }
                effects.add(new PotionEffect(id, duration, amplifier, ambient, particles));
            }
        }
        return new Output(potion, color, effects);
    }

    private static Potion requireEffect(JsonElement raw) {
        ResourceLocation id = identifier(raw, "effect ID");
        if (!ForgeRegistries.POTIONS.containsKey(id)) throw new IllegalArgumentException("Unknown effect " + id);
        return ForgeRegistries.POTIONS.getValue(id);
    }

    private static IntPredicate bounds(@Nullable JsonElement raw, String field, boolean optional) {
        if (optional && absent(raw)) return n -> true;
        if (raw != null && raw.isJsonPrimitive()) {
            int exact = integer(raw, field);
            return n -> n == exact;
        }
        JsonObject range = object(raw, field);
        int min = optionalInt(range, "min", Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE);
        int max = optionalInt(range, "max", Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
        if (min > max) throw new IllegalArgumentException("Swapped bounds in " + field);
        return n -> n >= min && n <= max;
    }

    private static int integer(JsonElement raw, String field) {
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected a number for " + field);
        }
        return raw.getAsNumber().intValue();
    }

    @Nullable private static Boolean optionalBool(JsonObject object, String field) {
        JsonElement raw = object.get(field);
        if (absent(raw)) return null;
        if (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException("Expected a boolean for " + field);
        return raw.getAsBoolean();
    }

    private static String string(JsonElement raw, String field) {
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected a string for " + field);
        }
        return raw.getAsString();
    }

    private static JsonArray array(JsonElement raw, String field) {
        if (raw == null || !raw.isJsonArray()) throw new IllegalArgumentException("Expected a list for " + field);
        return raw.getAsJsonArray();
    }

    static final class Reagent {
        final List<ItemStack> samples;
        final Predicate<ItemStack> test;

        private Reagent(List<ItemStack> candidates, Predicate<ItemStack> test) {
            List<ItemStack> samples = new ArrayList<>();
            for (ItemStack stack : candidates) {
                if (test.test(stack) && samples.stream().noneMatch(old -> ItemStack.areItemStacksEqual(old, stack))) samples.add(stack);
            }
            this.samples = Collections.unmodifiableList(samples);
            this.test = test;
        }

        private static Reagent items(List<ItemStack> stacks) {
            return new Reagent(stacks, stack -> stacks.stream().anyMatch(item -> LegacyItemIds.inputMatches(item, stack)));
        }
    }

    static final class Output {
        final PotionType potion;
        @Nullable final Integer color;
        final List<PotionEffect> effects;

        private Output(PotionType potion, @Nullable Integer color, List<PotionEffect> effects) {
            this.potion = potion;
            this.color = color;
            this.effects = Collections.unmodifiableList(effects);
        }

        ItemStack apply(ItemStack input) {
            ItemStack result = input.copy();
            result.setCount(1);
            NBTTagCompound tag = result.getTagCompound();
            if (tag != null) {
                tag.removeTag("CustomPotionColor");
                tag.removeTag("CustomPotionEffects");
            }
            PotionUtils.addPotionToItemStack(result, potion);
            PotionUtils.appendEffects(result, effects);
            if (color != null) {
                if (!result.hasTagCompound()) result.setTagCompound(new NBTTagCompound());
                result.getTagCompound().setInteger("CustomPotionColor", color);
            }
            return result;
        }
    }
}
