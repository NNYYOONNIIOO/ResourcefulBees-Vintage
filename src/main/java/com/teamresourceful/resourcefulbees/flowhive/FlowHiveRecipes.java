package com.teamresourceful.resourcefulbees.flowhive;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeConditions;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeOrder;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLLog;

import javax.annotation.Nullable;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

public final class FlowHiveRecipes {
    private static final String DIRECTORY = "flowhive/";
    private static final String ROOT = "resourcefulbees-port/" + DIRECTORY;
    private static volatile Snapshot current = new Snapshot(Collections.emptyList());

    private FlowHiveRecipes() {}

    public static void load() throws IOException {
        Snapshot bundled = prepare(Collections.emptyMap());
        publish(bundled);
        for (Recipe recipe : bundled.recipes) {
            if (recipe.template == null) FMLLog.log.info("Flow hive {} inactive: {} is not registered", recipe.id, recipe.output);
        }
        FMLLog.log.info("Loaded {} bundled flow hive recipes ({} active fluids)", bundled.recipes.size(),
                bundled.recipes.stream().filter(recipe -> recipe.template != null).count());
    }

    /**
     * Prepares a complete replacement using the winning JSON objects from data/&lt;namespace&gt;/recipe/,
     * keyed by recipe ID (no directory prefix {@code recipe/} or file extension). A pack can shadow
     * a bundled ID even with another recipe type. This does not change the live recipes.
     */
    public static Snapshot prepare(Map<ResourceLocation, JsonObject> indexed) throws IOException {
        return prepare(indexed, Collections.emptyMap());
    }

    public static Snapshot prepare(Map<ResourceLocation, JsonObject> indexed,
                                   Map<ResourceLocation, ? extends Collection<ResourceLocation>> entityTags) throws IOException {
        return prepare(indexed, entityTags, LegacyRecipeOrder.FILE_ORDER);
    }

    public static Snapshot prepare(Map<ResourceLocation, JsonObject> indexed,
                                   Map<ResourceLocation, ? extends Collection<ResourceLocation>> entityTags,
                                   Comparator<ResourceLocation> order) throws IOException {
        return prepare(indexed, entityTags, order, LegacyRecipeConditions.Context.withoutTags());
    }

    public static Snapshot prepare(Map<ResourceLocation, JsonObject> indexed,
                                   Map<ResourceLocation, ? extends Collection<ResourceLocation>> entityTags,
                                   Comparator<ResourceLocation> order,
                                   LegacyRecipeConditions.Context conditions) throws IOException {
        Map<ResourceLocation, Recipe> loaded = new TreeMap<>(order);
        JsonParser parser = new JsonParser();
        try (BufferedReader index = read("index.txt")) {
            for (String name; (name = index.readLine()) != null;) {
                if (name.isEmpty()) continue;
                ResourceLocation id = new ResourceLocation(ResourcefulBees.MOD_ID, DIRECTORY + name.substring(0, name.length() - 5));
                try {
                    if (indexed.containsKey(id)) {
                        JsonObject raw = indexed.get(id);
                        JsonObject replacement = LegacyRecipeConditions.select(raw, FlowHiveRecipeData.TYPE, conditions);
                        if (raw == null || replacement != null) FlowHiveRecipeData.validateType(replacement);
                        continue;
                    }
                    try (BufferedReader file = read(name)) {
                        loaded.put(id, bind(id, parser.parse(file).getAsJsonObject(), true, entityTags));
                    }
                } catch (RuntimeException invalid) {
                    throw invalidRecipe(id, invalid);
                }
            }
        }
        for (Map.Entry<ResourceLocation, JsonObject> entry : indexed.entrySet()) {
            ResourceLocation id = entry.getKey();
            try {
                JsonObject data = LegacyRecipeConditions.select(entry.getValue(), FlowHiveRecipeData.TYPE, conditions);
                if (FlowHiveRecipeData.isFlowHive(data)) loaded.put(id, bind(id, data, false, entityTags));
            } catch (RuntimeException invalid) {
                throw invalidRecipe(id, invalid);
            }
        }
        return new Snapshot(loaded.values());
    }

    public static void publish(Snapshot prepared) { current = Objects.requireNonNull(prepared); }

    public static List<Recipe> all() { return current.recipes; }

    @Nullable public static FluidStack output(@Nullable ResourceLocation bee) {
        if (bee == null) return null;
        for (Recipe recipe : current.recipes) {
            if (recipe.bees.contains(bee) && recipe.template != null) return recipe.outputStack();
        }
        return null;
    }

    private static Recipe bind(ResourceLocation id, JsonObject raw, boolean bundled,
                               Map<ResourceLocation, ? extends Collection<ResourceLocation>> entityTags) {
        FlowHiveRecipeData data = FlowHiveRecipeData.read(raw, entityTags);
        Fluid fluid = resolveFluid(data.fluid);
        // The bundled index still includes disabled dev/supporter honey variants. A broken pack
        // output, in contrast, must fail preparation rather than silently shadow a working recipe.
        if (!bundled && fluid == null) throw new IllegalArgumentException("Unresolved fluid " + data.fluid);
        return new Recipe(id, data, fluid);
    }

    @Nullable private static Fluid resolveFluid(ResourceLocation id) {
        Fluid fluid = HoneyContent.fromUpstream(id);
        if (fluid != null) return fluid;
        fluid = FluidRegistry.getFluid(id.toString());
        if (fluid != null) return fluid;
        // Legacy Forge fluid names may be bare. Don't let an arbitrary namespace alias another mod's fluid.
        fluid = FluidRegistry.getFluid(id.getResourcePath());
        return fluid != null && id.toString().equals(FluidRegistry.getDefaultFluidName(fluid)) ? fluid : null;
    }

    private static IOException invalidRecipe(ResourceLocation id, RuntimeException cause) {
        return new IOException("Invalid flow hive recipe " + id + ": " + cause.getMessage(), cause);
    }

    private static BufferedReader read(String name) throws IOException {
        InputStream stream = FlowHiveRecipes.class.getClassLoader().getResourceAsStream(ROOT + name);
        if (stream == null) throw new IOException("Missing recipe resource " + ROOT + name);
        return new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
    }

    public static final class Snapshot {
        private final List<Recipe> recipes;

        private Snapshot(Collection<Recipe> recipes) {
            this.recipes = Collections.unmodifiableList(new ArrayList<>(recipes));
        }

        public List<Recipe> recipes() { return recipes; }
    }

    public static final class Recipe {
        public final ResourceLocation id;
        public final Set<ResourceLocation> bees;
        public final ResourceLocation output;
        public final int amount;
        @Nullable private final FluidStack template;

        private Recipe(ResourceLocation id, FlowHiveRecipeData data, @Nullable Fluid fluid) {
            this.id = id;
            this.bees = data.bees;
            this.output = data.fluid;
            this.amount = data.amount;
            this.template = fluid == null ? null : new FluidStack(fluid, amount, data.fluidTag);
        }

        @Nullable public FluidStack outputStack() { return template == null ? null : template.copy(); }
    }
}
