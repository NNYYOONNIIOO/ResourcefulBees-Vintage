package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.solidification.MachineRecipeData;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.FMLLog;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** RecipeMap's default 26.3 file order and NeoForge's per-ID priority overrides. */
public final class LegacyRecipeOrder {
    static final String PRIORITY_FILE = "data/neoforge/recipe_priorities.json";
    // The resource list compares paths before namespaces, before stripping the JSON extension.
    public static final Comparator<ResourceLocation> FILE_ORDER = Comparator
            .comparing((ResourceLocation id) -> id.getResourcePath() + ".json")
            .thenComparing(ResourceLocation::getResourceDomain);

    private LegacyRecipeOrder() {}

    static Comparator<ResourceLocation> prepare(List<LegacyDataPacks.Resource> layers) {
        Map<ResourceLocation, Integer> scores = new HashMap<>();
        for (LegacyDataPacks.Resource resource : layers) {
            try {
                JsonObject json = resource.object();
                JsonElement replace = json.get("replace");
                if (replace != null) {
                    if (!replace.isJsonPrimitive()) throw new IllegalArgumentException("Invalid replace flag");
                    if (replace.getAsBoolean()) scores.clear();
                }
                for (Map.Entry<String, JsonElement> entry : MachineRecipeData.object(json.get("entries"), "entries").entrySet()) {
                    ResourceLocation id = MachineRecipeData.identifier(new JsonPrimitive(entry.getKey()), "recipe priority");
                    scores.put(id, entry.getValue().getAsInt());
                }
            } catch (RuntimeException invalid) {
                // NeoForge logs the bad layer and keeps mutations made before its failing entry.
                FMLLog.log.warn("Cannot read recipe priorities in {}: {}", resource.source(), invalid.toString());
            }
        }
        return scores.isEmpty() ? FILE_ORDER : Comparator
                .comparingInt((ResourceLocation id) -> scores.getOrDefault(id, 0)).reversed()
                .thenComparing(FILE_ORDER);
    }
}
