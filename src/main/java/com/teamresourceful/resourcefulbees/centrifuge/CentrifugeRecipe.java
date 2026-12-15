package com.teamresourceful.resourcefulbees.centrifuge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.solidification.MachineRecipeData;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;

import javax.annotation.Nullable;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** 26.3 recipe data; registry aliases are resolved only after Forge registration. */
public final class CentrifugeRecipe {
    static final String DIRECTORY = "centrifuge";
    static final String TYPE = "resourcefulbees:centrifuge";
    private static final String INDEX = "/resourcefulbees-port/centrifuge/recipes.index";
    public static final int POOL_LIMIT = 3;
    public final ResourceLocation id;
    /** The original single-ID input, if this recipe uses that form. */
    @Nullable public final ResourceLocation ingredient;
    final CentrifugeIngredient input;
    public final int inputAmount, time, energyPerTick, rotations;
    private final List<Pool> items, fluids;

    private CentrifugeRecipe(ResourceLocation id, JsonObject json, int defaultTime, int defaultEnergy) {
        this.id = id;
        if (!TYPE.equals(MachineRecipeData.identifier(json.get("type"), "type").toString())) {
            throw new IllegalArgumentException("Unexpected recipe type");
        }
        JsonElement ingredientData = json.get("ingredient");
        input = CentrifugeIngredient.read(ingredientData);
        ingredient = ingredientData.isJsonPrimitive() ? input.itemId() : null;
        // Use the codec's defaults for omissions, but keep the port's validation of explicit fields.
        inputAmount = positive(json, "inputAmount", 1, Integer.MAX_VALUE);
        time = positive(json, "time", defaultTime, Integer.MAX_VALUE);
        energyPerTick = positive(json, "energyPerTick", defaultEnergy, Integer.MAX_VALUE);
        rotations = json.has("rotations") ? positive(json, "rotations", 1, Integer.MAX_VALUE) : ((time / 20) / 8) * 2;
        items = pools(json, "itemOutputs", true);
        fluids = pools(json, "fluidOutputs", false);
        if (items.isEmpty() && fluids.isEmpty()) throw new IllegalArgumentException("No output pools");
    }

    public static List<CentrifugeRecipe> loadBundled(int defaultTime, int defaultEnergy) throws IOException {
        return Collections.unmodifiableList(new ArrayList<>(MachineRecipeData.read(DIRECTORY, TYPE, bundledNames(),
                Collections.emptyMap(), Collections.emptyMap(), data -> decode(data.id, data.json, defaultTime, defaultEnergy)).values()));
    }

    static String[] bundledNames() throws IOException {
        Set<String> seen = new HashSet<>();
        List<String> names = new ArrayList<>();
        InputStream stream = CentrifugeRecipe.class.getResourceAsStream(INDEX);
        if (stream == null) throw new IOException("Missing " + INDEX);
        try (BufferedReader index = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            for (String path; (path = index.readLine()) != null;) {
                if (!path.matches("[a-z0-9_]+/[a-z0-9_]+\\.json") || !seen.add(path)) {
                    throw new IOException("Invalid or duplicate centrifuge recipe path " + path);
                }
                names.add(path.substring(0, path.length() - 5));
            }
        }
        if (names.isEmpty()) throw new IOException("No bundled centrifuge recipes");
        return names.toArray(new String[0]);
    }

    static CentrifugeRecipe decode(ResourceLocation id, JsonObject json, int defaultTime, int defaultEnergy) {
        return new CentrifugeRecipe(id, json, defaultTime, defaultEnergy);
    }

    List<Pool> itemPools() { return items; }
    List<Pool> fluidPools() { return fluids; }

    public boolean hasItemOutputs() { return !items.isEmpty(); }
    public boolean hasFluidOutputs() { return !fluids.isEmpty(); }
    public List<Output> itemTemplates() { return templates(items); }
    public List<Output> fluidTemplates() { return templates(fluids); }
    public List<Output> rollItems(Random random) { return roll(items, random); }
    public List<Output> rollFluids(Random random) { return roll(fluids, random); }

    private static List<Output> templates(List<Pool> pools) {
        List<Output> result = new ArrayList<>();
        for (Pool pool : pools) result.addAll(pool.entries);
        return result;
    }

    private static List<Output> roll(List<Pool> pools, Random random) {
        List<Output> result = new ArrayList<>(POOL_LIMIT);
        for (int i = 0; i < Math.min(POOL_LIMIT, pools.size()); i++) {
            Pool pool = pools.get(i);
            if (random.nextDouble() >= pool.chance) continue;
            double draw = random.nextDouble() * pool.total;
            for (Output entry : pool.entries) {
                draw -= entry.weight;
                if (draw < 0) {
                    result.add(entry);
                    break;
                }
            }
        }
        return result;
    }

    private static List<Pool> pools(JsonObject json, String field, boolean item) {
        if (!json.has(field)) return Collections.emptyList();
        String key = item ? "item" : "fluid";
        JsonElement data = json.get(field);
        if (!data.isJsonArray()) throw new IllegalArgumentException("Expected an array for " + field);
        List<Pool> result = new ArrayList<>();
        for (JsonElement element : data.getAsJsonArray()) {
            JsonObject pool = MachineRecipeData.object(element, field);
            double chance = bounded(pool, "chance", 1, 0, 1);
            List<Output> entries = new ArrayList<>();
            double total = 0;
            JsonElement values = pool.get("pool");
            if (values == null || !values.isJsonArray()) throw new IllegalArgumentException("Expected a " + key + " pool array");
            JsonArray rows = values.getAsJsonArray();
            // A flat fluid pool ["mod:fluid", mB] represents one output.
            if (!item && rows.size() > 0 && rows.get(0).isJsonPrimitive()) {
                if (rows.size() != 2) throw new IllegalArgumentException("Expected [fluid ID, amount] in fluid pool");
                rows = new JsonArray();
                rows.add(values);
            }
            for (JsonElement value : rows) {
                JsonObject entry = poolEntry(value, key, rows.size());
                double weight = bounded(entry, "weight", 1, 1, item ? 1000 : Double.MAX_VALUE);
                entries.add(template(entry.has(key) ? entry.get(key) : entry, item, weight));
                total += weight;
            }
            if (entries.isEmpty() || !Double.isFinite(total)) throw new IllegalArgumentException("Invalid " + key + " pool");
            result.add(new Pool(chance, total, Collections.unmodifiableList(entries)));
        }
        return Collections.unmodifiableList(result);
    }

    // ZS pool entries: ["mod:item:meta", count, weight] or ["mod:fluid", mB, weight].
    // Keep wrapped 26.3 entries intact, including their components and default weights.
    private static JsonObject poolEntry(JsonElement value, String key, int size) {
        if (!value.isJsonArray()) {
            JsonObject entry = MachineRecipeData.object(value, key + " pool entry");
            if (!entry.has(key) && !entry.has("id")) throw new IllegalArgumentException("Missing " + key + " output ID");
            return entry;
        }
        JsonArray tuple = value.getAsJsonArray();
        if (tuple.size() != 3 && !(tuple.size() == 2 && size == 1)) {
            throw new IllegalArgumentException("Expected [id, quantity, weight] in " + key + " pool (weight optional for a single entry)");
        }
        JsonObject entry = new JsonObject();
        entry.add("id", tuple.get(0));
        entry.add("item".equals(key) ? "count" : "amount", tuple.get(1));
        if (tuple.size() == 3) entry.add("weight", tuple.get(2));
        return entry;
    }

    private static ResourceLocation outputId(JsonElement value, boolean item) {
        if (item && value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            String id = value.getAsString();
            int suffix = id.lastIndexOf(':');
            if (suffix > id.indexOf(':')) {
                String meta = id.substring(suffix + 1);
                if (!meta.matches("[0-9]{1,5}") || Integer.parseInt(meta) >= 32767) {
                    throw new IllegalArgumentException("Invalid item metadata in " + id);
                }
                ResourceLocation base = MachineRecipeData.identifier(new JsonPrimitive(id.substring(0, suffix)), "item output");
                return new ResourceLocation(base.getResourceDomain(), base.getResourcePath() + "/meta/" + Integer.parseInt(meta));
            }
        }
        return MachineRecipeData.identifier(value, item ? "item output" : "fluid output");
    }

    private static Output template(JsonElement value, boolean item, double weight) {
        String field = item ? "item" : "fluid";
        JsonObject template = value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
        ResourceLocation id = outputId(template == null ? value : template.get("id"), item);
        if (template == null) return new Output(id, item ? 1 : Fluid.BUCKET_VOLUME, weight, null);
        CentrifugeOutputComponents components = null;
        if (template.has("components")) {
            JsonObject patch = MachineRecipeData.object(template.get("components"), field + ".components");
            if (item) components = CentrifugeOutputComponents.read(id, patch);
            else if (!patch.entrySet().isEmpty()) {
                throw new IllegalArgumentException("No 1.12 mapping for these fluid output components");
            }
        }
        int amount = positive(template, item ? "count" : "amount", item ? 1 : 0, item ? 99 : Integer.MAX_VALUE);
        return new Output(id, amount, weight, components);
    }

    private static JsonPrimitive numeric(JsonObject json, String key) {
        JsonElement value = json.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected a number for " + key);
        }
        return value.getAsJsonPrimitive();
    }

    private static double bounded(JsonObject json, String key, double fallback, double min, double max) {
        double n = json.has(key) ? numeric(json, key).getAsDouble() : fallback;
        if (!Double.isFinite(n) || n < min || n > max) throw new IllegalArgumentException("Invalid " + key + ": " + n);
        return n;
    }

    private static int positive(JsonObject json, String key, int fallback, int max) {
        int n = fallback;
        if (json.has(key)) {
            try {
                n = numeric(json, key).getAsBigDecimal().intValueExact();
            } catch (ArithmeticException | NumberFormatException invalid) {
                throw new IllegalArgumentException("Expected a 32-bit integer for " + key, invalid);
            }
        }
        if (n < 1 || n > max) throw new IllegalArgumentException("Invalid or missing " + key + ": " + n);
        return n;
    }

    static final class Pool {
        final double chance, total;
        final List<Output> entries;
        Pool(double chance, double total, List<Output> entries) {
            this.chance = chance;
            this.total = total;
            this.entries = entries;
        }
    }

    public static final class Output {
        public final ResourceLocation id;
        public final int amount;
        public final double weight;
        @Nullable final CentrifugeOutputComponents components;

        Output(ResourceLocation id, int amount, double weight, @Nullable CentrifugeOutputComponents components) {
            this.id = id;
            this.amount = amount;
            this.weight = weight;
            this.components = components;
        }
    }
}
