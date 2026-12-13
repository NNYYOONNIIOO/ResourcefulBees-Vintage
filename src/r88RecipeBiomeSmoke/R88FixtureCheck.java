package com.teamresourceful.resourcefulbees.data;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.solidification.SolidificationRecipes;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import xy177.farmersfuturedelight.common.registry.FFDBiomes;
import xy177.farmersfuturedelight.common.registry.FFDRegistryEvents;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.ZipFile;

/** Reads the actual packaged fixtures under the mapped R87 bytecode; no world or command dispatch. */
public final class R88FixtureCheck {
    private static final String TAGS = "tags/worldgen/biome", RECIPES = "recipe";
    private static final ResourceLocation SELECTED = new ResourceLocation("rb_r80:solidification/selected");
    private static final ResourceLocation MASKED = new ResourceLocation("rb_r80:solidification/masked");

    public static void main(String[] args) throws Exception {
        Bootstrap.register();
        exposeMappedCreativeTabField();
        FFDRegistryEvents.registerBiomes(new RegistryEvent.Register<>(GameData.BIOMES, ForgeRegistries.BIOMES));
        require(ForgeRegistries.BIOMES.getKeys().contains(new ResourceLocation("minecraft:plains")), "native Plains");
        ResourceLocation cherry = new ResourceLocation("farmers_future_delight:cherry_grove");
        require(ForgeRegistries.BIOMES.getKeys().contains(cherry)
                && ForgeRegistries.BIOMES.getValue(cherry) == FFDBiomes.CHERRY_GROVE, "official FFD Cherry Grove");
        Path packs = Files.createDirectory(Paths.get(args[1]));
        try (ZipFile probe = new ZipFile(args[0])) {
            install(probe, packs, "00-r80-baseline.zip");
            LegacyDataPacks.Snapshot low = scan(packs);
            LegacyRecipeConditions.Context previous = conditions(low);
            SolidificationRecipes.Prepared baseline = prepare(low, previous);
            check(baseline, SELECTED, FluidRegistry.WATER, 60, Items.IRON_INGOT, 2);
            check(baseline, MASKED, FluidRegistry.LAVA, 75, Items.CLAY_BALL, 4);

            install(probe, packs, "10-r80-conditional.zip");
            LegacyDataPacks.Snapshot high = scan(packs);
            LegacyRecipeConditions.Context pending = conditions(high);
            SolidificationRecipes.Prepared accepted = prepare(high, pending);
            check(accepted, SELECTED, FluidRegistry.WATER, 67, Items.GOLD_INGOT, 5);
            require(!accepted.ids().contains(MASKED)
                    && accepted.displays().stream().noneMatch(row -> row.fluids.contains(FluidRegistry.LAVA)),
                    "nonempty FFD tag must mask the lava recipe and its fallback");
            require(!prepare(high, previous).ids().contains(SELECTED), "previous biome tags must not enable gold");

            JsonObject guard = high.winners(RECIPES).get(SELECTED).object().getAsJsonArray("neoforge:conditions")
                    .get(0).getAsJsonObject();
            try {
                pending.tagEmpty(guard, "spawn");
                throw new AssertionError("shared spawn condition was extended");
            } catch (IllegalArgumentException refused) {
                require(refused.getMessage().contains("Unsupported registry minecraft:worldgen/biome"), refused.toString());
            }
        }
        System.out.println("R88_FIXTURE_OK: registered Plains + FFD Cherry Grove; iron/clay -> gold/no lava recipe; stale and spawn controls passed");
    }

    // Same offline name bridge as RecipeBiomeTagConditionsTest; no FML tweaker runs here.
    private static void exposeMappedCreativeTabField() throws ReflectiveOperationException {
        String tabs = "net/minecraft/creativetab/CreativeTabs";
        remapperField("classNameBiMap", ImmutableBiMap.of(tabs, tabs));
        remapperField("fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
        remapperField("methodNameMaps", ImmutableMap.of());
    }

    private static void remapperField(String name, Object value) throws ReflectiveOperationException {
        Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(FMLDeobfuscatingRemapper.INSTANCE, value);
    }

    private static void install(ZipFile probe, Path packs, String name) throws IOException {
        try (InputStream fixture = probe.getInputStream(probe.getEntry("local/rb112/r80/" + name))) {
            Files.copy(fixture, packs.resolve(name));
        }
    }

    private static LegacyDataPacks.Snapshot scan(Path packs) throws IOException {
        return LegacyDataPacks.scan(Collections.emptyList(), packs, true, Collections.singleton(TAGS), RECIPES);
    }

    private static LegacyRecipeConditions.Context conditions(LegacyDataPacks.Snapshot snapshot) {
        return LegacyRecipeConditions.Context.withoutTags().withBiomeLayers(snapshot.layers(TAGS));
    }

    private static SolidificationRecipes.Prepared prepare(LegacyDataPacks.Snapshot snapshot,
                                                          LegacyRecipeConditions.Context context) throws IOException {
        Map<ResourceLocation, JsonObject> recipes = snapshot.winners(RECIPES).entrySet().stream().collect(
                Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().object()));
        return SolidificationRecipes.prepare(recipes, Collections.emptyMap(),
                LegacyRecipeOrder.prepare(snapshot.recipePriorities()), context);
    }

    private static void check(SolidificationRecipes.Prepared prepared, ResourceLocation id,
                              Fluid input, int amount, Item output, int count) {
        require(prepared.displays().stream().anyMatch(row -> row.id.equals(id) && row.fluids.equals(Collections.singleton(input))
                && row.amount == amount && row.result().getItem() == output && row.result().getCount() == count), "wrong recipe " + id);
    }

    private static void require(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
}
