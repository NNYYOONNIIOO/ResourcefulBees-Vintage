package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeConditions.Context;
import net.minecraftforge.fml.common.Loader;

import javax.annotation.Nullable;
import java.util.function.Predicate;

/** The NeoForge 26.3 conditional registry envelope, limited to inputs this projection can establish. */
final class BeeSpawnModifierConditions {
    private static final String CONDITIONS = "neoforge:conditions";
    private static final String VALUE = "neoforge:value";
    private static final int MAX_DEPTH = 64;

    private BeeSpawnModifierConditions() {}

    @Nullable
    static JsonObject select(JsonObject modifier, Context context) {
        return select(modifier, context, Loader::isModLoaded);
    }

    @Nullable
    static JsonObject select(JsonObject modifier, Predicate<String> modLoaded) {
        return select(modifier, Context.withoutTags(), modLoaded);
    }

    @Nullable
    private static JsonObject select(JsonObject modifier, Context context, Predicate<String> modLoaded) {
        JsonElement conditions = modifier.get(CONDITIONS);
        if (conditions == null || conditions.isJsonNull()) return modifier;
        if (!group(conditions, CONDITIONS, context, modLoaded, true, 0)) return null;
        JsonElement value = modifier.get(VALUE);
        return value == null || value.isJsonNull() ? modifier : BeeSpawnRules.object(value, VALUE);
    }

    private static boolean group(@Nullable JsonElement raw, String path, Context context,
                                 Predicate<String> modLoaded, boolean all, int depth) {
        JsonArray values = list(raw, path);
        boolean result = all;
        for (int i = 0; i < values.size(); i++) {
            // ConditionalOps decodes the entire condition tree before testing it. Do not let a
            // short-circuit or a negation turn an unknown or invalid condition into a known result.
            boolean match = test(values.get(i), path + "[" + i + "]", context, modLoaded, depth);
            result = all ? result && match : result || match;
        }
        return result;
    }

    private static boolean test(@Nullable JsonElement raw, String path, Context context,
                                Predicate<String> modLoaded, int depth) {
        if (depth >= MAX_DEPTH) throw new IllegalArgumentException(path + " exceeds the legacy condition nesting limit");
        JsonObject condition = BeeSpawnRules.object(raw, path);
        String typePath = path + ".type";
        String type = BeeSpawnRules.location(condition.get("type"), typePath).toString();
        switch (type) {
            case "neoforge:always": return true;
            case "neoforge:never": return false;
            case "neoforge:mod_loaded": return modLoaded.test(BeeSpawnRules.string(condition.get("modid"), path + ".modid"));
            case "neoforge:not": return !test(condition.get("value"), path + ".value", context, modLoaded, depth + 1);
            case "neoforge:and": return group(condition.get("values"), path + ".values", context, modLoaded, true, depth + 1);
            case "neoforge:or": return group(condition.get("values"), path + ".values", context, modLoaded, false, depth + 1);
            case "neoforge:feature_flags_enabled": return featureFlags(condition.get("flags"), path + ".flags");
            case "neoforge:registered": return context.registered(condition, path);
            case "neoforge:tag_empty": return context.tagEmpty(condition, path);
            default: throw new IllegalArgumentException(typePath + ": unsupported condition " + type);
        }
    }

    private static boolean featureFlags(@Nullable JsonElement raw, String path) {
        JsonArray flags = list(raw, path);
        if (flags.size() == 0) throw new IllegalArgumentException(path + " must be non-empty");
        // ResourceManagerRegistryLoadTask uses FeatureFlags.VANILLA_SET for this registry on 26.3.
        boolean enabled = true;
        for (int i = 0; i < flags.size(); i++) {
            String flagPath = path + "[" + i + "]";
            String flag = BeeSpawnRules.location(flags.get(i), flagPath).toString();
            switch (flag) {
                case "minecraft:vanilla": break;
                case "minecraft:trade_rebalance":
                case "minecraft:redstone_experiments":
                case "minecraft:minecart_improvements": enabled = false; break;
                default: throw new IllegalArgumentException(flagPath + ": unknown 26.3 feature flag " + flag);
            }
        }
        return enabled;
    }

    private static JsonArray list(@Nullable JsonElement raw, String path) {
        if (raw == null || !raw.isJsonArray()) throw new IllegalArgumentException(path + " must be a list");
        return raw.getAsJsonArray();
    }
}
