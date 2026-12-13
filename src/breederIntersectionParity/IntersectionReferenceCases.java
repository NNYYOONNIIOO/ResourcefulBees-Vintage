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
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.neoforge.common.crafting.IngredientType;
import net.neoforged.neoforge.common.crafting.IntersectionIngredient;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Uses the actual fixed ParentInput and NeoForge intersection codecs in a plain JVM. */
public final class IntersectionReferenceCases {
    public static void main(String[] args) throws Exception {
        // Reuse the frozen difference witness's loader-only bootstrap, not its ingredient test.
        var bootstrap = ReferenceCases.class.getDeclaredMethod("offlineLoader");
        bootstrap.setAccessible(true);
        try (var loader = (FMLLoader) bootstrap.invoke(null)) {
            observe(Path.of(args[0]));
        }
    }

    private static void observe(Path root) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Registry.register(NeoForgeRegistries.INGREDIENT_TYPES, Identifier.parse("neoforge:intersection"),
                new IngredientType<>(IntersectionIngredient.CODEC));
        var fixture = new PathPackResources(new PackLocationInfo("apiary-feed", Component.literal("fixture"),
                PackSource.DEFAULT, Optional.empty()), root);
        check(fixture.getMetadataSection(PackMetadataSection.SERVER_TYPE) != null, "data pack metadata missing");
        try (var packs = new MultiPackResourceManager(PackType.SERVER_DATA,
                List.of(ServerPacksSource.createVanillaPackSource().fullResources(), fixture))) {
            var builtins = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
            var tags = TagLoader.loadTagsForExistingRegistries(packs, builtins);
            var lookups = new ArrayList<HolderLookup.RegistryLookup<?>>(TagLoader.buildUpdatedLookups(builtins, tags));
            RegistryDataLoader.load(packs, lookups, RegistryDataLoader.WORLD_REGISTRIES, Runnable::run).join().listRegistries().forEach(lookups::add);
            var providers = HolderLookup.Provider.create(lookups.stream());
            BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(providers).forEach(DataComponentInitializers.PendingComponents::apply);
            tags.forEach(Registry.PendingTags::apply);
            var ops = RegistryOps.create(JsonOps.INSTANCE, providers);
            JsonObject raw = JsonParser.parseString(Files.readString(root.resolve("data/rbintersection/recipe/approved_feed.json")))
                    .getAsJsonObject().getAsJsonObject("parent1");
            var parent = ParentInput.CODEC.parse(ops, raw).getOrThrow();
            check(parent.feedItems().getCustomIngredient() instanceof IntersectionIngredient, "wrong ingredient type");
            var coal = new ItemStack(Items.COAL);
            check(parent.matches(coal, new ItemStack(Items.BLUE_ORCHID, 2)), "common member rejected");
            check(!parent.matches(coal, new ItemStack(Items.BLUE_ORCHID)), "quantity gate ignored");
            for (var rejected : List.of(Items.POPPY, Items.OXEYE_DAISY, Items.DANDELION)) {
                check(!parent.matches(coal, new ItemStack(rejected, 5)), "a two-out-of-three member matched: " + rejected);
            }
            check(parent.feedItems().items().map(h -> h.value()).collect(Collectors.toSet()).equals(Set.of(Items.BLUE_ORCHID)),
                    "native item candidates differ");
            var input = raw.getAsJsonObject("feedItems");
            input.add("children", JsonParser.parseString("[\"minecraft:blue_orchid\"]"));
            check(ParentInput.CODEC.parse(ops, raw).getOrThrow().matches(coal, new ItemStack(Items.BLUE_ORCHID, 2)), "single child rejected");
            input.add("children", JsonParser.parseString("[\"minecraft:poppy\",\"minecraft:blue_orchid\"]"));
            var disjoint = ParentInput.CODEC.parse(ops, raw).getOrThrow();
            check(!disjoint.matches(coal, new ItemStack(Items.BLUE_ORCHID, 2)) && disjoint.feedItems().items().findAny().isEmpty(),
                    "disjoint but valid intersection has a match");
            input.add("children", JsonParser.parseString("[]"));
            check(ParentInput.CODEC.parse(ops, raw).error().isPresent(), "no children should not match everything");
        }
        Bootstrap.realStdoutPrintln("REFERENCE_26_3 intersection=all-three orchid=match each-two-of-three=reject count=2 singleton=valid disjoint=no-match empty=invalid preview=orchid");
    }

    private static void check(boolean result, String message) {
        if (!result) throw new AssertionError(message);
    }
}
