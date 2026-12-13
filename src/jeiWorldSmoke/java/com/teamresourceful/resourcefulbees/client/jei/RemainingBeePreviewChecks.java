package com.teamresourceful.resourcefulbees.client.jei;

import com.google.gson.GsonBuilder;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import mezz.jei.Internal;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.gui.IGuiIngredient;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.gui.ingredients.GuiIngredient;
import mezz.jei.gui.ingredients.IIngredientListElement;
import mezz.jei.gui.overlay.IngredientGridWithNavigation;
import mezz.jei.gui.overlay.IngredientListOverlay;
import mezz.jei.gui.recipes.RecipeLayout;
import mezz.jei.gui.recipes.RecipesGui;
import mezz.jei.ingredients.IngredientListElement;
import mezz.jei.input.IClickedIngredient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.lwjgl.BufferUtils;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** The production ingredient renderer is reached only through normal JEI screen paint/hover. */
final class RemainingBeePreviewChecks {
    static final String PROTOCOL = "rb-jei-remaining-v1";
    private static final String[] GRID_SPECIES = {
            "abbee_bee", "beeper_bee", "coal_bee", "courier_bee", "diamond_bee", "dragon_bee", "emerald_bee",
            "ender_bee", "gold_bee", "icy_bee", "iron_bee", "kitten_bee", "lapis_bee", "nether_quartz_bee",
            "netherite_bee", "oreo_bee", "pigman_bee", "redstone_bee", "rgbee_bee", "skeleton_bee", "slimy_bee",
            "starry_bee", "wither_bee", "yeti_bee", "zombee_bee"
    };
    private static final String GRID = "grid";
    private static final String FLOWERS = FlowersCategory.UID, HIVE = HiveCategory.UID, MUTATION = MutationCategory.UID;
    private static final String NECTAR_HINT = "gui.resourcefulbees.jei.mutation.requires_nectar";
    private static final int SIZE = 16, GUARD = 2, PATCH = SIZE + 2 * GUARD;
    private static final int PARK = 2;
    private enum Phase { NEXT, FIND, PLAIN, HOVER, DONE }

    private final Minecraft client;
    private final IJeiRuntime runtime;
    private final RecipesGui page;
    private final IngredientListOverlay grid;
    private final IngredientGridWithNavigation contents;
    private final IIngredientRenderer<EntityIngredient> registered;
    private final String initialFilter;
    private final Path output;
    private final ByteBuffer readback = BufferUtils.createByteBuffer(PATCH * PATCH * 4);
    private final List<Case> cases = new ArrayList<>();
    private final List<Sample> samples = new ArrayList<>();
    private final List<Map<String, String>> unreachable = new ArrayList<>();
    private final BufferedImage sheet = new BufferedImage(5 * 140, 6 * 64, BufferedImage.TYPE_INT_RGB);
    private Phase phase = Phase.NEXT;
    private long deadline;
    private int index;
    private Case current;
    private Rectangle slot, cell;
    private GuiIngredient<?> recipeSlot;
    private Tap tap;
    private Object tapOwner;
    private Field tapField;
    private Sample sample;
    private List<String> tooltip;

    RemainingBeePreviewChecks(Minecraft client, IJeiRuntime runtime) throws ReflectiveOperationException, IOException {
        this.client = client;
        this.runtime = runtime;
        page = (RecipesGui) runtime.getRecipesGui();
        grid = (IngredientListOverlay) runtime.getIngredientListOverlay();
        contents = (IngredientGridWithNavigation) field(IngredientListOverlay.class, "contents").get(grid);
        registered = Internal.getIngredientRegistry().getIngredientRenderer(JEICompat.ENTITY);
        require(registered instanceof EntityIngredientRenderer, "Missing production JEI entity renderer: " + registered);
        initialFilter = runtime.getIngredientFilter().getFilterText();
        output = client.mcDataDir.toPath().resolve("jei-remaining");
        Files.createDirectory(output);
        require("zh_cn".equals(client.gameSettings.language) && nativeCoordinates(),
                "The remaining previews require zh_cn and native GUI scale 1");

        Collection<EntityIngredient> ingredients = Internal.getIngredientRegistry().getAllIngredients(JEICompat.ENTITY);
        List<String> errors = new ArrayList<>();
        for (String id : GRID_SPECIES) {
            Case test = new Case(id, GRID, -1, -1);
            boolean forge = ForgeRegistries.ENTITIES.containsKey(test.bee.id), jei = ingredients.contains(test.bee);
            if (forge && jei) {
                cases.add(test);
                continue;
            }
            String reason = disabledBy(id);
            if (forge || jei || reason == null) {
                reason = "Forge registration=" + forge + ", JEI registration=" + jei + ", generateDefaults=" + PortConfig.generateDefaults
                        + ", enableDevBees=" + PortConfig.enableDevBees + ", enableSupporterBees=" + PortConfig.enableSupporterBees;
                errors.add(test.bee + ": " + reason);
            }
            Map<String, String> skipped = new LinkedHashMap<>();
            skipped.put("id", id);
            skipped.put("reason", reason);
            unreachable.add(skipped);
            FMLLog.log.warn("[JEI remaining] {}: {}", test.bee, reason);
        }
        cases.add(new Case("iron_bee", FLOWERS, 41, 10));
        cases.add(new Case("coal_bee", HIVE, 11, 3));
        cases.add(new Case("gold_bee", MUTATION, MutationCategory.BEE_X, MutationCategory.BEE_Y));
        writeReport();
        require(errors.isEmpty(), "Unexpected unreachable default bees: " + errors);
        // Keep one real screen open for the entire grid sweep. Only its normal search text changes.
        open(cases.get(cases.size() - 3));
    }

    void tick() throws ReflectiveOperationException, IOException {
        require(client.currentScreen == page, "The real JEI RecipesGui closed during " + current);
        if (phase == Phase.NEXT) {
            clearTap();
            if (index == cases.size()) {
                runtime.getIngredientFilter().setFilterText(initialFilter);
                writePng(sheet, "slots.png");
                phase = Phase.DONE;
                return;
            }
            current = cases.get(index);
            FMLLog.log.info("[JEI remaining] {}", current);
            String name = current.bee.displayName();
            require(!name.trim().isEmpty() && !name.equals(current.bee.id.toString()), "No translated name for " + current);
            if (!current.inGrid()) open(current);
            runtime.getIngredientFilter().setFilterText('"' + name + '"');
            enter(Phase.FIND);
        }
        if (phase != Phase.DONE && System.nanoTime() - deadline >= 0) {
            throw new AssertionError("Timed out at " + phase + " for " + current + ": right grid displayed=" + grid.isListDisplayed()
                    + ", query=" + runtime.getIngredientFilter().getFilterText()
                    + ", filtered=" + Internal.getIngredientFilter().getFilteredIngredients().contains(current.bee)
                    + ", visible=" + grid.getVisibleIngredients().contains(current.bee) + ", tooltip=" + tooltip);
        }
        positionMouse();
    }

    boolean finished() { return phase == Phase.DONE; }
    String context() { return phase + " / " + current; }

    void tooltip(RenderTooltipEvent.PostText event) {
        if (phase == Phase.HOVER && tap != null && tap.tooltipRequested && event.getStack().isEmpty() && !event.getLines().isEmpty()) {
            tooltip = event.getLines().stream().map(TextFormatting::getTextWithoutFormattingCodes).collect(Collectors.toList());
        }
    }

    void capture(GuiScreenEvent.DrawScreenEvent.Post event) throws ReflectiveOperationException, IOException {
        if (event.getGui() != page || phase == Phase.NEXT || phase == Phase.DONE) return;
        require(nativeCoordinates(), "Display size/GUI scale changed during " + current);
        if (tap != null && tap.readbackFailure != null) throw new AssertionError("Readback failed for " + current, tap.readbackFailure);
        int x = event.getMouseX(), y = event.getMouseY();
        if (phase == Phase.FIND && x == PARK && y == PARK) {
            if (current.inGrid() ? findGrid() : findRecipe()) enter(Phase.PLAIN);
        } else if (phase == Phase.PLAIN && x == PARK && y == PARK && tap.before != null && tap.after != null) {
            require(hit(xOf(slot), yOf(slot)), "Cell changed between discovery and paint: " + current);
            sample = measure();
            addToSheet();
            enter(Phase.HOVER);
            positionMouse();
        } else if (phase == Phase.HOVER) {
            if (x == xOf(slot) && y == yOf(slot) && tap.tooltipRequested && tooltip != null) {
                require(hit(x, y), "Hover hit a different ingredient: " + current);
                require(current.bee.displayName().equals(tooltip.get(0)), "Wrong final JEI hover for " + current + ": " + tooltip);
                if (MUTATION.equals(current.surface)) {
                    require(tooltip.contains(I18n.format(NECTAR_HINT)),
                            "Gold Mutation tooltip lost its registered bee-slot callback: " + tooltip);
                }
                sample.hover = new int[] {x, y};
                sample.tooltip = tooltip;
                if (!current.inGrid() || current.id.equals("iron_bee")) {
                    writePng(ScreenShotHelper.createScreenshot(client.displayWidth, client.displayHeight, client.getFramebuffer()),
                            (current.inGrid() ? "grid" : current.surface.substring(current.surface.indexOf(':') + 1)) + "-hover.png");
                }
                samples.add(sample);
                writeReport();
                index++;
                phase = Phase.NEXT;
            }
            // A renderer tooltip call and a Forge PostText must belong to the same draw.
            tap.tooltipRequested = false;
            tooltip = null;
        }
    }

    private void enter(Phase next) {
        phase = next;
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
    }

    private void open(Case test) throws ReflectiveOperationException {
        JeiWorldProbe.showFocusedCategory(client, runtime.getRecipeRegistry().createFocus(IFocus.Mode.INPUT, test.bee), test.surface);
    }

    private boolean nativeCoordinates() {
        ScaledResolution scale = new ScaledResolution(client);
        return scale.getScaleFactor() == 1 && scale.getScaledWidth() == client.displayWidth && scale.getScaledHeight() == client.displayHeight;
    }

    private void positionMouse() {
        int x = phase == Phase.HOVER ? xOf(slot) : PARK, y = phase == Phase.HOVER ? yOf(slot) : PARK;
        Mouse.setCursorPosition(x, client.displayHeight - 1 - y);
    }

    private boolean findGrid() throws ReflectiveOperationException {
        if (!grid.getVisibleIngredients().contains(current.bee)) return false;
        for (int y = 5; y < page.height; y += 6) {
            for (int x = page.getGuiLeft() + page.getXSize(); x < page.width; x += 6) {
                IClickedIngredient<?> hit = grid.getIngredientUnderMouse(x, y);
                if (hit == null || !current.bee.equals(hit.getValue())) continue;
                cell = new Rectangle(hit.getArea());
                require(cell.width == 18 && cell.height == 18, "Unexpected JEI right-grid cell: " + cell);
                slot = new Rectangle(cell.x + 1, cell.y + 1, SIZE, SIZE);
                require(hit(xOf(slot), yOf(slot)), "No centered right-grid hit for " + current);
                IIngredientListElement<?> element = contents.getVisibleElements().stream()
                        .filter(found -> found.getIngredient() == hit.getValue()).findFirst().orElseThrow(
                                () -> new AssertionError("Hit is not the live right-grid element: " + current));
                arm(element, field(IngredientListElement.class, "ingredientRenderer"));
                return true;
            }
        }
        return false;
    }

    private boolean findRecipe() throws ReflectiveOperationException {
        for (RecipeLayout layout : JeiWorldProbe.visibleLayouts(page)) {
            if (!current.surface.equals(layout.getRecipeCategory().getUid())) continue;
            IGuiIngredient<EntityIngredient> entry = layout.getIngredientsGroup(JEICompat.ENTITY).getGuiIngredients().get(0);
            if (entry == null || !current.bee.equals(entry.getDisplayedIngredient())) continue;
            recipeSlot = (GuiIngredient<?>) entry;
            Rectangle local = recipeSlot.getRect();
            require(local.equals(new Rectangle(current.x, current.y, SIZE, SIZE)) && recipeSlot.isInput()
                            && Collections.singletonList(current.bee).equals(entry.getAllIngredients())
                            && layout.getFocus().getMode() == IFocus.Mode.INPUT && current.bee.equals(layout.getFocus().getValue()),
                    "Wrong registered recipe input or slot coordinates: " + current + " " + local);
            slot = new Rectangle(local);
            slot.translate(layout.getPosX(), layout.getPosY());
            cell = new Rectangle(slot);
            require(hit(xOf(slot), yOf(slot)), "No centered JEI recipe hit for " + current);
            arm(recipeSlot, field(GuiIngredient.class, "ingredientRenderer"));
            return true;
        }
        return false;
    }

    private boolean hit(int x, int y) {
        if (current.inGrid()) {
            IClickedIngredient<?> hit = grid.getIngredientUnderMouse(x, y);
            return hit != null && current.bee.equals(hit.getValue()) && cell.equals(hit.getArea());
        }
        IClickedIngredient<?> hit = page.getIngredientUnderMouse(x, y);
        return hit != null && current.bee.equals(hit.getValue()) && JeiWorldProbe.visibleLayouts(page).stream().anyMatch(layout ->
                current.surface.equals(layout.getRecipeCategory().getUid()) && layout.getGuiIngredientUnderMouse(x, y) == recipeSlot
                        && layout.getPosX() + current.x == slot.x && layout.getPosY() + current.y == slot.y);
    }

    private void arm(Object owner, Field field) throws IllegalAccessException {
        require(field.get(owner) == registered, "Live slot did not use the registered production renderer: " + current);
        tap = new Tap();
        tapOwner = owner;
        tapField = field;
        field.set(owner, tap);
    }

    void clearTap() throws IllegalAccessException {
        if (tapField != null) tapField.set(tapOwner, registered);
        tap = null;
        tapField = null;
        tapOwner = null;
    }

    private final class Tap implements IIngredientRenderer<EntityIngredient> {
        int[] before, after;
        Throwable readbackFailure;
        boolean tooltipRequested;

        @Override public void render(Minecraft mc, int x, int y, EntityIngredient ingredient) {
            boolean watch = phase == Phase.PLAIN && before == null && current.bee.equals(ingredient) && Mouse.getX() == PARK
                    && client.displayHeight - 1 - Mouse.getY() == PARK;
            if (watch) {
                try {
                    require(x == slot.x && y == slot.y, "Unexpected JEI renderer origin: " + x + "," + y + "; slot=" + slot);
                    before = readPixels();
                } catch (RuntimeException | AssertionError failure) {
                    readbackFailure = failure;
                }
            }
            registered.render(mc, x, y, ingredient);
            if (watch && readbackFailure == null) {
                try { after = readPixels(); }
                catch (RuntimeException | AssertionError failure) { readbackFailure = failure; }
            }
        }

        @Override public List<String> getTooltip(Minecraft mc, EntityIngredient ingredient, ITooltipFlag flag) {
            if (phase == Phase.HOVER && current.bee.equals(ingredient)) tooltipRequested = true;
            return registered.getTooltip(mc, ingredient, flag);
        }

        @Override public FontRenderer getFontRenderer(Minecraft mc, EntityIngredient ingredient) {
            return registered.getFontRenderer(mc, ingredient);
        }
    }

    // The framebuffer is still bound in the live GUI paint. No full-screen read, filter change,
    // world advancement or tooltip can intervene between these two samples.
    private int[] readPixels() {
        int x = slot.x - GUARD, y = slot.y - GUARD;
        require(x >= 0 && y >= 0 && x + PATCH <= client.displayWidth && y + PATCH <= client.displayHeight,
                "Preview/guard outside the framebuffer for " + current + ": " + slot);
        readback.clear();
        GL11.glReadPixels(x, client.displayHeight - y - PATCH, PATCH, PATCH, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, readback);
        int[] rgb = new int[PATCH * PATCH];
        for (int py = 0; py < PATCH; py++) for (int px = 0; px < PATCH; px++) {
            int off = ((PATCH - 1 - py) * PATCH + px) * 4;
            rgb[py * PATCH + px] = 0xFF000000 | (readback.get(off) & 255) << 16 | (readback.get(off + 1) & 255) << 8
                    | (readback.get(off + 2) & 255);
        }
        return rgb;
    }

    private Sample measure() {
        int[] shown = readPixels();
        int left = SIZE, top = SIZE, right = 0, bottom = 0, pixels = 0;
        for (int py = 0; py < PATCH; py++) for (int px = 0; px < PATCH; px++) {
            int offset = py * PATCH + px;
            if (tap.before[offset] == tap.after[offset]) continue;
            int x = px - GUARD, y = py - GUARD;
            require(x >= 0 && y >= 0 && x < SIZE && y < SIZE, "Rendered outside the 16px JEI cell for " + current + ": " + x + "," + y);
            require(shown[offset] == tap.after[offset], "Rendered pixel was overwritten before the plain GUI frame ended: " + current);
            left = Math.min(x, left);
            top = Math.min(y, top);
            right = Math.max(x + 1, right);
            bottom = Math.max(y + 1, bottom);
            pixels++;
        }
        require(pixels >= 12 && right - left >= 4 && bottom - top >= 4,
                "Missing or tiny production JEI preview for " + current + ": " + pixels + " changed pixels");
        return new Sample(current, registered, rect(slot), rect(cell), new int[] {left, top, right, bottom}, pixels);
    }

    private void addToSheet() {
        Graphics2D g = sheet.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            int x = index % 5 * 140, y = index / 5 * 64;
            g.setColor(new Color(0x20232a));
            g.fillRect(x, y, 139, 63);
            g.setColor(Color.WHITE);
            g.drawString(current.id, x + 5, y + 13);
            g.drawImage(tile(tap.before), x + 5, y + 19, PATCH * 2, PATCH * 2, null);
            g.drawImage(tile(tap.after), x + 49, y + 19, PATCH * 2, PATCH * 2, null);
            g.drawString(current.inGrid() ? GRID : current.surface.equals(FLOWERS) ? "flowers" : current.surface.equals(HIVE) ? "hive" : "mutation",
                    x + 93, y + 42);
        } finally {
            g.dispose();
        }
    }

    private static BufferedImage tile(int[] pixels) {
        BufferedImage tile = new BufferedImage(PATCH, PATCH, BufferedImage.TYPE_INT_RGB);
        tile.setRGB(0, 0, PATCH, PATCH, pixels, 0, PATCH);
        return tile;
    }

    private void writePng(BufferedImage image, String file) throws IOException {
        if (!ImageIO.write(image, "PNG", output.resolve(file).toFile())) throw new IOException("Cannot write " + file);
    }

    private void writeReport() throws IOException {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("protocol", PROTOCOL);
        report.put("language", client.gameSettings.language);
        report.put("display", new int[] {client.displayWidth, client.displayHeight});
        report.put("gui_scale", new ScaledResolution(client).getScaleFactor());
        report.put("enableDevBees", PortConfig.enableDevBees);
        report.put("enableSupporterBees", PortConfig.enableSupporterBees);
        report.put("samples", samples);
        report.put("unreachable", unreachable);
        Files.write(output.resolve("observations.json"), (new GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n")
                .getBytes(StandardCharsets.UTF_8));
    }

    private static String disabledBy(String id) {
        if ("abbee_bee".equals(id) && !PortConfig.enableSupporterBees) return "enableSupporterBees=false";
        if (!PortConfig.enableDevBees && Arrays.asList("kitten_bee", "oreo_bee", "starry_bee", "yeti_bee").contains(id)) {
            return "enableDevBees=false";
        }
        return null;
    }

    private static int xOf(Rectangle area) { return area.x + area.width / 2; }
    private static int yOf(Rectangle area) { return area.y + area.height / 2; }
    private static int[] rect(Rectangle r) { return new int[] {r.x, r.y, r.width, r.height}; }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void require(boolean value, String error) { if (!value) throw new AssertionError(error); }

    private static final class Case {
        final String id, surface;
        final EntityIngredient bee;
        final int x, y;

        Case(String id, String surface, int x, int y) {
            this.id = id;
            this.surface = surface;
            this.bee = new EntityIngredient(PortContent.id(id));
            this.x = x;
            this.y = y;
        }

        boolean inGrid() { return GRID.equals(surface); }
        @Override public String toString() { return bee + " on " + surface; }
    }

    private static final class Sample {
        final String id, surface, renderer;
        final int[] slot, cell, local, bounds;
        final int pixels;
        int[] hover;
        List<String> tooltip;

        Sample(Case test, IIngredientRenderer<EntityIngredient> delegate, int[] slot, int[] cell, int[] bounds, int pixels) {
            id = test.id;
            surface = test.surface;
            renderer = delegate.getClass().getName();
            this.slot = slot;
            this.cell = cell;
            local = test.inGrid() ? null : new int[] {test.x, test.y};
            this.bounds = bounds;
            this.pixels = pixels;
        }
    }
}
