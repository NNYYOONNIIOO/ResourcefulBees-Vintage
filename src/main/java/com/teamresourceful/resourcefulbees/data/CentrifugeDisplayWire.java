package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeDisplay;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeRecipe;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Transports the exact server-bound display, not unbound ingredients or a locally reloaded recipe. */
final class CentrifugeDisplayWire {
    private CentrifugeDisplayWire() {}

    static JsonArray encode(List<CentrifugeDisplay> recipes) throws IOException {
        JsonArray rows = new JsonArray();
        for (CentrifugeDisplay recipe : recipes) {
            JsonObject row = new JsonObject();
            row.addProperty("id", recipe.id().toString());
            JsonArray inputs = new JsonArray();
            for (ItemStack stack : recipe.inputs()) inputs.add(WorldResourceView.writeItem(stack));
            row.add("inputs", inputs);
            row.add("items", writePools(recipe.itemPools(), stack -> new JsonPrimitive(WorldResourceView.writeItem(stack))));
            row.add("fluids", writePools(recipe.fluidPools(), CentrifugeDisplayWire::writeFluid));
            rows.add(row);
        }
        return rows;
    }

    static List<CentrifugeDisplay> decode(JsonArray rows) throws IOException {
        List<CentrifugeDisplay> recipes = new ArrayList<>();
        Set<ResourceLocation> seen = new HashSet<>();
        for (JsonElement raw : rows) {
            JsonObject row = raw.getAsJsonObject();
            ResourceLocation id = BeeTraits.modernId(WorldResourceView.text(row.get("id")));
            if (!seen.add(id)) throw new IllegalArgumentException("Duplicate centrifuge recipe view " + id);
            List<ItemStack> inputs = new ArrayList<>();
            JsonArray alternatives = row.getAsJsonArray("inputs");
            if (alternatives.size() == 0) throw new IllegalArgumentException("Missing centrifuge input: " + id);
            for (JsonElement value : alternatives) {
                ItemStack stack = readItem(value);
                if (stack != null) inputs.add(stack);
            }
            List<CentrifugeDisplay.Pool<ItemStack>> items = readPools(row.getAsJsonArray("items"),
                    CentrifugeDisplayWire::readItem, CentrifugeDisplay.Pool::items);
            List<CentrifugeDisplay.Pool<FluidStack>> fluids = readPools(row.getAsJsonArray("fluids"),
                    CentrifugeDisplayWire::readFluid, CentrifugeDisplay.Pool::fluids);
            // Missing alternatives on the input side don't change probabilities. Missing outcomes do;
            // suppress the whole recipe instead of renormalizing a partial pool or concealing an independent roll.
            if (!inputs.isEmpty() && items != null && fluids != null) recipes.add(new CentrifugeDisplay(id, inputs, items, fluids));
        }
        return recipes;
    }

    private interface StackWriter<T> { JsonElement write(T stack) throws IOException; }
    private interface StackReader<T> { @Nullable T read(JsonElement stack) throws IOException; }
    private interface PoolFactory<T> { CentrifugeDisplay.Pool<T> create(double chance, List<T> stacks, List<Double> weights); }

    private static <T> JsonArray writePools(List<CentrifugeDisplay.Pool<T>> pools, StackWriter<T> writer) throws IOException {
        JsonArray result = new JsonArray();
        for (CentrifugeDisplay.Pool<T> pool : pools) {
            JsonObject value = new JsonObject();
            value.addProperty("chance", pool.chance());
            JsonArray entries = new JsonArray();
            List<T> stacks = pool.stacks();
            for (int i = 0; i < stacks.size(); i++) {
                JsonObject entry = new JsonObject();
                entry.addProperty("weight", pool.weights().get(i));
                entry.add("stack", writer.write(stacks.get(i)));
                entries.add(entry);
            }
            value.add("entries", entries);
            result.add(value);
        }
        return result;
    }

    @Nullable private static <T> List<CentrifugeDisplay.Pool<T>> readPools(JsonArray pools, StackReader<T> reader,
                                                                         PoolFactory<T> factory) throws IOException {
        if (pools.size() > CentrifugeRecipe.POOL_LIMIT) throw new IllegalArgumentException("Too many centrifuge display pools");
        List<CentrifugeDisplay.Pool<T>> result = new ArrayList<>();
        for (JsonElement value : pools) {
            JsonObject pool = value.getAsJsonObject();
            double chance = number(pool, "chance");
            if (chance < 0 || chance > 1) throw new IllegalArgumentException("Out-of-range centrifuge display chance");
            JsonArray entries = pool.getAsJsonArray("entries");
            if (entries.size() == 0) throw new IllegalArgumentException("Empty centrifuge display pool");
            List<T> stacks = new ArrayList<>();
            List<Double> weights = new ArrayList<>();
            double total = 0;
            for (JsonElement raw : entries) {
                JsonObject entry = raw.getAsJsonObject();
                double weight = number(entry, "weight");
                total += weight;
                if (weight <= 0 || !Double.isFinite(total)) throw new IllegalArgumentException("Invalid centrifuge display weight");
                weights.add(weight);
                T stack = reader.read(entry.get("stack"));
                if (stack != null) stacks.add(stack);
            }
            if (stacks.size() == weights.size()) result.add(factory.create(chance, stacks, weights));
        }
        return result.size() == pools.size() ? result : null;
    }

    private static double number(JsonObject row, String field) {
        JsonElement value = row.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected numeric centrifuge display " + field);
        }
        double number = value.getAsDouble();
        if (!Double.isFinite(number)) throw new IllegalArgumentException("Non-finite centrifuge display " + field);
        return number;
    }

    @Nullable private static ItemStack readItem(JsonElement raw) throws IOException {
        ItemStack stack = WorldResourceView.readItem(WorldResourceView.text(raw));
        return stack.isEmpty() ? null : stack;
    }

    private static JsonObject writeFluid(FluidStack stack) throws IOException {
        JsonObject value = new JsonObject();
        value.addProperty("fluid", stack.getFluid().getName());
        value.addProperty("amount", stack.amount);
        if (stack.tag != null) value.addProperty("nbt", WorldResourceView.writeNbt(stack.tag));
        return value;
    }

    @Nullable private static FluidStack readFluid(JsonElement raw) throws IOException {
        JsonObject value = raw.getAsJsonObject();
        String name = WorldResourceView.text(value.get("fluid"));
        if (name.isEmpty() || name.length() > 256) throw new IllegalArgumentException("Invalid centrifuge display fluid name");
        int amount = WorldResourceView.integer(value, "amount", 1);
        NBTTagCompound tag = value.has("nbt") ? WorldResourceView.readNbt(WorldResourceView.text(value.get("nbt"))) : null;
        Fluid fluid = FluidRegistry.getFluid(name);
        return fluid == null ? null : new FluidStack(fluid, amount, tag);
    }
}
