package com.teamresourceful.resourcefulbees.commands;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeSelector;
import com.teamresourceful.resourcefulbees.data.BundledDefaults.Kind;
import com.teamresourceful.resourcefulbees.data.CombVariation;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BiConsumer;

/** 26.3 resource export. Does not register recipes/trades or reload game data. */
final class GenerateFiles {
    private static final String MOD = ResourcefulBees.MOD_ID;
    private static final String DATA = "data/" + MOD + "/";
    static final String CRAFTING = DATA + "recipe/crafting/";
    private static final ResourceLocation GLASS_BOTTLE = new ResourceLocation("minecraft", "glass_bottle");
    private static final ResourceLocation BUCKET = new ResourceLocation("minecraft", "bucket");
    private static final Gson PRETTY_JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Comparator<ResourceLocation> ID_ORDER = Comparator.comparing(ResourceLocation::getResourcePath)
            .thenComparing(ResourceLocation::getResourceDomain);

    private final Path resources;
    private final GenerateContent content;
    private final Map<String, JsonObject> files = new LinkedHashMap<>();

    GenerateFiles(Path resources, GenerateContent content) {
        this.resources = resources;
        this.content = content;
    }

    int export(GenerateCommand.Leaf leaf) throws IOException {
        switch (leaf) {
            case HONEYCOMB: combRecipes(content.combs, this::file); break;
            case HONEY: honeyRecipes(content.honeys, this::file); break;
            case BREEDER: breederRecipes(); break;
            case CHAMBER: chamberRecipes(); break;
            case BEEKEEPER: beekeeperTrades(); break;
            case LANG: englishLang(); break;
            case LOOT: beeLoot(); break;
        }
        for (Map.Entry<String, JsonObject> file : files.entrySet()) {
            Path output = resources.resolve(file.getKey());
            try {
                Files.createDirectories(output.getParent());
                try (Writer writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
                    PRETTY_JSON.toJson(file.getValue(), writer);
                }
            } catch (IOException failure) {
                throw new IOException("Failed to write JSON file: " + output.toAbsolutePath(), failure);
            }
        }
        return files.size();
    }

    static void combRecipes(Collection<GenerateContent.Comb> combs, BiConsumer<String, JsonObject> emit) {
        for (GenerateContent.Comb comb : combs) {
            if (comb.item == null || comb.blockItem == null) continue;
            emit.accept(CRAFTING + productPath(comb.blockItem) + ".json", square('C', comb.item, comb.blockItem));
            emit.accept(CRAFTING + productPath(comb.item) + ".json", shapeless(comb.item, 4, comb.blockItem));
        }
    }

    static void honeyRecipes(Collection<GenerateContent.Honey> honeys, BiConsumer<String, JsonObject> emit) {
        for (GenerateContent.Honey honey : honeys) {
            if (honey.type == null) continue;
            String prefix = CRAFTING + productPath(honey.type);
            ResourceLocation bottle = honey.bottle, bucket = honey.bucket, block = honey.blockItem;
            if (bottle != null && block != null) {
                emit.accept(prefix + "_honey_block.json", square('H', bottle, block));
                emit.accept(prefix + "_honey_bottle.json", shapeless(bottle, 4, block, GLASS_BOTTLE, GLASS_BOTTLE, GLASS_BOTTLE, GLASS_BOTTLE));
            }
            if (bottle != null && bucket != null) {
                emit.accept(prefix + "_bottle_to_bucket.json", shapeless(bucket, 1, BUCKET, bottle, bottle, bottle, bottle));
                emit.accept(prefix + "_bucket_to_bottle.json", shapeless(bottle, 4, GLASS_BOTTLE, GLASS_BOTTLE, GLASS_BOTTLE, GLASS_BOTTLE, bucket));
            }
            if (block != null && bucket != null) {
                emit.accept(prefix + "_block_to_bucket.json", shapeless(bucket, 1, block, BUCKET));
                emit.accept(prefix + "_bucket_to_block.json", shapeless(block, 1, bucket));
            }
        }
    }

    private void chamberRecipes() {
        for (GenerateContent.Honey honey : content.honeys) {
            if (honey.type == null || honey.blockItem == null || honey.source == null) continue;
            JsonObject fluid = new JsonObject();
            fluid.addProperty("ingredient", honey.source.toString());
            fluid.addProperty("amount", 1000);
            JsonObject recipe = new JsonObject();
            recipe.add("fluid", fluid);
            recipe.add("result", stack(honey.blockItem, 1));
            recipe.addProperty("time", 200);
            recipe.addProperty("type", MOD + ":solidification");
            file(DATA + "recipe/solidification/" + productPath(honey.type) + "_honey_block.json", recipe);
        }
    }

    private void breederRecipes() {
        if (!content.hasJar) throw new IllegalArgumentException("The Resourceful Bees jar is not registered");
        Map<List<ResourceLocation>, List<Child>> families = new LinkedHashMap<>();
        for (BeeDefinition bee : content.bees.values()) {
            for (BeeDefinition.Family family : bee.families()) {
                ResourceLocation first = family.first(), second = family.second();
                if (family.weight() <= 0 || !content.bees.containsKey(first) || !content.bees.containsKey(second)) continue;
                // BeeParents.of puts the greater Identifier first, even if the declaration lists it second.
                List<ResourceLocation> pair = ID_ORDER.compare(first, second) >= 0 ? Arrays.asList(first, second) : Arrays.asList(second, first);
                families.computeIfAbsent(pair, key -> new ArrayList<>()).add(new Child(bee, family));
            }
        }
        for (Map.Entry<List<ResourceLocation>, List<Child>> family : families.entrySet()) {
            ResourceLocation first = family.getKey().get(0), second = family.getKey().get(1);
            JsonObject recipe = new JsonObject();
            recipe.add("parent1", parent(content.bees.get(first)));
            recipe.add("parent2", parent(content.bees.get(second)));
            JsonArray outputs = new JsonArray();
            for (Child child : family.getValue()) {
                JsonObject output = new JsonObject();
                output.add("child", jar(child.bee));
                output.addProperty("entity", child.bee.id().toString());
                output.addProperty("weight", child.family.weight());
                output.addProperty("chance", child.family.chance());
                outputs.add(output);
            }
            recipe.add("outputs", outputs);
            // The current codec omits the default optional empty jar ingredient and default time (2400 ticks).
            recipe.addProperty("type", MOD + ":breeder");
            for (Child child : family.getValue()) {
                String name = first.getResourcePath() + "_" + second.getResourcePath() + "_" + child.bee.id().getResourcePath();
                file(DATA + "recipe/breeder/" + name + ".json", recipe);
            }
        }
    }

    private void beekeeperTrades() {
        if (!content.hasGoldRose) throw new IllegalArgumentException("The Resourceful Bees Gold Rose Bush is not registered");
        JsonArray level3 = strings(MOD + ":beekeeper/3/honeycomb", MOD + ":beekeeper/3/honey_bottle",
                MOD + ":beekeeper/3/honey_bucket", MOD + ":beekeeper/3/honey_block");
        for (GenerateContent.Honey honey : content.honeys) {
            if (honey.type == null) continue;
            JsonObject raw = content.defaults.definition(Kind.HONEY, honey.type).orElseGet(JsonObject::new);
            String name = productPath(honey.type);
            trade3(level3, name + "_honey_bottle", honey.bottle, GenerateTradeJson.fromSection(raw.getAsJsonObject(MOD + ":bottle/v1")));
            trade3(level3, name + "_honey_bucket", honey.bucket, GenerateTradeJson.fromSection(raw.getAsJsonObject(MOD + ":fluid/v1")));
            trade3(level3, name + "_honey_block", honey.blockItem, GenerateTradeJson.fromSection(raw.getAsJsonObject(MOD + ":block/v1")));
        }
        for (GenerateContent.Comb comb : content.combs) {
            if (comb.item == null || comb.trade == null) continue;
            writeTrade("beekeeper/3/" + productPath(comb.item),
                    GenerateTradeJson.createComb(comb.trade, stack(comb.item, 1), 8, 16), level3);
        }
        tradeTag(3, level3);

        JsonArray level5 = strings(MOD + ":beekeeper/5/queen_bee_banner");
        for (BeeDefinition bee : content.bees.values()) {
            JsonObject raw = content.defaults.definition(Kind.BEE, bee.id()).orElseGet(JsonObject::new);
            JsonObject trade = raw.getAsJsonObject(MOD + ":trade/v1");
            if (trade == null) continue;
            if (!content.hasJar) throw new IllegalArgumentException("The Resourceful Bees jar is not registered");
            writeTrade("beekeeper/5/" + bee.id().getResourcePath(), GenerateTradeJson.create(trade, jar(bee), 32, 64), level5);
        }
        tradeTag(5, level5);
    }

    private void trade3(JsonArray tag, String name, @Nullable ResourceLocation item, @Nullable JsonObject trade) {
        if (item != null && trade != null) writeTrade("beekeeper/3/" + name, GenerateTradeJson.create(trade, stack(item, 1), 8, 16), tag);
    }

    private void writeTrade(String path, JsonObject trade, JsonArray tag) {
        file(DATA + "villager_trade/" + path + ".json", trade);
        tag.add(MOD + ":" + path);
    }

    private void tradeTag(int level, JsonArray values) {
        JsonObject tag = new JsonObject();
        tag.addProperty("replace", false);
        tag.add("values", values);
        file(DATA + "tags/villager_trade/beekeeper/level_" + level + ".json", tag);
    }

    private void englishLang() {
        Map<String, String> entries = new TreeMap<>();
        for (ResourceLocation bee : content.bees.keySet()) {
            // CustomBeeEntityType in 26.3 uses Resourceful Bees' namespace even for a foreign bee id.
            String path = bee.getResourcePath(), name = englishName(path);
            entries.put("entity." + MOD + "." + path, name);
            entries.put("entity_type." + MOD + "." + path, name);
            lang(entries, "bee_type", bee);
        }
        content.eggs.forEach(egg -> lang(entries, "item", egg));
        List<ResourceLocation> defaultCombNames = new ArrayList<>();
        for (ResourceLocation id : content.defaults.ids(Kind.HONEYCOMB)) {
            for (CombVariation variation : CombVariation.load(content.defaults, id)) {
                ResourceLocation name = variation.id();
                lang(entries, "comb_type", name);
                if ("minecraft".equals(name.getResourceDomain())) defaultCombNames.add(name);
            }
        }
        // 26.3's bundled language expects this spelling even though unqualified variation IDs are minecraft:*.
        for (ResourceLocation name : defaultCombNames) {
            entries.putIfAbsent("comb_type." + MOD + "." + name.getResourcePath().replace('/', '.'), englishName(name.getResourcePath()));
        }
        content.traits.forEach(id -> lang(entries, "trait_type", id));
        for (GenerateContent.Comb comb : content.combs) {
            lang(entries, "item", comb.item);
            lang(entries, "item", comb.blockItem);
            lang(entries, "block", comb.block);
        }
        for (GenerateContent.Honey honey : content.honeys) {
            lang(entries, "honey_type", honey.type);
            lang(entries, "item", honey.bottle);
            lang(entries, "item", honey.bucket);
            lang(entries, "item", honey.blockItem);
            lang(entries, "block", honey.liquid);
            lang(entries, "fluid", honey.source);
            lang(entries, "fluid_type", honey.fluidType);
        }
        JsonObject lang = new JsonObject();
        entries.forEach(lang::addProperty);
        file("assets/" + MOD + "/lang/en_us.json", lang);
    }

    private void beeLoot() {
        if (content.bees.isEmpty()) return;
        if (!content.hasPollen) throw new IllegalArgumentException("Resourceful Bees pollen is not registered");
        JsonObject entry = typed("minecraft:item");
        entry.addProperty("name", GenerateContent.POLLEN.toString());
        entry.add("condition", typed(MOD + ":bee_has_nectar"));
        entry.add("modifier", typed(MOD + ":random_pollen_recipe"));
        JsonArray entries = new JsonArray();
        entries.add(entry);
        JsonObject pool = new JsonObject();
        pool.add("entries", entries);
        pool.add("rolls", GenerateTradeJson.uniform(1, 10));
        JsonArray pools = new JsonArray();
        pools.add(pool);
        JsonObject loot = new JsonObject();
        loot.add("pools", pools);
        // 26.3 CustomBeeEntityType gives all RB bees the default resourcefulbees:entities/<bee path>.
        for (ResourceLocation bee : content.bees.keySet()) file(DATA + "loot_table/entities/" + bee.getResourcePath() + ".json", loot);
    }

    private void file(String path, JsonObject json) {
        for (String part : path.split("/", -1)) {
            if (part.equals(".") || part.equals("..") || !part.matches("[a-z0-9_.-]+")) {
                throw new IllegalArgumentException("Invalid generated resource path: " + path);
            }
        }
        JsonObject previous = files.putIfAbsent(path, json);
        if (previous != null && !previous.equals(json)) throw new IllegalArgumentException("Conflicting generated resource path: " + path);
    }

    private static String productPath(ResourceLocation id) {
        // Keep the flat local names. Scope nested local paths too, so rb:pack/foo cannot collide with pack:foo.
        String path = id.getResourcePath();
        return MOD.equals(id.getResourceDomain()) && !path.contains("/") ? path : id.getResourceDomain() + "/" + path;
    }

    private static JsonObject parent(BeeDefinition bee) {
        JsonObject ingredient = new JsonObject();
        ingredient.addProperty("id", bee.id().toString());
        ingredient.addProperty("neoforge:ingredient_type", MOD + ":bee_jar");
        JsonObject parent = new JsonObject();
        parent.add("parent", ingredient);
        parent.addProperty("displayEntity", bee.id().toString());
        parent.addProperty("feedAmount", bee.feedAmount());
        parent.add("feedItems", feedItems(bee.feedItems()));
        bee.feedReturnItem().filter(item -> !bee.createFeedReturnStack().isEmpty())
                .ifPresent(item -> parent.add("returnItem", item.toJson()));
        return parent;
    }

    private static JsonElement feedItems(BeeSelector selector) {
        if (selector.tag().isPresent()) return new JsonPrimitive("#" + selector.tag().get());
        if (selector.ids().size() == 1) return new JsonPrimitive(selector.ids().iterator().next().toString());
        JsonArray ids = new JsonArray();
        for (ResourceLocation id : selector.ids()) ids.add(id.toString());
        return ids;
    }

    private static JsonObject jar(BeeDefinition bee) {
        JsonObject name = new JsonObject();
        name.addProperty("translate", "entity_type." + MOD + "." + bee.id().getResourcePath());
        JsonObject occupant = new JsonObject();
        occupant.addProperty("entity_type", bee.id().toString());
        occupant.addProperty("insertion_game_time", 0);
        occupant.add("display_name", name);
        LegacyColor color = bee.jarColor();
        occupant.addProperty("color", color.animated() ? "rainbow" : "#" + Integer.toHexString(color.rgb()));
        JsonObject components = new JsonObject();
        components.add(MOD + ":jar_bee", occupant);
        JsonObject jar = stack(GenerateContent.BEE_JAR, 1);
        jar.add("components", components);
        return jar;
    }

    private static JsonObject square(char symbol, ResourceLocation input, ResourceLocation output) {
        JsonObject recipe = typed("minecraft:crafting_shaped");
        recipe.addProperty("category", "misc");
        String row = new String(new char[] {symbol, symbol});
        recipe.add("pattern", strings(row, row));
        JsonObject key = new JsonObject();
        key.addProperty(String.valueOf(symbol), input.toString());
        recipe.add("key", key);
        recipe.add("result", stack(output, 1));
        return recipe;
    }

    private static JsonObject shapeless(ResourceLocation output, int count, ResourceLocation... inputs) {
        JsonObject recipe = typed("minecraft:crafting_shapeless");
        recipe.addProperty("category", "misc");
        JsonArray ingredients = new JsonArray();
        for (ResourceLocation input : inputs) ingredients.add(input.toString());
        recipe.add("ingredients", ingredients);
        recipe.add("result", stack(output, count));
        return recipe;
    }

    private static JsonObject stack(ResourceLocation id, int count) {
        JsonObject result = new JsonObject();
        result.addProperty("id", id.toString());
        if (count != 1) result.addProperty("count", count);
        return result;
    }

    private static JsonObject typed(String type) {
        JsonObject object = new JsonObject();
        object.addProperty("type", type);
        return object;
    }

    private static JsonArray strings(String... values) {
        JsonArray array = new JsonArray();
        for (String value : values) array.add(value);
        return array;
    }

    private static void lang(Map<String, String> entries, String prefix, @Nullable ResourceLocation id) {
        if (id != null) entries.put(prefix + "." + id.getResourceDomain() + "." + id.getResourcePath().replace('/', '.'), englishName(id.getResourcePath()));
    }

    private static String englishName(String path) {
        char[] chars = path.replace('_', ' ').toCharArray();
        boolean capitalize = true;
        for (int i = 0; i < chars.length; i++) {
            if (Character.isWhitespace(chars[i])) capitalize = true;
            else if (capitalize) {
                chars[i] = Character.toTitleCase(chars[i]);
                capitalize = false;
            }
        }
        return new String(chars);
    }

    private static final class Child {
        final BeeDefinition bee;
        final BeeDefinition.Family family;

        Child(BeeDefinition bee, BeeDefinition.Family family) {
            this.bee = bee;
            this.family = family;
        }
    }
}
