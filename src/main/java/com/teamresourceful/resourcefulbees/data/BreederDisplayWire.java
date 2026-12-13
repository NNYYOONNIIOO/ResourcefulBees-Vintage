package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.breeder.ResolvedIngredient;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Common-side codec for server-resolved breeder display rows, not recipe matchers. */
final class BreederDisplayWire {
    private static final String ZERO_FEED_ITEMS = "zero_feed_items";

    private BreederDisplayWire() {}

    static JsonArray encode(List<BreederDisplay> displays) throws IOException {
        JsonArray rows = new JsonArray();
        for (BreederDisplay display : displays) {
            JsonObject row = new JsonObject();
            row.addProperty("recipe", display.recipe.toString());
            row.add("first", writeParent(display.first));
            row.add("second", writeParent(display.second));
            row.add("extra", writeIngredient(display.extra));
            row.addProperty("child", WorldResourceView.writeItem(display.child()));
            writeOptionalId(row, "child_bee", display.childBee);
            writeOptionalId(row, "child_display_entity", display.childDisplayEntity);
            row.addProperty("weight", display.weight);
            row.addProperty("total_weight", display.totalWeight);
            row.addProperty("chance", display.chance);
            rows.add(row);
        }
        return rows;
    }

    static List<BreederDisplay> decode(JsonArray rows) throws IOException {
        if (rows == null) throw new IOException("Missing breeder display rows");
        List<BreederDisplay> displays = new ArrayList<>();
        for (int i = 0; i < rows.size(); ++i) {
            try {
                BreederDisplay display = readRow(rows.get(i).getAsJsonObject());
                if (display != null) displays.add(display);
            } catch (IOException | RuntimeException failure) {
                throw new IOException("Invalid server breeder display row " + i, failure);
            }
        }
        return Collections.unmodifiableList(displays);
    }

    @Nullable
    private static BreederDisplay readRow(JsonObject row) throws IOException {
        ResourceLocation recipe = readId(row.get("recipe"));
        ResourceLocation childBee = readOptionalId(row, "child_bee");
        ResourceLocation childDisplayEntity = readOptionalId(row, "child_display_entity");
        double weight = number(row, "weight"), total = number(row, "total_weight"), chance = number(row, "chance");
        if (weight <= 0 || weight > total || chance < 0 || chance > 1) {
            throw new IllegalArgumentException("Invalid breeder selection weight, total or chance: " + recipe);
        }
        BreederDisplay.Parent first = readParent(row.getAsJsonObject("first"));
        BreederDisplay.Parent second = readParent(row.getAsJsonObject("second"));
        ResolvedIngredient extra = readIngredient(row.getAsJsonObject("extra"), false);
        ItemStack child = readItem(row.get("child"));
        if (extra.amount != 1 || (!child.isEmpty() && child.getCount() != 1)) {
            throw new IllegalArgumentException("Invalid breeder extra or child amount: " + recipe);
        }
        // A missing client item is not a malformed row. Check availability only after decoding every field.
        if (first == null || second == null || extra.isEmpty() || child.isEmpty()) return null;
        // Even omitted rows may have contributed to the server's selection denominator.
        return new BreederDisplay(recipe, first, second, extra, child, childBee, weight, total, chance, childDisplayEntity);
    }

    private static JsonObject writeParent(BreederDisplay.Parent parent) throws IOException {
        JsonObject out = new JsonObject();
        out.add("jar", writeIngredient(parent.jar));
        out.add("feed", writeIngredient(parent.feed));
        writeOptionalId(out, "display_entity", parent.displayEntity);
        ItemStack returned = parent.returnItem();
        if (!returned.isEmpty()) out.addProperty("return", WorldResourceView.writeItem(returned));
        return out;
    }

    @Nullable
    private static BreederDisplay.Parent readParent(JsonObject object) throws IOException {
        ResolvedIngredient jar = readIngredient(object.getAsJsonObject("jar"), false);
        ResolvedIngredient feed = readIngredient(object.getAsJsonObject("feed"), true);
        boolean hasReturn = object.has("return");
        if (hasReturn && feed.amount == 0) throw new IllegalArgumentException("Zero-cost breeder feed cannot return an item");
        ItemStack returned = hasReturn ? readItem(object.get("return")) : ItemStack.EMPTY;
        ResourceLocation displayEntity = readOptionalId(object, "display_entity");
        BreederDisplay.Parent parent = new BreederDisplay.Parent(jar, feed, returned, displayEntity);
        // Never replace an explicitly present server return with an implicit "no return" on the client.
        return jar.isEmpty() || feed.isEmpty() || (hasReturn && returned.isEmpty()) ? null : parent;
    }

    private static JsonObject writeIngredient(ResolvedIngredient ingredient) throws IOException {
        JsonObject out = new JsonObject();
        boolean zero = ingredient.amount == 0;
        out.addProperty("amount", zero ? 1 : ingredient.amount);
        out.addProperty("jar_match", ingredient.jarMatch.name());
        JsonArray bees = new JsonArray();
        for (ResourceLocation bee : ingredient.capturedBees) bees.add(bee.toString());
        out.add("captured_bees", bees);
        JsonArray items = new JsonArray();
        for (ItemStack item : ingredient.stacks()) items.add(WorldResourceView.writeItem(item));
        // Old v8 readers reject amount 0 but already skip rows with an empty required slot.
        // Keep the rest of their snapshot intact without advertising a false one-item cost.
        out.add("items", zero ? new JsonArray() : items);
        if (zero) out.add(ZERO_FEED_ITEMS, items);
        return out;
    }

    private static ResolvedIngredient readIngredient(JsonObject object, boolean parentFeed) throws IOException {
        int amount = WorldResourceView.integer(object, "amount", 1);
        JsonArray examples = object.getAsJsonArray("items");
        if (object.has(ZERO_FEED_ITEMS)) {
            if (!parentFeed || amount != 1 || examples.size() != 0) {
                throw new IllegalArgumentException("Invalid zero-cost breeder feed slot");
            }
            amount = 0;
            examples = object.getAsJsonArray(ZERO_FEED_ITEMS);
        }
        ResolvedIngredient.JarMatch match = ResolvedIngredient.JarMatch.valueOf(WorldResourceView.text(object.get("jar_match")));
        List<ResourceLocation> bees = new ArrayList<>();
        for (JsonElement raw : object.getAsJsonArray("captured_bees")) bees.add(readId(raw));
        List<ItemStack> items = new ArrayList<>();
        for (JsonElement raw : examples) {
            ItemStack item = readItem(raw);
            if (!item.isEmpty()) items.add(item);
        }
        return new ResolvedIngredient(amount, items, match, bees);
    }

    private static ItemStack readItem(JsonElement raw) throws IOException {
        return WorldResourceView.readItem(WorldResourceView.text(raw));
    }

    private static void writeOptionalId(JsonObject object, String key, @Nullable ResourceLocation id) {
        if (id != null) object.addProperty(key, id.toString());
    }

    @Nullable
    private static ResourceLocation readOptionalId(JsonObject object, String key) {
        return object.has(key) ? readId(object.get(key)) : null;
    }

    private static ResourceLocation readId(JsonElement raw) {
        String text = WorldResourceView.text(raw);
        ResourceLocation id = BeeTraits.modernId(text);
        if (!id.toString().equals(text)) throw new IllegalArgumentException("Expected full breeder display ID: " + text);
        return id;
    }

    private static double number(JsonObject row, String key) {
        JsonElement raw = row.get(key);
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected number in breeder display field " + key);
        }
        double value = raw.getAsDouble();
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Non-finite breeder display field " + key);
        return value;
    }
}
