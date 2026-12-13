package com.teamresourceful.resourcefulbees.commands;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;

/** TradeData's authoring fields projected to the current 26.3 VillagerTrade codec. */
final class GenerateTradeJson {
    private GenerateTradeJson() {}

    static JsonObject create(JsonObject data, JsonObject result, int min, int max) {
        JsonObject trade = new JsonObject();
        trade.add("wants", cost(GenerateContent.GOLD_ROSE.toString(), uniform(min, max)));
        JsonElement secondary = data.get("secondaryItem");
        if (secondary != null && !secondary.isJsonNull()) {
            String item = secondary.getAsString();
            int colon = item.indexOf(':');
            ResourceLocation id = colon < 0 ? new ResourceLocation("minecraft", item)
                    : new ResourceLocation(item.substring(0, colon), item.substring(colon + 1));
            if (!"minecraft:air".equals(id.toString())) {
                trade.add("additional_wants", cost(id.toString(), provider(data, "secondaryItemCost", uniform(1, 4))));
            }
        }
        trade.add("gives", result);
        addNonDefault(trade, "max_uses", provider(data, "maxTrades", new JsonPrimitive(8)), 4);
        addNonDefault(trade, "xp", provider(data, "xp", new JsonPrimitive(3)), 1);
        addNonDefault(trade, "reputation_discount", provider(data, "reputationDiscount", new JsonPrimitive(0.05F)), 0);
        JsonObject setCount = new JsonObject();
        setCount.add("count", provider(data, "amount", new JsonPrimitive(1)));
        setCount.addProperty("type", "minecraft:set_count");
        trade.add("given_item_modifier", setCount);
        return trade;
    }

    static JsonObject createComb(JsonObject data, JsonObject result, int min, int max) {
        JsonObject normalized = new JsonObject();
        data.entrySet().forEach(field -> {
            String key = field.getKey();
            JsonElement value = field.getValue();
            normalized.add(key, "amount".equals(key) || "secondaryItemCost".equals(key)
                    ? inlineUniformConstants(value) : value);
        });
        return create(normalized, result, min, max);
    }

    private static JsonElement inlineUniformConstants(JsonElement value) {
        if (!value.isJsonObject()) return value;
        JsonObject range = value.getAsJsonObject();
        if (range.entrySet().size() != 3 || !vanillaType(range, "uniform")) return value;
        JsonElement rawMin = range.get("min"), rawMax = range.get("max");
        JsonElement min = literalBound(rawMin), max = literalBound(rawMax);
        if (min == null || max == null || (min == rawMin && max == rawMax)) return value;

        // 26.3's uniform bounds are providers, but the codec writes direct constants inline.
        // Leave other providers untouched; the legacy reader retains its existing validation.
        JsonObject normalized = new JsonObject();
        normalized.add("min", min);
        normalized.add("max", max);
        normalized.addProperty("type", "minecraft:uniform");
        return normalized;
    }

    @Nullable private static JsonElement literalBound(@Nullable JsonElement value) {
        if (value != null && value.isJsonObject()) {
            JsonObject constant = value.getAsJsonObject();
            if (constant.entrySet().size() != 2 || !vanillaType(constant, "constant")) return null;
            value = constant.get("value");
        }
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value : null;
    }

    private static boolean vanillaType(JsonObject provider, String name) {
        JsonElement type = provider.get("type");
        if (type == null || !type.isJsonPrimitive() || !type.getAsJsonPrimitive().isString()) return false;
        String id = type.getAsString();
        return name.equals(id) || ("minecraft:" + name).equals(id);
    }

    @Nullable static JsonObject fromSection(@Nullable JsonObject section) {
        JsonElement trade = section == null ? null : section.get("tradeData");
        return trade != null && trade.isJsonObject() ? trade.getAsJsonObject() : null;
    }

    static JsonObject uniform(int min, int max) {
        JsonObject value = new JsonObject();
        value.addProperty("min", min);
        value.addProperty("max", max);
        value.addProperty("type", "minecraft:uniform");
        return value;
    }

    private static JsonObject cost(String item, JsonElement count) {
        JsonObject cost = new JsonObject();
        cost.addProperty("id", item);
        addNonDefault(cost, "count", count, 1);
        return cost;
    }

    private static void addNonDefault(JsonObject object, String key, JsonElement value, int defaultValue) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || value.getAsDouble() != defaultValue) {
            object.add(key, value);
        }
    }

    private static JsonElement provider(JsonObject data, String key, JsonElement fallback) {
        // JsonOps treats a null authoring field as absent in the donor's TradeData codec.
        JsonElement value = data.get(key);
        return value == null || value.isJsonNull() ? fallback : provider(value, key);
    }

    private static JsonElement provider(JsonElement value, String field) {
        if (value.isJsonPrimitive() && !value.getAsJsonPrimitive().isBoolean()) return value;
        if (value.isJsonObject()) {
            JsonObject object = value.getAsJsonObject();
            if (!object.has("type") && object.has("min") && object.has("max") && object.entrySet().size() == 2) {
                // Bundled definitions still author ranges without a discriminator. Don't lose the specified values.
                JsonObject result = new JsonObject();
                result.add("min", provider(object.get("min"), field + ".min"));
                result.add("max", provider(object.get("max"), field + ".max"));
                result.addProperty("type", "minecraft:uniform");
                return result;
            }
            if (object.has("type") && object.get("type").isJsonPrimitive() && object.getAsJsonPrimitive("type").isString()) {
                if ("minecraft:constant".equals(object.get("type").getAsString()) && object.has("value")) {
                    return provider(object.get("value"), field + ".value");
                }
                // Other explicitly typed providers are data, not executable provider implementations in this port.
                return object;
            }
        }
        throw new IllegalArgumentException("Invalid trade number provider for " + field + ": " + value);
    }
}
