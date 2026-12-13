package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** The combat/v1 codec: species attributes override, not replace, the base bee attributes. */
public final class BeeCombat {
    public final boolean passive;
    public final boolean removeStingerOnAttack;
    public final boolean inflictsPoison;
    public final boolean invulnerable;
    public final Map<ResourceLocation, Double> attributes;

    BeeCombat(JsonObject raw) {
        passive = flag(raw, "isPassive", false);
        removeStingerOnAttack = flag(raw, "removeStingerOnAttack", true);
        inflictsPoison = flag(raw, "inflictsPoison", true);
        invulnerable = flag(raw, "isInvulnerable", false);
        Map<ResourceLocation, Double> values = new LinkedHashMap<>();
        values.put(vanilla("max_health"), 10D);
        values.put(vanilla("flying_speed"), 0.6D);
        values.put(vanilla("movement_speed"), 0.3D);
        values.put(vanilla("attack_damage"), 1D);
        values.put(vanilla("follow_range"), 48D);
        values.put(vanilla("armor"), 0D);
        values.put(vanilla("armor_toughness"), 0D);
        values.put(vanilla("attack_knockback"), 0D);
        if (raw.has("attributes")) {
            for (Map.Entry<String, JsonElement> entry : raw.getAsJsonObject("attributes").entrySet()) {
                JsonElement element = entry.getValue();
                if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
                    throw new IllegalArgumentException("Non-numeric bee attribute " + entry.getKey());
                }
                double value = element.getAsDouble();
                if (!Double.isFinite(value)) throw new IllegalArgumentException("Non-finite bee attribute " + entry.getKey());
                values.put(BeeSelector.parseId(entry.getKey()), value);
            }
        }
        attributes = Collections.unmodifiableMap(values);
    }

    private static ResourceLocation vanilla(String id) { return new ResourceLocation("minecraft", id); }

    static boolean flag(JsonObject raw, String key, boolean fallback) {
        if (!raw.has(key)) return fallback;
        JsonElement element = raw.get(key);
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("Not a boolean: " + key);
        }
        return element.getAsBoolean();
    }
}
