package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeSelector;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Read-only access to the coordinator's already resolved entity-type tags for server bee AI. */
public final class EntityFlowerTags {
    private static volatile Supplier<Map<ResourceLocation, Set<ResourceLocation>>> serverSnapshot = Collections::emptyMap;

    private EntityFlowerTags() {}

    /**
     * Bind once to a read of the current published server snapshot, not to a map captured at reload time.
     * The supplier runs only on the logical server; return immutable, legacy registry IDs (or an empty map
     * when no server snapshot is active). This hook does not load or publish tags and is not used by clients.
     */
    public static void bindServerSnapshot(Supplier<Map<ResourceLocation, Set<ResourceLocation>>> snapshot) {
        serverSnapshot = Objects.requireNonNull(snapshot, "snapshot");
    }

    static boolean matches(BeeSelector selector, @Nullable ResourceLocation legacyType) {
        if (legacyType == null) return false;
        ResourceLocation tag = selector.tag().orElse(null);
        if (tag != null) {
            Set<ResourceLocation> members = serverSnapshot.get().get(tag);
            return members != null && members.contains(legacyType);
        }
        for (ResourceLocation id : selector.ids()) {
            if (RecipeEntityTags.legacyId(id).equals(legacyType)) return true;
        }
        return false;
    }
}
