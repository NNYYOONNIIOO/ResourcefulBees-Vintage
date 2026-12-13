package com.teamresourceful.resourcefulbees.registry;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.HoneyDefinition;
import com.teamresourceful.resourcefulbees.flowhive.FlowHiveRecipes;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.EnumRarity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

public class CatnipContentTest {
    private static final ResourceLocation CATNIP = PortContent.id("catnip");
    private static final ResourceLocation COMB = PortContent.id("catnip_honeycomb");
    private static final ResourceLocation COMB_BLOCK = PortContent.id("catnip_honeycomb_block");
    private static final ResourceLocation SOURCE = PortContent.id("catnip_honey_fluid_source");
    private static final ResourceLocation FLOWING = PortContent.id("catnip_honey_fluid_flowing");
    private static boolean craftWithoutComb, starryCraftWithoutComb;

    @BeforeClass
    public static void register() throws Exception {
        Bootstrap.register();
        CraftingHelper.init();
        craftWithoutComb = CraftingHelper.processConditions(craft("catnip_honeycomb"), "conditions", context());
        starryCraftWithoutComb = CraftingHelper.processConditions(craft("starry_honeycomb"), "conditions", context());
        BundledDefaults bundled = BundledDefaults.load(true, false);
        PortContent.registerCombBlocks(bundled, ForgeRegistries.BLOCKS);
        PortContent.loadCombVariations(bundled);
        for (CombContent comb : PortContent.combs()) comb.registerItem(ForgeRegistries.ITEMS);
        HoneyContent.load(bundled);
        HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
        HoneyContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
    }

    @Test
    public void catnipCombAndHoneyFollowTheDevGateNotTheSupporterGate() throws Exception {
        for (BundledDefaults catalog : new BundledDefaults[] {BundledDefaults.load(true, false), BundledDefaults.load(false, true)}) {
            assertEquals(catalog.devBeesEnabled(), catalog.definition(BundledDefaults.Kind.HONEYCOMB, CATNIP).isPresent());
            assertEquals(catalog.devBeesEnabled(), catalog.definition(BundledDefaults.Kind.HONEY, CATNIP).isPresent());
        }
        assertFalse(craftWithoutComb);
    }

    @Test
    public void kittensOutputUsesTheRegisteredCombAndItsRealStorageBlock() {
        Item comb = ForgeRegistries.ITEMS.getValue(COMB);
        Item block = ForgeRegistries.ITEMS.getValue(COMB_BLOCK);
        assertTrue(comb instanceof ItemFood);
        assertSame(block, Item.getItemFromBlock(ForgeRegistries.BLOCKS.getValue(COMB_BLOCK)));
        ResourceLocation variation = new ResourceLocation("minecraft", "catnip");
        ItemStack nest = PortContent.nestOutput(variation, HiveTier.ONE);
        assertSame(comb, nest.getItem());
        assertEquals(1, nest.getCount());
        for (ApiaryTier tier : ApiaryTier.values()) {
            ItemStack stack = PortContent.apiaryOutput(variation, tier);
            assertSame(tier.outputsBlock() ? block : comb, stack.getItem());
            assertEquals(tier.quantity(), stack.getCount());
        }
    }

    @Test
    public void customHoneyUsesTheActualCodecDefaultsAndOriginalIds() {
        Fluid fluid = HoneyContent.fromUpstream(SOURCE);
        assertNotNull(fluid);
        assertSame(fluid, HoneyContent.fromUpstream(FLOWING));
        assertEquals("resourcefulbees_catnip_honey", fluid.getName());
        // Upstream Catnip's *Texture keys are ignored by the 26.3 fluid rendering codec.
        assertEquals(PortContent.id("block/honey/custom_honey_still"), fluid.getStill());
        assertEquals(PortContent.id("block/honey/custom_honey_flow"), fluid.getFlowing());
        HoneyContent.Variant variant = HoneyContent.variants().stream().filter(v -> v.fluid() == fluid).findFirst().get();
        HoneyDefinition definition = variant.definition;
        assertEquals(0xBD5331, definition.liquid.tint.rgb());
        assertEquals(8, definition.bottle.hunger);
        assertEquals(0.9F, definition.bottle.saturation, 0F);
        assertEquals(3, definition.bottle.effects.size());
        assertEquals(0.5F, definition.solid.jump, 0F);
        assertEquals(0.4F, definition.solid.speed, 0F);
        assertSame(variant.liquid(), ForgeRegistries.BLOCKS.getValue(PortContent.id("catnip_honey_fluid_block")));
        assertSame(variant.solid(), ForgeRegistries.BLOCKS.getValue(PortContent.id("catnip_honey_block")));
        assertSame(variant.bucket(), ForgeRegistries.ITEMS.getValue(PortContent.id("catnip_honey_bucket")));
        assertSame(variant.bottle(), ForgeRegistries.ITEMS.getValue(PortContent.id("catnip_honey_bottle")));
    }

    @Test
    public void flowHivesResolveFourOriginalFluidOutputsIndependentlyOfCombVariations() throws Exception {
        FlowHiveRecipes.load();
        assertFlowOutput("kitten_bee", SOURCE, 50);
        ResourceLocation regular = PortContent.id("honey_fluid_source");
        for (String bee : new String[] {"oreo_bee", "yeti_bee", "abbee_bee"}) {
            assertFlowOutput(bee, regular, 250);
        }
    }

    private static void assertFlowOutput(String bee, ResourceLocation fluid, int volume) {
        FluidStack output = FlowHiveRecipes.output(PortContent.id(bee));
        assertNotNull(bee, output);
        assertSame(bee, HoneyContent.fromUpstream(fluid), output.getFluid());
        assertEquals(bee, volume, output.amount);
    }

    @Test
    public void allEightOriginalCraftsResolveWithoutChangingAmountsOrIDs() throws Exception {
        assertCraft("catnip_honeycomb", "catnip_honeycomb", 4);
        assertCraft("catnip_honeycomb_block", "catnip_honeycomb_block", 1);
        assertCraft("catnip_honey_block", "catnip_honey_block", 1);
        assertCraft("catnip_honey_bottle", "catnip_honey_bottle", 4);
        assertCraft("catnip_block_to_bucket", "catnip_honey_bucket", 1);
        assertCraft("catnip_bottle_to_bucket", "catnip_honey_bucket", 1);
        assertCraft("catnip_bucket_to_block", "catnip_honey_block", 1);
        assertCraft("catnip_bucket_to_bottle", "catnip_honey_bottle", 4);
    }

    @Test
    public void starryCombAndHoneyAreDevProductsWithOriginalOutputs() throws Exception {
        ResourceLocation starry = PortContent.id("starry");
        for (BundledDefaults catalog : new BundledDefaults[] {BundledDefaults.load(true, false), BundledDefaults.load(false, true)}) {
            assertEquals(catalog.devBeesEnabled(), catalog.definition(BundledDefaults.Kind.HONEYCOMB, starry).isPresent());
            assertEquals(catalog.devBeesEnabled(), catalog.definition(BundledDefaults.Kind.HONEY, starry).isPresent());
        }
        assertFalse(starryCraftWithoutComb);
        Item comb = ForgeRegistries.ITEMS.getValue(PortContent.id("starry_honeycomb"));
        assertTrue(comb instanceof ItemFood);
        ResourceLocation variation = new ResourceLocation("minecraft", "starry");
        assertSame(comb, PortContent.nestOutput(variation, HiveTier.ONE).getItem());
        for (ApiaryTier tier : ApiaryTier.values()) {
            ItemStack output = PortContent.apiaryOutput(variation, tier);
            assertSame(comb, output.getItem());
            assertEquals(1, output.getCount());
        }
        ResourceLocation source = PortContent.id("starry_honey_fluid_source");
        Fluid fluid = HoneyContent.fromUpstream(source);
        assertNotNull(fluid);
        assertSame(fluid, HoneyContent.fromUpstream(PortContent.id("starry_honey_fluid_flowing")));
        assertEquals("resourcefulbees_starry_honey", fluid.getName());
        assertEquals(PortContent.id("block/honey/custom_honey_still"), fluid.getStill());
        assertEquals(PortContent.id("block/honey/custom_honey_flow"), fluid.getFlowing());
        HoneyContent.Variant variant = HoneyContent.variants().stream().filter(v -> v.fluid() == fluid).findFirst().get();
        assertEquals(0xFFA500, variant.definition.liquid.tint.rgb());
        assertEquals(EnumRarity.EPIC, variant.bottle().getRarity(new ItemStack(variant.bottle())));
        assertEquals(20, variant.definition.bottle.hunger);
        assertEquals(1, variant.definition.bottle.effects.size());
        HoneyDefinition.Effect effect = variant.definition.bottle.effects.get(0);
        assertEquals(new ResourceLocation("minecraft", "glowing"), effect.id);
        assertEquals(2400, effect.duration);
        assertEquals(0, effect.strength);
        assertEquals(1F, effect.chance, 0F);
        FlowHiveRecipes.load();
        assertFlowOutput("starry_bee", source, 25);
        assertCraft("starry_honeycomb", "starry_honeycomb", 4);
        assertCraft("starry_honeycomb_block", "starry_honeycomb_block", 1);
        assertCraft("starry_honey_block", "starry_honey_block", 1);
        assertCraft("starry_honey_bottle", "starry_honey_bottle", 4);
        assertCraft("starry_block_to_bucket", "starry_honey_bucket", 1);
        assertCraft("starry_bottle_to_bucket", "starry_honey_bucket", 1);
        assertCraft("starry_bucket_to_block", "starry_honey_block", 1);
        assertCraft("starry_bucket_to_bottle", "starry_honey_bottle", 4);
    }

    private static void assertCraft(String name, String item, int count) throws Exception {
        JsonObject raw = craft(name);
        assertTrue(CraftingHelper.processConditions(raw, "conditions", context()));
        IRecipe recipe = CraftingHelper.getRecipe(raw, context());
        assertEquals(PortContent.id(item), recipe.getRecipeOutput().getItem().getRegistryName());
        assertEquals(count, recipe.getRecipeOutput().getCount());
    }

    private static JsonContext context() { return new JsonContext("resourcefulbees"); }

    private static JsonObject craft(String name) throws Exception {
        try (InputStream stream = CatnipContentTest.class.getResourceAsStream("/assets/resourcefulbees/recipes/crafting/" + name + ".json")) {
            assertNotNull(name, stream);
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return new JsonParser().parse(reader).getAsJsonObject();
            }
        }
    }
}
