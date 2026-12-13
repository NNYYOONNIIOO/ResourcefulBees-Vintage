package com.teamresourceful.resourcefulbees.solidification;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraftforge.fluids.Fluid;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Binds a finite HolderSet intersection in the chamber's simple fluid ingredient. */
final class SolidificationFluidIngredient {
    private static final JsonPrimitive AND = new JsonPrimitive("neoforge:and");
    private static final JsonPrimitive OR = new JsonPrimitive("neoforge:or");
    private static final int MAX_DEPTH = 64;

    private final MachineRecipeData data;
    private boolean tagDependent;

    private SolidificationFluidIngredient(MachineRecipeData data) { this.data = data; }

    static Set<Fluid> read(MachineRecipeData data, JsonElement value) {
        if (value == null || !value.isJsonObject() || value.getAsJsonObject().has("neoforge:ingredient_type")
                || !AND.equals(value.getAsJsonObject().get("type"))) return data.fluids(value);

        SolidificationFluidIngredient binding = new SolidificationFluidIngredient(data);
        Set<Fluid> matches = binding.holders(value, 0);
        // SimpleFluidIngredient rejects empty immediately-resolvable sets, not tag-dependent sets.
        if (matches.isEmpty() && !binding.tagDependent) throw new IllegalArgumentException("Empty fluid holder intersection");
        return Collections.unmodifiableSet(matches);
    }

    private Set<Fluid> holders(JsonElement value, int depth) {
        if (!value.isJsonObject()) {
            // Raw holder sets inside an intersection can be empty; the simple ingredient checks the whole set.
            if (value.isJsonArray() && value.getAsJsonArray().size() == 0) return Collections.emptySet();
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() && value.getAsString().startsWith("#")) {
                tagDependent = true;
            }
            return data.fluids(value);
        }
        if (depth >= MAX_DEPTH) throw new IllegalArgumentException("Nested fluid holder sets are too deep");
        JsonObject set = value.getAsJsonObject();
        JsonElement type = set.get("type");
        if (set.has("neoforge:ingredient_type") || (!AND.equals(type) && !OR.equals(type))) {
            throw new IllegalArgumentException("Expected a fluid holder set in neoforge:and");
        }
        JsonElement values = set.get("values");
        if (values == null || !values.isJsonArray()) throw new IllegalArgumentException("Expected a list for holder set values");
        if (OR.equals(type)) {
            // CompositeHolderSet.homogenize encodes a non-object child as a singleton OR.
            if (values.getAsJsonArray().size() != 1) throw new IllegalArgumentException("Expected a singleton holder set wrapper");
            return holders(values.getAsJsonArray().get(0), depth + 1);
        }
        Set<Fluid> intersection = Collections.newSetFromMap(new IdentityHashMap<>());
        boolean first = true;
        for (JsonElement member : values.getAsJsonArray()) {
            // Resolve every operand, even if an earlier one made the intersection empty.
            Set<Fluid> resolved = holders(member, depth + 1);
            if (first) intersection.addAll(resolved);
            else intersection.retainAll(resolved);
            first = false;
        }
        return intersection;
    }
}
