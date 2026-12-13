package com.teamresourceful.resourcefulbees.advancement;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.advancements.ICriterionTrigger;
import net.minecraft.advancements.PlayerAdvancements;
import net.minecraft.advancements.critereon.AbstractCriterionInstance;
import net.minecraft.advancements.critereon.ItemPredicate;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** An opt-in criterion, never a replacement for minecraft:inventory_changed. */
public final class ChangedInventoryStackTrigger implements ICriterionTrigger<ChangedInventoryStackTrigger.Instance> {
    public static final ResourceLocation ID = new ResourceLocation(ResourcefulBees.MOD_ID, "changed_inventory_stack");
    static final ChangedInventoryStackTrigger INSTANCE = new ChangedInventoryStackTrigger();
    private final Map<PlayerAdvancements, Set<Listener<Instance>>> listeners = new IdentityHashMap<>();

    private ChangedInventoryStackTrigger() {}

    static void register() {
        if (CriteriaTriggers.get(ID) != (ICriterionTrigger<?>) INSTANCE) CriteriaTriggers.register(INSTANCE);
    }

    @Override public ResourceLocation getId() { return ID; }

    @Override public void addListener(PlayerAdvancements player, Listener<Instance> listener) {
        listeners.computeIfAbsent(player, ignored -> new HashSet<>()).add(listener);
    }

    @Override public void removeListener(PlayerAdvancements player, Listener<Instance> listener) {
        Set<Listener<Instance>> entries = listeners.get(player);
        if (entries != null && entries.remove(listener) && entries.isEmpty()) listeners.remove(player);
    }

    @Override public void removeAllListeners(PlayerAdvancements player) { listeners.remove(player); }

    @Override public Instance deserializeInstance(JsonObject json, JsonDeserializationContext context) {
        if (json.size() != 1 || !json.has("items") || !json.get("items").isJsonArray()
                || json.getAsJsonArray("items").size() != 1 || !json.getAsJsonArray("items").get(0).isJsonObject()) {
            throw new JsonSyntaxException(ID + " requires exactly one item predicate and no other conditions");
        }
        return new Instance(ItemPredicate.deserialize(json.getAsJsonArray("items").get(0)));
    }

    void fire(PlayerAdvancements player, ItemStack snapshot) {
        Set<Listener<Instance>> entries = listeners.get(player);
        if (entries == null || snapshot.isEmpty()) return;
        // Put no mutable comparand into a third-party predicate. Skip the extra copy without listeners.
        ItemStack changed = snapshot.copy();
        List<Listener<Instance>> matched = new ArrayList<>();
        for (Listener<Instance> listener : entries) {
            if (listener.getCriterionInstance().matches(changed)) matched.add(listener);
        }
        // Granting progress may remove listeners, award a recipe, or cause another menu observation.
        for (Listener<Instance> listener : matched) listener.grantCriterion(player);
    }

    public static final class Instance extends AbstractCriterionInstance {
        private final ItemPredicate predicate;

        private Instance(ItemPredicate predicate) {
            super(ID);
            this.predicate = predicate;
        }

        boolean matches(ItemStack changed) { return !changed.isEmpty() && predicate.test(changed); }
    }
}
