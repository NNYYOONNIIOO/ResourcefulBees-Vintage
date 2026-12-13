package com.teamresourceful.resourcefulbees.registry;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.init.PotionTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.potion.PotionType;
import net.minecraft.potion.PotionUtils;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;
import net.minecraftforge.common.brewing.IBrewingRecipe;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.oredict.OreDictionary;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** Runs in its own JVM, with real Forge and FFD registries but no JEI jar. */
public final class R92CalmingBrewingForgeFixture {
    private static final String HONEY = "bottleHoney";

    public static void main(String[] args) {
        check(R92CalmingBrewingForgeFixture.class.getClassLoader().getResource("mezz/jei/Internal.class") == null,
                "the gameplay control must not have JEI on its classpath");
        ItemStack honey = bootstrap();
        ItemStack awkward = potion(Items.POTIONITEM, PotionTypes.AWKWARD);
        ItemStack earlierReagent = new ItemStack(Items.STICK);
        ItemStack otherOutput = potion(Items.POTIONITEM, PotionTypes.THICK);
        BrewingRecipeRegistry.addRecipe(awkward, earlierReagent, otherOutput);
        IBrewingRecipe recipe = registerCalming();
        OreDictionary.registerOre(HONEY, earlierReagent);
        check(recipe.isIngredient(earlierReagent)
                        && ItemStack.areItemStacksEqual(otherOutput, BrewingRecipeRegistry.getOutput(awkward, earlierReagent)),
                "an older matching recipe retains its first-match priority");
        awkward.setStackDisplayName("Do not copy input NBT");
        ItemStack namedHoney = honey.copy().setStackDisplayName("Still honey");
        check(recipe.isInput(awkward) && recipe.isIngredient(namedHoney), "awkward and tagged real FFD honey still match");
        check(BrewingRecipeRegistry.isValidIngredient(honey), "the registry accepts FFD honey in the stand");
        ItemStack brewed = BrewingRecipeRegistry.getOutput(awkward, namedHoney);
        ItemStack expected = potion(Items.POTIONITEM, CalmingContent.NORMAL);
        check(ItemStack.areItemStacksEqual(expected, brewed), "clean ordinary calming output from the native registry");
        brewed.setCount(5);
        brewed.setStackDisplayName("Do not share the prior output");
        check(ItemStack.areItemStacksEqual(expected, BrewingRecipeRegistry.getOutput(awkward, honey)),
                "fresh one-count output; no display name or previous output NBT leaks");
        check(awkward.hasDisplayName() && namedHoney.hasDisplayName(), "brewing does not mutate inputs");

        ItemStack water = potion(Items.POTIONITEM, PotionTypes.WATER);
        ItemStack splash = potion(Items.SPLASH_POTION, PotionTypes.AWKWARD);
        for (ItemStack other : new ItemStack[]{water, splash, potion(Items.LINGERING_POTION, PotionTypes.AWKWARD),
                potion(Items.TIPPED_ARROW, PotionTypes.AWKWARD), expected, potion(Items.POTIONITEM, CalmingContent.LONG),
                new ItemStack(Items.POTIONITEM), ItemStack.EMPTY}) {
            check(!recipe.isInput(other) && recipe.getOutput(other, honey).isEmpty(), "reject wrong bottle/type: " + other);
        }
        NonNullList<ItemStack> slots = NonNullList.withSize(3, ItemStack.EMPTY);
        slots.set(0, awkward);
        slots.set(1, water);
        slots.set(2, splash);
        int[] bottleSlots = {0, 1, 2};
        check(BrewingRecipeRegistry.canBrew(slots, honey, bottleSlots), "stand sees the valid bottle");
        BrewingRecipeRegistry.brewPotions(slots, honey, bottleSlots);
        check(ItemStack.areItemStacksEqual(expected, slots.get(0)) && slots.get(1) == water && slots.get(2) == splash,
                "native stand helper converts only the awkward drinkable bottle");
        check(!BrewingRecipeRegistry.canBrew(slots, honey, bottleSlots), "the remaining bottles are not eligible");

        BrewingRecipeRegistry.addRecipe(awkward, honey, otherOutput);
        check(ItemStack.areItemStacksEqual(expected, BrewingRecipeRegistry.getOutput(awkward, honey)),
                "a later matching recipe does not take priority over calming");

        ItemStack fish = new ItemStack(Items.FISH, 1, 1);
        check(!recipe.isIngredient(fish) && recipe.getOutput(awkward, fish).isEmpty(), "untagged items cannot brew");
        OreDictionary.registerOre(HONEY, new ItemStack(Items.FISH, 1, 0));
        check(!recipe.isIngredient(fish) && recipe.isIngredient(new ItemStack(Items.FISH, 1, 0)), "exact ore metadata");
        ItemStack wildcardFish = new ItemStack(Items.FISH, 1, OreDictionary.WILDCARD_VALUE);
        check(recipe.isIngredient(wildcardFish), "the legacy matcher checks wildcard metadata on the supplied stack");
        OreDictionary.registerOre(HONEY, wildcardFish);
        check(!recipe.isIngredient(fish) && BrewingRecipeRegistry.getOutput(awkward, fish).isEmpty(),
                "a wildcard ore entry alone does not match an unlisted concrete metadata value");
        OreDictionary.registerOre(HONEY, fish);
        check(recipe.isIngredient(fish) && ItemStack.areItemStacksEqual(expected, BrewingRecipeRegistry.getOutput(awkward, fish)),
                "late exact ore membership changes gameplay without re-registering the brew");
        check(!recipe.isIngredient(ItemStack.EMPTY) && !recipe.isIngredient(new ItemStack(Items.GLASS_BOTTLE)), "negative reagents");
        System.out.println("PASS: Forge registration, real FFD honey, input exclusivity, stand conversion, output isolation, late OreDictionary matching; JEI absent");
    }

    static ItemStack bootstrap() {
        Launch.blackboard = new HashMap<>();
        Launch.blackboard.put("fml.deobfuscatedEnvironment", true);
        Bootstrap.register();
        prepareMappedFfdCreativeTab();
        ForgeRegistries.ITEMS.register(FFDItems.HONEY_BOTTLE);
        HoneyPotContent.honeyBottles(new RegistryEvent.Register<>(new ResourceLocation("items"), ForgeRegistries.ITEMS));
        ItemStack honey = new ItemStack(ForgeRegistries.ITEMS.getValue(new ResourceLocation("farmers_future_delight", "honey_bottle")));
        check(honey.getItem() == FFDItems.HONEY_BOTTLE && OreDictionary.containsMatch(false, OreDictionary.getOres(HONEY), honey),
                "RB's actual ore-registration callback adds FFD's real registered honey bottle");
        CalmingContent.effects(new RegistryEvent.Register<>(new ResourceLocation("potions"), ForgeRegistries.POTIONS));
        CalmingContent.types(new RegistryEvent.Register<>(new ResourceLocation("potion_types"), ForgeRegistries.POTION_TYPES));
        check(PotionUtils.getPotionFromItem(potion(Items.POTIONITEM, CalmingContent.NORMAL)) == CalmingContent.NORMAL,
                "calming type is registered before the normal init brewing call");
        return honey;
    }

    // Standalone mapped Minecraft does not install the loader's SRG reflection aliases.
    // Map only FFD's creative-tab index lookup; the real FFD item and registration still execute.
    private static void prepareMappedFfdCreativeTab() {
        String tabs = "net/minecraft/creativetab/CreativeTabs";
        FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
        try {
            Field classes = FMLDeobfuscatingRemapper.class.getDeclaredField("classNameBiMap");
            classes.setAccessible(true);
            classes.set(remapper, ImmutableBiMap.of(tabs, tabs));
            Field fields = FMLDeobfuscatingRemapper.class.getDeclaredField("fieldNameMaps");
            fields.setAccessible(true);
            fields.set(remapper, ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Cannot prepare mapped FFD bootstrap", e);
        }
    }

    static IBrewingRecipe registerCalming() {
        List<IBrewingRecipe> before = new ArrayList<>(BrewingRecipeRegistry.getRecipes());
        CalmingContent.brewing();
        List<IBrewingRecipe> after = BrewingRecipeRegistry.getRecipes();
        check(after.size() == before.size() + 1 && before.equals(after.subList(0, before.size())),
                "exactly one recipe added in the original Forge order");
        return after.get(before.size());
    }

    static ItemStack potion(Item item, PotionType type) {
        return PotionUtils.addPotionToItemStack(new ItemStack(item), type);
    }

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
