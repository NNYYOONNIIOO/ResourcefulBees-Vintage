package local.rb.audit.breeder;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.teamresourceful.resourcefulbees.common.recipes.breeder.ParentInput;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentInitializers;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.metadata.pack.PackMetadataSection;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.common.crafting.DifferenceIngredient;
import net.neoforged.neoforge.common.crafting.IngredientType;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Actual ParentInput/Ingredient codecs, without a level or mod-loader launch. */
public final class ReferenceCases {
    public static void main(String[] args) throws Exception {
        try (var loader = offlineLoader()) {
            observe(Path.of(args[0]));
        }
    }

    private static void observe(Path root) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Wire the same registered type as NeoForgeMod without running all mod lifecycle events.
        Registry.register(NeoForgeRegistries.INGREDIENT_TYPES, Identifier.parse("neoforge:difference"),
                new IngredientType<>(DifferenceIngredient.CODEC));
        var fixture = new PathPackResources(new PackLocationInfo("fixture", Component.literal("fixture"), PackSource.DEFAULT, Optional.empty()), root);
        if (fixture.getMetadataSection(PackMetadataSection.SERVER_TYPE) == null) throw new AssertionError("data pack metadata missing");
        try (var packs = new MultiPackResourceManager(PackType.SERVER_DATA,
                List.of(ServerPacksSource.createVanillaPackSource().fullResources(), fixture))) {
            var builtins = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
            var tags = TagLoader.loadTagsForExistingRegistries(packs, builtins);
            var lookups = new ArrayList<HolderLookup.RegistryLookup<?>>(TagLoader.buildUpdatedLookups(builtins, tags));
            var loaded = RegistryDataLoader.load(packs, lookups, RegistryDataLoader.WORLD_REGISTRIES, Runnable::run).join();
            loaded.listRegistries().forEach(lookups::add);
            var providers = HolderLookup.Provider.create(lookups.stream());
            BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(providers).forEach(DataComponentInitializers.PendingComponents::apply);
            tags.forEach(Registry.PendingTags::apply); // Pending lookups alone do not update holder membership.
            var ops = RegistryOps.create(JsonOps.INSTANCE, providers);
            JsonObject recipe = JsonParser.parseString(Files.readString(root.resolve("data/rbdifference/recipe/flower_exclusions.json"))).getAsJsonObject();
            ParentInput parent = ParentInput.CODEC.parse(ops, recipe.get("parent1")).getOrThrow();
            check(parent.feedItems().getCustomIngredient() instanceof DifferenceIngredient, "wrong codec dispatch");
            var coal = new ItemStack(Items.COAL);
            check(parent.matches(coal, new ItemStack(Items.BLUE_ORCHID, 5)), "base member should match");
            check(!parent.matches(coal, new ItemStack(Items.BLUE_ORCHID)), "amount gate should still apply");
            check(!parent.matches(coal, new ItemStack(Items.POPPY, 5)), "poppy is subtracted");
            check(!parent.matches(coal, new ItemStack(Items.OXEYE_DAISY, 5)), "daisy is subtracted");
            check(!parent.matches(coal, new ItemStack(Items.DANDELION, 5)), "non-member must not match");
            check(parent.feedItems().items().map(h -> h.value()).toList().equals(List.of(Items.BLUE_ORCHID)), "representatives differ");
            check(parent.feedAmount() == 2 && parent.returnItem().orElseThrow().create().is(Items.GLASS_BOTTLE), "quantity/return changed");
        }
        Bootstrap.realStdoutPrintln("REFERENCE_26_3 neoforge:difference orchid=match poppy/daisy=excluded dandelion=outside feedAmount=2 preview=orchid");
    }

    private static FMLLoader offlineLoader() throws Exception {
        // The patched SharedConstants reads FMLEnvironment during class initialization.
        // Install only a current loader context; do not call create(), discover mods, or start MC.
        var constructor = FMLLoader.class.getDeclaredConstructor(ClassLoader.class, String[].class, Dist.class, boolean.class, Path.class);
        constructor.setAccessible(true);
        var loader = constructor.newInstance(ReferenceCases.class.getClassLoader(), new String[0], Dist.DEDICATED_SERVER,
                false, Path.of("").toAbsolutePath());
        var modList = FMLLoader.class.getDeclaredField("loadingModList");
        modList.setAccessible(true);
        modList.set(loader, LoadingModList.of(List.of(), List.of(), List.of(), List.of(), List.of(), Map.of()));
        var loadedMods = ModList.class.getDeclaredMethod("setLoadedMods", List.class);
        loadedMods.setAccessible(true);
        loadedMods.invoke(ModList.of(List.of(), List.of()), List.of());
        check(FMLLoader.getCurrent() == loader, "no plain loader context");
        return loader;
    }

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }
}
