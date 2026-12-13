package local.rb112.r72;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeDisplay;
import com.teamresourceful.resourcefulbees.client.jei.centrifuge.CentrifugeCategory;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.JEIPlugin;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.gui.IGuiIngredient;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.gui.recipes.RecipeLayout;
import mezz.jei.gui.recipes.RecipesGui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.lwjgl.input.Mouse;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Opens and inspects the real JEI 4 page for the synchronized R72 centrifuge fixture. */
@SideOnly(Side.CLIENT)
public final class R72CentrifugeClient {
    private static final String CATEGORY = CentrifugeCategory.UID;
    private static final int TIMEOUT_TICKS = 230; // Clean up before the parent's 240-tick limit.
    private static IJeiRuntime runtime;
    private static R72CentrifugeClient probe;
    private static JsonObject completed;

    private final int started;
    private final JsonObject evidence = new JsonObject();
    private boolean opened;
    private int navigationSteps;
    private IFocus<ItemStack> focus;
    private CentrifugeDisplay display;
    private CentrifugeCategory.Recipe wrapper;
    private TooltipCapture tooltip;
    private ItemStack namedCharcoal;

    @JEIPlugin
    public static final class Observer implements IModPlugin {
        @Override public void onRuntimeAvailable(IJeiRuntime jeiRuntime) { runtime = jeiRuntime; }
    }

    /** Called by the R72 parent once per client tick; returns evidence after the real tooltip rendered. */
    public static JsonObject tick(Minecraft minecraft, int elapsedTicks) {
        if (completed != null) return completed;
        if (probe == null) probe = new R72CentrifugeClient(elapsedTicks);
        try {
            completed = probe.advance(minecraft, elapsedTicks - probe.started);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | AssertionError failure) {
            probe.stopListening();
            probe = null;
            throw new IllegalStateException("R72 Centrifuge JEI client witness failed", failure);
        }
        if (completed != null) {
            probe.stopListening();
            probe = null;
        }
        return completed;
    }

    private R72CentrifugeClient(int started) { this.started = started; }

    private JsonObject advance(Minecraft minecraft, int waited) throws ReflectiveOperationException {
        require(waited < TIMEOUT_TICKS, "Timed out waiting for JEI runtime, synchronized fixture, page, or tooltip");
        if (runtime == null || minecraft.world == null || minecraft.player == null) return null;

        IRecipeRegistry recipes = runtime.getRecipeRegistry();
        IRecipeCategory<?> rawCategory = recipes.getRecipeCategory(CATEGORY);
        if (!(rawCategory instanceof CentrifugeCategory)) return null;
        @SuppressWarnings("unchecked")
        IRecipeCategory<CentrifugeCategory.Recipe> category = (IRecipeCategory<CentrifugeCategory.Recipe>) rawCategory;
        if (!openJei(minecraft, recipes, category)) return null;

        RecipesGui page = (RecipesGui) minecraft.currentScreen;
        RecipeLayout liveLayout = findOrAdvanceToFixture(page, recipes, category);
        if (liveLayout == null) return null;
        if (tooltip == null) prepareEvidence(recipes, category, page, liveLayout);

        require(minecraft.currentScreen == runtime.getRecipesGui() && minecraft.currentScreen instanceof RecipesGui,
                "JEI screen changed before the named output tooltip rendered");
        if (tooltip.observed == null) {
            aimAtNamedOutput(minecraft, liveLayout);
            return null;
        }
        JsonArray lines = tooltip.observed.getAsJsonArray("lines");
        require(lines.size() > 0 && R72CentrifugeLane.NAME.equals(lines.get(0).getAsString()),
                "The live JEI hover did not render the fixture's named charcoal tooltip: " + tooltip.observed);
        evidence.addProperty("named_tooltip", lines.get(0).getAsString());
        evidence.add("named_tooltip_event", tooltip.observed);
        evidence.addProperty("screen", minecraft.currentScreen.getClass().getName());
        return evidence;
    }

    private boolean openJei(Minecraft minecraft, IRecipeRegistry recipes,
                            IRecipeCategory<CentrifugeCategory.Recipe> category) {
        if (opened) {
            require(minecraft.currentScreen == runtime.getRecipesGui(), "The live JEI screen was replaced");
            return true;
        }
        if (minecraft.currentScreen != null) return false;

        display = findDisplay();
        if (display == null || display.itemPools().isEmpty()) return false;
        List<CentrifugeCategory.Recipe> allRows = recipes.getRecipeWrappers(category);
        List<CentrifugeCategory.Recipe> matchingRows = new ArrayList<>();
        for (CentrifugeCategory.Recipe row : allRows) if (R72CentrifugeLane.JEI_RECIPE.equals(row.id())) matchingRows.add(row);
        if (matchingRows.isEmpty()) return false;
        require(matchingRows.size() == 1, "JEI registered the fixture more than once");
        wrapper = matchingRows.get(0);
        namedCharcoal = findNamedCharcoal(display);
        focus = recipes.createFocus(IFocus.Mode.OUTPUT, namedCharcoal);
        require(recipes.getRecipeCategories(focus).stream().anyMatch(candidate -> CATEGORY.equals(candidate.getUid())),
                "The named output focus does not resolve to the real Centrifuge JEI category");
        require(recipes.getRecipeWrappers(category, focus).stream().anyMatch(row -> R72CentrifugeLane.JEI_RECIPE.equals(row.id())),
                "The named output focus does not resolve to the fixture wrapper");

        minecraft.displayGuiScreen(new GuiInventory(minecraft.player));
        runtime.getRecipesGui().show(focus);
        require(minecraft.currentScreen == runtime.getRecipesGui() && minecraft.currentScreen instanceof RecipesGui,
                "JEI did not open its real RecipesGui for the fixture focus");
        opened = true;
        return true;
    }

    private RecipeLayout findOrAdvanceToFixture(RecipesGui page, IRecipeRegistry recipes,
                                               IRecipeCategory<CentrifugeCategory.Recipe> category)
            throws ReflectiveOperationException {
        List<RecipeLayout> layouts = visibleLayouts(page);
        if (layouts.isEmpty()) return null;

        boolean centrifugePage = false;
        for (RecipeLayout layout : layouts) {
            if (!CATEGORY.equals(layout.getRecipeCategory().getUid())) continue;
            centrifugePage = true;
            Object live = layoutWrapper(layout);
            if (live instanceof CentrifugeCategory.Recipe
                    && R72CentrifugeLane.JEI_RECIPE.equals(((CentrifugeCategory.Recipe) live).id())) return layout;
        }

        int limit = recipes.getRecipeCategories(focus).size() + recipes.getRecipeWrappers(category, focus).size();
        require(navigationSteps++ < limit, "Could not find the fixture in the live JEI pages");
        GuiButton button = readButton(page, centrifugePage ? "nextPage" : "nextRecipeCategory");
        require(button != null && button.enabled,
                "JEI stopped paging before showing the fixture (category=" + centrifugePage + ")");
        click(page, button);
        return null;
    }

    private void prepareEvidence(IRecipeRegistry recipes, IRecipeCategory<CentrifugeCategory.Recipe> category,
                                 RecipesGui page, RecipeLayout visible) throws ReflectiveOperationException {
        CentrifugeCategory.Recipe liveRecipe = (CentrifugeCategory.Recipe) layoutWrapper(visible);

        IRecipeLayoutDrawable drawable = recipes.createRecipeLayoutDrawable(category, wrapper, focus);
        require(drawable.getIngredientUnderMouse(17, 32) instanceof ItemStack
                        && sameItem((ItemStack) drawable.getIngredientUnderMouse(17, 32), display.previewInput()),
                "JEI drawable does not show the fixture's registered input preview");
        require(drawable.getIngredientUnderMouse(80, 14) instanceof ItemStack
                        && sameItem((ItemStack) drawable.getIngredientUnderMouse(80, 14), namedCharcoal),
                "JEI drawable does not resolve the named charcoal output focus");
        require(drawable.getIngredientUnderMouse(116, 14) instanceof FluidStack,
                "JEI drawable has no fluid output at the native fluid slot");

        Map<Integer, ? extends IGuiIngredient<ItemStack>> itemSlots = visible.getItemStacks().getGuiIngredients();
        Map<Integer, ? extends IGuiIngredient<FluidStack>> fluidSlots = visible.getFluidStacks().getGuiIngredients();
        require(itemSlots.size() == 3 && itemSlots.containsKey(0) && itemSlots.containsKey(1) && itemSlots.containsKey(2)
                        && itemSlots.get(0).isInput() && !itemSlots.get(1).isInput() && !itemSlots.get(2).isInput(),
                "Live JEI item layout is missing the input or one of its two output groups");
        require(fluidSlots.size() == 2 && fluidSlots.containsKey(0) && fluidSlots.containsKey(1)
                        && !fluidSlots.get(0).isInput() && !fluidSlots.get(1).isInput(),
                "Live JEI fluid layout is missing one of its two output groups");
        // The pinned JEI design shows only the first input holder. Read both alternatives
        // from the synchronized client data used to create the registered wrapper.
        List<ItemStack> alternatives = display.inputs();
        require(alternatives.size() == 2
                        && alternatives.stream().anyMatch(stack -> sameItem(stack, new ItemStack(Items.POTATO, 2)))
                        && alternatives.stream().anyMatch(stack -> sameItem(stack, new ItemStack(Items.POISONOUS_POTATO, 2))),
                "Synchronized fixture does not contain the two exact input alternatives");
        require(sameItem(itemSlots.get(0).getDisplayedIngredient(), display.previewInput()),
                "Live JEI page input preview differs from the synchronized fixture");

        JsonArray inputs = new JsonArray();
        for (ItemStack input : alternatives) inputs.add(itemEvidence(input));
        evidence.addProperty("schema", "r72-centrifuge-jei-client/v1");
        evidence.addProperty("category", visible.getRecipeCategory().getUid());
        evidence.addProperty("recipe", liveRecipe.id().toString());
        evidence.addProperty("ingredient_count", inputs.size());
        evidence.add("input_alternatives", inputs);
        evidence.add("displayed_input", itemEvidence(itemSlots.get(0).getDisplayedIngredient()));
        evidence.addProperty("displayed_input_count", itemSlots.get(0).getAllIngredients().size());

        JsonArray itemGroups = new JsonArray();
        List<CentrifugeDisplay.Pool<ItemStack>> expectedItems = display.itemPools();
        require(expectedItems.size() == 2, "Fixture must expose two item output groups");
        for (int i = 0; i < expectedItems.size(); i++) {
            List<ItemStack> actual = itemSlots.get(i + 1).getAllIngredients();
            List<ItemStack> expected = expectedItems.get(i).stacks();
            require(sameItems(actual, expected), "Live JEI item output group " + i + " differs from the registered fixture");
            itemGroups.add(itemGroup(actual));
        }
        evidence.addProperty("item_output_groups", itemGroups.size());
        evidence.add("item_outputs", itemGroups);

        JsonArray fluidGroups = new JsonArray();
        List<CentrifugeDisplay.Pool<FluidStack>> expectedFluids = display.fluidPools();
        require(expectedFluids.size() == 2, "Fixture must expose two fluid output groups");
        for (int i = 0; i < expectedFluids.size(); i++) {
            List<FluidStack> actual = fluidSlots.get(i).getAllIngredients();
            List<FluidStack> expected = expectedFluids.get(i).stacks();
            require(sameFluids(actual, expected), "Live JEI fluid output group " + i + " differs from the registered fixture");
            fluidGroups.add(fluidGroup(actual));
        }
        evidence.addProperty("fluid_output_groups", fluidGroups.size());
        evidence.add("fluid_outputs", fluidGroups);

        JsonArray itemChanceGroups = new JsonArray();
        JsonArray fluidChanceGroups = new JsonArray();
        for (int i = 0; i < 2; i++) {
            int chanceY = 19 + i * 18;
            List<String> itemTooltip = liveRecipe.getTooltipStrings(64, chanceY);
            List<String> fluidTooltip = liveRecipe.getTooltipStrings(100, chanceY);
            require(hasChance(itemTooltip, expectedItems.get(i).chance())
                            && hasChance(fluidTooltip, expectedFluids.get(i).chance()),
                    "Wrong live JEI chance tooltips on output row " + i + ": " + itemTooltip + " / " + fluidTooltip);
            JsonObject itemChance = new JsonObject();
            itemChance.addProperty("pool", i);
            itemChance.addProperty("chance", expectedItems.get(i).chance());
            itemChance.add("tooltip", strings(itemTooltip));
            itemChanceGroups.add(itemChance);
            JsonObject fluidChance = new JsonObject();
            fluidChance.addProperty("pool", i);
            fluidChance.addProperty("chance", expectedFluids.get(i).chance());
            fluidChance.add("tooltip", strings(fluidTooltip));
            fluidChanceGroups.add(fluidChance);
        }
        // Two output rows, each with an item chance badge and a fluid chance badge.
        evidence.addProperty("chance_groups", itemChanceGroups.size());
        evidence.add("item_chance_groups", itemChanceGroups);
        evidence.add("fluid_chance_groups", fluidChanceGroups);

        Object liveInput = visible.getIngredientUnderMouse(visible.getPosX() + 17, visible.getPosY() + 32);
        require(liveInput instanceof ItemStack && sameItem((ItemStack) liveInput, display.previewInput()),
                "Visible RecipesGui did not render the fixture input in its real layout");
        Object liveOutput = visible.getIngredientUnderMouse(visible.getPosX() + 80, visible.getPosY() + 14);
        require(liveOutput instanceof ItemStack && sameItem((ItemStack) liveOutput, namedCharcoal),
                "Visible RecipesGui did not focus the named charcoal slot");
        tooltip = new TooltipCapture(page, namedCharcoal);
        MinecraftForge.EVENT_BUS.register(tooltip);
    }

    private static CentrifugeDisplay findDisplay() {
        for (CentrifugeDisplay candidate : BeeTraitRuntime.clientCentrifuges()) {
            if (R72CentrifugeLane.JEI_RECIPE.equals(candidate.id())) return candidate;
        }
        return null;
    }

    private static ItemStack findNamedCharcoal(CentrifugeDisplay display) {
        for (ItemStack stack : display.itemPools().get(0).stacks()) {
            if (stack.getItem() == Items.COAL && stack.getMetadata() == 1 && stack.getCount() == 2
                    && stack.hasDisplayName() && R72CentrifugeLane.NAME.equals(stack.getDisplayName())) return stack;
        }
        throw new IllegalStateException("The synchronized fixture has no output named " + R72CentrifugeLane.NAME);
    }

    private static void aimAtNamedOutput(Minecraft minecraft, RecipeLayout layout) {
        int guiX = layout.getPosX() + 80;
        int guiY = layout.getPosY() + 14;
        int x = (int) ((guiX + 0.5) * minecraft.displayWidth / minecraft.currentScreen.width);
        int y = minecraft.displayHeight - 1
                - (int) ((guiY + 0.5) * minecraft.displayHeight / minecraft.currentScreen.height);
        Mouse.setCursorPosition(x, y);
    }

    private static JsonArray itemGroup(List<ItemStack> stacks) {
        JsonArray result = new JsonArray();
        for (ItemStack stack : stacks) result.add(itemEvidence(stack));
        return result;
    }

    private static JsonArray fluidGroup(List<FluidStack> stacks) {
        JsonArray result = new JsonArray();
        for (FluidStack stack : stacks) {
            JsonObject row = new JsonObject();
            row.addProperty("fluid", stack.getFluid().getName());
            row.addProperty("amount", stack.amount);
            row.addProperty("localized_name", stack.getLocalizedName());
            result.add(row);
        }
        return result;
    }

    private static JsonObject itemEvidence(ItemStack stack) {
        require(stack != null && !stack.isEmpty() && stack.getItem().getRegistryName() != null,
                "JEI returned an empty or unregistered item ingredient");
        JsonObject row = new JsonObject();
        row.addProperty("item", stack.getItem().getRegistryName().toString());
        row.addProperty("count", stack.getCount());
        row.addProperty("metadata", stack.getItemDamage());
        row.addProperty("display_name", stack.getDisplayName());
        return row;
    }

    private static JsonArray strings(List<String> source) {
        JsonArray result = new JsonArray();
        for (String value : source) result.add(TextFormatting.getTextWithoutFormattingCodes(value));
        return result;
    }

    private static boolean sameItems(List<ItemStack> actual, List<ItemStack> expected) {
        if (actual.size() != expected.size()) return false;
        for (int i = 0; i < actual.size(); i++) if (!sameItem(actual.get(i), expected.get(i))) return false;
        return true;
    }

    private static boolean sameItem(ItemStack left, ItemStack right) {
        return left != null && right != null && ItemStack.areItemStacksEqual(left, right);
    }

    private static boolean sameFluids(List<FluidStack> actual, List<FluidStack> expected) {
        if (actual.size() != expected.size()) return false;
        for (int i = 0; i < actual.size(); i++) {
            FluidStack left = actual.get(i), right = expected.get(i);
            if (left == null || right == null || left.amount != right.amount || !left.isFluidEqual(right)) return false;
        }
        return true;
    }

    private static boolean hasChance(List<String> tooltip, double chance) {
        String percent = NumberFormat.getPercentInstance().format(chance);
        return tooltip.size() == 1 && tooltip.get(0).contains(percent);
    }

    @SuppressWarnings("unchecked")
    private static List<RecipeLayout> visibleLayouts(RecipesGui page) throws ReflectiveOperationException {
        Field layouts = RecipesGui.class.getDeclaredField("recipeLayouts");
        layouts.setAccessible(true);
        return (List<RecipeLayout>) layouts.get(page);
    }

    private static Object layoutWrapper(RecipeLayout layout) throws ReflectiveOperationException {
        Field wrapperField = RecipeLayout.class.getDeclaredField("recipeWrapper");
        wrapperField.setAccessible(true);
        return wrapperField.get(layout);
    }

    private static GuiButton readButton(RecipesGui page, String name) throws ReflectiveOperationException {
        Field button = RecipesGui.class.getDeclaredField(name);
        button.setAccessible(true);
        return (GuiButton) button.get(page);
    }

    private static void click(RecipesGui page, GuiButton button) throws ReflectiveOperationException {
        Method action = ReflectionHelper.findMethod(GuiScreen.class, "actionPerformed", "func_146284_a", GuiButton.class);
        action.invoke(page, button);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private void stopListening() {
        if (tooltip != null) {
            MinecraftForge.EVENT_BUS.unregister(tooltip);
            tooltip = null;
        }
    }

    public static final class TooltipCapture {
        private final GuiScreen screen;
        private final ItemStack expected;
        private JsonObject observed;

        private TooltipCapture(GuiScreen screen, ItemStack expected) {
            this.screen = screen;
            this.expected = expected.copy();
        }

        @SubscribeEvent public void onTooltip(RenderTooltipEvent.PostText event) {
            if (observed != null || Minecraft.getMinecraft().currentScreen != screen
                    || !sameItem(event.getStack(), expected)) return;
            JsonArray lines = new JsonArray();
            for (String line : event.getLines()) lines.add(TextFormatting.getTextWithoutFormattingCodes(line));
            observed = new JsonObject();
            observed.addProperty("event", "RenderTooltipEvent.PostText");
            observed.addProperty("stack", event.getStack().getItem().getRegistryName().toString());
            observed.addProperty("display_name", event.getStack().getDisplayName());
            observed.add("lines", lines);
        }
    }
}
