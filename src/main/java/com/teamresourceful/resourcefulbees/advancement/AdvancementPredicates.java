package com.teamresourceful.resourcefulbees.advancement;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeSelector;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import net.minecraft.advancements.critereon.ItemPredicate;
import net.minecraft.entity.EntityList;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.JsonUtils;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.advancements.critereon.ItemPredicates;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Adapts predicate shapes not expressible by 1.12's vanilla item predicate. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class AdvancementPredicates {
    private AdvancementPredicates() {}

    @SubscribeEvent
    public static void register(RegistryEvent.Register<Item> event) {
        ItemPredicates.register(new ResourceLocation(ResourcefulBees.MOD_ID, "item_set"), AdvancementPredicates::itemSet);
        ItemPredicates.register(new ResourceLocation(ResourcefulBees.MOD_ID, "item_tag"), AdvancementPredicates::itemTag);
        ItemPredicates.register(new ResourceLocation(ResourcefulBees.MOD_ID, "jar_bee"), AdvancementPredicates::jarBee);
        ChangedInventoryStackTrigger.register();
    }

    private static ItemPredicate itemSet(JsonObject json) {
        Set<ResourceLocation> items = new HashSet<>();
        Map<ResourceLocation, Set<Integer>> metadata = new HashMap<>();
        for (JsonElement item : JsonUtils.getJsonArray(json, "items")) {
            if (item.isJsonObject()) {
                JsonObject variant = item.getAsJsonObject();
                ResourceLocation id = new ResourceLocation(JsonUtils.getString(variant, "item"));
                Set<Integer> values = metadata.computeIfAbsent(id, key -> new HashSet<>());
                for (JsonElement value : JsonUtils.getJsonArray(variant, "data")) {
                    values.add(JsonUtils.getInt(value, "data entry"));
                }
                if (values.isEmpty()) throw new JsonSyntaxException("item_set data requires at least one metadata value");
            } else {
                items.add(new ResourceLocation(JsonUtils.getString(item, "items entry")));
            }
        }
        if (items.isEmpty() && metadata.isEmpty()) throw new JsonSyntaxException("item_set requires at least one item ID");
        return new ItemPredicate() {
            @Override public boolean test(ItemStack stack) {
                // Optional backport items need not exist: match a present stack by its exact ID.
                if (stack.isEmpty()) return false;
                ResourceLocation id = stack.getItem().getRegistryName();
                return items.contains(id) || metadata.getOrDefault(id, Collections.emptySet()).contains(stack.getMetadata());
            }
        };
    }

    private static ItemPredicate itemTag(JsonObject json) {
        ResourceLocation tag = BeeSelector.parseId(JsonUtils.getString(json, "tag"));
        return new ItemPredicate() {
            @Override public boolean test(ItemStack stack) {
                // Read the current logical-server snapshot, including empty replacements after reload.
                return RecipeItemTags.matchesActive(tag, stack);
            }
        };
    }

    private static ItemPredicate jarBee(JsonObject json) {
        ResourceLocation item = new ResourceLocation(JsonUtils.getString(json, "item"));
        ResourceLocation species = json.has("entity_type") ? new ResourceLocation(JsonUtils.getString(json, "entity_type")) : null;
        return new ItemPredicate() {
            @Override public boolean test(ItemStack stack) {
                if (stack.isEmpty() || !item.equals(stack.getItem().getRegistryName())) return false;
                ResourceLocation occupant = ItemBeeJar.species(stack);
                // Upstream's component carries a registered EntityType; captured EntityData is optional.
                return occupant != null && (species == null || species.equals(occupant)) && EntityList.isRegistered(occupant);
            }
        };
    }
}
