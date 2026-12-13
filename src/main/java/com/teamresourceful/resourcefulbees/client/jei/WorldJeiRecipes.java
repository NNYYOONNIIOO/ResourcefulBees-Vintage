package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeTraitData;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.proxy.ClientProxy;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.IModRegistry;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.ingredients.IIngredientRegistry;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IIngredientType;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.api.recipe.IRecipeRegistryPlugin;
import mezz.jei.api.recipe.IRecipeWrapper;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/** JEI 4's recipe removal only hides rows. Query a replaceable index instead of retaining every world's rows. */
final class WorldJeiRecipes implements IRecipeRegistryPlugin {
    private static WorldJeiRecipes active;
    private final IIngredientRegistry ingredients;
    private final Map<String, Function<Boolean, List<RecipeRow>>> sources = new LinkedHashMap<>();
    private final Map<String, List<RecipeRow>> entries = new LinkedHashMap<>();
    private final Map<String, List<ItemStack>> catalystInputs = new LinkedHashMap<>();
    private final Set<EntityIngredient> insertedEntities = new LinkedHashSet<>();
    private BeeTraitData lastView;
    private boolean lastWaiting;
    private boolean initialized;
    private IJeiRuntime runtime;

    WorldJeiRecipes(IIngredientRegistry ingredients) { this.ingredients = ingredients; }

    void add(String uid, Supplier<? extends List<? extends IRecipeWrapper>> source) {
        add(uid, source, false);
    }

    void addSynchronized(String uid, Supplier<? extends List<? extends IRecipeWrapper>> source) {
        add(uid, source, true);
    }

    private void add(String uid, Supplier<? extends List<? extends IRecipeWrapper>> source, boolean authoritative) {
        sources.put(uid, waiting -> {
            List<RecipeRow> rows = new ArrayList<>();
            if (!authoritative || !waiting) for (IRecipeWrapper recipe : source.get()) rows.add(new RecipeRow(() -> recipe));
            return rows;
        });
    }

    /** Hide while waiting for this connection's snapshot, and give each queried layout its own wrapper. */
    <D> void addSynchronized(String uid, Supplier<List<D>> source, Function<D, ? extends IRecipeWrapper> create) {
        sources.put(uid, waiting -> {
            List<RecipeRow> rows = new ArrayList<>();
            if (!waiting) for (D display : source.get()) rows.add(new RecipeRow(() -> create.apply(display)));
            return rows;
        });
    }

    void addCatalysts(IModRegistry registry, String uid, ItemStack... stacks) {
        for (ItemStack stack : stacks) registry.addRecipeCatalyst(stack, uid);
        // JEI internally searches its static recipe map for catalyst usages, not external plugin rows.
        catalystInputs.computeIfAbsent(uid, ignored -> new ArrayList<>()).addAll(Arrays.asList(stacks));
    }

    void attach(IJeiRuntime runtime) {
        if (active != null) MinecraftForge.EVENT_BUS.unregister(active);
        active = this;
        this.runtime = runtime;
        initialized = false;
        MinecraftForge.EVENT_BUS.register(this);
        refreshRuntime();
    }

    @SubscribeEvent public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) refreshRuntime();
    }

    private void refreshRuntime() {
        update(BeeTraitRuntime.current(true), ClientProxy.awaitingWorldResourceView(), runtime.getRecipeRegistry());
    }

    void update(BeeTraitData view, boolean waiting, IRecipeRegistry registry) {
        if (initialized && view == lastView && waiting == lastWaiting) return;
        Collection<BeeDefinition> bees = BeeContent.definitions();
        Set<EntityIngredient> desired = new LinkedHashSet<>();
        for (BeeDefinition bee : bees) {
            desired.add(new EntityIngredient(bee.id()));
            desired.addAll(FlowersRecipe.entityFlowers(bee));
        }
        Map<String, List<RecipeRow>> built = new LinkedHashMap<>();
        sources.forEach((uid, source) -> {
            List<RecipeRow> rows = source.apply(waiting);
            for (RecipeRow row : rows) {
                row.slots.getInputs(JEICompat.ENTITY).forEach(desired::addAll);
                row.slots.getOutputs(JEICompat.ENTITY).forEach(desired::addAll);
            }
            built.put(uid, Collections.unmodifiableList(rows));
        });
        entries.clear();
        entries.putAll(built);
        if (runtime != null && Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
            Set<EntityIngredient> removed = new LinkedHashSet<>(insertedEntities);
            removed.removeAll(desired);
            if (!removed.isEmpty()) {
                ingredients.removeIngredientsAtRuntime(JEICompat.ENTITY, removed);
                insertedEntities.removeAll(removed);
            }
            desired.removeAll(ingredients.getAllIngredients(JEICompat.ENTITY));
            if (!desired.isEmpty()) {
                ingredients.addIngredientsAtRuntime(JEICompat.ENTITY, desired);
                insertedEntities.addAll(desired);
            }
        }
        lastView = view;
        lastWaiting = waiting;
        initialized = true;
        // Invalidate JEI's category cache when the available generation changes.
        entries.forEach((uid, rows) -> {
            if (rows.isEmpty()) registry.hideRecipeCategory(uid);
            else registry.unhideRecipeCategory(uid);
        });
    }

    @Override public <V> List<String> getRecipeCategoryUids(IFocus<V> focus) {
        List<String> matches = new ArrayList<>();
        entries.forEach((uid, rows) -> {
            if (!rows.isEmpty() && (matchesCatalyst(uid, focus) || rows.stream().anyMatch(row -> matches(row, focus)))) matches.add(uid);
        });
        return matches;
    }

    @Override @SuppressWarnings("unchecked")
    public <T extends IRecipeWrapper, V> List<T> getRecipeWrappers(IRecipeCategory<T> category, IFocus<V> focus) {
        List<T> rows = new ArrayList<>();
        String uid = category.getUid();
        boolean catalyst = matchesCatalyst(uid, focus);
        for (RecipeRow row : entries.getOrDefault(uid, Collections.emptyList())) {
            if (catalyst || matches(row, focus)) rows.add((T) row.wrapper.get());
        }
        return rows;
    }

    @Override @SuppressWarnings("unchecked")
    public <T extends IRecipeWrapper> List<T> getRecipeWrappers(IRecipeCategory<T> category) {
        List<T> rows = new ArrayList<>();
        for (RecipeRow row : entries.getOrDefault(category.getUid(), Collections.emptyList())) rows.add((T) row.wrapper.get());
        return rows;
    }

    private <V> boolean matchesCatalyst(String uid, IFocus<V> focus) {
        List<ItemStack> catalysts = catalystInputs.get(uid);
        return catalysts != null && focus.getMode() == IFocus.Mode.INPUT && focus.getValue() instanceof ItemStack
                && ingredients.getIngredientHelper(VanillaTypes.ITEM).getMatch(catalysts, (ItemStack) focus.getValue()) != null;
    }

    private <V> boolean matches(RecipeRow row, IFocus<V> focus) {
        V value = focus.getValue();
        if (value == null) return false;
        IIngredientType<V> type = ingredients.getIngredientType(value);
        List<List<V>> side = focus.getMode() == IFocus.Mode.OUTPUT ? row.slots.getOutputs(type) : row.slots.getInputs(type);
        for (List<V> slot : side) {
            if (ingredients.getIngredientHelper(type).getMatch(slot, value) != null) return true;
        }
        return false;
    }

    private static final class RecipeRow {
        final Supplier<? extends IRecipeWrapper> wrapper;
        final Slots slots = new Slots();

        RecipeRow(Supplier<? extends IRecipeWrapper> wrapper) {
            this.wrapper = wrapper;
            wrapper.get().getIngredients(slots);
        }
    }

    /** Capture the public IIngredients callback without relying on JEI's internal Ingredients class. */
    static final class Slots implements IIngredients {
        private final Map<Class<?>, List<?>> inputs = new LinkedHashMap<>();
        private final Map<Class<?>, List<?>> outputs = new LinkedHashMap<>();

        @Override public <T> void setInput(IIngredientType<T> type, T value) { setInput(type.getIngredientClass(), value); }
        @Override public <T> void setInputs(IIngredientType<T> type, List<T> value) { setInputs(type.getIngredientClass(), value); }
        @Override public <T> void setInputLists(IIngredientType<T> type, List<List<T>> value) { setInputLists(type.getIngredientClass(), value); }
        @Override public <T> void setOutput(IIngredientType<T> type, T value) { setOutput(type.getIngredientClass(), value); }
        @Override public <T> void setOutputs(IIngredientType<T> type, List<T> value) { setOutputs(type.getIngredientClass(), value); }
        @Override public <T> void setOutputLists(IIngredientType<T> type, List<List<T>> value) { setOutputLists(type.getIngredientClass(), value); }
        @Override public <T> List<List<T>> getInputs(IIngredientType<T> type) { return getInputs(type.getIngredientClass()); }
        @Override public <T> List<List<T>> getOutputs(IIngredientType<T> type) { return getOutputs(type.getIngredientClass()); }

        @Override public <T> void setInput(Class<? extends T> type, T value) { setInputs(type, Collections.singletonList(value)); }
        @Override public <T> void setInputs(Class<? extends T> type, List<T> value) { setInputLists(type, separate(value)); }
        @Override public <T> void setInputLists(Class<? extends T> type, List<List<T>> value) { inputs.put(type, value); }
        @Override public <T> void setOutput(Class<? extends T> type, T value) { setOutputs(type, Collections.singletonList(value)); }
        @Override public <T> void setOutputs(Class<? extends T> type, List<T> value) { setOutputLists(type, separate(value)); }
        @Override public <T> void setOutputLists(Class<? extends T> type, List<List<T>> value) { outputs.put(type, value); }
        @Override public <T> List<List<T>> getInputs(Class<? extends T> type) { return get(inputs, type); }
        @Override public <T> List<List<T>> getOutputs(Class<? extends T> type) { return get(outputs, type); }

        @SuppressWarnings("unchecked")
        private static <T> List<List<T>> get(Map<Class<?>, List<?>> values, Class<? extends T> type) {
            return (List<List<T>>) values.getOrDefault(type, Collections.emptyList());
        }

        private static <T> List<List<T>> separate(List<T> values) {
            List<List<T>> slots = new ArrayList<>(values.size());
            values.forEach(value -> slots.add(Collections.singletonList(value)));
            return slots;
        }
    }
}
