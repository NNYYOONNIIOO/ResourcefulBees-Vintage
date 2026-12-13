package com.teamresourceful.resourcefulbees.commands;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.BundledDefaults.Kind;
import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.util.JsonUtils;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.IForgeRegistry;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/** The instance config exporter is a fallback for crafting with non-bundled honey and combs. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class GeneratedCraftingRecipes {
    private static final Logger LOGGER = LogManager.getLogger(ResourcefulBees.MOD_ID);
    private static final String SHAPED = "minecraft:crafting_shaped";
    private static final String SHAPELESS = "minecraft:crafting_shapeless";

    private GeneratedCraftingRecipes() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void register(RegistryEvent.Register<IRecipe> event) {
        // Forge has loaded the asset recipe JSON at this point, but has not frozen the registry.
        Path resources = GenerateCommand.resourcesDirectory();
        if (!Files.isDirectory(resources, LinkOption.NOFOLLOW_LINKS)) return;
        BundledDefaults catalog = ResourcefulBees.defaults();
        IForgeRegistry<IRecipe> registry = event.getRegistry();
        BiConsumer<String, JsonObject> register = (file, expected) -> registerFile(resources, registry, file, expected);
        GenerateFiles.combRecipes(GenerateContent.registeredCombs(
                comb -> !catalog.isBundled(Kind.HONEYCOMB, comb.definition().id()), Collections.emptyMap()), register);
        GenerateFiles.honeyRecipes(GenerateContent.registeredHoneys(
                honey -> honey.definition != null && !catalog.isBundled(Kind.HONEY, honey.definition.id())), register);
    }

    private static void registerFile(Path root, IForgeRegistry<IRecipe> registry, String file, JsonObject expected) {
        String path = file.substring(GenerateFiles.CRAFTING.length(), file.length() - ".json".length());
        ResourceLocation id = new ResourceLocation(ResourcefulBees.MOD_ID, "crafting/" + path);
        if (registry.containsKey(id)) return;
        IRecipe recipe;
        try {
            LegacyDataPacks.Resource resource = LegacyDataPacks.readConfigFile(root, file);
            if (resource == null) return;
            recipe = convert(resource.object(), expected);
        } catch (IOException | RuntimeException badFile) {
            LOGGER.warn("Ignoring generated crafting recipe {} at {}: {}", id, root.resolve(file), badFile.getMessage());
            return;
        }
        registry.register(recipe.setRegistryName(id));
    }

    private static IRecipe convert(JsonObject modern, JsonObject expected) {
        String type = literal(modern.get("type"), "type");
        if (!type.equals(expected.get("type").getAsString())) {
            throw new JsonSyntaxException("Expected " + expected.get("type").getAsString());
        }
        if (modern.has("category")) literal(modern.get("category"), "category"); // No recipe categories on 1.12.
        JsonObject result = JsonUtils.getJsonObject(modern, "result");
        fields(result, "id", "count");
        String id = literal(result.get("id"), "result.id");
        if (!id.equals(expected.getAsJsonObject("result").get("id").getAsString())) {
            throw new JsonSyntaxException("Unexpected recipe result " + id);
        }
        Item resultItem = registeredItem(id);
        int count = count(result, resultItem.getItemStackLimit());
        JsonObject legacy = new JsonObject();
        legacy.addProperty("type", type);
        JsonObject legacyResult = new JsonObject();
        legacyResult.addProperty("item", id);
        legacyResult.addProperty("count", count);
        legacy.add("result", legacyResult);

        if (SHAPED.equals(type)) {
            fields(modern, "type", "category", "pattern", "key", "result");
            JsonArray pattern = JsonUtils.getJsonArray(modern, "pattern");
            boolean hasIngredient = false;
            for (JsonElement row : pattern) {
                if (!literal(row, "pattern row").trim().isEmpty()) hasIngredient = true;
            }
            if (!hasIngredient) throw new JsonSyntaxException("Empty crafting pattern");
            legacy.add("pattern", pattern);
            JsonObject key = new JsonObject();
            for (Map.Entry<String, JsonElement> symbol : JsonUtils.getJsonObject(modern, "key").entrySet()) {
                key.add(symbol.getKey(), ingredient(symbol.getValue()));
            }
            legacy.add("key", key);
        } else if (SHAPELESS.equals(type)) {
            fields(modern, "type", "category", "ingredients", "result");
            JsonArray list = new JsonArray();
            for (JsonElement input : JsonUtils.getJsonArray(modern, "ingredients")) list.add(ingredient(input));
            legacy.add("ingredients", list);
        } else {
            throw new JsonSyntaxException("Unsupported recipe type " + type);
        }
        // Use Forge's normal vanilla factories; SlotCrafting uses the items' real container remainders.
        return CraftingHelper.getRecipe(legacy, new JsonContext(ResourcefulBees.MOD_ID));
    }

    private static JsonObject ingredient(JsonElement value) {
        String id = literal(value, "ingredient");
        registeredItem(id);
        JsonObject ingredient = new JsonObject();
        ingredient.addProperty("item", id);
        return ingredient;
    }

    private static Item registeredItem(String id) {
        ResourceLocation key = new ResourceLocation(id);
        Item item = ForgeRegistries.ITEMS.getValue(key);
        if (!id.equals(key.toString()) || item == null || item == Items.AIR || !key.equals(item.getRegistryName())) {
            throw new JsonSyntaxException("Not a registered item ID: " + id);
        }
        return item;
    }

    private static int count(JsonObject result, int max) {
        JsonElement data = result.get("count");
        if (data == null) return 1;
        try {
            if (data.isJsonPrimitive() && data.getAsJsonPrimitive().isNumber()) {
                int count = data.getAsBigDecimal().intValueExact();
                if (count > 0 && count <= max) return count;
            }
        } catch (ArithmeticException | NumberFormatException ignored) {
            // Not an integer in the allowed range.
        }
        throw new JsonSyntaxException("Invalid result.count (expected 1 to " + max + ")");
    }

    private static String literal(JsonElement value, String name) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new JsonSyntaxException("Expected a string for " + name);
        }
        return value.getAsString();
    }

    private static void fields(JsonObject object, String... allowed) {
        List<String> names = Arrays.asList(allowed);
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            if (!names.contains(entry.getKey())) {
                throw new JsonSyntaxException("Unsupported field " + entry.getKey());
            }
        }
    }
}
