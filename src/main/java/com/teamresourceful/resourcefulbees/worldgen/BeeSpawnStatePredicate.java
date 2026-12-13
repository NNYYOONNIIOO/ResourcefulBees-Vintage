package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntPredicate;

/** The 26.3 state predicate shared by the block and fluid spawn constraints. */
final class BeeSpawnStatePredicate {
    private static final BeeSpawnStatePredicate ANY = new BeeSpawnStatePredicate(Collections.emptyList());
    private final List<PropertyMatcher> properties;

    private BeeSpawnStatePredicate(List<PropertyMatcher> properties) {
        this.properties = Collections.unmodifiableList(properties);
    }

    /** Reads an optional state field. Both donor matcher forms are projected; malformed JSON is invalid, not unsupported. */
    static BeeSpawnStatePredicate parse(@Nullable JsonElement value, String field) {
        // JsonOps treats nulls in optional fields (state, min, max) as absent, not null map entries.
        if (value == null || value.isJsonNull()) return ANY;
        JsonObject json = BeeSpawnRules.object(value, field);
        if (json.size() == 0) return ANY;
        List<PropertyMatcher> properties = new ArrayList<>(json.size());
        for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
            String name = entry.getKey();
            String path = field + "." + name;
            JsonElement constraint = entry.getValue();
            if (constraint.isJsonPrimitive() && constraint.getAsJsonPrimitive().isString()) {
                properties.add(new PropertyMatcher(name, constraint.getAsString(), null, null));
            } else if (constraint.isJsonObject()) {
                // The donor range codec ignores other keys. An unbounded range still requires this property.
                JsonObject range = constraint.getAsJsonObject();
                properties.add(new PropertyMatcher(name, null, bound(range.get("min"), path + ".min"),
                        bound(range.get("max"), path + ".max")));
            } else {
                throw new IllegalArgumentException(path + " must be a string or min/max object");
            }
        }
        return new BeeSpawnStatePredicate(properties);
    }

    boolean matches(IBlockState state) {
        if (properties.isEmpty()) return true;
        BlockStateContainer definition = state.getBlock().getBlockState();
        for (PropertyMatcher matcher : properties) {
            IProperty<?> property = definition.getProperty(matcher.name);
            if (property == null || !matcher.matches(state.getValue(property), text -> property.parseValue(text).orNull())) {
                return false;
            }
        }
        return true;
    }

    /** The callbacks take the property name, and for parsing, its serialized value. Null means missing or invalid. */
    boolean matches(Function<String, Comparable<?>> values, BiFunction<String, String, Comparable<?>> parseValue) {
        for (PropertyMatcher matcher : properties) {
            if (!matcher.matches(values.apply(matcher.name), text -> parseValue.apply(matcher.name, text))) return false;
        }
        return true;
    }

    @Nullable
    private static String bound(@Nullable JsonElement value, String field) {
        if (value == null || value.isJsonNull()) return null;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(field + " must be a string");
        }
        return value.getAsString();
    }

    @SuppressWarnings("unchecked")
    private static boolean compare(Comparable<?> actual, @Nullable Comparable<?> expected, IntPredicate accepts) {
        if (expected == null) return false;
        // A property's parser returns its own value type. A mismatched virtual parser cannot satisfy it.
        try {
            return accepts.test(((Comparable<Object>) actual).compareTo(expected));
        } catch (ClassCastException incompatible) {
            return false;
        }
    }

    private static final class PropertyMatcher {
        final String name;
        @Nullable final String exact, min, max;

        PropertyMatcher(String name, @Nullable String exact, @Nullable String min, @Nullable String max) {
            this.name = name;
            this.exact = exact;
            this.min = min;
            this.max = max;
        }

        boolean matches(@Nullable Comparable<?> actual, Function<String, Comparable<?>> parseValue) {
            if (actual == null) return false;
            if (exact != null) return compare(actual, parseValue.apply(exact), order -> order == 0);
            return (min == null || compare(actual, parseValue.apply(min), order -> order >= 0))
                    && (max == null || compare(actual, parseValue.apply(max), order -> order <= 0));
        }
    }
}
