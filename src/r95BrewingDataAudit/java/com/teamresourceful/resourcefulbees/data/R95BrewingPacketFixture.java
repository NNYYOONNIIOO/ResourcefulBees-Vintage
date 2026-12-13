package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;

/** Deliver a real encoded server view to the client boundary without a network connection. */
public final class R95BrewingPacketFixture {
    private R95BrewingPacketFixture() {}

    public static BrewingRecipeRuntime.Snapshot prepare(Map<ResourceLocation, JsonObject> recipes) throws IOException {
        return BrewingRecipeRuntime.prepare(recipes, Collections.emptyMap(), RecipeItemTags.prepare(Collections.emptyMap()),
                LegacyRecipeOrder.FILE_ORDER, LegacyRecipeConditions.Context.withoutTags());
    }

    public static void accept(BrewingRecipeView brewing) throws IOException {
        BeeTraitData traits = BeeTraitData.fromPacket("{\"traits\":{},\"abilities\":{},\"profiles\":{}}".getBytes(StandardCharsets.UTF_8));
        byte[] packet = WorldResourceView.encode(traits, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyList(),
                Collections.emptyList(), MachineDisplays.EMPTY, Collections.emptyMap(), null, null, brewing);
        if (!BeeTraitRuntime.applyClient(packet)) throw new AssertionError("Rejected the brewing packet fixture");
    }
}
