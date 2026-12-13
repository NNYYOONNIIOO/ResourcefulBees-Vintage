package local.rb112.jeiflower;

import com.google.gson.GsonBuilder;
import mezz.jei.Internal;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.JEIPlugin;
import mezz.jei.api.gui.IGuiIngredient;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.gui.ingredients.GuiIngredient;
import mezz.jei.gui.recipes.RecipeLayout;
import mezz.jei.gui.recipes.RecipesGui;
import mezz.jei.input.IClickedIngredient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.input.Mouse;

import java.awt.Rectangle;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Mod(modid = "rbjeiflowertooltipprobe", name = "RB JEI Flower Tooltip Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:jei", clientSideOnly = true)
public final class FlowerTooltipProbe {
    private static final String FLAG = "resourcefulbees.smoke.jeiFlowerTooltipV1";
    private static final String PROTOCOL = "rb-jei-flower-tooltip-v1";
    private static final String WORLD = "RBJeiFlowerTooltip";
    private static final String UID = "resourcefulbees:bee_pollination_flowers";
    private static final String RB_PACKAGE = "com.teamresourceful.resourcefulbees.";
    private static final String[] BEES = {"red_mushroom_bee", "crimson_fungus_bee", "warped_fungus_bee", "nether_quartz_bee"};
    private static final String CRIMSON = "farmers_future_delight:crimson_nylium@0";
    private static final String WARPED = "farmers_future_delight:warped_nylium@0";
    private static final String MYCELIUM = "minecraft:mycelium@0";
    private static final String PODZOL = "minecraft:dirt@2";
    private static final String QUARTZ = "minecraft:quartz_block@0";
    private static final List<String> MUSHROOM = Arrays.asList(CRIMSON, WARPED, PODZOL, MYCELIUM);
    private static final String[][] TARGETS = {{MYCELIUM, PODZOL}, {CRIMSON}, {WARPED}, {QUARTZ}};
    private static final Rectangle BEE_CELL = new Rectangle(41, 10, 16, 16);
    // FlowersCategory initializes one pixel before the sprite at (41, 55) for JEI's ItemStack padding.
    private static final Rectangle FLOWER_CELL = new Rectangle(40, 54, 18, 18);
    private static final int WIDTH = 1024, HEIGHT = 768;
    private static IJeiRuntime runtime;

    @JEIPlugin public static final class Observer implements IModPlugin {
        @Override public void onRuntimeAvailable(IJeiRuntime available) { runtime = available; }
    }

    private enum Stage { MENU, LOGIN, CYCLE, HOVER, NEXT, STOP, DONE }
    private Stage stage = Stage.MENU;
    private final long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
    private long sampleDeadline;
    private int beeIndex, hoverIndex;
    private boolean hoverFrame;
    private final List<RenderTooltipEvent.PostText> tooltips = new ArrayList<>();
    private final List<Map<String, Object>> pages = new ArrayList<>(), hovers = new ArrayList<>();
    private RecipesGui page;
    private RecipeLayout layout;
    private Class<?> entityClass;
    private Method clientSnapshot;
    private Field liveLayouts, screenTitle;
    private GuiIngredient<ItemStack> flowerSlot;
    private int cursorX, cursorY;

    @Mod.EventHandler public void initialize(FMLInitializationEvent event) {
        if (Boolean.getBoolean(FLAG)) MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || stage == Stage.DONE) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(System.nanoTime() - deadline < 0, "Timed out waiting for the stock lifecycle");
            if (stage == Stage.MENU && mc.currentScreen instanceof GuiMainMenu) {
                locale(mc);
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 3;
                stage = Stage.LOGIN;
                mc.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9983436L, GameType.CREATIVE, false, false, WorldType.FLAT));
            } else if (stage == Stage.LOGIN && mc.world != null && mc.player != null && mc.currentScreen == null && runtime != null) {
                if (clientSnapshot == null) clientSnapshot = Class.forName(RB_PACKAGE + "data.BeeTraitRuntime")
                        .getMethod("current", boolean.class);
                if (clientSnapshot.invoke(null, true) != null) open(mc);
            } else if (stage == Stage.CYCLE || stage == Stage.HOVER) {
                require(mc.currentScreen == page && System.nanoTime() - sampleDeadline < 0,
                        "No matching live hover for " + target() + "; last displayed " + stackId(flowerSlot.getDisplayedIngredient()));
                moveCursor();
            } else if (stage == Stage.NEXT) {
                if (++hoverIndex < TARGETS[beeIndex].length) {
                    aimNext();
                } else if (++beeIndex < BEES.length) {
                    hoverIndex = 0;
                    open(mc);
                } else {
                    mc.displayGuiScreen(null);
                    MinecraftServer server = mc.getIntegratedServer();
                    require(server != null, "No integrated server to stop");
                    stage = Stage.STOP;
                    server.addScheduledTask(server::initiateShutdown);
                }
            } else if (stage == Stage.STOP && (mc.getIntegratedServer() == null || mc.getIntegratedServer().isServerStopped())) {
                if (mc.world != null) mc.loadWorld(null);
                finish(mc, "CAPTURED");
            }
        } catch (Exception | AssertionError error) {
            fail(mc, error);
        }
    }

    private void open(Minecraft mc) throws ReflectiveOperationException {
        locale(mc);
        String bee = beeId();
        require(ForgeRegistries.ENTITIES.containsKey(new ResourceLocation(bee)), "Unregistered bee: " + bee);
        entityClass = Class.forName(RB_PACKAGE + "client.jei.EntityIngredient");
        // Use JEI's registered entity ingredient, not a spawn egg, bee jar, or test wrapper.
        Object entity = Internal.getIngredientRegistry().getAllIngredients(entityClass).stream()
                .filter(value -> bee.equals(value.toString())).findFirst()
                .orElseThrow(() -> new AssertionError("No registered JEI ingredient for " + bee));
        IRecipeRegistry recipes = runtime.getRecipeRegistry();
        IFocus<?> focus = recipes.createFocus(IFocus.Mode.INPUT, entity);
        // Same focus-preserving navigation as JeiWorldProbe.showFocusedCategory; no category-only open.
        mc.displayGuiScreen(null);
        mc.displayGuiScreen(new GuiInventory(mc.player));
        runtime.getRecipesGui().show(focus);
        require(mc.currentScreen == runtime.getRecipesGui() && mc.currentScreen instanceof RecipesGui,
                "Entity focus did not open the real JEI screen: " + bee);
        page = (RecipesGui) mc.currentScreen;
        liveLayouts = field("recipeLayouts");
        screenTitle = field("title");
        Field next = field("nextRecipeCategory");
        Method click = ReflectionHelper.findMethod(GuiScreen.class, "actionPerformed", "func_146284_a", GuiButton.class);
        int categories = recipes.getRecipeCategories(focus).size();
        for (int i = 0; i < categories; i++) {
            for (RecipeLayout candidate : layouts()) {
                if (!UID.equals(candidate.getRecipeCategory().getUid())) continue;
                IGuiIngredient<?> slot = candidate.getIngredientsGroup(entityClass).getGuiIngredients().get(0);
                if (slot != null && entity.equals(slot.getDisplayedIngredient())) {
                    layout = candidate;
                    flowerSlot = slot(layout.getItemStacks().getGuiIngredients(), FLOWER_CELL, "flower");
                    checkSlots();
                    aimNext();
                    return;
                }
            }
            if (i + 1 < categories) click.invoke(page, next.get(page));
        }
        throw new AssertionError("No focused Flowers layout for " + bee);
    }

    private static Field field(String name) throws ReflectiveOperationException {
        Field field = RecipesGui.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @SuppressWarnings("unchecked") private List<RecipeLayout> layouts() throws IllegalAccessException {
        return (List<RecipeLayout>) liveLayouts.get(page);
    }

    private static <T> GuiIngredient<T> slot(Map<Integer, ? extends IGuiIngredient<T>> group, Rectangle expected, String name) {
        IGuiIngredient<T> entry = group.get(0);
        require(group.size() == 1 && entry instanceof GuiIngredient<?>, "Expected only " + name + " group slot 0; got " + group.keySet());
        GuiIngredient<T> slot = (GuiIngredient<T>) entry;
        require(slot.isInput() && expected.equals(slot.getRect()), "Wrong input direction or bounds for " + name + ": " + slot.getRect());
        return slot;
    }

    private Map<String, Object> checkSlots() throws IllegalAccessException {
        require(layout.getFocus().getMode() == IFocus.Mode.INPUT
                && beeId().equals(layout.getFocus().getValue().toString()), "The native layout lost its entity input focus");
        GuiIngredient<?> beeSlot = slot(layout.getIngredientsGroup(entityClass).getGuiIngredients(), BEE_CELL, "bee");
        require(beeSlot.getAllIngredients().size() == 1 && beeId().equals(String.valueOf(beeSlot.getDisplayedIngredient()))
                && beeSlot.getDisplayedIngredient().equals(beeSlot.getAllIngredients().get(0)), "Wrong upper bee input for " + beeId());
        require(flowerSlot == slot(layout.getItemStacks().getGuiIngredients(), FLOWER_CELL, "flower"), "Lower ingredient slot was replaced");
        List<String> items = new ArrayList<>();
        for (ItemStack stack : flowerSlot.getAllIngredients()) items.add(stackId(stack));
        Collections.sort(items);
        List<String> expected = beeIndex == 3 ? Collections.singletonList(QUARTZ) : MUSHROOM;
        require(expected.equals(items), "Wrong lower slot registry ID/meta for " + beeId() + ": expected " + expected + "; got " + items);
        return row("category", layout.getRecipeCategory().getUid(), "title", screenTitle.get(page),
                "focus_mode", layout.getFocus().getMode().name(), "focus", layout.getFocus().getValue().toString(),
                "bee_slot", row("index", 0, "input", beeSlot.isInput(), "rect", bounds(beeSlot.getRect()),
                        "ingredients", Collections.singletonList(beeSlot.getAllIngredients().get(0).toString())),
                "flower_slot", row("index", 0, "input", flowerSlot.isInput(), "rect", bounds(flowerSlot.getRect()), "ingredients", items),
                "origin", new int[]{layout.getPosX(), layout.getPosY()});
    }

    private void aimNext() {
        sampleDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        parkForCycle();
    }

    private void parkForCycle() {
        stage = Stage.CYCLE;
        cursorX = cursorY = 2;
        moveCursor();
    }

    private String beeId() { return "resourcefulbees:" + BEES[beeIndex]; }
    private String target() { return TARGETS[beeIndex][hoverIndex]; }
    private void moveCursor() { Mouse.setCursorPosition(cursorX, HEIGHT - 1 - cursorY); }

    @SubscribeEvent(priority = EventPriority.HIGHEST) public void pre(GuiScreenEvent.DrawScreenEvent.Pre event) {
        tooltips.clear();
        hoverFrame = stage == Stage.HOVER && event.getGui() == page
                && event.getMouseX() == cursorX && event.getMouseY() == cursorY;
    }

    @SubscribeEvent public void text(RenderTooltipEvent.PostText event) {
        if (hoverFrame && stage == Stage.HOVER) tooltips.add(event);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public void post(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (event.getGui() != page || (stage != Stage.CYCLE && stage != Stage.HOVER)) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(mc.currentScreen == page && layouts().contains(layout), "The real page no longer displays the focused layout");
            require(new ScaledResolution(mc).getScaleFactor() == 1 && page.width == WIDTH && page.height == HEIGHT
                    && mc.displayWidth == WIDTH && mc.displayHeight == HEIGHT, "Wrong stock display size or GUI scale");
            ItemStack displayed = flowerSlot.getDisplayedIngredient();
            if (stage == Stage.CYCLE) {
                if (target().equals(stackId(displayed))) {
                    cursorX = layout.getPosX() + FLOWER_CELL.x + FLOWER_CELL.width / 2;
                    cursorY = layout.getPosY() + FLOWER_CELL.y + FLOWER_CELL.height / 2;
                    stage = Stage.HOVER;
                    moveCursor();
                }
                return;
            }
            if (!hoverFrame || event.getMouseX() != cursorX || event.getMouseY() != cursorY) return;
            hoverFrame = false;
            if (!target().equals(stackId(displayed))) {
                parkForCycle(); // The natural rotation can advance between seeing a stack and hovering it.
                return;
            }
            if (tooltips.isEmpty()) return;
            IClickedIngredient<?> hit = page.getIngredientUnderMouse(event.getMouseX(), event.getMouseY());
            require(hit != null && hit.getValue() instanceof ItemStack
                    && layout.getGuiIngredientUnderMouse(event.getMouseX(), event.getMouseY()) == flowerSlot
                    && ItemStack.areItemStacksEqual(displayed, (ItemStack) hit.getValue()), "Wrong real JEI hover hit: " + target());
            require(tooltips.size() == 1, "Expected exactly one Forge tooltip event on the observed frame: " + target());
            RenderTooltipEvent.PostText tooltip = tooltips.get(0);
            require(ItemStack.areItemStacksEqual(displayed, tooltip.getStack()) && !tooltip.getLines().isEmpty(),
                    "Forge PostText was missing or belongs to another item: " + stackId(tooltip.getStack()));
            require(clientSnapshot.invoke(null, true) != null, "The client lost its login snapshot");
            Map<String, Object> checked = checkSlots();
            if (hoverIndex == 0) pages.add(checked);
            hovers.add(row("focus", beeId(), "displayed", stackId(displayed), "hit", stackId((ItemStack) hit.getValue()),
                    "tooltip_stack", stackId(tooltip.getStack()), "hover", new int[]{event.getMouseX(), event.getMouseY()},
                    "tooltip_rect", new int[]{tooltip.getX(), tooltip.getY(), tooltip.getWidth(), tooltip.getHeight()},
                    "post_text_events", tooltips.size(), "lines", new ArrayList<>(tooltip.getLines())));
            Map<String, Object> report = row("protocol", PROTOCOL, "locale", locale(mc), "display", new int[]{WIDTH, HEIGHT},
                    "gui_scale", 1, "client_snapshot", true, "pages", pages, "hovers", hovers);
            write(mc.mcDataDir.toPath().resolve("observations.json"), new GsonBuilder().disableHtmlEscaping().setPrettyPrinting()
                    .create().toJson(report), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            parkForCycle(); // Move off immediately, so the next sample starts outside the slot.
            stage = Stage.NEXT;
        } catch (Exception | AssertionError error) {
            fail(mc, error);
        }
    }

    private static String locale(Minecraft mc) {
        String active = mc.getLanguageManager().getCurrentLanguage().getLanguageCode();
        require("zh_cn".equals(active) && active.equals(mc.gameSettings.language), "Wrong active locale: " + active);
        return active;
    }

    private static String stackId(ItemStack stack) {
        return stack == null || stack.isEmpty() ? "" : stack.getItem().getRegistryName() + "@" + stack.getMetadata();
    }

    private static int[] bounds(Rectangle rect) { return new int[]{rect.x, rect.y, rect.width, rect.height}; }

    private static Map<String, Object> row(Object... values) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < values.length; i += 2) result.put((String) values[i], values[i + 1]);
        return result;
    }

    private static void write(Path path, String data, StandardOpenOption... options) throws IOException {
        Files.write(path, (data + "\n").getBytes(StandardCharsets.UTF_8), options);
    }

    private void fail(Minecraft mc, Throwable error) {
        String detail = stage + " beeIndex=" + beeIndex + " hoverIndex=" + hoverIndex + ": " + error;
        FMLLog.log.error("[JEI flower tooltip] " + detail, error);
        finish(mc, "FAIL: " + detail);
    }

    private void finish(Minecraft mc, String verdict) {
        stage = Stage.DONE;
        try {
            write(mc.mcDataDir.toPath().resolve("jei-flower-tooltip-result.txt"), verdict, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException error) {
            FMLLog.log.error("Cannot write JEI flower tooltip verdict", error);
        } finally {
            mc.shutdown();
        }
    }

    private static void require(boolean check, String message) {
        if (!check) throw new AssertionError(message);
    }
}
