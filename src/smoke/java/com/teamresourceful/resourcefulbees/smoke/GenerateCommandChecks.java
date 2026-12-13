package com.teamresourceful.resourcefulbees.smoke;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.commands.ResourcefulBeesCommand;
import net.minecraft.command.ICommandManager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

/** Runs in the local-bee write phase, after Forge has registered the command and the fixture content. */
final class GenerateCommandChecks {
    private static final String COMMAND = "/resourcefulbees generate ";
    private static final String DATA = "data/resourcefulbees/";
    private static final String CRAFT = DATA + "recipe/crafting/";
    static final String BREEDER = DATA + "recipe/breeder/coal_bee_coal_bee_coal_bee.json";
    static final String CHAMBER = DATA + "recipe/solidification/smokepack/orchard/third_party_honey_block.json";
    private static final String TRADE = DATA + "villager_trade/beekeeper/";
    private static final String TAG = DATA + "tags/villager_trade/beekeeper/";
    private static final String LANG = "assets/resourcefulbees/lang/en_us.json";
    private static final String LOOT = DATA + "loot_table/entities/";
    private static final String COAL = "resourcefulbees:coal_honeycomb";
    private static final String HONEY = "smokepack:orchard/third_party_honey";
    private static final String HONEY_BUCKET_RECIPE = CRAFT + "smokepack/orchard/third_party_bottle_to_bucket.json";
    private static final TypeAdapter<JsonElement> JSON = new Gson().getAdapter(JsonElement.class);

    private GenerateCommandChecks() {}

    static Path verify(WorldServer world, EntityPlayerMP owner) throws IOException {
        MinecraftServer server = world.getMinecraftServer();
        ICommandManager commands = server.getCommandManager();
        require(commands.getCommands().get("resourcefulbees") instanceof ResourcefulBeesCommand,
                "Generate needs the Resourceful Bees command registered on the integrated server");
        Path resources = Paths.get("config", "resourcefulbees", "resources").toAbsolutePath();
        require(Files.notExists(resources, LinkOption.NOFOLLOW_LINKS), "Generate smoke requires a fresh export directory: " + resources);
        Map<String, String> leaves = new LinkedHashMap<>();
        leaves.put("recipe honeycomb", CRAFT + "coal_honeycomb_block.json");
        leaves.put("recipe honey", HONEY_BUCKET_RECIPE);
        leaves.put("recipe breeder", BREEDER);
        leaves.put("recipe chamber", CHAMBER);
        leaves.put("trade beekeeper", TRADE + "3/coal_honeycomb.json");
        leaves.put("lang", LANG);
        leaves.put("loot", LOOT + "orchard/third_party_bee.json");

        Guest guest = new Guest(server, world);
        require(!guest.canUseCommand(2, "resourcefulbees") && owner.canUseCommand(2, "resourcefulbees"),
                "Generate smoke needs a non-OP guest and a command-enabled host");
        for (String leaf : leaves.keySet()) {
            guest.message = null;
            require(commands.executeCommand(guest, COMMAND + leaf) == 0
                            && guest.message instanceof TextComponentTranslation
                            && "commands.generic.permission".equals(((TextComponentTranslation) guest.message).getKey()),
                    "Non-OP did not get the generate permission error: " + leaf);
            require(Files.notExists(resources, LinkOption.NOFOLLOW_LINKS), "Non-OP generated output: " + leaf);
        }
        for (Map.Entry<String, String> leaf : leaves.entrySet()) {
            Path expected = resources.resolve(leaf.getValue());
            require(Files.notExists(expected, LinkOption.NOFOLLOW_LINKS), "Output already existed before " + leaf.getKey() + ": " + expected);
            require(commands.executeCommand(owner, COMMAND + leaf.getKey()) == 1, "Generate command failed: " + leaf.getKey());
            require(Files.isRegularFile(expected), "Missing output from " + leaf.getKey() + ": " + expected);
        }

        Map<String, JsonObject> files = readExports(resources);
        verifyRecipes(files);
        verifyTrades(files);
        JsonObject lang = file(files, LANG);
        require(new JsonPrimitive("Coal").equals(lang.get("comb_type.resourcefulbees.coal")),
                "Missing or incorrect comb_type.resourcefulbees.coal in " + LANG);
        require(lang.has("fluid_type.smokepack.orchard.third_party_honey")
                        && lang.has("fluid.smokepack.orchard.third_party_honey_fluid_source")
                        && lang.has("item.smokepack.orchard.third_party_bee_spawn_egg"),
                "Wrong external bee/fluid keys in " + LANG);
        verifyLoot(files);
        FMLLog.log.info("[generate smoke] PASS: all {} registered leaves, {} JSON files, and all non-OP attempts made no writes",
                leaves.size(), files.size());
        return resources;
    }

    private static Map<String, JsonObject> readExports(Path resources) throws IOException {
        Map<String, JsonObject> files = new HashMap<>();
        try (Stream<Path> paths = Files.walk(resources)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)::iterator) {
                String name = resources.relativize(path).toString().replace('\\', '/');
                require(name.endsWith(".json"), "Unexpected non-JSON export: " + path);
                try (JsonReader reader = new JsonReader(Files.newBufferedReader(path, StandardCharsets.UTF_8))) {
                    JsonElement value = JSON.read(reader);
                    require(value != null && value.isJsonObject() && reader.peek() == JsonToken.END_DOCUMENT,
                            "Expected one JSON object in " + path);
                    files.put(name, value.getAsJsonObject());
                } catch (IOException | RuntimeException invalid) {
                    throw new IOException("Invalid generate output: " + path, invalid);
                }
            }
        }
        return files;
    }

    private static void verifyRecipes(Map<String, JsonObject> files) {
        JsonObject block = file(files, CRAFT + "coal_honeycomb_block.json");
        JsonObject comb = file(files, CRAFT + "coal_honeycomb.json");
        require("minecraft:crafting_shaped".equals(block.get("type").getAsString())
                        && COAL.equals(block.getAsJsonObject("key").get("C").getAsString())
                        && (COAL + "_block").equals(stackId(block, "result"))
                        && COAL.equals(stackId(comb, "result")) && comb.getAsJsonObject("result").get("count").getAsInt() == 4,
                "Incorrect coal comb compression/unpacking recipes");
        String blocklessComb = CRAFT + "smokepack/orchard/third_party_honeycomb";
        require(!files.containsKey(blocklessComb + ".json") && !files.containsKey(blocklessComb + "_block.json"),
                "Generated storage recipes for the blockless external comb");
        JsonObject honey = file(files, HONEY_BUCKET_RECIPE);
        require("minecraft:crafting_shapeless".equals(honey.get("type").getAsString())
                        && (HONEY + "_bucket").equals(stackId(honey, "result"))
                        && (HONEY + "_bottle").equals(honey.getAsJsonArray("ingredients").get(1).getAsString()),
                "External honey conversion lost its registered item IDs");
        JsonObject breeder = file(files, BREEDER);
        JsonObject child = breeder.getAsJsonArray("outputs").get(0).getAsJsonObject();
        require("resourcefulbees:breeder".equals(breeder.get("type").getAsString())
                        && "resourcefulbees:coal_bee".equals(breeder.getAsJsonObject("parent1").get("displayEntity").getAsString())
                        && "resourcefulbees:coal_bee".equals(breeder.getAsJsonObject("parent2").get("displayEntity").getAsString())
                        && "resourcefulbees:coal_bee".equals(child.get("entity").getAsString())
                        && "resourcefulbees:bee_jar".equals(stackId(child, "child")), "Wrong coal breeder recipe");
        JsonObject chamber = file(files, CHAMBER);
        JsonObject fluid = chamber.getAsJsonObject("fluid");
        require("resourcefulbees:solidification".equals(chamber.get("type").getAsString())
                        && (HONEY + "_fluid_source").equals(fluid.get("ingredient").getAsString()) && fluid.get("amount").getAsInt() == 1000
                        && (HONEY + "_block").equals(stackId(chamber, "result")), "Incorrect external honey chamber recipe");
    }

    private static void verifyTrades(Map<String, JsonObject> files) {
        JsonObject comb = file(files, TRADE + "3/coal_honeycomb.json");
        JsonObject honey = file(files, TRADE + "3/rainbow_honey_bottle.json");
        JsonObject bee = file(files, TRADE + "5/coal_bee.json");
        require(COAL.equals(stackId(comb, "gives")) && "resourcefulbees:gold_rose_bush".equals(stackId(comb, "wants"))
                        && "resourcefulbees:rainbow_honey_bottle".equals(stackId(honey, "gives"))
                        && "minecraft:glass_bottle".equals(stackId(honey, "additional_wants"))
                        && "resourcefulbees:bee_jar".equals(stackId(bee, "gives"))
                        && "resourcefulbees:coal_bee".equals(bee.getAsJsonObject("gives").getAsJsonObject("components")
                                .getAsJsonObject("resourcefulbees:jar_bee").get("entity_type").getAsString()),
                "Wrong comb, honey or display-bee trades");
        verifyTag(files, 3, "honeycomb", "honey_bottle", "honey_bucket", "honey_block", "coal_honeycomb", "rainbow_honey_bottle");
        verifyTag(files, 5, "queen_bee_banner", "coal_bee");
    }

    private static void verifyTag(Map<String, JsonObject> files, int level, String... names) {
        JsonObject tag = file(files, TAG + "level_" + level + ".json");
        require(tag.has("replace") && !tag.get("replace").getAsBoolean(), "Beekeeper trade tag replaces level " + level);
        Set<String> values = new HashSet<>();
        for (JsonElement value : tag.getAsJsonArray("values")) {
            require(values.add(value.getAsString()), "Duplicate trade tag entry: " + value);
        }
        for (String name : names) {
            String id = "resourcefulbees:beekeeper/" + level + "/" + name;
            require(values.contains(id), "Missing trade tag entry: " + id);
        }
    }

    private static void verifyLoot(Map<String, JsonObject> files) {
        for (String bee : new String[]{"coal_bee", "nectar_test_bee", "archive_test_bee", "orchard/third_party_bee"}) {
            JsonObject loot = file(files, LOOT + bee + ".json");
            JsonObject pool = loot.getAsJsonArray("pools").get(0).getAsJsonObject();
            JsonObject entry = pool.getAsJsonArray("entries").get(0).getAsJsonObject();
            require("resourcefulbees:pollen".equals(entry.get("name").getAsString())
                            && "resourcefulbees:bee_has_nectar".equals(entry.getAsJsonObject("condition").get("type").getAsString())
                            && "resourcefulbees:random_pollen_recipe".equals(entry.getAsJsonObject("modifier").get("type").getAsString()),
                    "Wrong pollen loot for " + bee);
        }
    }

    private static JsonObject file(Map<String, JsonObject> files, String path) {
        JsonObject json = files.get(path);
        require(json != null, "Missing generated file " + path);
        return json;
    }

    private static String stackId(JsonObject json, String field) { return json.getAsJsonObject(field).get("id").getAsString(); }

    /** Unconnected player with vanilla permission checks; capture chat without a network connection. */
    private static final class Guest extends EntityPlayerMP {
        private ITextComponent message;

        Guest(MinecraftServer server, WorldServer world) {
            super(server, world, new GameProfile(UUID.randomUUID(), "RBGenerateGuest"), new PlayerInteractionManager(world));
        }

        @Override public void sendMessage(ITextComponent component) { message = component; }
    }
}
