package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonElement;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** An upstream RegistryPredicate: a single tag or a list of explicit registry IDs. */
public final class BeeSelector {
    private final Set<ResourceLocation> ids;
    private final ResourceLocation tag;
    private final Map<ResourceLocation, Integer> blockVariants;

    private BeeSelector(Set<ResourceLocation> ids, @Nullable ResourceLocation tag) {
        this.ids = Collections.unmodifiableSet(ids);
        this.tag = tag;
        // Flower searches visit many positions. Parse the legacy suffix just once per selector.
        Map<ResourceLocation, Integer> masks = new HashMap<>();
        for (ResourceLocation id : ids) {
            int meta = LegacyItemIds.variant(id);
            if (meta >= 0 && meta < 16) masks.merge(LegacyItemIds.baseId(id), 1 << meta, (a, b) -> a | b);
        }
        blockVariants = masks.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(masks);
    }

    public static BeeSelector read(@Nullable JsonElement value, @Nullable String defaultId) {
        Set<ResourceLocation> ids = new LinkedHashSet<>();
        if (value == null) {
            if (defaultId != null) ids.add(parseId(defaultId));
        } else if (value.isJsonArray()) {
            for (JsonElement entry : value.getAsJsonArray()) ids.add(id(entry));
        } else if (text(value).startsWith("#")) {
            String key = text(value).substring(1);
            if (key.isEmpty()) throw new IllegalArgumentException("Empty selector tag");
            return new BeeSelector(ids, parseId(key));
        } else {
            ids.add(id(value));
        }
        return new BeeSelector(ids, null);
    }

    private static ResourceLocation id(JsonElement value) {
        String id = text(value);
        if (id.isEmpty() || id.startsWith("#")) throw new IllegalArgumentException("Expected registry ID, got " + id);
        return parseId(id);
    }

    public static ResourceLocation parseId(String value) {
        // The one-argument 1.12 constructor treats one-letter namespaces as minecraft.
        int colon = value.indexOf(':');
        return colon < 0 ? new ResourceLocation("minecraft", value)
                : new ResourceLocation(value.substring(0, colon), value.substring(colon + 1));
    }

    private static String text(JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected a registry ID or #tag, got " + value);
        }
        return value.getAsString();
    }

    int blockVariantMask(ResourceLocation id) { return blockVariants.getOrDefault(id, 0); }
    public Set<ResourceLocation> ids() { return ids; }
    public Optional<ResourceLocation> tag() { return Optional.ofNullable(tag); }
    public boolean isEmpty() { return ids.isEmpty() && tag == null; }
}
