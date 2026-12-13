package com.teamresourceful.resourcefulbees.breeder;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.data.BeeSelector;
import com.teamresourceful.resourcefulbees.data.LegacyBeeIngredients;
import com.teamresourceful.resourcefulbees.data.LegacyItemIds;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeConditions;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

import static com.teamresourceful.resourcefulbees.breeder.LegacyStackTemplate.exactInt;
import static com.teamresourceful.resourcefulbees.breeder.LegacyStackTemplate.id;
import static com.teamresourceful.resourcefulbees.breeder.LegacyStackTemplate.numeric;
import static com.teamresourceful.resourcefulbees.breeder.LegacyStackTemplate.object;
import static com.teamresourceful.resourcefulbees.breeder.LegacyStackTemplate.text;

/** Decodes the representable 26.3 recipe schema against the existing 1.12 registries. */
final class BreederRecipeData {
    private static final String ROOT = "resourcefulbees-port/breeder/";
    private static final String RECIPE_TYPE = "resourcefulbees:breeder";
    private static final JsonPrimitive TYPE = new JsonPrimitive(RECIPE_TYPE);
    private static final ResourceLocation JAR = PortContent.id("bee_jar");
    private static final JsonPrimitive JAR_ITEM = new JsonPrimitive(JAR.toString());
    private static final JsonPrimitive DIFFERENCE = new JsonPrimitive("neoforge:difference");
    private static final JsonPrimitive INTERSECTION = new JsonPrimitive("neoforge:intersection");
    private static final JsonPrimitive COMPOUND = new JsonPrimitive("neoforge:compound");
    private static final String INGREDIENT_TYPE = "neoforge:ingredient_type";
    // Bound both decoding and the resulting predicate call stack. Flat leaves do not add set levels.
    private static final int MAX_SET_DEPTH = 16;
    private static final String FLOWERS = "#minecraft:flowers";

    private BreederRecipeData() {}

    static List<BreederRecipes.Recipe> read(Map<ResourceLocation, JsonObject> indexedRecipes, RecipeItemTags itemTags,
                                            Comparator<ResourceLocation> order, LegacyRecipeConditions.Context conditions) throws IOException {
        Map<ResourceLocation, BreederRecipes.Recipe> merged = readBundled(itemTags, order);
        // Higher-priority files replace the recipe ID before the recipe-type filter is applied.
        merged.keySet().removeIf(indexedRecipes::containsKey);
        Map<ResourceLocation, JsonObject> breederResources = new TreeMap<>(order);
        breederResources.putAll(indexedRecipes);
        for (Map.Entry<ResourceLocation, JsonObject> entry : breederResources.entrySet()) {
            ResourceLocation id = entry.getKey();
            try {
                JsonObject recipe = LegacyRecipeConditions.select(entry.getValue(), RECIPE_TYPE, conditions);
                if (isBreeder(recipe)) merged.put(id, decode(id, recipe, itemTags));
            } catch (RuntimeException invalid) {
                throw new IOException("Cannot decode breeder recipe " + id + ": " + invalid.getMessage(), invalid);
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(merged.values()));
    }

    private static Map<ResourceLocation, BreederRecipes.Recipe> readBundled(RecipeItemTags itemTags,
                                                                           Comparator<ResourceLocation> order) throws IOException {
        Map<ResourceLocation, BreederRecipes.Recipe> bundled = new TreeMap<>(order);
        JsonParser parser = new JsonParser();
        try (BufferedReader index = open("index.txt")) {
            for (String name; (name = index.readLine()) != null;) {
                if (name.isEmpty()) continue;
                if (!name.matches("[a-z0-9_]+\\.json")) throw new IOException("Invalid breeder recipe path: " + name);
                ResourceLocation id = PortContent.id("breeder/" + name.substring(0, name.length() - 5));
                try (BufferedReader file = open(name)) {
                    bundled.put(id, decode(id, parser.parse(file).getAsJsonObject(), itemTags));
                } catch (LegacyStackTemplate.MissingBee missing) {
                    // Preserve startup behavior for bundled entries that refer to a disabled bee.
                } catch (RuntimeException invalid) {
                    throw new IOException("Cannot decode " + ROOT + name + ": " + invalid.getMessage(), invalid);
                }
            }
        }
        return bundled;
    }

    private static BufferedReader open(String path) throws IOException {
        InputStream stream = BreederRecipeData.class.getClassLoader().getResourceAsStream(ROOT + path);
        if (stream == null) throw new IOException("Missing " + ROOT + path);
        return new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
    }

    private static boolean isBreeder(JsonObject data) {
        // Missing or non-string types do not claim this machine's recipe type.
        return data != null && TYPE.equals(data.get("type"));
    }

    static BreederRecipes.Recipe decode(ResourceLocation id, JsonObject data) {
        return decode(id, data, RecipeItemTags.none());
    }

    private static BreederRecipes.Recipe decode(ResourceLocation id, JsonObject data, RecipeItemTags itemTags) {
        if (!isBreeder(data)) throw new IllegalArgumentException("Not a breeder recipe");
        BreederRecipes.Parent first = parent(object(data, "parent1"), itemTags);
        BreederRecipes.Parent second = parent(object(data, "parent2"), itemTags);
        Predicate<ItemStack> optional = ingredient(data.has("optional") ? data.get("optional") : JAR_ITEM, itemTags);
        List<BreederRecipes.Output> outputs = new ArrayList<>();
        double total = 0;
        JsonElement pool = data.get("outputs");
        if (pool == null || !pool.isJsonArray()) throw new IllegalArgumentException("Expected an outputs array");
        for (JsonElement entry : pool.getAsJsonArray()) {
            JsonObject output = entry.getAsJsonObject();
            double weight = number(output, "weight", 10D);
            double chance = number(output, "chance", 1D);
            if (!Double.isFinite(weight) || weight < 0) throw new IllegalArgumentException("Invalid output weight: " + weight);
            if (!(chance >= 0 && chance <= 1)) throw new IllegalArgumentException("Invalid output chance: " + chance);
            // Decode every child declaration, even when a zero weight keeps it out of the pool.
            ItemStack child = LegacyStackTemplate.read(output.get("child")).requireStack();
            ResourceLocation displayEntity = optionalDisplayId(output, "entity");
            if (weight > 0) {
                outputs.add(new BreederRecipes.Output(child, weight, chance, displayEntity));
                total += weight;
            }
        }
        if (outputs.isEmpty() || !Double.isFinite(total)) throw new IllegalArgumentException("Invalid output weight total");
        int time = integer(data, "time", 2400, 100, 72000);
        return new BreederRecipes.Recipe(id, first, second, optional, Collections.unmodifiableList(outputs), total, time);
    }

    private static BreederRecipes.Parent parent(JsonObject parent, RecipeItemTags itemTags) {
        // The pinned ParentInput uses Codec.INT.fieldOf(...).orElse(1): numbers use intValue(),
        // including truncation toward zero and signed narrowing; non-numbers fall back to one.
        JsonElement value = parent.get("feedAmount");
        int amount = value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                ? value.getAsNumber().intValue() : 1;
        return new BreederRecipes.Parent(ingredient(parent.get("parent"), itemTags), ingredient(parent.get("feedItems"), itemTags), amount,
                parent.has("returnItem") ? LegacyStackTemplate.read(parent.get("returnItem")).requireStack() : ItemStack.EMPTY,
                optionalDisplayId(parent, "displayEntity"));
    }

    private static Predicate<ItemStack> ingredient(JsonElement element, RecipeItemTags itemTags) {
        return ingredient(element, itemTags, 0);
    }

    private static Predicate<ItemStack> ingredient(JsonElement element, RecipeItemTags itemTags, int setDepth) {
        if (element == null || !element.isJsonObject()) return itemSetIngredient(element, itemTags);
        if (setDepth == MAX_SET_DEPTH) {
            throw new IllegalArgumentException("Breeder ingredient exceeds maximum set nesting depth of " + MAX_SET_DEPTH);
        }
        JsonObject data = element.getAsJsonObject();
        JsonElement type = data.get(INGREDIENT_TYPE);
        if (type == null || !type.isJsonPrimitive() || !type.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Unsupported breeder ingredient: expected a string " + INGREDIENT_TYPE);
        }
        int childDepth = setDepth + 1;
        if (DIFFERENCE.equals(type)) {
            Predicate<ItemStack> base = operand(data.get("base"), itemTags, "difference base", childDepth);
            Predicate<ItemStack> subtracted = operand(data.get("subtracted"), itemTags, "difference subtracted", childDepth);
            return stack -> base.test(stack) && !subtracted.test(stack);
        }
        if (INTERSECTION.equals(type)) return intersection(data.get("children"), itemTags, childDepth);
        if (COMPOUND.equals(type)) return compound(data, itemTags, childDepth);
        if (!JAR_ITEM.equals(type)) {
            throw new IllegalArgumentException("Unsupported breeder ingredient: " + type.getAsString());
        }
        // Capture-only JEI exemplars need the standalone jar predicate's species metadata.
        // A nested capture can neither be treated as a plain item nor inferred from plain samples.
        if (setDepth != 0) throw new IllegalArgumentException("Captured bee jar ingredients cannot be nested in breeder sets");
        if (!data.has("id")) return new BeeJarIngredient(null);
        ResourceLocation species = RecipeEntityTags.legacyId(id(data.get("id"), "bee jar ingredient id"));
        // Upstream stores an Identifier, not a registry holder. An unavailable parent
        // leaves the rule valid but cannot match a stale jar for that species.
        return ForgeRegistries.ENTITIES.containsKey(species) ? new BeeJarIngredient(species) : stack -> false;
    }

    private static Predicate<ItemStack> intersection(JsonElement children, RecipeItemTags itemTags, int childDepth) {
        if (!nonEmptyArray(children)) {
            throw new IllegalArgumentException("Breeder intersection children must be a non-empty array");
        }
        List<Predicate<ItemStack>> terms = operands(children, itemTags, "intersection children", childDepth);
        return stack -> {
            for (Predicate<ItemStack> term : terms) if (!term.test(stack)) return false;
            return true;
        };
    }

    private static Predicate<ItemStack> compound(JsonObject data, RecipeItemTags itemTags, int childDepth) {
        String field = "children";
        JsonElement children = data.get(field);
        // The fixed codec tries the legacy alias when the primary cannot decode. Fall back
        // only on shapes it certainly rejects, not on children unrepresentable in 1.12.2.
        if (!nonEmptyArray(children) && data.has("ingredients")) {
            field = "ingredients";
            children = data.get(field);
        }
        if (!nonEmptyArray(children)) throw new IllegalArgumentException("Breeder compound " + field + " must be a non-empty array");
        List<Predicate<ItemStack>> choices = operands(children, itemTags, "compound " + field, childDepth);
        return stack -> {
            for (Predicate<ItemStack> choice : choices) if (choice.test(stack)) return true;
            return false;
        };
    }

    private static boolean nonEmptyArray(@Nullable JsonElement value) {
        return value != null && value.isJsonArray() && value.getAsJsonArray().size() > 0;
    }

    private static List<Predicate<ItemStack>> operands(JsonElement array, RecipeItemTags itemTags, String field, int childDepth) {
        List<Predicate<ItemStack>> terms = new ArrayList<>();
        for (JsonElement child : array.getAsJsonArray()) {
            terms.add(operand(child, itemTags, field + "[" + terms.size() + "]", childDepth));
        }
        return terms;
    }

    private static Predicate<ItemStack> operand(JsonElement value, RecipeItemTags itemTags, String field, int childDepth) {
        try {
            return ingredient(value, itemTags, childDepth);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid breeder " + field + ": " + invalid.getMessage(), invalid);
        }
    }

    private static Predicate<ItemStack> itemSetIngredient(JsonElement element, RecipeItemTags itemTags) {
        if (element != null && element.isJsonArray()) {
            List<Predicate<ItemStack>> choices = new ArrayList<>();
            for (JsonElement entry : element.getAsJsonArray()) choices.add(itemIngredient(entry));
            if (choices.isEmpty()) throw new IllegalArgumentException("Empty breeder ingredient");
            return stack -> {
                for (Predicate<ItemStack> choice : choices) if (choice.test(stack)) return true;
                return false;
            };
        }
        String value = text(element, "ingredient");
        if (value.startsWith("#")) {
            ResourceLocation tagId = id(new JsonPrimitive(value.substring(1)), "ingredient tag");
            if (!FLOWERS.equals(value) || itemTags.contains(tagId)) return itemTags.ingredient(tagId);
            BeeSelector tag = BeeSelector.read(element, null);
            return stack -> LegacyBeeIngredients.isFeed(tag, stack);
        }
        return itemIngredient(element);
    }

    private static Predicate<ItemStack> itemIngredient(JsonElement element) {
        return LegacyItemIds.inputMatch(LegacyItemIds.requireItem(id(element, "ingredient item ID")));
    }

    @Nullable
    private static ResourceLocation optionalDisplayId(JsonObject data, String field) {
        // Visual hints are declarations, not registry-validated jar occupants or matchers.
        return data.has(field) ? id(data.get(field), field) : null;
    }

    private static double number(JsonObject data, String field, double fallback) {
        return data.has(field) ? numeric(data.get(field), field).getAsDouble() : fallback;
    }

    private static int integer(JsonObject data, String field, int fallback, int min, int max) {
        int number = data.has(field) ? exactInt(data.get(field), field) : fallback;
        if (number < min || number > max) throw new IllegalArgumentException(field + " outside [" + min + ", " + max + "]: " + number);
        return number;
    }
}
