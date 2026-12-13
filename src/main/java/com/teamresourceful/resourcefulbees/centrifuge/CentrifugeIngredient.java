package com.teamresourceful.resourcefulbees.centrifuge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.breeder.BeeJarIngredient;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import com.teamresourceful.resourcefulbees.solidification.MachineRecipeData;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/** The 26.3 item predicates with an explicit legacy mapping. */
final class CentrifugeIngredient {
    private enum Kind { ITEM, TAG, BEE_JAR, ANY, ALL, DIFFERENCE, CUSTOM_DISPLAY }

    @Nullable private final ResourceLocation id;
    private final Kind kind;
    private final List<CentrifugeIngredient> children;

    private CentrifugeIngredient(Kind kind, @Nullable ResourceLocation id) {
        this(kind, id, Collections.emptyList());
    }

    private CentrifugeIngredient(Kind kind, List<CentrifugeIngredient> children) {
        this(kind, null, children);
    }

    private CentrifugeIngredient(Kind kind, @Nullable ResourceLocation id, List<CentrifugeIngredient> children) {
        this.kind = kind;
        this.id = id;
        this.children = children;
    }

    @Nullable ResourceLocation itemId() { return kind == Kind.ITEM ? id : null; }
    @Nullable ResourceLocation displayItemId() { return kind == Kind.CUSTOM_DISPLAY ? id : null; }

    static CentrifugeIngredient read(JsonElement value) { return read(value, true); }

    private static CentrifugeIngredient readChild(JsonElement value) { return read(value, false); }

    private static CentrifugeIngredient read(JsonElement value, boolean allowDisplay) {
        if (value != null && value.isJsonObject() && value.getAsJsonObject().has("neoforge:ingredient_type")) {
            JsonObject json = value.getAsJsonObject();
            ResourceLocation type = MachineRecipeData.identifier(json.get("neoforge:ingredient_type"), "neoforge:ingredient_type");
            switch (type.toString()) {
                case "neoforge:compound":
                    JsonElement primary = json.get("children");
                    // Use the legacy alias for a definitely invalid list shape, not for
                    // a well-shaped list with a child that cannot be projected to 1.12.
                    return list(nonEmptyArray(primary) ? primary : json.get("ingredients"),
                            Kind.ANY, CentrifugeIngredient::readChild, false, "compound children/ingredients");
                case "neoforge:intersection":
                    return list(json.get("children"), Kind.ALL, CentrifugeIngredient::readChild, false, "intersection children");
                case "neoforge:difference":
                    return new CentrifugeIngredient(Kind.DIFFERENCE,
                            Arrays.asList(readChild(json.get("base")), readChild(json.get("subtracted"))));
                case "neoforge:custom_display":
                    if (!allowDisplay) {
                        throw new IllegalArgumentException("Only the top-level centrifuge ingredient can use neoforge:custom_display");
                    }
                    return customDisplay(json);
                case "neoforge:components":
                    return components(json);
                case "resourcefulbees:bee_jar":
                    return new CentrifugeIngredient(Kind.BEE_JAR,
                            json.has("id") ? MachineRecipeData.identifier(json.get("id"), "bee jar ingredient id") : null);
                default:
                    throw new IllegalArgumentException("No 1.12 mapping for centrifuge ingredient type " + type);
            }
        }
        return holderSet(value, false);
    }

    private static CentrifugeIngredient customDisplay(JsonObject json) {
        CentrifugeIngredient base = readChild(json.get("base"));
        JsonObject display = MachineRecipeData.object(json.get("display"), "neoforge:custom_display display");
        ResourceLocation type = MachineRecipeData.identifier(display.get("type"), "slot display type");
        if (!"minecraft:item".equals(type.toString())) {
            throw new IllegalArgumentException("No 1.12 mapping for centrifuge slot display type " + type);
        }
        ResourceLocation item = MachineRecipeData.identifier(display.get("item"), "slot display item");
        return new CentrifugeIngredient(Kind.CUSTOM_DISPLAY, item, Collections.singletonList(base));
    }

    private static CentrifugeIngredient components(JsonObject json) {
        JsonElement strict = json.get("strict");
        if (strict != null && (!strict.isJsonPrimitive() || !strict.getAsJsonPrimitive().isBoolean())) {
            throw new IllegalArgumentException("Expected a boolean for neoforge:components strict");
        }
        JsonObject patch = MachineRecipeData.object(json.get("components"), "neoforge:components patch");
        if (!patch.entrySet().isEmpty() || (strict != null && strict.getAsBoolean())) {
            throw new IllegalArgumentException("No 1.12 mapping for strict or non-empty neoforge:components input");
        }
        // An empty non-exhaustive patch tests only the item holder set, not stack data.
        return holderSet(json.get("items"), true);
    }

    private static CentrifugeIngredient holderSet(JsonElement value, boolean allowEmpty) {
        if (value != null && value.isJsonArray()) {
            // Compact item holder lists contain IDs only, not ingredients or tags.
            return list(value, Kind.ANY, CentrifugeIngredient::item, allowEmpty, "item holder list");
        }
        if (value != null && value.isJsonObject()) {
            JsonObject json = value.getAsJsonObject();
            ResourceLocation type = MachineRecipeData.identifier(json.get("type"), "item holder set type");
            switch (type.toString()) {
                case "neoforge:or":
                    return list(json.get("values"), Kind.ANY, child -> holderSet(child, true), allowEmpty, "or holder set values");
                case "neoforge:and":
                    return list(json.get("values"), Kind.ALL, child -> holderSet(child, true), allowEmpty, "and holder set values");
                default:
                    throw new IllegalArgumentException("No 1.12 mapping for centrifuge item holder set " + type);
            }
        }
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && value.getAsString().startsWith("#")) {
            return new CentrifugeIngredient(Kind.TAG, MachineRecipeData.identifier(
                    new JsonPrimitive(value.getAsString().substring(1)), "ingredient tag"));
        }
        return item(value);
    }

    private static boolean nonEmptyArray(@Nullable JsonElement value) {
        return value != null && value.isJsonArray() && value.getAsJsonArray().size() != 0;
    }

    private static CentrifugeIngredient list(JsonElement value, Kind kind, Function<JsonElement, CentrifugeIngredient> read,
                                             boolean allowEmpty, String field) {
        if (value == null || !value.isJsonArray() || (!allowEmpty && !nonEmptyArray(value))) {
            throw new IllegalArgumentException("Expected " + (allowEmpty ? "an array" : "a non-empty array") + " for " + field);
        }
        List<CentrifugeIngredient> entries = new ArrayList<>();
        for (JsonElement child : value.getAsJsonArray()) entries.add(read.apply(child));
        return new CentrifugeIngredient(kind, entries);
    }

    private static CentrifugeIngredient item(JsonElement value) {
        return new CentrifugeIngredient(Kind.ITEM, MachineRecipeData.identifier(value, "ingredient item"));
    }

    Predicate<ItemStack> bind(Function<ResourceLocation, Predicate<ItemStack>> resolve,
                              Function<ResourceLocation, Predicate<ItemStack>> resolveTag) {
        if (kind == Kind.ITEM) return resolve.apply(id);
        if (kind == Kind.TAG) return resolveTag.apply(id);
        if (kind == Kind.CUSTOM_DISPLAY) return children.get(0).bind(resolve, resolveTag);
        if (kind == Kind.BEE_JAR) {
            // Like the donor's ingredient, contribute no bare item holder to JEI. Empty
            // or visual-only jars are not valid witnesses for a capture predicate.
            ResourceLocation species = id == null ? null : RecipeEntityTags.legacyId(id);
            if (species != null && !ForgeRegistries.ENTITIES.containsKey(species)) return stack -> false;
            return new BeeJarIngredient(species)::apply;
        }
        // An empty holder set, including an AND with no operands, matches nothing.
        if (children.isEmpty()) return stack -> false;
        // Resolve every leaf, even if another branch makes it redundant for matching.
        List<Predicate<ItemStack>> matches = new ArrayList<>(children.size());
        for (CentrifugeIngredient child : children) matches.add(child.bind(resolve, resolveTag));
        if (kind == Kind.DIFFERENCE) return stack -> matches.get(0).test(stack) && !matches.get(1).test(stack);
        boolean all = kind == Kind.ALL;
        return stack -> {
            for (Predicate<ItemStack> match : matches) if (match.test(stack) != all) return !all;
            return all;
        };
    }
}
