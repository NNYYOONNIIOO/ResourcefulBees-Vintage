package com.teamresourceful.resourcefulbees.client.jei;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeDisplay;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeRecipes;
import com.teamresourceful.resourcefulbees.client.jei.centrifuge.CentrifugeCategory;
import com.teamresourceful.resourcefulbees.data.BeeTraitData;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import com.teamresourceful.resourcefulbees.solidification.SolidificationRecipesTest;
import mezz.jei.Internal;
import mezz.jei.api.gui.IDrawable;
import mezz.jei.api.gui.IDrawableStatic;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.gui.Focus;
import mezz.jei.gui.GuiHelper;
import mezz.jei.gui.ingredients.GuiFluidStackGroup;
import mezz.jei.gui.ingredients.GuiItemStackGroup;
import mezz.jei.gui.textures.JeiTextureMap;
import mezz.jei.gui.textures.Textures;
import mezz.jei.ingredients.IngredientBlacklistInternal;
import mezz.jei.ingredients.IngredientFilter;
import mezz.jei.ingredients.IngredientRegistry;
import mezz.jei.ingredients.Ingredients;
import mezz.jei.plugins.vanilla.ingredients.fluid.FluidStackHelper;
import mezz.jei.plugins.vanilla.ingredients.fluid.FluidStackRenderer;
import mezz.jei.plugins.vanilla.ingredients.item.ItemStackHelper;
import mezz.jei.plugins.vanilla.ingredients.item.ItemStackRenderer;
import mezz.jei.recipes.RecipeRegistry;
import mezz.jei.runtime.JeiHelpers;
import mezz.jei.runtime.SubtypeRegistry;
import mezz.jei.startup.IModIdHelper;
import mezz.jei.startup.ModIngredientRegistration;
import mezz.jei.startup.ModRegistry;
import mezz.jei.startup.StackHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.LanguageManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class CentrifugeJeiTest {
    private static final ResourceLocation COAL = id("centrifuge/honeycombs/coal_comb_centrifuge");
    private static final ResourceLocation DIAMOND = id("centrifuge/honeycombs/diamond_comb_centrifuge");
    private static final ResourceLocation SERVER = new ResourceLocation("test", "remote_row");
    private static final ResourceLocation TEXTURE = id("textures/gui/jei/centrifuge.png");
    private static final IngredientBlacklistInternal BLACKLIST = new IngredientBlacklistInternal();
    private static StackHelper stackHelper;
    private static IngredientRegistry ingredientRegistry;

    @BeforeClass public static void bootstrap() throws Exception {
        SolidificationRecipesTest.Checks.register();
        ForgeRegistries.ITEMS.register(new Item().setRegistryName(id("coal_honeycomb")));
        ForgeRegistries.ITEMS.register(new Item().setRegistryName(id("diamond_honeycomb")));
        CentrifugeContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
        CentrifugeContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));

        stackHelper = new StackHelper(new SubtypeRegistry());
        Internal.setStackHelper(stackHelper);
        ModIngredientRegistration registration = new ModIngredientRegistration();
        registration.register(VanillaTypes.ITEM, Collections.emptyList(), new ItemStackHelper(stackHelper), new ItemStackRenderer());
        registration.register(VanillaTypes.FLUID, Collections.emptyList(), new FluidStackHelper(), new FluidStackRenderer());
        ingredientRegistry = registration.createIngredientRegistry(stub(IModIdHelper.class, (method, args) -> {
            assertEquals("getModNameForModId", method);
            return args[0];
        }), BLACKLIST);
        Internal.setIngredientRegistry(ingredientRegistry);
        IngredientFilter filter = new IngredientFilter(BLACKLIST);
        Internal.setIngredientFilter(filter);
        // No real player, and no Forge ASM event transformation in this unit-test process.
        MinecraftForge.EVENT_BUS.unregister(filter);
        new LanguageManager(new MetadataSerializer(), "en_us").onResourceManagerReload(stub(IResourceManager.class, (method, args) -> {
            if (method.equals("getResourceDomains")) return Collections.singleton("resourcefulbees");
            if (method.equals("getAllResources")) return Collections.singletonList(stub(IResource.class, (m, a) -> {
                assertEquals("getInputStream", m);
                return resource((ResourceLocation) args[0]);
            }));
            throw new AssertionError(method);
        }));
    }

    @Test public void actualDefaultsAndCatalystsAreDiscoverableInJeiRegistry() throws Exception {
        CentrifugeRecipes.Prepared before = CentrifugeRecipes.current();
        Fixture fixture = new Fixture();
        assertSame(before, CentrifugeRecipes.current()); // Client startup did not publish.
        assertTrue(fixture.registry.getRecipeCategories().contains(fixture.category));
        assertEquals("Centrifuge", fixture.category.getTitle());
        List<ResourceLocation> rows = fixture.ids();
        assertEquals(new ArrayList<>(CentrifugeRecipes.prepare(Collections.emptyMap()).ids()), rows);
        assertTrue(rows.containsAll(Arrays.asList(COAL, DIAMOND)));
        List<Object> catalysts = fixture.registry.getRecipeCatalysts(fixture.category);
        assertEquals(2, catalysts.size());
        assertSame(Item.getItemFromBlock(CentrifugeContent.CENTRIFUGE), ((ItemStack) catalysts.get(0)).getItem());
        assertSame(Item.getItemFromBlock(CentrifugeContent.CRANK), ((ItemStack) catalysts.get(1)).getItem());
        for (Object catalyst : catalysts) {
            assertEquals(rows, fixture.ids(new Focus<>(IFocus.Mode.INPUT, (ItemStack) catalyst)));
        }
        assertEquals(Collections.singletonList(COAL), fixture.ids(new Focus<>(IFocus.Mode.OUTPUT, new ItemStack(Items.COAL, 1, 1))));
        assertEquals(Collections.singletonList(DIAMOND), fixture.ids(new Focus<>(IFocus.Mode.OUTPUT, new FluidStack(FluidRegistry.LAVA, 1000))));
        assertTrue(fixture.ids(new Focus<>(IFocus.Mode.INPUT, new FluidStack(FluidRegistry.LAVA, 1))).isEmpty());
    }

    @Test public void originalTextureSlotsAndSeparateConditionalWeightAndPoolChance() throws Exception {
        Fixture fixture = new Fixture();
        assertEquals(Arrays.asList("0,0,134,66", "134,0,9,9", "134,9,9,9", "134,18,9,9", "134,27,9,9"), fixture.gui.slices);
        try (InputStream stream = resource(TEXTURE)) {
            BufferedImage png = ImageIO.read(stream);
            assertEquals(256, png.getWidth());
            assertEquals(256, png.getHeight());
            for (int y = 0; y < 36; y += 9) assertNotEquals(0, png.getRGB(138, y + 4) >>> 24);
        }

        CentrifugeCategory.Recipe coal = fixture.recipe(COAL);
        SlotLayout layout = new SlotLayout(1); // deterministic starting cycle index for the real JEI groups
        fixture.category.setRecipe(layout.layout, coal, ingredients(coal));
        assertEquals(Arrays.asList("0:true:9,24", "1:false:71,6", "2:false:71,24"), layout.itemSlots);
        assertEquals(Collections.singletonList("0:false:108,7,16,16,renderer"), layout.fluidSlots);
        ItemStack shown = layout.items.getGuiIngredients().get(1).getDisplayedIngredient();
        assertEquals(4, shown.getCount());
        FluidStack honey = layout.fluids.getGuiIngredients().get(0).getDisplayedIngredient();
        assertEquals(100, honey.amount);
        assertEquals(id("coal_honeycomb"), layout.items.getGuiIngredients().get(0).getDisplayedIngredient().getItem().getRegistryName());

        Locale previous = Locale.getDefault(Locale.Category.FORMAT);
        Locale.setDefault(Locale.Category.FORMAT, Locale.US);
        try {
            coal.drawInfo(null, 134, 66, 61, 6);
            assertEquals(Arrays.asList("134,18,9,9@61,6", "134,9,9,9@61,15", "134,0,9,9@61,24", "134,9,9,9@61,33",
                    "134,0,9,9@97,6", "134,9,9,9@97,15"), fixture.gui.draws);
            assertEquals(Arrays.asList(shown.getDisplayName(), "Weight: 31%"), coal.getTooltipStrings(61, 6));
            assertEquals(Arrays.asList(shown.getDisplayName(), "Weight: 31%"), coal.getTooltipStrings(70, 15));
            assertEquals(Collections.singletonList("Pool Chance: 50%"), coal.getTooltipStrings(61, 16));
            assertEquals(Arrays.asList(honey.getLocalizedName(), "Weight: 100%"), coal.getTooltipStrings(97, 6));
            assertEquals(coal.getTooltipStrings(97, 16), coal.getTooltipStrings(97, 24)); // inclusive bottom edge
            assertTrue(coal.getTooltipStrings(97, 25).isEmpty()); // coal has no second fluid pool

            CentrifugeCategory.Recipe secondView = fixture.recipe(COAL);
            assertNotSame(coal, secondView);
            SlotLayout first = new SlotLayout(0);
            fixture.category.setRecipe(first.layout, secondView, ingredients(secondView));
            assertEquals(8, first.items.getGuiIngredients().get(1).getDisplayedIngredient().getCount());
            assertEquals("Weight: 6%", secondView.getTooltipStrings(61, 6).get(1));
            assertEquals("Weight: 31%", coal.getTooltipStrings(61, 6).get(1));
        } finally {
            Locale.setDefault(Locale.Category.FORMAT, previous);
        }
        CentrifugeCategory.Recipe diamond = fixture.recipe(DIAMOND);
        assertEquals(2, ingredients(diamond).getInputs(VanillaTypes.ITEM).get(0).get(0).getCount());
        assertEquals(3, ingredients(diamond).getOutputs(VanillaTypes.FLUID).size());
    }

    @Test public void largeValidFluidUsesAnOverflowSafeFullSlotRenderCopy() throws ReflectiveOperationException {
        int amount = 134217728;
        FluidStack original = new FluidStack(FluidRegistry.WATER, amount);
        assertTrue("JEI 4 int multiplication reproduces the overflow", amount * 16 < 0);
        Method renderStack = CentrifugeCategory.class.getDeclaredMethod("fluidRenderStack", FluidStack.class);
        renderStack.setAccessible(true);
        FluidStack rendered = (FluidStack) renderStack.invoke(null, original);
        assertNotSame(original, rendered);
        assertEquals(amount, original.amount);
        assertEquals(1, rendered.amount);
        assertTrue("JEI's capacity-one renderer fills the slot", rendered.amount * 16 >= 16);
        assertSame(original.getFluid(), rendered.getFluid());
    }

    @Test public void worldViewsReplaceDefaultsAndEachOtherWithoutAccumulation() throws Exception {
        Fixture fixture = new Fixture();
        List<ResourceLocation> defaultIds = fixture.ids();
        List<CentrifugeDisplay> defaults = fixture.rows;
        // Winner of a different type masks the same bundled ID without modifying the old snapshot.
        JsonObject otherType = new JsonParser().parse("{\"type\":\"minecraft:crafting_shaped\"}").getAsJsonObject();
        CentrifugeRecipes.Prepared local = CentrifugeRecipes.prepare(Collections.singletonMap(COAL, otherType));
        BeeTraitData localView = generation();
        fixture.update(local.displayRecipes(), localView, false);
        assertEquals(Collections.singletonList(DIAMOND), fixture.ids());
        // Same prior data still present while the next connection's authoritative packet is pending.
        fixture.update(local.displayRecipes(), localView, true);
        assertTrue(fixture.ids().isEmpty());
        assertFalse(fixture.registry.getRecipeCategories().contains(fixture.category));

        CentrifugeDisplay row = new CentrifugeDisplay(SERVER, Arrays.asList(new ItemStack(Items.STICK, 5), new ItemStack(Items.BLAZE_ROD, 5)), Collections.emptyList(),
                Collections.singletonList(CentrifugeDisplay.Pool.fluids(.25, Arrays.asList(new FluidStack(FluidRegistry.WATER, 80),
                        new FluidStack(FluidRegistry.WATER, 300)), Arrays.asList(1d, 3d))));
        List<CentrifugeDisplay> remote = Collections.singletonList(row);
        BeeTraitData remoteView = generation();
        fixture.update(remote, remoteView, false);
        fixture.update(remote, remoteView, false);
        assertTrue(fixture.registry.getRecipeCategories().contains(fixture.category));
        assertEquals(Collections.singletonList(SERVER), fixture.ids(new Focus<>(IFocus.Mode.INPUT, new ItemStack(Items.STICK))));
        assertTrue(fixture.ids(new Focus<>(IFocus.Mode.INPUT, new ItemStack(Items.BLAZE_ROD))).isEmpty());
        assertEquals(Collections.singletonList(SERVER), fixture.ids(new Focus<>(IFocus.Mode.OUTPUT, new FluidStack(FluidRegistry.WATER, 1000))));
        assertEquals(.75, row.fluidPools().get(0).weightOf(new FluidStack(FluidRegistry.WATER, 300)), 0);
        assertTrue(fixture.ids(new Focus<>(IFocus.Mode.OUTPUT, new FluidStack(FluidRegistry.LAVA, 1))).isEmpty());

        fixture.update(Collections.emptyList(), generation(), false);
        assertTrue(fixture.ids().isEmpty());
        assertFalse(fixture.registry.getRecipeCategories().contains(fixture.category));
        fixture.update(defaults, null, false);
        assertEquals(defaultIds, fixture.ids());
        assertTrue(fixture.registry.getRecipeCategories().contains(fixture.category));
    }

    private static BeeTraitData generation() throws Exception {
        return BeeTraitData.fromPacket("{\"traits\":{},\"abilities\":{},\"profiles\":{}}".getBytes(StandardCharsets.UTF_8));
    }

    private static final class Fixture {
        final WorldJeiRecipes plugin = new WorldJeiRecipes(ingredientRegistry);
        final RecordingGui gui = new RecordingGui();
        final RecipeRegistry registry;
        final CentrifugeCategory category = new CentrifugeCategory(gui);
        List<CentrifugeDisplay> rows;

        Fixture() throws Exception {
            JeiHelpers helpers = new JeiHelpers(gui, ingredientRegistry, BLACKLIST, stackHelper);
            ModRegistry registration = new ModRegistry(helpers, ingredientRegistry);
            registration.addRecipeCategories(category);
            plugin.addSynchronized(CentrifugeCategory.UID, () -> rows, CentrifugeCategory.Recipe::new);
            plugin.addCatalysts(registration, CentrifugeCategory.UID, new ItemStack(CentrifugeContent.CENTRIFUGE), new ItemStack(CentrifugeContent.CRANK));
            registration.addRecipeRegistryPlugin(plugin);
            registry = registration.createRecipeRegistry(ingredientRegistry);
            update(CentrifugeRecipes.prepare(Collections.emptyMap()).displayRecipes(), null, false);
        }

        void update(List<CentrifugeDisplay> displays, BeeTraitData generation, boolean waiting) {
            rows = displays;
            plugin.update(generation, waiting, registry);
        }

        List<ResourceLocation> ids() {
            return registry.getRecipeWrappers(category).stream().map(CentrifugeCategory.Recipe::id).collect(Collectors.toList());
        }

        List<ResourceLocation> ids(IFocus<?> focus) {
            if (!registry.getRecipeCategories(focus).contains(category)) return Collections.emptyList();
            return registry.getRecipeWrappers(category, focus).stream().map(CentrifugeCategory.Recipe::id).collect(Collectors.toList());
        }

        CentrifugeCategory.Recipe recipe(ResourceLocation id) {
            return registry.getRecipeWrappers(category).stream().filter(r -> r.id().equals(id)).findFirst().get();
        }
    }

    private static final class SlotLayout {
        final List<String> itemSlots = new ArrayList<>(), fluidSlots = new ArrayList<>();
        final GuiItemStackGroup items;
        final GuiFluidStackGroup fluids;
        final IRecipeLayout layout = stub(IRecipeLayout.class, (method, args) -> {
            switch (method) {
                case "getItemStacks": return items();
                case "getFluidStacks": return fluids();
                default: throw new AssertionError(method);
            }
        });

        SlotLayout(int cycleIndex) {
            items = new GuiItemStackGroup(null, cycleIndex) {
                @Override public void init(int slot, boolean input, int x, int y) {
                    itemSlots.add(slot + ":" + input + ":" + x + "," + y);
                    super.init(slot, input, x, y);
                }
            };
            fluids = new GuiFluidStackGroup(null, cycleIndex) {
                @Override public void init(int slot, boolean input, IIngredientRenderer<FluidStack> renderer,
                                          int x, int y, int w, int h, int padX, int padY) {
                    fluidSlots.add(slot + ":" + input + ":" + x + "," + y + "," + w + "," + h + ",renderer");
                    super.init(slot, input, renderer, x, y, w, h, padX, padY);
                }
            };
        }

        private GuiItemStackGroup items() { return items; }
        private GuiFluidStackGroup fluids() { return fluids; }
    }

    private static final class RecordingGui extends GuiHelper {
        final List<String> slices = new ArrayList<>(), draws = new ArrayList<>();
        RecordingGui() { super(ingredientRegistry, new Textures(new JeiTextureMap("headless"))); }

        @Override public IDrawableStatic createDrawable(ResourceLocation texture, int u, int v, int w, int h) {
            assertEquals(TEXTURE, texture);
            String slice = u + "," + v + "," + w + "," + h;
            slices.add(slice);
            return new IDrawableStatic() {
                @Override public int getWidth() { return w; }
                @Override public int getHeight() { return h; }
                @Override public void draw(Minecraft mc, int x, int y) { draws.add(slice + "@" + x + "," + y); }
                @Override public void draw(Minecraft mc, int x, int y, int top, int bottom, int left, int right) {
                    throw new AssertionError("unexpected mask");
                }
            };
        }
    }

    private static Ingredients ingredients(CentrifugeCategory.Recipe recipe) {
        Ingredients ingredients = new Ingredients();
        recipe.getIngredients(ingredients);
        return ingredients;
    }

    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }

    private static InputStream resource(ResourceLocation id) {
        InputStream stream = CentrifugeJeiTest.class.getResourceAsStream("/assets/" + id.getResourceDomain() + "/" + id.getResourcePath());
        assertNotNull(id.toString(), stream);
        return stream;
    }

    private interface Answer { Object invoke(String method, Object[] args); }
    private static <T> T stub(Class<T> type, Answer answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> answer.invoke(method.getName(), args)));
    }
}
