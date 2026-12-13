package local.rb.audit.hive;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.teamresourceful.resourcefulbees.api.tiers.ApiaryTier;
import com.teamresourceful.resourcefulbees.api.tiers.BeehiveTier;
import com.teamresourceful.resourcefulbees.common.lib.defaults.DefaultApiaryTiers;
import com.teamresourceful.resourcefulbees.common.lib.defaults.DefaultBeehiveTiers;
import com.teamresourceful.resourcefulbees.common.recipes.HiveRecipe;
import local.rb.audit.breeder.ReferenceCases;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentInitializers;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagLoader;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.neoforged.fml.loading.FMLLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Native HiveRecipe and native stacks from the pinned artifacts, without opening a level. */
public final class HiveOutputReferenceCases {
    private static final long SERIAL = 9_007_199_254_740_993L;

    public static void main(String[] args) throws Exception {
        var factory = ReferenceCases.class.getDeclaredMethod("offlineLoader");
        factory.setAccessible(true);
        try (var loader = (FMLLoader) factory.invoke(null)) {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
            DefaultBeehiveTiers.loadDefaults();
            DefaultApiaryTiers.loadDefaults();
            var ops = RegistryOps.create(JsonOps.INSTANCE, vanillaLookups());
            stockControl(ops);
            Path root = Path.of(args[0]);
            boolean nest = observe(root.resolve("nest_t2.json"), true, ops);
            boolean apiary = observe(root.resolve("apiary_t3.json"), false, ops);
            if (!nest || !apiary) throw new AssertionError("See actual codec/stack observations above");
        }
    }

    private static HolderLookup.Provider vanillaLookups() {
        try (var packs = new MultiPackResourceManager(PackType.SERVER_DATA,
                List.of(ServerPacksSource.createVanillaPackSource().fullResources()))) {
            var builtins = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
            var tags = TagLoader.loadTagsForExistingRegistries(packs, builtins);
            var lookups = new ArrayList<HolderLookup.RegistryLookup<?>>(TagLoader.buildUpdatedLookups(builtins, tags));
            RegistryDataLoader.load(packs, lookups, RegistryDataLoader.WORLD_REGISTRIES, Runnable::run)
                    .join().listRegistries().forEach(lookups::add);
            var providers = HolderLookup.Provider.create(lookups.stream());
            BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(providers).forEach(DataComponentInitializers.PendingComponents::apply);
            tags.forEach(Registry.PendingTags::apply);
            return providers;
        }
    }

    private static void stockControl(RegistryOps<JsonElement> ops) throws Exception {
        String resource = "/data/resourcefulbees/recipe/hive/vanilla_hive_output.json";
        try (var input = HiveRecipe.class.getResourceAsStream(resource)) {
            if (input == null) throw new AssertionError("Missing stock recipe from the pinned RB JAR");
            var raw = JsonParser.parseString(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            var recipe = HiveRecipe.MAP_CODEC.codec().parse(ops, raw).getOrThrow();
            var nest = recipe.getHiveOutput(DefaultBeehiveTiers.T2_NEST);
            var apiary = recipe.getApiaryOutput(DefaultApiaryTiers.T3_APIARY);
            emit("stock hive_t2=" + itemAndCount(nest) + " apiary_t3=" + itemAndCount(apiary));
            if (!recipe.bees().contains(EntityTypes.BEE.builtInRegistryHolder())
                    || !nest.is(Items.HONEYCOMB) || nest.getCount() != 1
                    || !apiary.is(Items.HONEYCOMB_BLOCK) || apiary.getCount() != 4) {
                throw new AssertionError("Stock control did not decode through the native tier and stack registries");
            }
        }
    }

    private static boolean observe(Path path, boolean nest, RegistryOps<JsonElement> ops) throws Exception {
        var raw = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        String name = path.getFileName().toString();
        var decoded = HiveRecipe.MAP_CODEC.codec().parse(ops, raw);
        if (decoded.error().isPresent()) {
            emit(name + " recipe=rejected error=" + decoded.error().orElseThrow().message());
            return false;
        }
        var recipe = decoded.getOrThrow();
        var t2 = DefaultBeehiveTiers.T2_NEST;
        var t3 = DefaultApiaryTiers.T3_APIARY;
        if (!(nest ? recipe.hiveCombs().containsKey(t2) : recipe.apiaryCombs().containsKey(t3))) {
            // orElseGet(empty map) can hide a failed tier or ItemStackTemplate decode.
            String field = nest ? "hiveCombs" : "apiaryCombs";
            var tierMap = nest ? Codec.unboundedMap(BeehiveTier.CODEC, ItemStackTemplate.CODEC)
                    : Codec.unboundedMap(ApiaryTier.CODEC, ItemStackTemplate.CODEC);
            emit(name + " recipe=decoded tier=absent native_field_result=" + tierMap.parse(ops, raw.get(field)));
            return false;
        }
        // Both native output methods materialize by calling the decoded template's create().
        ItemStack stack = nest ? recipe.getHiveOutput(t2) : recipe.getApiaryOutput(t3);
        var damage = stack.get(DataComponents.DAMAGE);
        var repair = stack.get(DataComponents.REPAIR_COST);
        var unbreakable = stack.get(DataComponents.UNBREAKABLE);
        var custom = stack.get(DataComponents.CUSTOM_DATA);
        var tag = custom == null ? null : custom.copyTag();
        var serial = tag == null ? null : tag.get("serial");
        emit(name + " tier=" + (nest ? t2.id() : t3.id()) + " stack=" + itemAndCount(stack)
                + " damage=" + damage + " repair_cost=" + repair + " unbreakable=" + (unbreakable == Unit.INSTANCE)
                + " serial_type=" + (serial == null ? "missing" : serial.getClass().getSimpleName()) + " custom_data=" + tag);
        if (!recipe.bees().contains(EntityTypes.BEE.builtInRegistryHolder())
                || !(serial instanceof LongTag exact) || exact.value() != SERIAL
                || !tag.getStringOr("batch", "").equals(nest ? "nest" : "apiary")) return false;
        if (!nest) return stack.is(Items.HONEYCOMB) && stack.getCount() == 2;
        return stack.is(Items.IRON_PICKAXE) && stack.getCount() == 1
                && Integer.valueOf(7).equals(damage) && Integer.valueOf(3).equals(repair) && unbreakable == Unit.INSTANCE
                && tag.get("Unbreakable") instanceof ByteTag && !tag.getBooleanOr("Unbreakable", true)
                && tag.getIntOr("RepairCost", -1) == 0;
    }

    private static String itemAndCount(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()) + "*" + stack.getCount();
    }

    private static void emit(String text) {
        Bootstrap.realStdoutPrintln("HIVE_OUTPUT_26_3 " + text);
    }
}
