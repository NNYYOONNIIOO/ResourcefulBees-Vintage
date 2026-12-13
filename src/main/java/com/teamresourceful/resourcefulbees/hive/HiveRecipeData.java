package com.teamresourceful.resourcefulbees.hive;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.breeder.LegacyStackTemplate;
import com.teamresourceful.resourcefulbees.data.LegacyItemIds;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.solidification.MachineRecipeData;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Bound legacy representation of the 26.3 HiveRecipe codec. No mutable stacks escape a rule. */
final class HiveRecipeData {
    final Set<ResourceLocation> bees;
    private final Map<HiveTier, ItemStack> hive;
    private final Map<ApiaryTier, ItemStack> apiary;

    private HiveRecipeData(Set<ResourceLocation> bees, Map<HiveTier, ItemStack> hive, Map<ApiaryTier, ItemStack> apiary) {
        this.bees = Collections.unmodifiableSet(bees);
        this.hive = hive;
        this.apiary = apiary;
    }

    @Nullable static HiveRecipeData read(MachineRecipeData data, Map<ResourceLocation, ? extends Collection<ResourceLocation>> entityTags) {
        // FFD can turn its native bee feature off. There is then no native default to install.
        if (data.bundled && !ForgeRegistries.ENTITIES.containsKey(FFDEntities.BEE_ID)) return null;
        return new HiveRecipeData(bees(data.json.get("bees"), entityTags),
                outputs(data.json, "hiveCombs", HiveTier.class), outputs(data.json, "apiaryCombs", ApiaryTier.class));
    }

    @Nullable static HiveRecipeData fromVariation(ResourceLocation bee, ResourceLocation variation) {
        Map<HiveTier, ItemStack> hive = new EnumMap<>(HiveTier.class);
        Map<ApiaryTier, ItemStack> apiary = new EnumMap<>(ApiaryTier.class);
        for (HiveTier tier : HiveTier.values()) {
            ItemStack stack = PortContent.nestOutput(variation, tier);
            if (!stack.isEmpty()) hive.put(tier, stack);
        }
        for (ApiaryTier tier : ApiaryTier.values()) {
            ItemStack stack = PortContent.apiaryOutput(variation, tier);
            if (!stack.isEmpty()) apiary.put(tier, stack);
        }
        return hive.isEmpty() && apiary.isEmpty() ? null : new HiveRecipeData(Collections.singleton(bee), hive, apiary);
    }

    ItemStack hiveOutput(HiveTier tier) { return hive.getOrDefault(tier, ItemStack.EMPTY).copy(); }
    ItemStack apiaryOutput(ApiaryTier tier) { return apiary.getOrDefault(tier, ItemStack.EMPTY).copy(); }

    private static Set<ResourceLocation> bees(@Nullable JsonElement selector,
                                               Map<ResourceLocation, ? extends Collection<ResourceLocation>> tags) {
        Set<ResourceLocation> result = new LinkedHashSet<>();
        if (selector != null && selector.isJsonArray()) {
            for (JsonElement entry : selector.getAsJsonArray()) result.add(bee(MachineRecipeData.identifier(entry, "bees")));
        } else if (selector != null && selector.isJsonPrimitive() && selector.getAsJsonPrimitive().isString()
                && selector.getAsString().startsWith("#")) {
            ResourceLocation tag = MachineRecipeData.identifier(new JsonPrimitive(selector.getAsString().substring(1)), "bees tag");
            Collection<ResourceLocation> members = tags.get(tag);
            if (members == null) throw new IllegalArgumentException("Unresolved entity-type tag #" + tag + " in bees");
            for (ResourceLocation member : members) result.add(bee(member));
        } else {
            result.add(bee(MachineRecipeData.identifier(selector, "bees")));
        }
        return result;
    }

    private static ResourceLocation bee(ResourceLocation id) {
        ResourceLocation registered = RecipeEntityTags.legacyId(id);
        if (!ForgeRegistries.ENTITIES.containsKey(registered)) throw new IllegalArgumentException("Unresolved bee entity " + id);
        return registered;
    }

    private static <T extends Enum<T>> Map<T, ItemStack> outputs(JsonObject recipe, String field, Class<T> tiers) {
        Map<T, ItemStack> outputs = new EnumMap<>(tiers);
        JsonElement raw = recipe.get(field);
        if (MachineRecipeData.absent(raw)) return outputs;
        for (Map.Entry<String, JsonElement> entry : MachineRecipeData.object(raw, field).entrySet()) {
            ResourceLocation tier = MachineRecipeData.identifier(new JsonPrimitive(entry.getKey()), field + " tier");
            String path = tier.getResourcePath();
            if (!ResourcefulBees.MOD_ID.equals(tier.getResourceDomain()) || !path.matches("t[1-4]")) {
                throw new IllegalArgumentException("Unsupported tier " + tier + " in " + field);
            }
            T key = tiers.getEnumConstants()[path.charAt(1) - '1'];
            outputs.put(key, stack(entry.getValue(), field + "." + tier));
        }
        return outputs;
    }

    private static ItemStack stack(JsonElement value, String field) {
        ResourceLocation id;
        int count = 1;
        JsonObject components = null;
        if (value.isJsonObject()) {
            JsonObject template = value.getAsJsonObject();
            id = MachineRecipeData.identifier(template.get("id"), field + ".id");
            count = MachineRecipeData.optionalInt(template, "count", 1, 99, 1);
            if (template.has("components")) components = MachineRecipeData.object(template.get("components"), field + ".components");
        } else {
            id = MachineRecipeData.identifier(value, field);
        }
        ItemStack stack = PortContent.combOutputItem(id);
        if (stack.isEmpty()) stack = LegacyItemIds.resolveItem(id);
        if (stack.isEmpty()) throw new IllegalArgumentException("Unresolved output item " + id + " in " + field);
        stack.setCount(count);
        if (components != null) {
            try {
                LegacyStackTemplate.projectItemComponents(stack, components);
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException(field + ".components: " + invalid.getMessage(), invalid);
            }
        }
        return stack;
    }
}
