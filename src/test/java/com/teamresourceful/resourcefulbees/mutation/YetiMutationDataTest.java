package com.teamresourceful.resourcefulbees.mutation;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

public class YetiMutationDataTest {
    @Test
    public void yetiUsesItsBundledMutationButNoCombVariation() throws Exception {
        Bootstrap.register();
        BundledDefaults defaults = BundledDefaults.load(true, false);
        BeeDefinition yeti = BeeDefinition.load(defaults, new ResourceLocation("resourcefulbees:yeti_bee"));
        assertFalse(yeti.honeycomb().isPresent());
        assertEquals(new ResourceLocation("resourcefulbees:mutations/yeti"), yeti.mutation().get());
        String file = yeti.mutation().get().getResourcePath().substring("mutations/".length()) + ".json";
        // Parse the vanilla-only rule set with the production action reader. The full index
        // also contains FFD actions whose static registries require LaunchWrapper in 1.12.
        try (BufferedReader index = open("index.txt"); BufferedReader reader = open(file)) {
            assertTrue(index.lines().anyMatch(file::equals));
            JsonObject data = new JsonParser().parse(reader).getAsJsonObject();
            assertEquals("resourcefulbees:mutation", data.get("type").getAsString());
            JsonArray rules = data.getAsJsonArray("mutations");
            assertEquals(3, rules.size());
            outputs(rules.get(0).getAsJsonObject(), 0.75, 30, 10);
            JsonObject snow = rules.get(1).getAsJsonObject();
            outputs(snow, 0.25, 10);
            // Source ItemMutation.activate does not use this predicate count as an output size.
            assertEquals(2, snow.getAsJsonArray("outputs").get(0).getAsJsonObject().getAsJsonObject("item").get("count").getAsInt());
            outputs(rules.get(2).getAsJsonObject(), 0.25, 10);
        }
    }

    private static void outputs(JsonObject rule, double chance, double... weights) {
        assertEquals(chance, MutationAction.read(rule.getAsJsonObject("input")).chance, 0D);
        JsonArray outputs = rule.getAsJsonArray("outputs");
        assertEquals(weights.length, outputs.size());
        for (int i = 0; i < weights.length; i++) {
            MutationAction output = MutationAction.read(outputs.get(i).getAsJsonObject());
            assertEquals(weights[i], output.weight, 0D);
            assertEquals(1D, output.chance, 0D);
        }
    }

    private static BufferedReader open(String file) {
        InputStream stream = YetiMutationDataTest.class.getResourceAsStream("/resourcefulbees-port/mutations/" + file);
        assertNotNull(file, stream);
        return new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
    }
}
