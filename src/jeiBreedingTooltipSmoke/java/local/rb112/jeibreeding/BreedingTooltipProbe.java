package local.rb112.jeibreeding;

import com.google.gson.GsonBuilder;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.IModPlugin;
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
import net.minecraft.client.resources.Language;
import net.minecraft.client.resources.LanguageManager;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.client.FMLClientHandler;
import net.minecraftforge.client.resource.VanillaResourceType;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.input.Mouse;

import javax.imageio.ImageIO;
import java.awt.Rectangle;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Mod(modid = "rbjeibreedingtooltipprobe", name = "RB JEI Breeding Tooltip Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:jei", clientSideOnly = true)
public final class BreedingTooltipProbe {
    private static final String FLAG = "resourcefulbees.smoke.jeiBreedingTooltipV1";
    private static final String FLUID_FLAG = "resourcefulbees.smoke.jeiHoneyMutationTooltipV1";
    private static final boolean FLUID_MODE = Boolean.getBoolean(FLUID_FLAG);
    private static final String PROTOCOL = FLUID_MODE ? "rb-jei-honey-mutation-tooltip-v1" : "rb-jei-breeding-tooltip-v1";
    private static final String WORLD = FLUID_MODE ? "RBJeiHoneyMutationTooltip" : "RBJeiBreedingTooltip";
    private static final String OUTPUT = FLUID_MODE ? "jei-honey-mutation-tooltips" : "jei-breeding-tooltips";
    private static final String UID = FLUID_MODE ? "resourcefulbees:mutation" : "resourcefulbees:breeding";
    private static final String FOCUS = "minecraft:dragon_breath";
    private static final String ENTITY_CLASS = "com.teamresourceful.resourcefulbees.client.jei.EntityIngredient";
    private static final String[] LOCALES = {"zh_cn", "en_us"};
    private static final String JAR = "resourcefulbees:bee_jar";
    private static final String COAL = "resourcefulbees:coal_bee";
    private static final String RAINBOW_HONEY = "resourcefulbees_rainbow_honey";
    private static final String HONEY = "resourcefulbees_honey";
    private static final int WIDTH = 1024, HEIGHT = 768;
    private static final long DEADLINE = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
    private static IJeiRuntime runtime;

    private enum Case {
        ZERO("zero-feed", 1, 0, 28, JAR, 1, ""),
        CAPTURED("captured-feed", 3, 0, 100, JAR, 3, COAL),
        OPTIONAL("optional", 4, 63, 55, JAR, 1, ""),
        ITEM("child-item", 5, 123, 55, FOCUS, 1, ""),
        ENTITY("child-entity", 2, 124, 33, "resourcefulbees:diamond_bee", 0, ""),
        RAINBOW_INPUT("rainbow-source-input", 1, 16, 53, RAINBOW_HONEY, 1000, ""),
        RAINBOW_OUTPUT("rainbow-flowing-output", 2, 90, 48, RAINBOW_HONEY, 1000, ""),
        HONEY_INPUT("honey-flowing-input", 1, 16, 53, HONEY, 1000, ""),
        HONEY_OUTPUT("honey-source-output", 2, 90, 48, HONEY, 1000, "");

        final String name, id, species;
        final int index, x, y, count;
        Case(String name, int index, int x, int y, String id, int count, String species) {
            this.name = name;
            this.id = id;
            this.species = species;
            this.index = index;
            this.x = x;
            this.y = y;
            this.count = count;
        }
        boolean input() { return this != ITEM && this != ENTITY && this != RAINBOW_OUTPUT && this != HONEY_OUTPUT; }
        int size() { return FLUID_MODE || this == ENTITY ? 16 : 18; }
        String group() { return FLUID_MODE ? "fluid" : this == ENTITY ? "entity" : "item"; }
        String focusId() { return FLUID_MODE ? id : FOCUS; }
    }

    private static final Case[] CASES = FLUID_MODE
            ? new Case[]{Case.RAINBOW_INPUT, Case.RAINBOW_OUTPUT, Case.HONEY_INPUT, Case.HONEY_OUTPUT}
            : new Case[]{Case.ZERO, Case.CAPTURED, Case.OPTIONAL, Case.ITEM, Case.ENTITY};

    @JEIPlugin public static final class Observer implements IModPlugin {
        @Override public void onRuntimeAvailable(IJeiRuntime available) { runtime = available; }
    }

    private enum Stage { MENU, LOGIN, HOVER, NEXT, STOP, DONE }
    private Stage stage = Stage.MENU;
    private final List<Map<String, Object>> samples = new ArrayList<>();
    private final List<RenderTooltipEvent.PostText> tooltips = new ArrayList<>();
    private RecipesGui page;
    private RecipeLayout layout;
    private GuiIngredient<?> slot;
    private Case target;
    private Rectangle rect;
    private int localeIndex, caseIndex;
    private long hoverDeadline;
    private boolean hoverFrame;

    @Mod.EventHandler public void initialize(FMLInitializationEvent event) {
        if (FLUID_MODE || Boolean.getBoolean(FLAG)) MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || stage == Stage.DONE) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(System.nanoTime() - DEADLINE < 0, "Timed out waiting for the real screen/world lifecycle");
            if (stage == Stage.MENU && mc.currentScreen instanceof GuiMainMenu) {
                checkLocale(mc);
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 3;
                stage = Stage.LOGIN;
                mc.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9983436L, GameType.CREATIVE, false, false, WorldType.FLAT));
            } else if (stage == Stage.LOGIN && mc.world != null && mc.player != null && mc.currentScreen == null
                    && runtime != null && hasWorldRecipe()) {
                open(mc);
                aim();
            } else if (stage == Stage.HOVER) {
                require(mc.currentScreen == page && System.nanoTime() - hoverDeadline < 0,
                        "No matching PostText paint over the live slot at " + rect);
                positionCursor();
            } else if (stage == Stage.NEXT) {
                if (++caseIndex < CASES.length) {
                    if (!CASES[caseIndex].focusId().equals(target.focusId())) open(mc);
                    aim();
                } else if (++localeIndex < LOCALES.length) {
                    caseIndex = 0;
                    mc.displayGuiScreen(null);
                    changeLanguage(mc);
                    open(mc);
                    aim();
                } else {
                    mc.displayGuiScreen(null);
                    MinecraftServer server = mc.getIntegratedServer();
                    require(server != null, "Missing integrated server for shutdown");
                    stage = Stage.STOP;
                    server.addScheduledTask(server::initiateShutdown);
                }
            } else if (stage == Stage.STOP && (mc.getIntegratedServer() == null || mc.getIntegratedServer().isServerStopped())) {
                if (mc.world != null) mc.loadWorld(null);
                finish(mc, "CAPTURED");
            }
        } catch (Exception | AssertionError failure) {
            fail(mc, failure);
        }
    }

    private IFocus<?> focus() {
        Object output = FLUID_MODE ? FluidRegistry.getFluidStack(CASES[caseIndex].focusId(), 1000)
                : new ItemStack(Items.DRAGON_BREATH);
        require(output != null, "The expected Forge fluid is not registered");
        return runtime.getRecipeRegistry().createFocus(IFocus.Mode.OUTPUT, output);
    }

    private boolean hasWorldRecipe() {
        // No bundled recipe produces these outputs in their categories. A real world pack
        // and synchronized client recipe view must have populated the stock JEI index.
        return runtime.getRecipeRegistry().getRecipeCategories(focus()).stream().anyMatch(c -> UID.equals(c.getUid()));
    }

    private void open(Minecraft mc) throws ReflectiveOperationException {
        checkLocale(mc);
        mc.displayGuiScreen(new GuiInventory(mc.player));
        IFocus<?> focus = focus();
        runtime.getRecipesGui().show(focus);
        require(mc.currentScreen == runtime.getRecipesGui() && mc.currentScreen instanceof RecipesGui,
                "An output focus did not open the stock JEI RecipesGui");
        page = (RecipesGui) mc.currentScreen;
        Field next = RecipesGui.class.getDeclaredField("nextRecipeCategory");
        next.setAccessible(true);
        Method click = ReflectionHelper.findMethod(GuiScreen.class, "actionPerformed", "func_146284_a", GuiButton.class);
        int categories = runtime.getRecipeRegistry().getRecipeCategories(focus).size();
        for (int i = 0; i < categories; i++) {
            for (RecipeLayout candidate : layouts(page)) {
                IGuiIngredient<?> output = FLUID_MODE ? candidate.getFluidStacks().getGuiIngredients().get(2)
                        : candidate.getItemStacks().getGuiIngredients().get(5);
                if (UID.equals(candidate.getRecipeCategory().getUid()) && output != null
                        && CASES[caseIndex].focusId().equals(ingredientId(output.getDisplayedIngredient()))) {
                    require(candidate.getFocus().getMode() == IFocus.Mode.OUTPUT
                            && sameIngredient(focus.getValue(), candidate.getFocus().getValue()), "Wrong live recipe focus");
                    layout = candidate;
                    return;
                }
            }
            if (i + 1 < categories) click.invoke(page, next.get(page));
        }
        throw new AssertionError("The focused result never appeared as a real JEI layout");
    }

    @SuppressWarnings("unchecked") private static List<RecipeLayout> layouts(RecipesGui page) throws ReflectiveOperationException {
        // Same read-only JEI 4.16.1.1013 observation as the other stock JEI sidecar.
        Field list = RecipesGui.class.getDeclaredField("recipeLayouts");
        list.setAccessible(true);
        return (List<RecipeLayout>) list.get(page);
    }

    private void aim() throws ReflectiveOperationException {
        target = CASES[caseIndex];
        IGuiIngredient<?> entry = FLUID_MODE ? layout.getFluidStacks().getGuiIngredients().get(target.index)
                : target == Case.ENTITY ? layout.getIngredientsGroup(Class.forName(ENTITY_CLASS)).getGuiIngredients().get(target.index)
                : layout.getItemStacks().getGuiIngredients().get(target.index);
        require(entry instanceof GuiIngredient<?>, "No stock ingredient at " + target.name);
        slot = (GuiIngredient<?>) entry;
        require(slot.isInput() == target.input() && slot.getRect().equals(new Rectangle(target.x, target.y, target.size(), target.size())),
                "Wrong live slot direction or bounds: " + slot.getRect());
        rect = new Rectangle(slot.getRect());
        rect.translate(layout.getPosX(), layout.getPosY());
        require(matchesTarget(slot.getDisplayedIngredient()), "Wrong displayed ingredient at " + target.name + ": " + slot.getDisplayedIngredient());
        require(layout.getGuiIngredientUnderMouse(hoverX(), hoverY()) == slot, "The slot center is not a live ingredient hit");
        hoverDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        stage = Stage.HOVER;
        positionCursor();
    }

    private int hoverX() { return rect.x + rect.width / 2; }
    private int hoverY() { return rect.y + rect.height / 2; }
    private void positionCursor() { Mouse.setCursorPosition(hoverX(), HEIGHT - 1 - hoverY()); }

    @SubscribeEvent(priority = EventPriority.HIGHEST) public void pre(GuiScreenEvent.DrawScreenEvent.Pre event) {
        tooltips.clear();
        hoverFrame = stage == Stage.HOVER && event.getGui() == page
                && event.getMouseX() == hoverX() && event.getMouseY() == hoverY();
    }

    @SubscribeEvent public void text(RenderTooltipEvent.PostText event) {
        if (hoverFrame && stage == Stage.HOVER) tooltips.add(event);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public void draw(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (!hoverFrame || stage != Stage.HOVER || event.getGui() != page) return;
        hoverFrame = false;
        if (event.getMouseX() != hoverX() || event.getMouseY() != hoverY() || tooltips.isEmpty()) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            checkLocale(mc);
            ScaledResolution scaled = new ScaledResolution(mc);
            require(scaled.getScaleFactor() == 1 && page.width == WIDTH && page.height == HEIGHT
                    && mc.displayWidth == WIDTH && mc.displayHeight == HEIGHT, "Wrong stock display size / GUI scale");
            IClickedIngredient<?> hit = page.getIngredientUnderMouse(hoverX(), hoverY());
            Object displayed = slot.getDisplayedIngredient();
            require(mc.currentScreen == page && layouts(page).contains(layout) && hit != null && matchesTarget(displayed)
                    && layout.getGuiIngredientUnderMouse(hoverX(), hoverY()) == slot && sameIngredient(displayed, hit.getValue()),
                    "The displayed ingredient and native JEI hit no longer match");
            require(tooltips.size() == 1, "Expected exactly one real tooltip paint at the slot; found " + tooltips.size());
            RenderTooltipEvent.PostText tooltip = tooltips.get(0);
            require(displayed instanceof ItemStack ? sameIngredient(displayed, tooltip.getStack()) : tooltip.getStack().isEmpty(),
                    "PostText belongs to another ingredient");
            require(!tooltip.getLines().isEmpty(), "No painted tooltip lines");
            record(mc, tooltip);
            stage = Stage.NEXT;
        } catch (Exception | AssertionError failure) {
            fail(mc, failure);
        }
    }

    private void record(Minecraft mc, RenderTooltipEvent.PostText tooltip) throws IOException {
        Path output = mc.mcDataDir.toPath().resolve(OUTPUT);
        Files.createDirectories(output);
        String locale = mc.getLanguageManager().getCurrentLanguage().getLanguageCode();
        String image = locale + "-" + target.name + ".png";
        try (OutputStream stream = Files.newOutputStream(output.resolve(image), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            require(ImageIO.write(ScreenShotHelper.createScreenshot(WIDTH, HEIGHT, mc.getFramebuffer()), "PNG", stream),
                    "No PNG writer");
        }
        Map<String, Object> row = new LinkedHashMap<>();
        Object actual = slot.getDisplayedIngredient();
        row.put("locale", locale);
        row.put("category", layout.getRecipeCategory().getUid());
        row.put("focus", ingredientId(layout.getFocus().getValue()));
        row.put("case", target.name);
        row.put("group", target.group());
        row.put("slot", target.index);
        row.put("input", slot.isInput());
        row.put("ingredient", ingredientId(actual));
        row.put("count", actual instanceof ItemStack ? ((ItemStack) actual).getCount()
                : actual instanceof FluidStack ? ((FluidStack) actual).amount : 0);
        row.put("captured_species", actual instanceof ItemStack ? species((ItemStack) actual) : "");
        row.put("tooltip_stack", itemId(tooltip.getStack()));
        row.put("layout_origin", new int[]{layout.getPosX(), layout.getPosY()});
        row.put("slot_rect", new int[]{rect.x, rect.y, rect.width, rect.height});
        row.put("hover", new int[]{hoverX(), hoverY()});
        row.put("tooltip_rect", new int[]{tooltip.getX(), tooltip.getY(), tooltip.getWidth(), tooltip.getHeight()});
        row.put("lines", new ArrayList<>(tooltip.getLines()));
        row.put("screenshot", image);
        samples.add(row);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("protocol", PROTOCOL);
        report.put("display", new int[]{mc.displayWidth, mc.displayHeight});
        report.put("gui_scale", new ScaledResolution(mc).getScaleFactor());
        report.put("samples", samples);
        Files.write(output.resolve("observations.json"), (new GsonBuilder().disableHtmlEscaping().setPrettyPrinting()
                .create().toJson(report) + "\n").getBytes(StandardCharsets.UTF_8));
    }

    private void checkLocale(Minecraft mc) {
        String code = mc.getLanguageManager().getCurrentLanguage().getLanguageCode();
        require(LOCALES[localeIndex].equals(code) && code.equals(mc.gameSettings.language), "Wrong active language: " + code);
    }

    private void changeLanguage(Minecraft mc) {
        // Stock Forge GuiLanguage selection and language-only refresh, not a translation shim.
        LanguageManager manager = mc.getLanguageManager();
        Language locale = manager.getLanguage(LOCALES[localeIndex]);
        require(locale != null, "Missing stock language " + LOCALES[localeIndex]);
        manager.setCurrentLanguage(locale);
        mc.gameSettings.language = locale.getLanguageCode();
        FMLClientHandler.instance().refreshResources(VanillaResourceType.LANGUAGES);
        mc.fontRenderer.setUnicodeFlag(manager.isCurrentLocaleUnicode() || mc.gameSettings.forceUnicodeFont);
        mc.fontRenderer.setBidiFlag(manager.isCurrentLanguageBidirectional());
        checkLocale(mc);
    }

    private boolean matchesTarget(Object value) {
        if (FLUID_MODE) return value instanceof FluidStack && target.id.equals(ingredientId(value))
                && ((FluidStack) value).amount == target.count;
        if (target == Case.ENTITY) return value != null && value.getClass().getName().equals(ENTITY_CLASS) && target.id.equals(value.toString());
        if (!(value instanceof ItemStack)) return false;
        ItemStack stack = (ItemStack) value;
        return target.id.equals(itemId(stack)) && target.count == stack.getCount() && target.species.equals(species(stack));
    }

    private static String ingredientId(Object ingredient) {
        if (ingredient instanceof ItemStack) return itemId((ItemStack) ingredient);
        if (ingredient instanceof FluidStack) return ((FluidStack) ingredient).getFluid().getName();
        return ingredient == null ? "" : ingredient.toString();
    }

    private static String itemId(ItemStack stack) {
        return stack == null || stack.isEmpty() ? "" : String.valueOf(stack.getItem().getRegistryName());
    }

    private static String species(ItemStack stack) {
        NBTTagCompound tag = stack.getTagCompound();
        return tag == null ? "" : tag.getCompoundTag("JarBee").getString("EntityType");
    }

    private static boolean sameIngredient(Object first, Object second) {
        return first instanceof ItemStack && second instanceof ItemStack
                ? ItemStack.areItemStacksEqual((ItemStack) first, (ItemStack) second) : first != null && first.equals(second);
    }

    private void fail(Minecraft mc, Throwable failure) {
        FMLLog.log.error("[" + PROTOCOL + "] " + stage + " locale=" + localeIndex + " slot=" + target, failure);
        finish(mc, "FAIL: " + stage + " locale=" + localeIndex + " slot=" + target + ": " + failure);
    }

    private void finish(Minecraft mc, String verdict) {
        stage = Stage.DONE;
        try {
            Files.write(mc.mcDataDir.toPath().resolve(OUTPUT.substring(0, OUTPUT.length() - 1) + "-result.txt"),
                    (verdict + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        } catch (IOException error) {
            FMLLog.log.error("Cannot publish JEI breeding tooltip verdict", error);
        } finally {
            mc.shutdown();
        }
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
