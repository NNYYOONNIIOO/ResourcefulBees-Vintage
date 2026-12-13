package com.teamresourceful.resourcefulbees.mutation;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Decodes the 26.3 recipe subset implemented by the existing Forge MutationAction. */
final class MutationRecipeData {
    static final String TYPE = ResourcefulBees.MOD_ID + ":mutation";
    private static final Pattern ID = Pattern.compile("(?:[a-z0-9_.-]*:)?[a-z0-9/._-]+");
    private static final Pattern HEX_RGB = Pattern.compile("(?:#|0[xX])[0-9a-fA-F]{1,6}");

    final int baseColor;
    final int topColor;
    final List<Entry> entries;

    private MutationRecipeData(int baseColor, int topColor, List<Entry> entries) {
        this.baseColor = baseColor;
        this.topColor = topColor;
        this.entries = Collections.unmodifiableList(entries);
    }

    static boolean isMutation(@Nullable JsonObject data) {
        JsonElement type = data == null ? null : data.get("type");
        return isString(type) && TYPE.equals(type.getAsString());
    }

    static void validateType(@Nullable JsonObject data) {
        identifier(data == null ? null : data.get("type"), "type");
    }

    static MutationRecipeData read(JsonObject data) {
        if (!isMutation(data)) throw new IllegalArgumentException("Expected type " + TYPE);
        int base = color(data.get("pollenBaseColor"), "pollenBaseColor", MutationRecipes.DEFAULT_BASE);
        int top = color(data.get("pollenTopColor"), "pollenTopColor", MutationRecipes.DEFAULT_TOP);
        List<Entry> entries = new ArrayList<>();
        Set<JsonObject> inputs = new HashSet<>();
        for (JsonElement element : array(data.get("mutations"), "mutations")) {
            JsonObject raw = object(element, "mutation entry");
            JsonObject input = action(raw.get("input"), true);
            if (!inputs.add(input)) throw new IllegalArgumentException("Duplicate mutation input " + input);
            List<JsonObject> outputs = new ArrayList<>();
            double total = 0;
            for (JsonElement result : array(raw.get("outputs"), "outputs")) {
                JsonObject output = action(result, false);
                outputs.add(output);
                double weight = output.get("weight").getAsDouble();
                if (weight == 0) continue;
                double next = total + weight;
                if (!Double.isFinite(next) || next <= total) {
                    throw new IllegalArgumentException("Cannot represent cumulative mutation output weights");
                }
                total = next;
            }
            if (total == 0) throw new IllegalArgumentException("Mutation entry has no positive output weight");
            entries.add(new Entry(input, outputs, total));
        }
        return new MutationRecipeData(base, top, entries);
    }

    private static JsonObject action(@Nullable JsonElement element, boolean input) {
        JsonObject data = object(element, input ? "input" : "output");
        String kind = text(data.get("type"), "action type");
        JsonObject action = new JsonObject();
        action.addProperty("type", kind);
        action.addProperty("chance", number(data.get("chance"), "chance", 1, 1));
        action.addProperty("weight", number(data.get("weight"), "weight", 10, Double.MAX_VALUE));
        if ("fluid".equals(kind)) {
            action.addProperty(kind, actionId(data.get(kind), "fluid"));
            return action;
        }
        if (!"block".equals(kind) && !"item".equals(kind) && !"entity".equals(kind)) {
            throw new IllegalArgumentException("Unsupported mutation action " + kind);
        }
        JsonObject source = object(data.get(kind), kind);
        JsonObject predicate = new JsonObject();
        String key = "entity".equals(kind) ? "type" : "id";
        String id = actionId(source.get(key), kind + "." + key);
        predicate.addProperty(key, id);
        action.add(kind, predicate);
        for (Map.Entry<String, JsonElement> property : source.entrySet()) {
            String field = property.getKey();
            if (field.equals(key)) continue;
            JsonElement value = property.getValue();
            if ("item".equals(kind) && "count".equals(field)) {
                readCount(value, predicate);
            } else if ("entity".equals(kind) && "nbt".equals(field)) {
                predicate.add(field, entityTag(value, id));
            } else if ("block".equals(kind) && "components".equals(field)) {
                JsonObject components = object(value, "block.components");
                if (input || !components.entrySet().isEmpty()) {
                    predicate.add(field, containerLoot(components, id, input));
                }
            } else if (!(value.isJsonObject() && value.getAsJsonObject().entrySet().isEmpty()
                    && ("block".equals(kind) && "properties".equals(field)
                    || "item".equals(kind) && ("durability".equals(field) || "components".equals(field))))) {
                // The codec also encodes unrestricted properties/bounds as empty objects.
                throw new IllegalArgumentException("Unsupported mutation predicate field " + kind + "." + field);
            }
        }
        return action;
    }

    private static void readCount(JsonElement value, JsonObject predicate) {
        if (value.isJsonObject()) {
            JsonObject bounds = value.getAsJsonObject();
            if (bounds.entrySet().isEmpty()) return;
            if (bounds.entrySet().size() != 2 || !bounds.has("min") || !bounds.has("max")) {
                throw new IllegalArgumentException("Only exact item.count bounds are supported");
            }
            int min = integer(bounds.get("min"), "item.count.min", Integer.MAX_VALUE);
            if (min != integer(bounds.get("max"), "item.count.max", Integer.MAX_VALUE)) {
                throw new IllegalArgumentException("Only exact item.count bounds are supported");
            }
            predicate.addProperty("count", min);
        } else {
            predicate.addProperty("count", integer(value, "item.count", Integer.MAX_VALUE));
        }
    }

    private static JsonObject entityTag(JsonElement value, String id) {
        JsonObject result = new JsonObject();
        for (Map.Entry<String, JsonElement> property : object(value, "entity.nbt").entrySet()) {
            String key = property.getKey();
            JsonElement entry = property.getValue();
            if ("minecraft:mooshroom".equals(id) && "Type".equals(key) && "brown".equals(text(entry, "entity.nbt.Type"))) {
                result.addProperty(key, "brown");
            } else if ("minecraft:hoglin".equals(id) && "IsImmuneToZombification".equals(key)) {
                // The 26.3 NBT codec decodes true as a byte and encodes it back as 1.
                boolean immune = entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isBoolean()
                        ? entry.getAsBoolean() : integer(entry, "entity.nbt." + key, 1) == 1;
                result.addProperty(key, immune);
            } else {
                throw new IllegalArgumentException("Unsupported mutation entity NBT " + key + " for " + id);
            }
        }
        return result;
    }

    private static JsonObject containerLoot(JsonObject components, String id, boolean input) {
        String key = "minecraft:container_loot";
        if (!"minecraft:chest".equals(id) || components.entrySet().size() != 1 || !components.has(key)) {
            throw new IllegalArgumentException("Only minecraft:container_loot on a chest is supported");
        }
        JsonObject container = object(components.get(key), key);
        boolean seeded = container.has("seed");
        if (!container.has("loot_table") || container.entrySet().size() != (seeded ? 2 : 1)) {
            throw new IllegalArgumentException("Unsupported container loot fields");
        }
        JsonObject normalized = new JsonObject();
        normalized.addProperty("loot_table", actionId(container.get("loot_table"), "loot_table"));
        if (seeded) {
            long seed = lootSeed(container.get("seed"));
            // Omitted and explicit zero are the same predicate for duplicate-input detection.
            if (!input || seed != 0L) normalized.addProperty("seed", seed);
        }
        JsonObject result = new JsonObject();
        result.add(key, normalized);
        return result;
    }

    private static long lootSeed(JsonElement value) {
        if (isNumber(value)) {
            try {
                return value.getAsBigDecimal().longValueExact();
            } catch (ArithmeticException | NumberFormatException invalid) {
                // Reject fractional and overflowing numbers rather than silently changing the seed.
            }
        }
        throw new IllegalArgumentException("minecraft:container_loot.seed must be a signed 64-bit integer");
    }

    private static String actionId(@Nullable JsonElement value, String field) {
        String id = identifier(value, field);
        // MutationAction's 1.12 one-argument ResourceLocation would replace this namespace.
        if (id.indexOf(':') == 1) throw new IllegalArgumentException("One-letter action namespace in " + field);
        return id;
    }

    private static String identifier(@Nullable JsonElement value, String field) {
        String id = text(value, field);
        if (!ID.matcher(id).matches()) throw new IllegalArgumentException("Invalid identifier in " + field + ": " + id);
        int colon = id.indexOf(':');
        return colon > 0 ? id : "minecraft:" + id.substring(colon + 1);
    }

    private static int color(@Nullable JsonElement value, String field, int fallback) {
        if (value == null) return fallback;
        if (value.isJsonObject()) {
            JsonObject channels = value.getAsJsonObject();
            // Upstream PollenTintSource uses the opaque value, so alpha is not stored.
            if (channels.has("a")) integer(channels.get("a"), field + ".a", 255);
            return (colorChannel(channels, field, "r") << 16)
                    | (colorChannel(channels, field, "g") << 8)
                    | colorChannel(channels, field, "b");
        }
        if (isString(value) && HEX_RGB.matcher(value.getAsString()).matches()) {
            return Integer.decode(value.getAsString());
        }
        return integer(value, field, 0xFFFFFF);
    }

    private static int colorChannel(JsonObject channels, String field, String name) {
        JsonElement value = channels.get(name);
        return value == null ? 255 : integer(value, field + "." + name, 255);
    }

    private static int integer(@Nullable JsonElement value, String field, int maximum) {
        if (isNumber(value)) {
            try {
                int number = value.getAsBigDecimal().intValueExact();
                if (number >= 0 && number <= maximum) return number;
            } catch (ArithmeticException | NumberFormatException invalid) {
                // Reject narrowing that would change a predicate or color.
            }
        }
        throw new IllegalArgumentException(field + " must be an integer in [0, " + maximum + "]");
    }

    private static double number(@Nullable JsonElement value, String field, double fallback, double maximum) {
        if (value == null) return fallback;
        if (isNumber(value)) {
            double number = value.getAsDouble();
            if (number >= 0 && number <= maximum) return number == 0 ? 0 : number;
        }
        throw new IllegalArgumentException(field + " must be a number in [0, " + maximum + "]");
    }

    private static boolean isNumber(@Nullable JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber();
    }

    private static boolean isString(@Nullable JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
    }

    private static String text(@Nullable JsonElement value, String field) {
        if (isString(value)) return value.getAsString();
        throw new IllegalArgumentException("Expected a string in " + field);
    }

    private static JsonObject object(@Nullable JsonElement value, String field) {
        if (value != null && value.isJsonObject()) return value.getAsJsonObject();
        throw new IllegalArgumentException("Expected an object in " + field);
    }

    private static JsonArray array(@Nullable JsonElement value, String field) {
        if (value != null && value.isJsonArray()) return value.getAsJsonArray();
        throw new IllegalArgumentException("Expected an array in " + field);
    }

    static final class Entry {
        final JsonObject input;
        final List<JsonObject> outputs;
        final double total;

        private Entry(JsonObject input, List<JsonObject> outputs, double total) {
            this.input = input;
            this.outputs = Collections.unmodifiableList(outputs);
            this.total = total;
        }
    }
}
