package com.teamresourceful.resourcefulbees.commands;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.breeder.LegacyStackTemplate;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.BundledDefaults.Kind;
import com.teamresourceful.resourcefulbees.data.HoneycombDefinition;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandHandler;
import net.minecraft.command.CommandResultStats;
import net.minecraft.command.ICommandSender;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.Assert.*;

/** Real Forge command dispatcher and real startup definitions, with registry keys supplied at the game boundary. */
public class GenerateCommandTest {
    private static final String COMMAND = "resourcefulbees generate";
    private static final String DATA = "data/resourcefulbees/";
    private static final String CRAFT = DATA + "recipe/crafting/";
    private static final String BREEDER = DATA + "recipe/breeder/";
    private static final String TRADE = DATA + "villager_trade/beekeeper/";
    private static final String TAG = DATA + "tags/villager_trade/beekeeper/";
    private static final String LANG = "assets/resourcefulbees/lang/en_us.json";
    private static final String LOOT = DATA + "loot_table/entities/";
    private static final String[] LEAVES = {"recipe honeycomb", "recipe honey", "recipe breeder", "recipe chamber", "trade beekeeper", "lang", "loot"};

    @Rule public final TemporaryFolder scratch = new TemporaryFolder();
    private final Sender operator = new Sender(2);
    // Mimic a real Forge non-op, who refuses even canUseCommand(0, "resourcefulbees").
    private final Sender player = new Sender(-1);
    private final CommandHandler dispatcher = new CommandHandler() {
        @Override protected MinecraftServer getServer() { return null; }
    };
    private Path resources;
    private GenerateContent content;
    private int contentReads, adminMessages;

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Before public void setUp() throws IOException {
        resources = scratch.getRoot().toPath().resolve("config/resourcefulbees/resources");
        BundledDefaults catalog = BundledDefaults.load();
        content = fixture(catalog, BeeDefinition.load(catalog, id("coal_bee")), BeeDefinition.load(catalog, id("rgbee_bee")));
        dispatcher.registerCommand(new ResourcefulBeesCommand(new GenerateCommand(() -> resources, () -> {
            contentReads++;
            return content;
        })));
        CommandBase.setCommandListener((sender, command, flags, key, args) -> adminMessages++);
    }

    @After public void clearListener() { CommandBase.setCommandListener(null); }

    @Test public void guardsEveryLeafBeforeReadingContentOrCreatingDirectories() {
        for (Sender denied : Arrays.asList(player, new Sender(1))) {
            for (String leaf : LEAVES) {
                assertEquals(leaf, 0, dispatcher.executeCommand(denied, "/" + COMMAND + " " + leaf));
                assertEquals("commands.generic.permission", ((TextComponentTranslation) denied.last()).getKey());
            }
        }
        assertEquals(0, contentReads);
        assertEquals(0, adminMessages);
        assertFalse(Files.exists(resources));
    }

    @Test public void offersOnlyReachableLiteralsAndRejectsArgumentsOutsideTheGrammar() {
        assertEquals(Arrays.asList("recipe", "trade", "lang", "loot"), complete(operator, " "));
        assertEquals(Arrays.asList("recipe", "trade"), complete(player, " "));
        assertEquals(Arrays.asList("honeycomb", "honey", "breeder", "chamber"), complete(operator, " recipe "));
        assertEquals(Arrays.asList("honeycomb", "honey"), complete(operator, " recipe hon"));
        assertEquals(Collections.singletonList("beekeeper"), complete(operator, " trade b"));
        assertTrue(complete(player, " recipe ").isEmpty());
        assertTrue(complete(player, " trade ").isEmpty());
        assertTrue(complete(operator, " recipe honey ").isEmpty());
        assertTrue(complete(operator, " recipe H").isEmpty());
        assertTrue(complete(operator, " unknown ").isEmpty());
        for (String suffix : Arrays.asList("", " recipe", " trade", " recipes", " Recipe honey", " recipe Honey", " recipe ../honey",
                " recipe @a", " loot @a", " lang de_de", " trade beekeeper extra", " recipe honey extra")) {
            assertEquals(suffix, 0, dispatcher.executeCommand(operator, "/" + COMMAND + suffix));
            assertEquals("commands.generic.usage", ((TextComponentTranslation) operator.last()).getKey());
        }
        assertEquals(0, contentReads);
        assertFalse(Files.exists(resources));
    }

    @Test public void generatesBothCombRecipesWithModernItemsAndCountsAndOverwrites() throws IOException {
        Path block = resources.resolve(CRAFT + "coal_honeycomb_block.json");
        Files.createDirectories(block.getParent());
        Files.write(block, "stale longer text to be truncated".getBytes(StandardCharsets.UTF_8));
        run("recipe honeycomb");
        assertEquals(2, fileCount(CRAFT));
        assertEquals(json("{\"type\":\"minecraft:crafting_shaped\",\"category\":\"misc\",\"pattern\":[\"CC\",\"CC\"],"
                        + "\"key\":{\"C\":\"resourcefulbees:coal_honeycomb\"},\"result\":{\"id\":\"resourcefulbees:coal_honeycomb_block\"}}"),
                read(CRAFT + "coal_honeycomb_block.json"));
        assertCraft("coal_honeycomb", "coal_honeycomb", 4, "resourcefulbees:coal_honeycomb_block");
        assertEquals("Generated Resourceful Bees honeycomb recipes.", operator.last().getUnformattedText());
        assertEquals(0, adminMessages);
    }

    @Test public void generatesSixHoneyConversionsAndOnlyPairsWithBothProducts() throws IOException {
        run("recipe honey");
        assertEquals(8, fileCount(CRAFT)); // rainbow (all six) and partial (bottle <-> bucket)
        JsonObject block = read(CRAFT + "rainbow_honey_block.json");
        assertEquals("[\"HH\",\"HH\"]", block.get("pattern").toString());
        assertEquals("resourcefulbees:rainbow_honey_bottle", block.getAsJsonObject("key").get("H").getAsString());
        assertEquals(json("{\"id\":\"resourcefulbees:rainbow_honey_block\"}"), block.getAsJsonObject("result"));
        String b = "minecraft:glass_bottle", bucket = "minecraft:bucket", honey = "resourcefulbees:rainbow_honey_bottle";
        assertCraft("rainbow_honey_bottle", "rainbow_honey_bottle", 4, "resourcefulbees:rainbow_honey_block", b, b, b, b);
        assertCraft("rainbow_bottle_to_bucket", "rainbow_honey_bucket", 1, bucket, honey, honey, honey, honey);
        assertCraft("rainbow_bucket_to_bottle", "rainbow_honey_bottle", 4, b, b, b, b, "resourcefulbees:rainbow_honey_bucket");
        assertCraft("rainbow_block_to_bucket", "rainbow_honey_bucket", 1, "resourcefulbees:rainbow_honey_block", bucket);
        assertCraft("rainbow_bucket_to_block", "rainbow_honey_block", 1, "resourcefulbees:rainbow_honey_bucket");
        assertFalse(Files.exists(resources.resolve(CRAFT + "partial_honey_block.json")));
        assertTrue(Files.isRegularFile(resources.resolve(CRAFT + "partial_bottle_to_bucket.json")));
        assertFalse(Files.exists(resources.resolve(CRAFT + "honey_block.json")));
    }

    @Test public void generatesOnlyCustomSolidificationWithASourceAndABlock() throws IOException {
        run("recipe chamber");
        String chamber = DATA + "recipe/solidification/";
        assertEquals(1, fileCount(chamber));
        assertEquals(json("{\"fluid\":{\"ingredient\":\"resourcefulbees:rainbow_honey_fluid_source\",\"amount\":1000},"
                        + "\"result\":{\"id\":\"resourcefulbees:rainbow_honey_block\"},\"time\":200,\"type\":\"resourcefulbees:solidification\"}"),
                read(chamber + "rainbow_honey_block.json"));
    }

    @Test public void groupsReversedParentsAndWritesTheWholeWeightedPoolForEachChild() throws IOException {
        BundledDefaults catalog = content.defaults;
        BeeDefinition first = definition(catalog, "first_bee", "\"feedItems\":[\"minecraft:poppy\",\"minecraft:rose_bush\"],\"feedAmount\":4");
        BeeDefinition second = definition(catalog, "second_bee", "\"feedItems\":\"#minecraft:flowers\",\"feedReturnItem\":\"minecraft:bucket\"");
        BeeDefinition child = definition(catalog, "child_bee", family("first_bee", "second_bee", 3, 0.75));
        BeeDefinition other = definition(catalog, "other_bee", family("second_bee", "first_bee", 7, 1));
        BeeDefinition invalid = definition(catalog, "missing_parent_bee", family("first_bee", "unregistered_bee", 4, 1));
        BeeDefinition zero = definition(catalog, "zero_weight_bee", family("first_bee", "second_bee", 0, 1));
        content = fixture(catalog, first, second, child, other, invalid, zero);
        run("recipe breeder");
        assertEquals(2, fileCount(BREEDER));
        JsonObject recipe = read(BREEDER + "second_bee_first_bee_child_bee.json");
        assertEquals(recipe, read(BREEDER + "second_bee_first_bee_other_bee.json"));
        assertEquals("resourcefulbees:breeder", recipe.get("type").getAsString());
        assertEquals("#minecraft:flowers", recipe.getAsJsonObject("parent1").get("feedItems").getAsString());
        assertEquals(json("{\"id\":\"minecraft:bucket\"}"), recipe.getAsJsonObject("parent1").getAsJsonObject("returnItem"));
        JsonObject parent = recipe.getAsJsonObject("parent2");
        assertEquals(4, parent.get("feedAmount").getAsInt());
        assertEquals("[\"minecraft:poppy\",\"minecraft:rose_bush\"]", parent.get("feedItems").toString());
        assertEquals(json("{\"id\":\"resourcefulbees:first_bee\",\"neoforge:ingredient_type\":\"resourcefulbees:bee_jar\"}"), parent.getAsJsonObject("parent"));
        JsonArray pool = recipe.getAsJsonArray("outputs");
        assertEquals(2, pool.size());
        assertEquals(3, pool.get(0).getAsJsonObject().get("weight").getAsDouble(), 0);
        assertEquals(0.75, pool.get(0).getAsJsonObject().get("chance").getAsDouble(), 0);
        assertEquals(7, pool.get(1).getAsJsonObject().get("weight").getAsDouble(), 0);
        assertEquals("resourcefulbees:child_bee", occupant(pool.get(0).getAsJsonObject().getAsJsonObject("child")).get("entity_type").getAsString());
        assertFalse(recipe.has("optional"));
        assertFalse(recipe.has("time"));
        assertTrue(operator.messages.isEmpty());
    }

    @Test public void writesCountAndComponentsWithoutInventingAnUnboundReturn() throws IOException {
        BundledDefaults catalog = content.defaults;
        String template = "{\"id\":\"minecraft:bone_meal\",\"count\":7,\"components\":{\"minecraft:repair_cost\":5,"
                + "\"minecraft:custom_data\":{\"fixture\":\"feed_return\",\"Damage\":23}}}";
        BeeDefinition first = definition(catalog, "first_bee", "\"feedAmount\":2,\"feedReturnItem\":" + template);
        BeeDefinition second = definition(catalog, "second_bee", "\"feedReturnItem\":{\"id\":\"addon:absent\",\"count\":7}");
        BeeDefinition child = definition(catalog, "child_bee", family("first_bee", "second_bee", 10, 1));
        content = fixture(catalog, first, second, child);
        run("recipe breeder");
        assertEquals(1, fileCount(BREEDER));
        JsonObject recipe = read(BREEDER + "second_bee_first_bee_child_bee.json");
        assertFalse(recipe.getAsJsonObject("parent1").has("returnItem"));
        JsonObject parent = recipe.getAsJsonObject("parent2");
        assertEquals(2, parent.get("feedAmount").getAsInt());
        JsonObject declared = parent.getAsJsonObject("returnItem");
        assertEquals(json(template), declared);
        ItemStack stack = LegacyStackTemplate.read(declared).create();
        assertSame(Items.DYE, stack.getItem());
        assertEquals(15, stack.getMetadata());
        assertEquals(7, stack.getCount());
        assertEquals(5, stack.getRepairCost());
        assertEquals(23, stack.getSubCompound("minecraft:custom_data").getByte("Damage"));
    }

    @Test public void writesZeroFeedForAParentWithNoBreedingSection() throws IOException {
        BundledDefaults catalog = content.defaults;
        BeeDefinition omitted = BeeDefinition.decode(catalog, id("omitted_bee"), new JsonObject());
        BeeDefinition empty = definition(catalog, "empty_bee", "");
        BeeDefinition child = definition(catalog, "child_bee", family("omitted_bee", "empty_bee", 10, 1));
        content = fixture(catalog, omitted, empty, child);
        run("recipe breeder");
        assertEquals(1, fileCount(BREEDER));
        JsonObject recipe = read(BREEDER + "omitted_bee_empty_bee_child_bee.json");
        JsonObject first = recipe.getAsJsonObject("parent1");
        JsonObject second = recipe.getAsJsonObject("parent2");
        assertEquals(omitted.id().toString(), first.get("displayEntity").getAsString());
        assertEquals(empty.id().toString(), second.get("displayEntity").getAsString());
        assertEquals(0, first.get("feedAmount").getAsInt());
        assertEquals(1, second.get("feedAmount").getAsInt());
        for (JsonObject parent : Arrays.asList(first, second)) {
            assertEquals("minecraft:poppy", parent.get("feedItems").getAsString());
            assertFalse(parent.has("returnItem"));
        }
    }

    @Test public void writesCurrentTradeShapeAndKeepsConfiguredProvidersAndStaticTagReferences() throws IOException {
        run("trade beekeeper");
        assertEquals(3, fileCount(TRADE + "3")); // Coal comb and Rainbow bottle/bucket, not its absent block trade.
        assertEquals(2, fileCount(TRADE + "5"));
        JsonObject bottle = read(TRADE + "3/rainbow_honey_bottle.json");
        assertEquals(json("{\"id\":\"resourcefulbees:gold_rose_bush\",\"count\":{\"min\":8,\"max\":16,\"type\":\"minecraft:uniform\"}}"), bottle.getAsJsonObject("wants"));
        assertEquals("minecraft:glass_bottle", bottle.getAsJsonObject("additional_wants").get("id").getAsString());
        assertEquals(json("{\"min\":1,\"max\":4,\"type\":\"minecraft:uniform\"}"), bottle.getAsJsonObject("additional_wants").getAsJsonObject("count"));
        assertEquals(8, bottle.get("max_uses").getAsInt());
        assertEquals(3, bottle.get("xp").getAsInt());
        assertEquals(0.05, bottle.get("reputation_discount").getAsDouble(), 0.00001);
        assertEquals(json("{\"count\":1,\"type\":\"minecraft:set_count\"}"), bottle.getAsJsonObject("given_item_modifier"));
        assertFalse(bottle.has("given_item_modifiers"));
        JsonObject coal = read(TRADE + "5/coal_bee.json");
        assertEquals(64, coal.getAsJsonObject("wants").getAsJsonObject("count").get("max").getAsInt());
        assertEquals(4, coal.getAsJsonObject("additional_wants").getAsJsonObject("count").get("min").getAsInt());
        assertEquals(2, coal.get("max_uses").getAsInt());
        JsonObject occupant = occupant(coal.getAsJsonObject("gives"));
        assertEquals("resourcefulbees:coal_bee", occupant.get("entity_type").getAsString());
        assertEquals("entity_type.resourcefulbees.coal_bee", occupant.getAsJsonObject("display_name").get("translate").getAsString());
        assertEquals(0, occupant.get("insertion_game_time").getAsLong());
        assertFalse(occupant.has("entity_data"));
        assertEquals("#303030", occupant.get("color").getAsString());
        assertEquals("rainbow", occupant(read(TRADE + "5/rgbee_bee.json").getAsJsonObject("gives")).get("color").getAsString());
        assertTag(3, "honeycomb", "honey_bottle", "honey_bucket", "honey_block", "rainbow_honey_bottle", "rainbow_honey_bucket", "coal_honeycomb");
        assertTag(5, "queen_bee_banner", "coal_bee", "rgbee_bee");
        assertFalse(Files.exists(resources.resolve(TRADE + "5/queen_bee_banner.json")));
        assertEquals(0, adminMessages);
    }

    @Test public void exportsTradeMetadataFromALocalStartupBee() throws IOException {
        Path local = scratch.newFolder("trade-bee").toPath();
        Files.createDirectory(local.resolve("bees"));
        Files.write(local.resolve("bees/Local Trader.json"), ("{\"resourcefulbees:trade/v1\":{\"amount\":{\"min\":2,\"max\":3},"
                + "\"secondaryItem\":\"minecraft:bucket\",\"secondaryItemCost\":2,\"maxTrades\":7,\"xp\":11,\"reputationDiscount\":0.17},"
                + "\"resourcefulbees:rendering/v1\":{\"colors\":{\"jarColor\":\"#0033AA\"}}}").getBytes(StandardCharsets.UTF_8));
        BundledDefaults catalog = BundledDefaults.loadStartup(local, true, false, false);
        content = fixture(catalog, BeeDefinition.load(catalog, id("local_trader_bee")));
        run("trade beekeeper");
        JsonObject trade = read(TRADE + "5/local_trader_bee.json");
        assertEquals(json("{\"min\":2,\"max\":3,\"type\":\"minecraft:uniform\"}"), trade.getAsJsonObject("given_item_modifier").get("count"));
        assertEquals(2, trade.getAsJsonObject("additional_wants").get("count").getAsInt());
        assertEquals(7, trade.get("max_uses").getAsInt());
        assertEquals(11, trade.get("xp").getAsInt());
        assertEquals(0.17, trade.get("reputation_discount").getAsDouble(), 0.00001);
        assertEquals("#33aa", occupant(trade.getAsJsonObject("gives")).get("color").getAsString());
        assertTag(5, "queen_bee_banner", "local_trader_bee");
    }

    @Test public void languageUsesActiveDefinitionsAndRegisteredContentNotAnArchivedTranslation() throws IOException {
        Path local = scratch.newFolder("local-bees").toPath();
        Files.createDirectory(local.resolve("bees"));
        Files.write(local.resolve("bees/Extra Worker.json"), "{}".getBytes(StandardCharsets.UTF_8));
        BundledDefaults catalog = BundledDefaults.loadStartup(local, true, false, false);
        content = fixture(catalog, BeeDefinition.load(catalog, id("extra_worker_bee")));
        run("lang");
        JsonObject names = read(LANG);
        assertEquals("Extra Worker Bee", names.get("entity.resourcefulbees.extra_worker_bee").getAsString());
        assertEquals("Extra Worker Bee", names.get("entity_type.resourcefulbees.extra_worker_bee").getAsString());
        assertEquals("Extra Worker Bee", names.get("bee_type.resourcefulbees.extra_worker_bee").getAsString());
        assertEquals("Extra Worker Bee Spawn Egg", names.get("item.resourcefulbees.extra_worker_bee_spawn_egg").getAsString());
        assertEquals("Coal Honeycomb Block", names.get("block.resourcefulbees.coal_honeycomb_block").getAsString());
        assertEquals("Honey", names.get("fluid_type.resourcefulbees.honey").getAsString());
        assertEquals("Rainbow Honey", names.get("fluid_type.resourcefulbees.rainbow_honey").getAsString());
        assertEquals("Rainbow Honey Fluid Source", names.get("fluid.resourcefulbees.rainbow_honey_fluid_source").getAsString());
        assertTrue(names.has("honey_type.resourcefulbees.rainbow"));
        assertEquals("Coal", names.get("comb_type.resourcefulbees.coal").getAsString());
        assertEquals("Coal", names.get("comb_type.minecraft.coal").getAsString());
        assertTrue(names.has("trait_type.resourcefulbees.sculk"));
        assertFalse(names.has("bee_typeextra_worker_bee"));
        assertFalse(names.has("entity_type.resourcefulbees.coal_bee"));
        assertTrue(operator.messages.isEmpty());
    }

    @Test public void combTradeUsesTheRegisteredItemRatherThanStringOrObjectVariationOutputs() throws IOException {
        Path config = scratch.newFolder("comb-config").toPath();
        write(config.resolve("honeycombs/Wild Comb.json"), "{\"honeycomb\":{\"block\":false,\"tradeData\":{\"amount\":2}},\"variations\":["
                + "{\"identifier\":\"wild_comb\",\"defaultComb\":\"minecraft:coal\",\"defaultCombBlock\":\"minecraft:coal_block\"},"
                + "{\"identifier\":\"variant_pack:burrows/orchard\",\"defaultComb\":{\"id\":\"minecraft:gold_ingot\"},"
                + "\"defaultCombBlock\":{\"id\":\"minecraft:gold_block\"}}]}");
        write(config.resolve("honeycombs/Variation Only.json"), "{\"variations\":[{\"identifier\":\"food_pack:apple\","
                + "\"defaultComb\":\"minecraft:apple\",\"defaultCombBlock\":\"minecraft:apple\"}]}");
        write(config.resolve("honeycombs/No Trade.json"), "{\"honeycomb\":{\"block\":false,\"tradeData\":null}}");
        BundledDefaults catalog = BundledDefaults.loadStartup(config, false, false, false);
        assertEquals(Collections.singleton(id("wild_comb_honeycomb")), GenerateContent.combTradeData(catalog).keySet());
        useStartupProducts(catalog, Collections.emptyList());

        run("trade beekeeper");
        assertEquals(1, fileCount(TRADE + "3"));
        JsonObject trade = read(TRADE + "3/wild_comb_honeycomb.json");
        assertEquals(json("{\"id\":\"resourcefulbees:wild_comb_honeycomb\"}"), trade.get("gives"));
        assertEquals(2, trade.getAsJsonObject("given_item_modifier").get("count").getAsInt());
        assertTag(3, "honeycomb", "honey_bottle", "honey_bucket", "honey_block", "wild_comb_honeycomb");
        run("recipe honeycomb");
        assertFalse("A variation's output block is not the comb's storage block", Files.exists(resources.resolve(CRAFT)));

        run("lang");
        JsonObject names = read(LANG);
        assertTrue(names.has("comb_type.resourcefulbees.wild_comb"));
        assertTrue(names.has("comb_type.minecraft.wild_comb"));
        assertTrue(names.has("comb_type.variant_pack.burrows.orchard"));
        assertFalse(names.has("comb_type.resourcefulbees.burrows.orchard"));
        assertTrue(names.has("comb_type.food_pack.apple"));
        assertTrue(names.has("item.resourcefulbees.wild_comb_honeycomb"));
        assertFalse(names.has("comb_type.resourcefulbees.variation_only"));
        assertFalse(names.has("block.resourcefulbees.wild_comb_honeycomb_block"));
    }

    @Test public void beekeeperExportDefaultsNullableAuthorFieldsWithoutSuppressingOtherTrades() throws IOException {
        Path config = scratch.newFolder("nullable-comb-config").toPath();
        Path honeycombs = Files.createDirectories(config.resolve("honeycombs"));
        // Shared, unmodified authoring fixtures for the 26.3 HoneycombDefinition codec witness.
        for (String name : Arrays.asList("Bucket Cost", "Missing Fields", "No Trade", "Nullable Numbers", "Nullable Secondary")) {
            String file = name + ".json";
            try (InputStream in = getClass().getResourceAsStream("/beekeeper/generated-null/" + file)) {
                assertNotNull(file, in);
                Files.copy(in, honeycombs.resolve(file));
            }
        }
        useStartupProducts(BundledDefaults.loadStartup(config, false, false, false), Collections.emptyList());

        run("trade beekeeper");
        assertEquals(4, fileCount(TRADE + "3"));
        assertTag(3, "honeycomb", "honey_bottle", "honey_bucket", "honey_block", "bucket_cost_honeycomb",
                "missing_fields_honeycomb", "nullable_numbers_honeycomb", "nullable_secondary_honeycomb");
        assertTag(5, "queen_bee_banner");
        assertFalse(Files.exists(resources.resolve(TRADE + "3/no_trade_honeycomb.json")));

        JsonObject missing = read(TRADE + "3/missing_fields_honeycomb.json");
        assertNullableTradeDefaults(missing, "missing_fields_honeycomb", 1);
        JsonObject numbers = read(TRADE + "3/nullable_numbers_honeycomb.json");
        assertNullableTradeDefaults(numbers, "nullable_numbers_honeycomb", 1);
        missing.remove("gives");
        numbers.remove("gives");
        assertEquals("Nullable members export exactly as omitted members", missing, numbers);
        assertNullableTradeDefaults(read(TRADE + "3/nullable_secondary_honeycomb.json"), "nullable_secondary_honeycomb", 3);

        JsonObject bucket = read(TRADE + "3/bucket_cost_honeycomb.json");
        assertEquals(json("{\"id\":\"minecraft:bucket\",\"count\":{\"min\":1,\"max\":4,\"type\":\"minecraft:uniform\"}}"),
                bucket.getAsJsonObject("additional_wants"));
        assertEquals(json("{\"id\":\"resourcefulbees:bucket_cost_honeycomb\"}"), bucket.getAsJsonObject("gives"));
        assertEquals(json("{\"type\":\"minecraft:set_count\",\"count\":2}"), bucket.getAsJsonObject("given_item_modifier"));
        assertEquals(6, bucket.get("max_uses").getAsInt());
        assertEquals(4, bucket.get("xp").getAsInt());
        assertEquals(0.125, bucket.get("reputation_discount").getAsDouble(), 0);
    }

    @Test public void beekeeperExportStillRejectsNonNullMalformedProvider() throws IOException {
        Path config = scratch.newFolder("malformed-comb-config").toPath();
        write(config.resolve("honeycombs/Bad Amount.json"), "{\"honeycomb\":{\"tradeData\":{\"amount\":true}}}");
        useStartupProducts(BundledDefaults.loadStartup(config, false, false, false), Collections.emptyList());
        assertEquals(0, dispatcher.executeCommand(operator, "/" + COMMAND + " trade beekeeper"));
        assertEquals("commands.generic.exception", ((TextComponentTranslation) operator.last()).getKey());
        assertFalse(Files.exists(resources));
    }

    private static void assertNullableTradeDefaults(JsonObject trade, String item, int amount) {
        assertEquals(json("{\"id\":\"resourcefulbees:" + item + "\"}"), trade.getAsJsonObject("gives"));
        assertEquals(json("{\"type\":\"minecraft:set_count\",\"count\":" + amount + "}"), trade.getAsJsonObject("given_item_modifier"));
        assertFalse(trade.has("given_item_modifiers"));
        assertFalse(trade.has("additional_wants"));
        assertEquals(8, trade.get("max_uses").getAsInt());
        assertEquals(3, trade.get("xp").getAsInt());
        assertEquals(0.05, trade.get("reputation_discount").getAsDouble(), 0);
    }

    @Test public void combRecipesAndTradeTagsKeepEqualPathsInDifferentNamespacesSeparate() throws IOException {
        Path config = scratch.newFolder("comb-config").toPath();
        Path pack = scratch.newFolder("comb-pack").toPath();
        String[] namespaces = {"orchard_pack", "resourcefulbees", "second_pack"};
        String[] definitionPaths = {"vein/dust", "orchard_pack/vein/dust", "vein/dust"};
        for (int i = 0; i < namespaces.length; i++) {
            write(pack.resolve("data/" + namespaces[i] + "/resourcefulbees/honeycombs/" + definitionPaths[i] + ".json"),
                    "{\"honeycomb\":{\"tradeData\":{\"amount\":" + (2 + i) + "}},\"variations\":[]}");
        }
        BundledDefaults catalog = BundledDefaults.loadStartup(config, false, false, false, Collections.singletonList(pack));
        useStartupProducts(catalog, Collections.emptyList());
        run("recipe honeycomb");
        run("trade beekeeper");
        assertEquals(6, fileCount(CRAFT));
        assertEquals(3, fileCount(TRADE + "3"));
        for (int i = 0; i < namespaces.length; i++) {
            String stem = definitionPaths[i] + "_honeycomb", output = namespaces[i] + "/" + stem;
            String item = namespaces[i] + ":" + stem;
            JsonObject blockRecipe = read(CRAFT + output + "_block.json");
            assertEquals(item, blockRecipe.getAsJsonObject("key").get("C").getAsString());
            assertEquals(item + "_block", blockRecipe.getAsJsonObject("result").get("id").getAsString());
            JsonObject itemRecipe = read(CRAFT + output + ".json");
            assertEquals(item + "_block", itemRecipe.getAsJsonArray("ingredients").get(0).getAsString());
            assertEquals(item, itemRecipe.getAsJsonObject("result").get("id").getAsString());
            assertEquals(4, itemRecipe.getAsJsonObject("result").get("count").getAsInt());
            JsonObject trade = read(TRADE + "3/" + output + ".json");
            assertEquals(item, trade.getAsJsonObject("gives").get("id").getAsString());
            assertEquals(2 + i, trade.getAsJsonObject("given_item_modifier").get("count").getAsInt());
        }
        assertTag(3, "honeycomb", "honey_bottle", "honey_bucket", "honey_block", "orchard_pack/vein/dust_honeycomb",
                "resourcefulbees/orchard_pack/vein/dust_honeycomb", "second_pack/vein/dust_honeycomb");
    }

    @Test public void externalHoneyUsesTheVariantStemForSourceAndLanguageIds() throws IOException {
        Path config = scratch.newFolder("honey-config").toPath();
        Path pack = scratch.newFolder("honey-pack").toPath();
        write(pack.resolve("data/orchard_pack/resourcefulbees/honey/forest/amber.json"),
                "{\"resourcefulbees:bottle/v1\":{\"tradeData\":{\"amount\":2}},\"resourcefulbees:block/v1\":{},\"resourcefulbees:fluid/v1\":{}}");
        BundledDefaults catalog = BundledDefaults.loadStartup(config, false, false, false, Collections.singletonList(pack));
        HoneyContent.load(catalog);
        HoneyContent.Variant variant = HoneyContent.variants().stream().filter(v -> v.definition != null).findFirst().get();
        useStartupProducts(catalog, Collections.singletonList(new GenerateContent.Honey(variant, variant.id("_bottle"),
                variant.id("_bucket"), variant.id("_block"), variant.id("_fluid_block"), true)));

        run("recipe honey");
        run("recipe chamber");
        run("trade beekeeper");
        run("lang");
        String path = "orchard_pack/forest/amber", stem = "orchard_pack:forest/amber_honey";
        assertEquals(6, fileCount(CRAFT));
        assertEquals(stem + "_bottle", read(CRAFT + path + "_honey_block.json").getAsJsonObject("key").get("H").getAsString());
        JsonObject chamber = read(DATA + "recipe/solidification/" + path + "_honey_block.json");
        assertEquals(stem + "_fluid_source", chamber.getAsJsonObject("fluid").get("ingredient").getAsString());
        assertEquals(stem + "_block", chamber.getAsJsonObject("result").get("id").getAsString());
        assertEquals(stem + "_bottle", read(TRADE + "3/" + path + "_honey_bottle.json").getAsJsonObject("gives").get("id").getAsString());
        assertTag(3, "honeycomb", "honey_bottle", "honey_bucket", "honey_block", path + "_honey_bottle");
        JsonObject lang = read(LANG);
        assertTrue(lang.has("honey_type.orchard_pack.forest.amber"));
        assertTrue(lang.has("fluid_type.orchard_pack.forest.amber_honey"));
        assertTrue(lang.has("fluid.orchard_pack.forest.amber_honey_fluid_source"));
        assertTrue(lang.has("block.orchard_pack.forest.amber_honey_fluid_block"));
    }

    @Test public void lootHasRealNectarConditionAndRandomPollenModifierAndReportsCount() throws IOException {
        run("loot");
        assertEquals(2, fileCount(LOOT));
        JsonObject loot = read(LOOT + "coal_bee.json");
        assertEquals(json("{\"pools\":[{\"rolls\":{\"min\":1,\"max\":10,\"type\":\"minecraft:uniform\"},\"entries\":[{"
                        + "\"name\":\"resourcefulbees:pollen\",\"type\":\"minecraft:item\",\"condition\":{\"type\":\"resourcefulbees:bee_has_nectar\"},"
                        + "\"modifier\":{\"type\":\"resourcefulbees:random_pollen_recipe\"}}]}]}"), loot);
        assertEquals(loot, read(LOOT + "rgbee_bee.json"));
        assertEquals(Integer.valueOf(2), operator.stats.get(CommandResultStats.Type.QUERY_RESULT));
        assertEquals("Generated 2 Resourceful Bees loot tables.", operator.last().getUnformattedText());
        assertEquals(0, adminMessages);
    }

    @Test public void aWriteFailureIsNotReportedAsSuccess() throws IOException {
        Files.createDirectories(resources.getParent());
        Files.write(resources, new byte[] {1}); // A plain file blocks the output directory tree.
        assertEquals(0, dispatcher.executeCommand(operator, COMMAND + " loot"));
        assertEquals("commands.generic.exception", ((TextComponentTranslation) operator.last()).getKey());
        assertFalse(operator.stats.containsKey(CommandResultStats.Type.QUERY_RESULT));
        assertEquals(0, adminMessages);
        assertEquals(1, Files.size(resources));
    }

    private static GenerateContent fixture(BundledDefaults catalog, BeeDefinition... bees) {
        Set<ResourceLocation> eggs = new LinkedHashSet<>();
        for (BeeDefinition bee : bees) eggs.add(id(bee.id().getResourcePath() + "_spawn_egg"));
        ResourceLocation coal = id("coal_honeycomb"), storage = id("coal_honeycomb_block");
        List<GenerateContent.Comb> combs = Arrays.asList(new GenerateContent.Comb(coal, storage, storage, GenerateContent.combTradeData(catalog).get(coal)),
                new GenerateContent.Comb(id("nostorage_honeycomb"), null, null, null));
        List<GenerateContent.Honey> honeys = Arrays.asList(new GenerateContent.Honey(null, null, id("honey_bucket"), null,
                        id("honey_fluid_block"), id("honey_fluid_source"), id("honey")),
                new GenerateContent.Honey(id("rainbow"), id("rainbow_honey_bottle"), id("rainbow_honey_bucket"), id("rainbow_honey_block"),
                        id("rainbow_honey_fluid_block"), id("rainbow_honey_fluid_source"), id("rainbow_honey")),
                new GenerateContent.Honey(id("partial"), id("partial_honey_bottle"), id("partial_honey_bucket"), null, null, null, null));
        return new GenerateContent(catalog, Arrays.asList(bees), eggs, combs, honeys, true, true, true);
    }

    private void useStartupProducts(BundledDefaults catalog, List<GenerateContent.Honey> honeys) {
        Map<ResourceLocation, JsonObject> trades = GenerateContent.combTradeData(catalog);
        List<GenerateContent.Comb> combs = new ArrayList<>();
        for (ResourceLocation id : catalog.ids(Kind.HONEYCOMB)) {
            HoneycombDefinition comb = HoneycombDefinition.load(catalog, id);
            if (comb != null) combs.add(new GenerateContent.Comb(comb.itemId(), comb.blockId(), comb.blockId(), trades.get(comb.itemId())));
        }
        content = new GenerateContent(catalog, Collections.emptyList(), Collections.emptySet(), combs, honeys, true, true, true);
    }

    private static void write(Path path, String json) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, json.getBytes(StandardCharsets.UTF_8));
    }

    private void run(String leaf) { assertEquals(leaf, 1, dispatcher.executeCommand(operator, "/" + COMMAND + " " + leaf)); }
    private List<String> complete(Sender sender, String suffix) { return dispatcher.getTabCompletions(sender, COMMAND + suffix, BlockPos.ORIGIN); }
    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }
    private static JsonObject json(String text) { return new JsonParser().parse(text).getAsJsonObject(); }
    private static JsonObject occupant(JsonObject stack) { return stack.getAsJsonObject("components").getAsJsonObject("resourcefulbees:jar_bee"); }
    private static BeeDefinition definition(BundledDefaults catalog, String path, String breeding) {
        return BeeDefinition.decode(catalog, id(path), json("{\"resourcefulbees:breeding/v1\":{" + breeding + "}}"));
    }
    private static String family(String first, String second, double weight, double chance) {
        return "\"families\":[{\"parent1\":\"" + id(first) + "\",\"parent2\":\"" + id(second) + "\",\"weight\":" + weight + ",\"chance\":" + chance + "}]";
    }
    private JsonObject read(String path) throws IOException {
        try (Reader in = Files.newBufferedReader(resources.resolve(path), StandardCharsets.UTF_8)) { return new JsonParser().parse(in).getAsJsonObject(); }
    }
    private long fileCount(String directory) throws IOException {
        try (Stream<Path> paths = Files.walk(resources.resolve(directory))) { return paths.filter(Files::isRegularFile).count(); }
    }
    private void assertCraft(String name, String output, int count, String... inputs) throws IOException {
        JsonObject recipe = read(CRAFT + name + ".json");
        assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());
        assertEquals("misc", recipe.get("category").getAsString());
        JsonArray expected = new JsonArray();
        for (String input : inputs) expected.add(input);
        assertEquals(expected, recipe.getAsJsonArray("ingredients"));
        JsonObject result = recipe.getAsJsonObject("result");
        assertEquals(id(output).toString(), result.get("id").getAsString());
        if (count == 1) assertFalse(result.has("count")); else assertEquals(count, result.get("count").getAsInt());
    }
    private void assertTag(int level, String... names) throws IOException {
        JsonObject tag = read(TAG + "level_" + level + ".json");
        assertFalse(tag.get("replace").getAsBoolean());
        JsonArray ids = new JsonArray();
        for (String name : names) ids.add("resourcefulbees:beekeeper/" + level + "/" + name);
        assertEquals(ids, tag.getAsJsonArray("values"));
    }

    private static final class Sender implements ICommandSender {
        private final int level;
        final List<ITextComponent> messages = new ArrayList<>();
        final Map<CommandResultStats.Type, Integer> stats = new EnumMap<>(CommandResultStats.Type.class);

        Sender(int level) { this.level = level; }
        @Override public String getName() { return "generate-test"; }
        @Override public boolean canUseCommand(int level, String name) { return this.level >= level; }
        @Override public World getEntityWorld() { return null; }
        @Override public MinecraftServer getServer() { return null; }
        @Override public boolean sendCommandFeedback() { return true; }
        @Override public void sendMessage(ITextComponent component) { messages.add(component); }
        @Override public void setCommandStat(CommandResultStats.Type type, int value) { stats.put(type, value); }
        ITextComponent last() { return messages.get(messages.size() - 1); }
    }
}
