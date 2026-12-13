package com.teamresourceful.resourcefulbees.mutation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionType;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionView;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.RuleView;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class MutationEffectiveRulesTest {
    @Test public void exposesOnlyBoundRulesAndRetainsOrderedPoolAndLegacyState() throws IOException {
        Bootstrap.register();
        ResourceLocation active = new ResourceLocation("view_test:active");
        ResourceLocation inactive = new ResourceLocation("view_test:inactive");
        Map<ResourceLocation, JsonObject> pack = shadowBundled();
        pack.put(inactive, json("{\"type\":\"resourcefulbees:mutation\",\"mutations\":[]}"));
        pack.put(active, json("{\"type\":\"resourcefulbees:mutation\",\"mutations\":["
                + "{\"input\":{\"type\":\"block\",\"block\":{\"id\":\"minecraft:stone\"}},\"outputs\":["
                + "{\"type\":\"block\",\"block\":{\"id\":\"minecraft:snow\"},\"weight\":0},"
                + "{\"type\":\"block\",\"block\":{\"id\":\"minecraft:snow_block\"},\"weight\":2,\"chance\":0},"
                + "{\"type\":\"entity\",\"entity\":{\"type\":\"minecraft:mooshroom\",\"nbt\":{\"Type\":\"brown\"}},\"weight\":3}]},"
                + "{\"input\":{\"type\":\"item\",\"item\":{\"id\":\"minecraft:paper\",\"count\":2}},\"outputs\":["
                + "{\"type\":\"fluid\",\"fluid\":\"minecraft:water\"}]}]}"));
        Map<ResourceLocation, MutationRecipes.Recipe> live = MutationRecipes.all();
        Map<ResourceLocation, List<RuleView>> rules = MutationRecipes.prepare(pack).effectiveRules();
        assertSame(live, MutationRecipes.all());
        assertEquals(Collections.singleton(active), rules.keySet());

        RuleView first = rules.get(active).get(0);
        assertSame(Blocks.STONE.getDefaultState(), first.input.state);
        assertTrue(first.input.exactState);
        assertEquals(5D, first.totalWeight, 0D);
        assertEquals(2, first.outputs.size());
        assertSame(Blocks.SNOW.getDefaultState(), first.outputs.get(0).state);
        assertEquals(2D, first.outputs.get(0).weight, 0D);
        assertEquals(0D, first.outputs.get(0).chance, 0D);
        assertTrue(first.outputs.get(1).brownMooshroom);
        assertTrue(first.outputs.get(1).hasEntityVariant());

        RuleView second = rules.get(active).get(1);
        assertEquals(ActionType.ITEM, second.input.type);
        assertSame(Items.PAPER, second.input.item);
        assertEquals(2, second.input.itemPredicateCount);
        assertEquals(ActionType.FLUID, second.outputs.get(0).type);
        assertSame(Blocks.WATER.getDefaultState(), second.outputs.get(0).state);
        assertThrows(UnsupportedOperationException.class, () -> rules.clear());
        assertThrows(UnsupportedOperationException.class, () -> rules.get(active).clear());
        assertThrows(UnsupportedOperationException.class, () -> first.outputs.clear());
    }

    @Test public void entityDataCannotBeMutatedViaItsSourceOrAccessor() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setBoolean("IsImmuneToZombification", true);
        ActionView view = new ActionView(ActionType.ENTITY, new ResourceLocation("minecraft:hoglin"), 1D, 1D,
                null, false, null, null, -1, tag, false);
        tag.removeTag("IsImmuneToZombification");
        assertTrue(view.entityData().getBoolean("IsImmuneToZombification"));
        view.entityData().setBoolean("IsImmuneToZombification", false);
        assertTrue(view.entityData().getBoolean("IsImmuneToZombification"));
    }

    private static Map<ResourceLocation, JsonObject> shadowBundled() throws IOException {
        // FFD registry lifecycle is covered by the client smoke, not mocked here.
        Map<ResourceLocation, JsonObject> index = new LinkedHashMap<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(MutationEffectiveRulesTest.class
                .getResourceAsStream("/resourcefulbees-port/mutations/index.txt"), StandardCharsets.UTF_8))) {
            for (String name; (name = reader.readLine()) != null;) {
                if (name.isEmpty()) continue;
                index.put(new ResourceLocation("resourcefulbees", "mutations/" + name.substring(0, name.length() - 5)),
                        json("{\"type\":\"minecraft:crafting_shaped\"}"));
            }
        }
        return index;
    }

    private static JsonObject json(String text) { return new JsonParser().parse(text).getAsJsonObject(); }
}
