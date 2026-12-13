package local.rb.audit.breeder;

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
import net.neoforged.neoforge.common.crafting.CompoundIngredient;
import net.neoforged.neoforge.common.crafting.IngredientType;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Actual 26.3 parent codec and NeoForge item tag loader; no Minecraft world or game main. */
public final class CompoundReferenceCases {
    public static void main(String[] args) throws Exception {
        var bootstrap = ReferenceCases.class.getDeclaredMethod("offlineLoader");
        bootstrap.setAccessible(true);
        try (var loader = (FMLLoader) bootstrap.invoke(null)) {
            observe(Path.of(args[0]));
        }
    }

    private static void observe(Path root) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Registry.register(NeoForgeRegistries.INGREDIENT_TYPES, Identifier.parse("neoforge:compound"),
                new IngredientType<>(CompoundIngredient.CODEC));
        var fixture = new PathPackResources(new PackLocationInfo("feed-union", Component.literal("fixture"),
                PackSource.DEFAULT, Optional.empty()), root);
        check(fixture.getMetadataSection(PackMetadataSection.SERVER_TYPE) != null, "Missing pack metadata");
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
            var raw = JsonParser.parseString(Files.readString(root.resolve("data/rbcompound/recipe/feed_union.json")))
                    .getAsJsonObject().getAsJsonObject("parent1");
            var parent = ParentInput.CODEC.parse(ops, raw).getOrThrow();
            check(parent.feedItems().getCustomIngredient() instanceof CompoundIngredient, "Not the native compound ingredient");
            var coal = new ItemStack(Items.COAL);
            for (var item : List.of(Items.BLUE_ORCHID, Items.ALLIUM, Items.OXEYE_DAISY, Items.DANDELION)) {
                check(parent.matches(coal, new ItemStack(item, 2)), "Union rejected " + item);
            }
            check(!parent.matches(coal, new ItemStack(Items.POPPY, 5)), "Outside item matched");
            check(!parent.matches(coal, new ItemStack(Items.BLUE_ORCHID)), "Count gate ignored");
            var feed = raw.getAsJsonObject("feedItems");
            feed.add("ingredients", feed.remove("children"));
            var alias = ParentInput.CODEC.parse(ops, raw).getOrThrow();
            check(alias.matches(coal, new ItemStack(Items.ALLIUM, 2)), "Legacy ingredients key rejected");
            feed.add("children", JsonParser.parseString("[\"minecraft:blue_orchid\"]"));
            var both = ParentInput.CODEC.parse(ops, raw).getOrThrow();
            check(both.matches(coal, new ItemStack(Items.BLUE_ORCHID, 2)) && !both.matches(coal, new ItemStack(Items.ALLIUM, 2)),
                    "Expected native canonical field preference when both are valid");
            for (String shape : List.of("[]", "null", "{}", "true", "\"minecraft:allium\"")) {
                feed.add("children", JsonParser.parseString(shape));
                var fallback = ParentInput.CODEC.parse(ops, raw).getOrThrow();
                check(fallback.matches(coal, new ItemStack(Items.ALLIUM, 2)), "Expected native fallback with shape " + shape);
            }
            feed.add("children", JsonParser.parseString("[{\"neoforge:ingredient_type\":\"neoforge:compound\",\"children\":[\"minecraft:blue_orchid\"]}]"));
            var nested = ParentInput.CODEC.parse(ops, raw).getOrThrow();
            check(nested.matches(coal, new ItemStack(Items.BLUE_ORCHID, 2)) && !nested.matches(coal, new ItemStack(Items.ALLIUM, 2)),
                    "A valid nested primary must not select the alias");
            feed.remove("ingredients");
            feed.add("children", JsonParser.parseString("[]"));
            check(ParentInput.CODEC.parse(ops, raw).error().isPresent(), "Empty union unexpectedly valid");
        }
        Bootstrap.realStdoutPrintln("REFERENCE_26_3 compound=or tag/list/id/overlap=match outside=reject count=2 alias=valid both-valid=children malformed-shape=alias-fallback nested-primary=not-alias empty=invalid");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
