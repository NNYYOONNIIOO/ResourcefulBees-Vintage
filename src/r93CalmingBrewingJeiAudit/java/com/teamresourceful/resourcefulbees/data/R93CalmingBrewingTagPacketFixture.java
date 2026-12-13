package com.teamresourceful.resourcefulbees.data;

import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Project the wire view through the same encoder and client acceptance path as a server packet. */
public final class R93CalmingBrewingTagPacketFixture {
    private R93CalmingBrewingTagPacketFixture() {}

    public static void publishServerOnly(ItemStack member) throws IOException {
        RecipeItemTags tags = RecipeItemTags.fromDisplayStacks(Collections.singletonMap(
                CalmingContent.HONEY_BOTTLES, Collections.singletonList(member)));
        RecipeItemTags.publish(tags);
        BrewingRecipeRuntime.publish(prepare(tags));
    }

    public static void accept(ItemStack... members) throws IOException {
        BeeTraitData traits = BeeTraitData.fromPacket("{\"traits\":{},\"abilities\":{},\"profiles\":{}}".getBytes(StandardCharsets.UTF_8));
        Map<ResourceLocation, List<ItemStack>> membersByTag = Collections.singletonMap(CalmingContent.HONEY_BOTTLES, Arrays.asList(members));
        BrewingRecipeView brewing = prepare(RecipeItemTags.fromDisplayStacks(membersByTag)).view();
        byte[] packet = WorldResourceView.encode(traits, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyList(),
                Collections.emptyList(), MachineDisplays.EMPTY, Collections.emptyMap(), null, membersByTag, brewing);
        if (!BeeTraitRuntime.applyClient(packet)) throw new AssertionError("Rejected the brewing fixture snapshot");
    }

    private static BrewingRecipeRuntime.Snapshot prepare(RecipeItemTags tags) throws IOException {
        return BrewingRecipeRuntime.prepare(Collections.emptyMap(), Collections.emptyMap(), tags,
                LegacyRecipeOrder.FILE_ORDER, LegacyRecipeConditions.Context.withoutTags());
    }
}
