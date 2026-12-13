package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;

/** The optional item registration in a 26.3 honeycomb definition, independent of its output variations. */
public final class HoneycombDefinition {
    private final ResourceLocation id, itemId;
    @Nullable private final ResourceLocation blockId;
    private final LegacyColor tint;
    private final boolean edible, enchanted;

    private HoneycombDefinition(ResourceLocation id, JsonObject data) {
        this.id = id;
        itemId = withSuffix(id, "_honeycomb");
        blockId = flag(data, "block", true) ? withSuffix(id, "_honeycomb_block") : null;
        tint = readTint(data);
        edible = flag(data, "edible", true);
        enchanted = flag(data, "enchanted", false);
    }

    @Nullable public static HoneycombDefinition load(BundledDefaults defaults, ResourceLocation id) {
        JsonObject raw = defaults.definition(BundledDefaults.Kind.HONEYCOMB, id)
                .orElseThrow(() -> new IllegalArgumentException("Unknown honeycomb definition " + id));
        if (!raw.has("honeycomb")) return null;
        try { return new HoneycombDefinition(id, raw.getAsJsonObject("honeycomb")); }
        catch (RuntimeException invalid) { throw new IllegalArgumentException("Invalid honeycomb registration " + id, invalid); }
    }

    private static ResourceLocation withSuffix(ResourceLocation id, String suffix) {
        return new ResourceLocation(id.getResourceDomain(), id.getResourcePath() + suffix);
    }

    private static LegacyColor readTint(JsonObject data) {
        try {
            return LegacyColor.decode(data.get("color"));
        } catch (IllegalArgumentException invalid) {
            // HoneycombDefinition's fieldOf(...).orElse(DEFAULT) also covers invalid shapes.
            return LegacyColor.WHITE;
        }
    }

    private static boolean flag(JsonObject o, String key, boolean fallback) {
        JsonElement field = o.get(key);
        // Each 26.3 Codec.BOOL.fieldOf(...).orElse(...) falls back without coercing other shapes.
        return field != null && field.isJsonPrimitive() && field.getAsJsonPrimitive().isBoolean()
                ? field.getAsBoolean() : fallback;
    }

    public ResourceLocation id() { return id; }
    public ResourceLocation itemId() { return itemId; }
    @Nullable public ResourceLocation blockId() { return blockId; }
    public LegacyColor tint() { return tint; }
    public boolean edible() { return edible; }
    public boolean enchanted() { return enchanted; }
}
