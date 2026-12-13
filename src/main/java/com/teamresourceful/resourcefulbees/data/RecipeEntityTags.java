package com.teamresourceful.resourcefulbees.data;

import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Layered modern entity tags shared by recipe holder sets and pollination. */
public final class RecipeEntityTags {
    private static final ResourceLocation VANILLA_BEE = new ResourceLocation("minecraft", "bee");
    public static final ResourceLocation INHABITANTS = new ResourceLocation("minecraft", "beehive_inhabitors");

    private RecipeEntityTags() {}

    public static ResourceLocation legacyId(ResourceLocation upstream) {
        return VANILLA_BEE.equals(upstream) ? FFDEntities.BEE_ID : upstream;
    }

    static Map<ResourceLocation, Set<ResourceLocation>> prepare(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers)
            throws IOException {
        // Pinned vanilla contributes its native bee. Resourceful Bees' in-memory pack contributes its registered bees.
        List<ResourceLocation> inhabitants = new ArrayList<>();
        if (ForgeRegistries.ENTITIES.containsKey(legacyId(VANILLA_BEE))) inhabitants.add(VANILLA_BEE);
        BeeContent.forEachType((id, discriminator, entityClass) -> inhabitants.add(id));
        return LegacyTags.resolveWorld(layers, Collections.singletonMap(INHABITANTS, inhabitants), Collections.emptyMap(), upstream -> {
            ResourceLocation id = legacyId(upstream);
            return ForgeRegistries.ENTITIES.containsKey(id) ? id : null;
        }, resource -> false);
    }
}
