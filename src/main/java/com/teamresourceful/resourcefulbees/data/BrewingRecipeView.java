package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.solidification.MachineRecipeData;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.oredict.OreDictionary;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Item-only slot admission and concrete JEI examples, not executable recipes. */
public final class BrewingRecipeView {
    public static final BrewingRecipeView EMPTY = new BrewingRecipeView(Collections.emptyList(), Collections.emptyList());
    private static final int MAX_ENTRIES = 4096;
    private final Map<Item, ItemStack> admission;
    private final List<Row> rows;

    public BrewingRecipeView(List<ItemStack> admission, List<Row> rows) {
        Map<Item, ItemStack> items = new LinkedHashMap<>();
        for (ItemStack stack : admission) items.putIfAbsent(stack.getItem(), sample(stack));
        this.admission = Collections.unmodifiableMap(items);
        this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
        for (Row row : this.rows) {
            for (ItemStack stack : row.reagents) {
                if (!admits(stack)) throw new IllegalArgumentException("Brewing display uses an unindexed reagent");
            }
        }
    }

    public boolean admits(ItemStack stack) { return !stack.isEmpty() && admission.containsKey(stack.getItem()); }
    public List<Row> rows() { return rows; }

    public JsonObject encode() throws IOException {
        checkSize(admission.size());
        checkSize(rows.size());
        JsonObject view = new JsonObject();
        view.add("reagents", encodeStacks(new ArrayList<>(admission.values())));
        JsonArray entries = new JsonArray();
        for (Row row : rows) {
            JsonObject entry = new JsonObject();
            entry.addProperty("id", row.id.toString());
            entry.addProperty("input", WorldResourceView.writeItem(row.input));
            entry.addProperty("output", WorldResourceView.writeItem(row.output));
            entry.add("reagents", encodeStacks(row.reagents));
            entries.add(entry);
        }
        view.add("rows", entries);
        return view;
    }

    public static BrewingRecipeView decode(JsonElement raw) throws IOException {
        try {
            JsonObject view = MachineRecipeData.object(raw, "brewing");
            List<ItemStack> reagents = decodeStacks(view.get("reagents"));
            List<Row> rows = new ArrayList<>();
            for (JsonElement element : array(view.get("rows"))) {
                JsonObject row = MachineRecipeData.object(element, "brewing row");
                rows.add(new Row(MachineRecipeData.identifier(row.get("id"), "brewing row"), decodeStack(row.get("input")),
                        decodeStack(row.get("output")), decodeStacks(row.get("reagents"))));
            }
            return reagents.isEmpty() && rows.isEmpty() ? EMPTY : new BrewingRecipeView(reagents, rows);
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid brewing recipe view", invalid);
        }
    }

    private static JsonArray encodeStacks(List<ItemStack> stacks) throws IOException {
        checkSize(stacks.size());
        JsonArray encoded = new JsonArray();
        for (ItemStack stack : stacks) encoded.add(new JsonPrimitive(WorldResourceView.writeItem(stack)));
        return encoded;
    }

    private static List<ItemStack> decodeStacks(JsonElement data) throws IOException {
        List<ItemStack> result = new ArrayList<>();
        for (JsonElement element : array(data)) result.add(decodeStack(element));
        return result;
    }

    private static JsonArray array(JsonElement data) throws IOException {
        if (data == null || !data.isJsonArray()) throw new IOException("Expected a brewing view list");
        JsonArray list = data.getAsJsonArray();
        checkSize(list.size());
        return list;
    }

    private static void checkSize(int size) throws IOException {
        if (size > MAX_ENTRIES) throw new IOException("Brewing view list exceeds " + MAX_ENTRIES + " entries");
    }

    private static ItemStack decodeStack(JsonElement element) throws IOException {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new IOException("Expected an encoded brewing stack");
        }
        return sample(WorldResourceView.readItem(element.getAsString(), 1));
    }

    private static ItemStack sample(ItemStack stack) {
        if (stack.isEmpty() || stack.getMetadata() == OreDictionary.WILDCARD_VALUE) {
            throw new IllegalArgumentException("Expected a concrete brewing display stack");
        }
        ItemStack copy = stack.copy();
        copy.setCount(1);
        return copy;
    }

    public static final class Row {
        public final ResourceLocation id;
        private final ItemStack input;
        private final ItemStack output;
        private final List<ItemStack> reagents;

        public Row(ResourceLocation id, ItemStack input, ItemStack output, List<ItemStack> reagents) {
            if (reagents.isEmpty()) throw new IllegalArgumentException("A brewing row needs a reagent");
            this.id = Objects.requireNonNull(id);
            this.input = sample(input);
            this.output = sample(output);
            List<ItemStack> copies = new ArrayList<>(reagents.size());
            for (ItemStack stack : reagents) copies.add(sample(stack));
            this.reagents = Collections.unmodifiableList(copies);
        }

        public ItemStack input() { return input.copy(); }
        public ItemStack output() { return output.copy(); }
        public List<ItemStack> reagents() {
            List<ItemStack> copies = new ArrayList<>(reagents.size());
            for (ItemStack stack : reagents) copies.add(stack.copy());
            return Collections.unmodifiableList(copies);
        }
    }
}
