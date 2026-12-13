package com.teamresourceful.resourcefulbees.compat.crafttweaker;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.CraftTweakerDefinitionOverrides;
import com.teamresourceful.resourcefulbees.data.CraftTweakerRecipeOverrides;
import crafttweaker.CraftTweakerAPI;
import crafttweaker.annotations.ZenRegister;
import crafttweaker.api.data.IData;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.Loader;
import stanhebben.zenscript.annotations.ZenClass;
import stanhebben.zenscript.annotations.ZenMethod;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Optional CraftTweaker 4 surface for Resourceful Bees: Vintage.
 *
 * <p>Definitions are persisted under config/resourcefulbees/crafttweaker. Machine recipes
 * are active for the current server snapshot and are also persisted; bee, honey, honeycomb
 * and trait registry changes take effect after a complete client/server restart.</p>
 */
@ZenClass("mods.resourcefulbees.ResourcefulBees")
@ZenRegister
public final class CraftTweakerResourcefulBees {
    private static final String LOG_PREFIX = "[Resourceful Bees] ";

    private CraftTweakerResourcefulBees() {}

    @ZenMethod
    public static void addRecipe(String id, IData recipe) {
        ResourceLocation resource = id(id);
        JsonObject object = CraftTweakerData.object(recipe, "recipe");
        if (!object.has("type") || !object.get("type").isJsonPrimitive() || !object.get("type").getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Resourceful Bees recipes require a string 'type' field");
        }
        try {
            CraftTweakerRecipeOverrides.configure(configRoot());
            CraftTweakerRecipeOverrides.add(resource, object);
            CraftTweakerAPI.logInfo(LOG_PREFIX + "CraftTweaker added recipe " + resource + "; use /reload to publish it now");
        } catch (IOException failure) {
            fail("Cannot persist recipe " + resource, failure);
        }
    }

    @ZenMethod
    public static void removeRecipe(String id) {
        ResourceLocation resource = id(id);
        try {
            CraftTweakerRecipeOverrides.configure(configRoot());
            CraftTweakerRecipeOverrides.remove(resource);
            CraftTweakerAPI.logInfo(LOG_PREFIX + "CraftTweaker removed recipe " + resource + "; use /reload to publish the removal now");
        } catch (IOException failure) {
            fail("Cannot persist recipe removal " + resource, failure);
        }
    }

    @ZenMethod
    public static void addBee(String id, IData definition) {
        addDefinition(BundledDefaults.Kind.BEE, id, definition);
    }

    @ZenMethod
    public static void removeBee(String id) {
        removeDefinition(BundledDefaults.Kind.BEE, id);
    }

    @ZenMethod
    public static void addHoney(String id, IData definition) {
        addDefinition(BundledDefaults.Kind.HONEY, id, definition);
    }

    @ZenMethod
    public static void removeHoney(String id) {
        removeDefinition(BundledDefaults.Kind.HONEY, id);
    }

    @ZenMethod
    public static void addHoneycomb(String id, IData definition) {
        addDefinition(BundledDefaults.Kind.HONEYCOMB, id, definition);
    }

    @ZenMethod
    public static void removeHoneycomb(String id) {
        removeDefinition(BundledDefaults.Kind.HONEYCOMB, id);
    }

    @ZenMethod
    public static void addTrait(String id, IData definition) {
        addDefinition(BundledDefaults.Kind.TRAIT, id, definition);
    }

    @ZenMethod
    public static void removeTrait(String id) {
        removeDefinition(BundledDefaults.Kind.TRAIT, id);
    }

    private static void addDefinition(BundledDefaults.Kind kind, String id, IData value) {
        ResourceLocation resource = id(id);
        String label = label(kind);
        JsonObject definition = CraftTweakerData.object(value, label + " definition");
        try {
            CraftTweakerDefinitionOverrides.add(configRoot(), kind, resource, definition);
            CraftTweakerAPI.logWarning(LOG_PREFIX + "CraftTweaker added " + label + " " + resource
                    + "; restart both client and server before using it");
        } catch (IOException failure) {
            fail("Cannot persist " + label + " " + resource, failure);
        }
    }

    private static void removeDefinition(BundledDefaults.Kind kind, String id) {
        ResourceLocation resource = id(id);
        try {
            CraftTweakerDefinitionOverrides.remove(configRoot(), kind, resource);
            CraftTweakerAPI.logWarning(LOG_PREFIX + "CraftTweaker removed " + label(kind) + " " + resource
                    + "; restart both client and server before using the change");
        } catch (IOException failure) {
            fail("Cannot persist removal of " + label(kind) + " " + resource, failure);
        }
    }

    private static String label(BundledDefaults.Kind kind) {
        switch (kind) {
            case BEE: return "bee";
            case HONEY: return "honey";
            case HONEYCOMB: return "honeycomb";
            case TRAIT: return "trait";
            default: throw new AssertionError(kind);
        }
    }

    private static Path configRoot() {
        return Loader.instance().getConfigDir().toPath().resolve(ResourcefulBees.MOD_ID);
    }

    private static ResourceLocation id(String value) {
        if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException("Resourceful Bees ID cannot be empty");
        String text = value.trim();
        if (text.indexOf(':') < 0) text = ResourcefulBees.MOD_ID + ":" + text;
        try {
            return new ResourceLocation(text);
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Invalid Resourceful Bees resource ID: " + value, invalid);
        }
    }

    private static void fail(String message, IOException failure) {
        CraftTweakerAPI.logError(LOG_PREFIX + message, failure);
        throw new IllegalArgumentException(message + ": " + failure.getMessage(), failure);
    }
}
