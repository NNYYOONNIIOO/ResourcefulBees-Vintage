package com.teamresourceful.resourcefulbees.solidification;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.breeder.LegacyStackTemplate;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeConditions;
import com.teamresourceful.resourcefulbees.data.LegacyRecipeOrder;
import com.teamresourceful.resourcefulbees.data.MachineDisplays;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.registry.FFDItems;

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

public final class SolidificationRecipes {
    private static final String TYPE = "resourcefulbees:solidification";
    private static final String[] DEFAULTS = {"honey_block", "rainbow_honey_block", "catnip_honey_block", "starry_honey_block"};
    private static final int DEFAULT_TIME = 200;
    private static final ResourceLocation HONEY_BLOCK = new ResourceLocation("minecraft", "honey_block");
    private static volatile Prepared live = new Prepared(Collections.emptyMap());

    private SolidificationRecipes() {}

    public static void load() throws IOException { publish(prepare(Collections.emptyMap())); }

    /**
     * Builds a fresh snapshot without touching live recipes. Pass all winning recipe JSONs, keyed by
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
        return new Prepared(MachineRecipeData.read("solidification", TYPE, DEFAULTS, modernResources, fluidTags, order, conditions,
                SolidificationRecipes::decode));
    }

    /** The snapshot identity can be used to invalidate a reader's cached recipe after a reload. */
    public static Prepared current() { return live; }

    /** Apply on the server thread after all reload preparation succeeds. Existing tile caches are separate. */
    public static void publish(Prepared prepared) { live = Objects.requireNonNull(prepared, "prepared"); }

    @Nullable private static Recipe decode(MachineRecipeData data) {
        JsonObject input = MachineRecipeData.object(data.json.get("fluid"), "fluid");
        Set<Fluid> fluids = SolidificationFluidIngredient.read(data, input.get("ingredient"));
        if (data.bundled && fluids.isEmpty()) return null;
        int amount = MachineRecipeData.optionalInt(input, "amount", 1, Integer.MAX_VALUE, Fluid.BUCKET_VOLUME);
        int time;
        try {
            time = MachineRecipeData.optionalInt(data.json, "time", 0, Integer.MAX_VALUE, DEFAULT_TIME);
        } catch (IllegalArgumentException badTime) {
            // Upstream uses fieldOf("time").orElse(200), including on a failed decode.
            time = DEFAULT_TIME;
        }

        JsonElement result = data.json.get("result");
        JsonObject stack = result != null && result.isJsonObject() ? result.getAsJsonObject() : null;
        ResourceLocation id = MachineRecipeData.identifier(stack == null ? result : stack.get("id"), "result");
        int count = stack == null ? 1 : MachineRecipeData.optionalInt(stack, "count", 1, 99, 1);
        JsonElement components = stack == null ? null : stack.get("components");
        JsonObject patch = MachineRecipeData.absent(components) ? null : MachineRecipeData.object(components, "result.components");
        ItemStack output = output(id);
        if (output.isEmpty()) {
            if (!data.bundled) throw new IllegalArgumentException("Unavailable result " + id);
            FMLLog.log.warn("Skipping solidification recipe {}: unavailable result {}", data.id, id);
            return null;
        }
        if (patch != null && !patch.entrySet().isEmpty()) output = componentResult(output, id, patch);
        output.setCount(count);
        return new Recipe(data.id, fluids, amount, time, output);
    }

    private static ItemStack componentResult(ItemStack base, ResourceLocation id, JsonObject patch) {
        boolean changesDamage = false;
        for (Map.Entry<String, JsonElement> entry : patch.entrySet()) {
            String key = entry.getKey();
            switch (key.indexOf(':') < 0 ? "minecraft:" + key : key) {
                case "minecraft:damage":
                    // The shared template can preserve otherwise inert damage in private NBT.
                    // Solidification only accepts real legacy wear, never subtype metadata or an inert tag.
                    if (base.getMaxDamage() <= 0) {
                        throw new IllegalArgumentException("result.components " + key + " requires a damageable item: " + id);
                    }
                    if (!entry.getValue().isJsonPrimitive() || !entry.getValue().getAsJsonPrimitive().isNumber()) {
                        throw new IllegalArgumentException("Invalid result.components damage for " + id);
                    }
                    int damage = entry.getValue().getAsInt();
                    if (damage < 0 || damage > base.getMaxDamage()) {
                        throw new IllegalArgumentException("result.components " + key + " exceeds the legacy max damage for " + id);
                    }
                    changesDamage = true;
                    break;
                case "minecraft:repair_cost":
                case "minecraft:unbreakable":
                case "minecraft:custom_data":
                    break;
                default:
                    throw new IllegalArgumentException("Unsupported result.components key " + key);
            }
        }
        JsonObject template = new JsonObject();
        template.addProperty("id", id.toString());
        template.add("components", patch);
        ItemStack projected = LegacyStackTemplate.read(template).create();
        // ItemStackTemplate supplies the component mapping, not new result aliases for this machine.
        if (projected.isEmpty() || projected.getItem() != base.getItem()
                || (!changesDamage && projected.getMetadata() != base.getMetadata())) {
            throw new IllegalArgumentException("Component template did not preserve solidification result " + id);
        }
        return projected;
    }

    private static ItemStack output(ResourceLocation id) {
        if (id.equals(HONEY_BLOCK)) return FFDItems.effectiveStack(FFDItems.HONEY_BLOCK);
        Item item = ForgeRegistries.ITEMS.getValue(id);
        return item == null || item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }

    @Nullable static Recipe find(FluidStack stack) {
        if (stack == null || stack.amount <= 0) return null;
        List<Recipe> candidates = live.byFluid.get(stack.getFluid());
        if (candidates != null) {
            for (Recipe recipe : candidates) {
                if (stack.amount >= recipe.amount) {
                    // Keep the published template private even though the legacy tile takes an ItemStack.
                    return new Recipe(recipe.id, recipe.fluids, recipe.amount, recipe.time, recipe.result.copy());
                }
            }
        }
        return null;
    }

    public static final class Prepared {
        private final Set<ResourceLocation> ids;
        private final Map<Fluid, List<Recipe>> byFluid;
        private final List<MachineDisplays.Solidification> displays;

        private Prepared(Map<ResourceLocation, Recipe> recipes) {
            ids = recipes.keySet();
            List<MachineDisplays.Solidification> rows = new ArrayList<>();
            Map<Fluid, List<Recipe>> index = new IdentityHashMap<>();
            for (Recipe recipe : recipes.values()) {
                if (!recipe.fluids.isEmpty()) rows.add(new MachineDisplays.Solidification(recipe.id, recipe.fluids, recipe.amount, recipe.result));
                for (Fluid fluid : recipe.fluids) index.computeIfAbsent(fluid, ignored -> new ArrayList<>()).add(recipe);
            }
            index.replaceAll((fluid, matches) -> Collections.unmodifiableList(matches));
            byFluid = Collections.unmodifiableMap(index);
            displays = Collections.unmodifiableList(rows);
        }

        /** Includes valid recipes whose resolved tags currently have no members. */
        public Set<ResourceLocation> ids() { return ids; }

        public List<MachineDisplays.Solidification> displays() { return displays; }
    }

    static final class Recipe {
        final ResourceLocation id;
        private final Set<Fluid> fluids;
        final int amount, time;
        final ItemStack result;

        private Recipe(ResourceLocation id, Set<Fluid> fluids, int amount, int time, ItemStack result) {
            this.id = id;
            this.fluids = fluids;
            this.amount = amount;
            this.time = time;
            this.result = result;
        }
    }
}
