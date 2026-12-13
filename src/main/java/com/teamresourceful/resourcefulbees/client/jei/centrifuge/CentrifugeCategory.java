package com.teamresourceful.resourcefulbees.client.jei.centrifuge;

import com.teamresourceful.resourcefulbees.client.ClientBranding;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeDisplay;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import mezz.jei.api.IGuiHelper;
import mezz.jei.api.gui.IDrawable;
import mezz.jei.api.gui.IGuiFluidStackGroup;
import mezz.jei.api.gui.IGuiIngredient;
import mezz.jei.api.gui.IGuiIngredientGroup;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.gui.IGuiItemStackGroup;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.api.recipe.IRecipeWrapper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidStack;
import mezz.jei.plugins.vanilla.ingredients.fluid.FluidStackRenderer;

import javax.annotation.Nullable;
import java.text.NumberFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.IllegalFormatException;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class CentrifugeCategory implements IRecipeCategory<CentrifugeCategory.Recipe> {
    public static final String UID = "resourcefulbees:centrifuge";
    private static final ResourceLocation TEXTURE = new ResourceLocation("resourcefulbees", "textures/gui/jei/centrifuge.png");
    private static final String TEXT = "gui.resourcefulbees.jei.category.centrifuge";
    private static final int FIRST_ITEM_OUTPUT = 1;
    private static final int FIRST_OUTPUT_Y = 7, ROW_SPACING = 18;
    private static final int ITEM_BADGES_X = 61, FLUID_BADGES_X = 97;
    private static final int BADGE_SIZE = 9;

    private final IDrawable background, icon, weight, chance, weightHover, chanceHover;
    private static final IIngredientRenderer<FluidStack> FLUID_RENDERER = new OverflowSafeFluidRenderer();

    /** JEI 4 calculates amount * height as an int; cap only its draw copy and keep the real stack for JEI. */
    private static final class OverflowSafeFluidRenderer implements IIngredientRenderer<FluidStack> {
        private final FluidStackRenderer delegate = new FluidStackRenderer(1, false, 16, 16, null);
        private int lastSourceAmount = Integer.MIN_VALUE;
        private int lastRenderAmount = Integer.MIN_VALUE;
        private int renderCalls;

        @Override public void render(Minecraft minecraft, int x, int y, FluidStack ingredient) {
            FluidStack rendered = fluidRenderStack(ingredient);
            lastSourceAmount = ingredient.amount;
            lastRenderAmount = rendered.amount;
            renderCalls++;
            delegate.render(minecraft, x, y, rendered);
        }
        @Override public List<String> getTooltip(Minecraft minecraft, FluidStack ingredient, ITooltipFlag flag) {
            return delegate.getTooltip(minecraft, ingredient, flag);
        }
        @Override public net.minecraft.client.gui.FontRenderer getFontRenderer(Minecraft minecraft, FluidStack ingredient) {
            return delegate.getFontRenderer(minecraft, ingredient);
        }
    }

    public CentrifugeCategory(IGuiHelper gui) {
        background = gui.createDrawable(TEXTURE, 0, 0, 134, 66);
        icon = gui.createDrawableIngredient(new ItemStack(CentrifugeContent.CENTRIFUGE));
        weight = gui.createDrawable(TEXTURE, 134, 0, BADGE_SIZE, BADGE_SIZE);
        chance = gui.createDrawable(TEXTURE, 134, 9, BADGE_SIZE, BADGE_SIZE);
        weightHover = gui.createDrawable(TEXTURE, 134, 18, BADGE_SIZE, BADGE_SIZE);
        chanceHover = gui.createDrawable(TEXTURE, 134, 27, BADGE_SIZE, BADGE_SIZE);
    }

    @Override public String getUid() { return UID; }
    @Override public String getTitle() { return I18n.format(TEXT); }
    @Override public String getModName() { return ClientBranding.displayName(); }
    @Override public IDrawable getBackground() { return background; }
    @Override public IDrawable getIcon() { return icon; }

    @Override public void setRecipe(IRecipeLayout layout, Recipe recipe, IIngredients ingredients) {
        IGuiItemStackGroup items = layout.getItemStacks();
        IGuiFluidStackGroup fluids = layout.getFluidStacks();
        // JEI 4's native item group draws with a one-pixel inset; fluids do not have that inset.
        items.init(0, true, 9, 24);
        for (int i = 0; i < recipe.data.itemPools().size(); i++) {
            items.init(FIRST_ITEM_OUTPUT + i, false, 71, FIRST_OUTPUT_Y - 1 + i * ROW_SPACING);
        }
        for (int i = 0; i < recipe.data.fluidPools().size(); i++) {
            // Capacity 1 means every positive output fills the icon. Clamp only the renderer copy
            // because JEI 4 multiplies amount * height as int and overflows for large valid amounts.
            fluids.init(i, false, FLUID_RENDERER, 108, FIRST_OUTPUT_Y + i * ROW_SPACING,
                    16, 16, 0, 0);
        }
        items.set(ingredients);
        fluids.set(ingredients);
        recipe.bindLayout(this, items, fluids);
    }

    private void drawBadges(Minecraft minecraft, int x, int count, int mouseX, int mouseY) {
        for (int i = 0; i < count; i++) {
            int top = badgeY(i);
            (hovered(x, top, mouseX, mouseY) ? weightHover : weight).draw(minecraft, x, top);
            int bottom = top + BADGE_SIZE;
            (hovered(x, bottom, mouseX, mouseY) ? chanceHover : chance).draw(minecraft, x, bottom);
        }
    }

    static FluidStack fluidRenderStack(FluidStack ingredient) {
        FluidStack rendered = ingredient.copy();
        rendered.amount = 1;
        return rendered;
    }

    private static int badgeY(int index) { return FIRST_OUTPUT_Y - 1 + index * ROW_SPACING; }

    private static boolean hovered(int x, int y, int mouseX, int mouseY) {
        // The pinned UI uses inclusive edges. At a shared edge, the first matching badge supplies the tooltip.
        return mouseX >= x && mouseX <= x + BADGE_SIZE && mouseY >= y && mouseY <= y + BADGE_SIZE;
    }

    private static String percentTooltip(String key, double fraction) {
        String percentage = NumberFormat.getPercentInstance().format(fraction);
        // The shipped .lang retained 26.3's %d placeholders, but 1.12 formats via String.format.
        // Read the current locale template and allow the same keys in packs that already fixed it to %s.
        String template = net.minecraft.util.text.translation.I18n.translateToLocal(key);
        try {
            return String.format(template.replace("%1$d", "%1$s").replace("%d", "%s"), percentage);
        } catch (IllegalFormatException invalidTranslation) {
            return I18n.format(key, percentage);
        }
    }

    private static <T> List<String> tooltip(List<CentrifugeDisplay.Pool<T>> pools, IGuiIngredientGroup<T> group,
                                            int firstSlot, int x, int mouseX, int mouseY,
                                            Function<T, String> displayName) {
        for (int i = 0; i < pools.size(); i++) {
            CentrifugeDisplay.Pool<T> pool = pools.get(i);
            int y = badgeY(i);
            boolean weight = hovered(x, y, mouseX, mouseY), chance = hovered(x, y + BADGE_SIZE, mouseX, mouseY);
            if (!weight && !chance) continue;
            IGuiIngredient<T> slot = group.getGuiIngredients().get(firstSlot + i);
            T displayed = slot == null ? null : slot.getDisplayedIngredient();
            if (displayed == null) continue;
            if (weight) {
                double probability = pool.weightOf(displayed);
                return Arrays.asList(displayName.apply(displayed), probability > 0
                        ? percentTooltip(TEXT + ".weight", probability) : I18n.format(TEXT + ".weight.empty"));
            }
            return Collections.singletonList(percentTooltip(TEXT + ".chance", pool.chance()));
        }
        return Collections.emptyList();
    }

    /** Not cached across queries: JEI 4 gives wrapper tooltips no layout argument. The hovered weight follows the native slot's displayed alternative. */
    public static final class Recipe implements IRecipeWrapper {
        private final CentrifugeDisplay data;
        @Nullable private CentrifugeCategory category;
        private IGuiItemStackGroup items;
        private IGuiFluidStackGroup fluids;

        public Recipe(CentrifugeDisplay data) { this.data = data; }

        public ResourceLocation id() { return data.id(); }

        @Override public void getIngredients(IIngredients ingredients) {
            ingredients.setInput(VanillaTypes.ITEM, data.previewInput());
            ingredients.setOutputLists(VanillaTypes.ITEM, data.itemPools().stream().map(CentrifugeDisplay.Pool::stacks).collect(Collectors.toList()));
            ingredients.setOutputLists(VanillaTypes.FLUID, data.fluidPools().stream().map(CentrifugeDisplay.Pool::stacks).collect(Collectors.toList()));
        }

        private void bindLayout(CentrifugeCategory category, IGuiItemStackGroup items, IGuiFluidStackGroup fluids) {
            this.category = category;
            this.items = items;
            this.fluids = fluids;
        }

        @Override public void drawInfo(Minecraft minecraft, int recipeWidth, int recipeHeight, int mouseX, int mouseY) {
            if (category == null) return;
            category.drawBadges(minecraft, ITEM_BADGES_X, data.itemPools().size(), mouseX, mouseY);
            category.drawBadges(minecraft, FLUID_BADGES_X, data.fluidPools().size(), mouseX, mouseY);
        }

        @Override public List<String> getTooltipStrings(int mouseX, int mouseY) {
            if (category == null) return Collections.emptyList();
            if (mouseX < FLUID_BADGES_X) {
                return tooltip(data.itemPools(), items, FIRST_ITEM_OUTPUT, ITEM_BADGES_X, mouseX, mouseY, ItemStack::getDisplayName);
            }
            return tooltip(data.fluidPools(), fluids, 0, FLUID_BADGES_X, mouseX, mouseY, FluidStack::getLocalizedName);
        }
    }
}
