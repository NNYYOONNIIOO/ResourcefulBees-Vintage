package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.registry.PortContent;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.gui.IGuiIngredientGroup;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.gui.overlay.IngredientListOverlay;
import mezz.jei.gui.recipes.RecipeLayout;
import mezz.jei.gui.recipes.RecipesGui;
import mezz.jei.input.IClickedIngredient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import org.lwjgl.input.Mouse;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Exercise the actual JEI recipe screen and its right-hand ingredient grid in the stock client. */
final class BeePreviewChecks {
    private static final String[] SPECIES = {"brown_mushroom_bee", "red_mushroom_bee", "crimson_fungus_bee",
            "warped_fungus_bee", "dungeon_bee"};
    private static final String[] CHINESE = {"\u68d5\u8272\u8611\u83c7\u871c\u8702", "\u7ea2\u8272\u8611\u83c7\u871c\u8702",
            "\u7eef\u7ea2\u83cc\u871c\u8702", "\u8be1\u5f02\u83cc\u871c\u8702", "\u5730\u7262\u871c\u8702"};
    private static final String NO_MATCHES = "rb-qa-hidden-ingredient";
    private enum Frame { FIND_GRID, EMPTY, PLAIN, HOVER_RECIPE, HOVER_GRID, NEXT }

    private final Minecraft client;
    private final IJeiRuntime runtime;
    private final RecipesGui page;
    private final IngredientListOverlay grid;
    private final String originalFilter;
    private final List<String> rows = new ArrayList<>(Collections.singletonList(
            "id\tsurface\tx\ty\tscale\tleft\ttop\tright\tbottom\thover"));
    private Frame frame = Frame.NEXT;
    private int index;
    private int plainStart;
    private boolean advance;
    private EntityIngredient bee;
    private IGuiIngredientGroup<EntityIngredient> recipeEntities;
    private Rectangle recipeSlot, gridSlot;
    private BufferedImage blank;
    private String tooltip;

    BeePreviewChecks(Minecraft client, IJeiRuntime runtime) {
        this.client = client;
        this.runtime = runtime;
        page = (RecipesGui) runtime.getRecipesGui();
        grid = (IngredientListOverlay) runtime.getIngredientListOverlay();
        originalFilter = runtime.getIngredientFilter().getFilterText();
    }

    void tick() throws ReflectiveOperationException, IOException {
        if (frame == Frame.NEXT) {
            if (bee != null) index++;
            if (finished()) {
                runtime.getIngredientFilter().setFilterText(originalFilter);
                Files.write(client.mcDataDir.toPath().resolve("bee-preview-bounds.tsv"), rows, StandardCharsets.UTF_8);
                return;
            }
            bee = new EntityIngredient(PortContent.id(SPECIES[index]));
            JeiWorldProbe.showFocusedCategory(client, runtime.getRecipeRegistry().createFocus(IFocus.Mode.INPUT, bee), MutationCategory.UID);
            RecipeLayout recipe = JeiWorldProbe.visibleLayouts(page).stream().filter(layout -> bee.equals(
                    layout.getIngredientUnderMouse(layout.getPosX() + MutationCategory.BEE_X + 8,
                            layout.getPosY() + MutationCategory.BEE_Y + 8))).findFirst().orElseThrow(
                    () -> new AssertionError("No visible JEI mutation for " + bee));
            recipeEntities = recipe.getIngredientsGroup(JEICompat.ENTITY);
            recipeSlot = new Rectangle(recipe.getPosX() + MutationCategory.BEE_X, recipe.getPosY() + MutationCategory.BEE_Y, 16, 16);
            runtime.getIngredientFilter().setFilterText(query());
            frame = Frame.FIND_GRID;
        } else if (advance) {
            switch (frame) {
                case FIND_GRID:
                    recipeEntities.set(0, Collections.emptyList());
                    runtime.getIngredientFilter().setFilterText(NO_MATCHES);
                    frame = Frame.EMPTY;
                    break;
                case EMPTY:
                    recipeEntities.set(0, bee);
                    runtime.getIngredientFilter().setFilterText(query());
                    plainStart = client.player.ticksExisted;
                    frame = Frame.PLAIN;
                    break;
                case PLAIN: frame = Frame.HOVER_RECIPE; break;
                case HOVER_RECIPE: frame = Frame.HOVER_GRID; break;
                case HOVER_GRID: frame = Frame.NEXT; break;
                default: throw new AssertionError(frame);
            }
        }
        advance = false;
        tooltip = null;
        Rectangle target = frame == Frame.HOVER_RECIPE ? recipeSlot : frame == Frame.HOVER_GRID ? gridSlot : null;
        ScaledResolution resolution = new ScaledResolution(client);
        int x = target == null ? 2 : target.x + 8, y = target == null ? 2 : target.y + 8;
        // The release runner owns an isolated desktop. Set LWJGL's cursor position to exercise
        // vanilla's event coordinates and both JEI hover paths without touching the user's client.
        Mouse.setCursorPosition((int) ((x + .5) * client.displayWidth / resolution.getScaledWidth()),
                client.displayHeight - 1 - (int) ((y + .5) * client.displayHeight / resolution.getScaledHeight()));
    }

    private String query() { return '"' + bee.displayName() + '"'; }

    void tooltip(RenderTooltipEvent.PostText event) {
        if (hovering() && !event.getLines().isEmpty()) {
            tooltip = TextFormatting.getTextWithoutFormattingCodes(event.getLines().get(0));
        }
    }

    void capture(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (event.getGui() != page || advance || finished() || frame == Frame.NEXT) return;
        Rectangle target = frame == Frame.HOVER_RECIPE ? recipeSlot : frame == Frame.HOVER_GRID ? gridSlot : null;
        if (target == null ? event.getMouseX() > 4 || event.getMouseY() > 4
                : !target.contains(event.getMouseX(), event.getMouseY())) return;
        switch (frame) {
            case FIND_GRID:
                gridSlot = locateGridSlot();
                if (gridSlot == null) return;
                break;
            case EMPTY:
                if (bee.equals(value(page.getIngredientUnderMouse(recipeSlot.x + 8, recipeSlot.y + 8)))
                        || bee.equals(value(grid.getIngredientUnderMouse(gridSlot.x + 8, gridSlot.y + 8)))) return;
                blank = snapshot();
                break;
            case PLAIN:
                if (!bee.equals(value(grid.getIngredientUnderMouse(gridSlot.x + 8, gridSlot.y + 8)))) return;
                require(bee.equals(value(page.getIngredientUnderMouse(recipeSlot.x + 8, recipeSlot.y + 8))), "Wrong recipe slot: " + bee);
                BufferedImage filled = snapshot();
                verifyCap(filled, recipeSlot, "recipe");
                verifyCap(filled, gridSlot, "grid");
                // The wing plane goes edge-on during the fly animation. Allow several
                // ticks to see both surfaces display the authored wing color.
                if (!hasWing(filled, recipeSlot) || !hasWing(filled, gridSlot)) {
                    require(client.player.ticksExisted - plainStart < 16, "No atlas-colored wings rendered for " + bee);
                    return;
                }
                measure(filled, recipeSlot, "recipe");
                measure(filled, gridSlot, "grid");
                save("plain");
                break;
            case HOVER_RECIPE: case HOVER_GRID:
                boolean recipe = frame == Frame.HOVER_RECIPE;
                IClickedIngredient<?> hovered = recipe ? page.getIngredientUnderMouse(event.getMouseX(), event.getMouseY())
                        : grid.getIngredientUnderMouse(event.getMouseX(), event.getMouseY());
                require(bee.equals(value(hovered)), "Wrong hovered ingredient: " + value(hovered) + " instead of " + bee);
                require(bee.displayName().equals(tooltip), "Failed to capture the final JEI tooltip for " + bee + ": " + tooltip);
                if (Boolean.getBoolean("resourcefulbees.smoke.zhNames")) {
                    require(CHINESE[index].equals(tooltip), "Wrong Chinese JEI tooltip for " + bee + ": " + tooltip);
                }
                int row = rows.size() - (recipe ? 2 : 1);
                rows.set(row, rows.get(row) + "\t" + tooltip);
                save(recipe ? "hover" : "grid-hover");
                break;
            default: throw new AssertionError(frame);
        }
        advance = true;
    }

    private Rectangle locateGridSlot() {
        if (!grid.getVisibleIngredients().contains(bee)) return null;
        for (int y = 5; y < page.height; y += 6) {
            for (int x = page.getGuiLeft() + page.getXSize(); x < page.width; x += 6) {
                IClickedIngredient<?> clicked = grid.getIngredientUnderMouse(x, y);
                if (bee.equals(value(clicked))) {
                    Rectangle outer = clicked.getArea();
                    require(outer != null && outer.width == 18 && outer.height == 18, "JEI's grid slot changed: " + outer);
                    return new Rectangle(outer.x + 1, outer.y + 1, 16, 16);
                }
            }
        }
        return null;
    }

    private void measure(BufferedImage filled, Rectangle slot, String surface) {
        int scale = new ScaledResolution(client).getScaleFactor();
        int x = slot.x * scale, y = slot.y * scale;
        int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE, right = -1, bottom = -1;
        // The overlay has 1px padding, and other matching items (such as spawn eggs) can be next
        // to the measured cell. The recipe area has room to observe the old upward overflow.
        int extraX = surface.equals("grid") ? scale : 4 * scale;
        int extraY = surface.equals("grid") ? scale : 10 * scale;
        for (int py = Math.max(0, y - extraY); py < Math.min(filled.getHeight(), y + 16 * scale + extraY); py++) {
            for (int px = Math.max(0, x - extraX); px < Math.min(filled.getWidth(), x + 16 * scale + extraX); px++) {
                int pixel = filled.getRGB(px, py), background = blank.getRGB(px, py);
                // The list is painted over the live world. Ignore subtle sky/daylight differences
                // between blank and populated frames, not the much stronger bee/wing colors.
                if (surface.equals("grid") ? colorDelta(pixel, background) >= 12 : pixel != background) {
                    left = Math.min(left, px);
                    top = Math.min(top, py);
                    right = Math.max(right, px + 1);
                    bottom = Math.max(bottom, py + 1);
                }
            }
        }
        require(right >= 0, "The actual JEI " + surface + " rendered no bee: " + bee);
        rows.add(bee.id.getResourcePath() + "\t" + surface + "\t" + slot.x + "\t" + slot.y + "\t" + scale + "\t"
                + (left - x) / (double) scale + "\t" + (top - y) / (double) scale + "\t" + (right - x) / (double) scale
                + "\t" + (bottom - y) / (double) scale);
    }

    private void verifyCap(BufferedImage filled, Rectangle slot, String surface) {
        int scale = new ScaledResolution(client).getScaleFactor();
        int primary = 0, secondary = 0;
        // The pinned 26.3 camera puts the cap or dungeon ornament on the first two
        // rows. Check the dominant texture color there, independently of background.
        for (int y = 0; y < 2 * scale; y++) {
            for (int x = 3 * scale; x < 12 * scale; x++) {
                int pixel = filled.getRGB(slot.x * scale + x, slot.y * scale + y);
                int r = pixel >> 16 & 255, g = pixel >> 8 & 255, b = pixel & 255;
                switch (index) {
                    case 0: if (r > g + 9 && g > b + 6 && r < 184) primary++; break;
                    case 1: if (r >= 128 && r > g * 2 + 22 && r > b * 2 + 22) primary++; break;
                    case 2: if (r >= 43 && r < 128 && r > g + 29 && r > b + 29) primary++; break;
                    case 3:
                        if (g > r + 30 && b > r + 30) primary++;
                        if (r > g + 75 && r > b + 85) secondary++;
                        break;
                    case 4: if (g > r + 20 && g > b + 6) primary++; break;
                    default: throw new AssertionError(index);
                }
            }
        }
        require(primary >= 2 * scale * scale && (index != 3 || secondary >= scale * scale),
                "Wrong cap/ornament pixels in JEI " + surface + " for " + bee + ": " + primary + "/" + secondary);
    }

    private boolean hasWing(BufferedImage frame, Rectangle slot) {
        int scale = new ScaledResolution(client).getScaleFactor();
        for (int y = 2 * scale; y < 8 * scale; y++) {
            for (int x = scale; x < 15 * scale; x++) {
                if (x > 5 * scale && x < 11 * scale) continue;
                int px = slot.x * scale + x, py = slot.y * scale + y;
                int value = frame.getRGB(px, py);
                if (colorDelta(value, blank.getRGB(px, py)) < 12) continue;
                int r = value >> 16 & 255, g = value >> 8 & 255, b = value & 255;
                if (index == 4 ? b > r + 15 && b > g + 6 : r > 202 && g > 210 && b > 193) return true;
            }
        }
        return false;
    }

    private static int colorDelta(int rgb, int background) {
        return Math.max(Math.abs((rgb >> 16 & 255) - (background >> 16 & 255)), Math.max(
                Math.abs((rgb >> 8 & 255) - (background >> 8 & 255)), Math.abs((rgb & 255) - (background & 255))));
    }

    private boolean hovering() { return frame == Frame.HOVER_RECIPE || frame == Frame.HOVER_GRID; }
    boolean finished() { return index == SPECIES.length; }

    private BufferedImage snapshot() {
        return ScreenShotHelper.createScreenshot(client.displayWidth, client.displayHeight, client.getFramebuffer());
    }

    private void save(String variant) {
        ScreenShotHelper.saveScreenshot(client.mcDataDir, "jei-bee-" + SPECIES[index] + "-" + variant + ".png",
                client.displayWidth, client.displayHeight, client.getFramebuffer());
    }

    private static Object value(IClickedIngredient<?> clicked) { return clicked == null ? null : clicked.getValue(); }

    private static void require(boolean condition, String error) { if (!condition) throw new AssertionError(error); }
}
