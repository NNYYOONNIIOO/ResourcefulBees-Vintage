package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Ordered item-tag projections, with exact legacy subtype and item-identity NBT. */
final class ItemTagWire {
    private ItemTagWire() {}

    static JsonObject encode(Map<ResourceLocation, List<ItemStack>> tags) throws IOException {
        JsonObject result = new JsonObject();
        for (Map.Entry<ResourceLocation, List<ItemStack>> tag : tags.entrySet()) {
            JsonArray stacks = new JsonArray();
            for (ItemStack stack : tag.getValue()) {
                if (stack.isEmpty() || stack.getCount() != 1) throw new IOException("Invalid item tag example: " + tag.getKey());
                stacks.add(WorldResourceView.writeItem(stack));
            }
            result.add(tag.getKey().toString(), stacks);
        }
        return result;
    }

    @Nullable static RecipeItemTags decode(@Nullable JsonElement value) throws IOException {
        if (value == null) return null; // The server predates this v8 extension.
        Map<ResourceLocation, List<ItemStack>> tags = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> tag : value.getAsJsonObject().entrySet()) {
            ResourceLocation id = BeeTraits.modernId(tag.getKey());
            if (!id.toString().equals(tag.getKey())) throw new IllegalArgumentException("Expected a namespaced item tag ID");
            List<ItemStack> stacks = new ArrayList<>();
            for (JsonElement raw : tag.getValue().getAsJsonArray()) {
                ItemStack stack = WorldResourceView.readItem(WorldResourceView.text(raw), 1);
                // A server item that does not exist on this client supplies no display example.
                if (!stack.isEmpty()) stacks.add(stack);
            }
            tags.put(id, stacks);
        }
        return RecipeItemTags.fromDisplayStacks(tags);
    }
}
