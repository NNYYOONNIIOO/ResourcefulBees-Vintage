package com.teamresourceful.resourcefulbees.generator;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeConditions;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeOrder;
import com.teamresourceful.resourcefulbees.data.MachineDisplays;
import com.teamresourceful.resourcefulbees.solidification.MachineRecipeData;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class HoneyGeneratorRecipes {
    private static final String TYPE = "resourcefulbees:honey_gen";
    private static final String[] DEFAULTS = {"rbee_honey", "rainbow_honey", "starry_honey", "catnip_honey"};
    private static volatile Prepared live = new Prepared(Collections.emptyMap());

    private HoneyGeneratorRecipes() {}

    public static void load() throws IOException { publish(prepare(Collections.emptyMap())); }

    /**
     * Builds a fresh snapshot without touching live fuels. Pass all winning recipe JSONs, keyed by
     * {@code namespace:path} for {@code data/namespace/recipe/path.json}; other recipe types are ignored.
     * A winning resource replaces its bundled ID; omitting a pack resource restores the bundled recipe,
     * if any. Call after Forge content registration. Do not publish if any part of reload fails.
     */
    public static Prepared prepare(Map<ResourceLocation, JsonObject> modernResources) throws IOException {
        return prepare(modernResources, Collections.emptyMap());
    }

    /** As above, with resolved fluid tags from the same reload (including explicit empty/replaced tags). */
    public static Prepared prepare(Map<ResourceLocation, JsonObject> modernResources,
                                   Map<ResourceLocation, ? extends Collection<Fluid>> fluidTags) throws IOException {
        return prepare(modernResources, fluidTags, LegacyRecipeOrder.FILE_ORDER);
    }

    public static Prepared prepare(Map<ResourceLocation, JsonObject> modernResources,
                                   Map<ResourceLocation, ? extends Collection<Fluid>> fluidTags,
                                   Comparator<ResourceLocation> order) throws IOException {
        return prepare(modernResources, fluidTags, order, LegacyRecipeConditions.Context.withoutTags());
    }

    public static Prepared prepare(Map<ResourceLocation, JsonObject> modernResources,
                                   Map<ResourceLocation, ? extends Collection<Fluid>> fluidTags,
                                   Comparator<ResourceLocation> order,
                                   LegacyRecipeConditions.Context conditions) throws IOException {
        return new Prepared(MachineRecipeData.read("honeygen", TYPE, DEFAULTS, modernResources, fluidTags, order, conditions,
                HoneyGeneratorRecipes::decode));
    }

    /** The snapshot identity can be used to invalidate a reader's cached fuel after a reload. */
    public static Prepared current() { return live; }

    /** Apply on the server thread after all reload preparation succeeds. Existing tile caches are separate. */
    public static void publish(Prepared prepared) { live = Objects.requireNonNull(prepared, "prepared"); }

    @Nullable private static Fuel decode(MachineRecipeData data) {
        Set<Fluid> fluids = decodeHoney(data);
        // The codec supplies per-recipe rates. The tile separately owns the upgrade multipliers/curve.
        int energy = MachineRecipeData.optionalInt(data.json, "energyFillRate", 0, Integer.MAX_VALUE, 125);
        int drain = MachineRecipeData.optionalInt(data.json, "honeyDrainRate", 0, Integer.MAX_VALUE, 5);
        return data.bundled && fluids.isEmpty() ? null : new Fuel(data.id, fluids, energy, drain);
    }

    private static Set<Fluid> decodeHoney(MachineRecipeData data) {
        JsonElement honey = data.json.get("honey");
        if (honey != null && honey.isJsonObject()) {
            JsonObject ingredient = honey.getAsJsonObject();
            JsonElement type = ingredient.get("neoforge:ingredient_type");
            if (type != null && type.isJsonPrimitive() && "neoforge:components".equals(type.getAsString())) {
                return decodePartialComponents(data, ingredient);
            }
        }
        if (!isHolderSetUnion(honey)) return data.fluids(honey);

        // SimpleFluidIngredient accepts NeoForge's HolderSet union, distinct from a compound ingredient.
        Set<Fluid> fluids = Collections.newSetFromMap(new IdentityHashMap<>());
        if (!addUnionMembers(data, honey.getAsJsonObject(), fluids)) {
            throw new IllegalArgumentException("Empty neoforge:or fluid holder set");
        }
        return Collections.unmodifiableSet(fluids);
    }

    private static Set<Fluid> decodePartialComponents(MachineRecipeData data, JsonObject ingredient) {
        // A partial predicate with no required components is exactly fluid membership.
        // Strict or nonempty predicates cannot be reduced to a bare Forge Fluid.
        if (!MachineRecipeData.object(ingredient.get("components"), "components").entrySet().isEmpty()) {
            throw new IllegalArgumentException("Nonempty honey fuel components are not supported");
        }
        JsonElement strict = ingredient.get("strict");
        if (strict != null && (!strict.isJsonPrimitive() || !strict.getAsJsonPrimitive().isBoolean() || strict.getAsBoolean())) {
            throw new IllegalArgumentException("Honey fuel components require strict to be false or omitted");
        }
        JsonElement fluids = ingredient.get("fluids");
        if (MachineRecipeData.absent(fluids) || fluids.isJsonObject()) {
            throw new IllegalArgumentException("Expected a fluid ID, ID list or #tag for components fluids");
        }
        // This codec's holder set can be empty, unlike a bare SimpleFluidIngredient list.
        if (fluids.isJsonArray() && fluids.getAsJsonArray().size() == 0) return Collections.emptySet();
        return data.fluids(fluids);
    }

    private static boolean isHolderSetUnion(@Nullable JsonElement value) {
        if (value == null || !value.isJsonObject()) return false;
        JsonObject object = value.getAsJsonObject();
        JsonElement type = object.get("type");
        return !object.has("neoforge:ingredient_type") && type != null && type.isJsonPrimitive()
                && "neoforge:or".equals(type.getAsString());
    }

    private static boolean addUnionMembers(MachineRecipeData data, JsonObject union, Set<Fluid> fluids) {
        JsonElement values = union.get("values");
        if (values == null || !values.isJsonArray()) {
            throw new IllegalArgumentException("Expected a list for neoforge:or values");
        }
        boolean hasLeaf = false;
        for (JsonElement child : values.getAsJsonArray()) {
            if (isHolderSetUnion(child)) {
                hasLeaf |= addUnionMembers(data, child.getAsJsonObject(), fluids);
            } else if (child.isJsonObject()) {
                throw new IllegalArgumentException("Unsupported child of neoforge:or fluid holder set");
            } else if (!child.isJsonArray() || child.getAsJsonArray().size() != 0) {
                // A known tag is a valid leaf even if it currently resolves to no fluids.
                fluids.addAll(data.fluids(child));
                hasLeaf = true;
            }
        }
        return hasLeaf;
    }

    @Nullable static Fuel find(Fluid fluid) { return live.byFluid.get(fluid); }

    public static final class Prepared {
        private final Set<ResourceLocation> ids;
        private final Map<Fluid, Fuel> byFluid;
        private final List<MachineDisplays.HoneyFuel> displays;

        private Prepared(Map<ResourceLocation, Fuel> recipes) {
            ids = recipes.keySet();
            List<MachineDisplays.HoneyFuel> rows = new ArrayList<>();
            Map<Fluid, Fuel> index = new IdentityHashMap<>();
            for (Fuel recipe : recipes.values()) {
                if (!recipe.fluids.isEmpty()) rows.add(new MachineDisplays.HoneyFuel(recipe.id, recipe.fluids, recipe.energy, recipe.drain));
                for (Fluid fluid : recipe.fluids) index.putIfAbsent(fluid, recipe);
            }
            byFluid = Collections.unmodifiableMap(index);
            displays = Collections.unmodifiableList(rows);
        }

        /** Includes valid recipes whose resolved tags currently have no members. */
        public Set<ResourceLocation> ids() { return ids; }

        public List<MachineDisplays.HoneyFuel> displays() { return displays; }
    }

    static final class Fuel {
        final ResourceLocation id;
        private final Set<Fluid> fluids;
        final int energy, drain;

        private Fuel(ResourceLocation id, Set<Fluid> fluids, int energy, int drain) {
            this.id = id;
            this.fluids = fluids;
            this.energy = energy;
            this.drain = drain;
        }
    }
}
