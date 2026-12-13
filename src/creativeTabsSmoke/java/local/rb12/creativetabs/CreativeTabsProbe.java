package local.rb12.creativetabs;

import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.honey.BlockCustomHoney;
import com.teamresourceful.resourcefulbees.item.ItemBeeEgg;
import com.teamresourceful.resourcefulbees.item.ItemCustomHoneyBottle;
import com.teamresourceful.resourcefulbees.item.ItemHoneyBucket;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.gui.inventory.GuiContainerCreative;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.resources.Language;
import net.minecraft.client.resources.LanguageManager;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemMonsterPlacer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.client.resource.VanillaResourceType;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.client.FMLClientHandler;
import net.minecraftforge.fml.client.GuiModList;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Exercises real Forge tab clicks and the resulting creative container, not the tab producers. */
@Mod(modid = CreativeTabsProbe.ID, name = "Creative Tabs Smoke", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
@Mod.EventBusSubscriber(modid = CreativeTabsProbe.ID, value = Side.CLIENT)
public final class CreativeTabsProbe {
    static final String ID = "rbcreativetabsprobe";
    private static final String WORLD = "CreativeTabsSmoke";
    private static final String MODE = System.getProperty("rb.creativeTabs.mode");
    private static final boolean DEFAULT = "builtin".equals(MODE);
    private static final boolean EXTERNAL = "external".equals(MODE);
    private static final boolean MINIMAL = "minimal".equals(MODE);
    private static final boolean LIVE_RELOAD = Boolean.getBoolean("rb.creativeTabs.liveReload");
    private static final long DEADLINE = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);

    private static final String RB = "resourcefulbees";
    private static final String FFD = "farmers_future_delight";
    private static final ResourceLocation HIVE_BREAK_ID = new ResourceLocation(RB, "hive_break");
    private static final String[] BOOK_LEVELS = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
    private static final String[] LABELS = {RB, RB + ".hives", RB + ".honey", RB + ".combs", RB + ".bees"};
    private static final String[] ICONS = {RB + ":honey_dipper", FFD + ":beehive", FFD + ":honey_bottle", FFD + ":honeycomb", "minecraft:spawn_egg"};
    private static final String MOD_NAME_KEY = "mod.resourcefulbees.name";
    private static final String[] DEV_FOOD = {"oreo_cookie", "strawbeerry_milkshake"};
    private static final String[] DEV_EGGS = {"kitten", "oreo", "starry", "yeti"};
    private static final String[] APIARIES_FLOW = {"apiary/1", "apiary/2", "apiary/3", "apiary/4", "flow_hive"};
    // Independent fixed 26.3 golden order for Main.
    private static final String MAIN = "bee_jar bee_box bee_box_temp honey_dipper scraper smoker beepedia beepedia_creative "
            + "waxed_pickaxe waxed_axe waxed_hoe waxed_shovel waxed_sword beekeeper_helmet beekeeper_chestplate beekeeper_leggings beekeeper_boots "
            + "wax wax_block gold_rose_bush honeycomb_pottery_sherd bee_pottery_sherd flow_hive breeder apiary/1 apiary/2 apiary/3 apiary/4 "
            + "honey_generator ender_beecon solidification_chamber honey_pot centrifuge_crank centrifuge waxed_machine_block colony_controller "
            + "colony_radius_upgrade colony_route_upgrade colony_bee_upgrade energy_cap_upgrade energy_xfer_upgrade energy_fill_upgrade honey_cap_upgrade "
            + "breed_time_upgrade apiary_pollen_upgrade t2_nest_upgrade t3_nest_upgrade t4_nest_upgrade honey_glass honey_glass_player "
            + "trimmed_waxed_planks waxed_planks waxed_stairs waxed_slab waxed_fence waxed_fence_gate waxed_button waxed_pressure_plate "
            + "waxed_door waxed_trapdoor waxed_sign waxed_hanging_sign pollen";

    private static final Method CLICK = input("func_73864_a", int.class, int.class, int.class);
    private static final Method RELEASE = input("func_146286_b", int.class, int.class, int.class);
    private static final Method TYPE = input("func_73869_a", char.class, int.class);
    private static final Field MOD_SEARCH = ObfuscationReflectionHelper.findField(GuiModList.class, "search");
    private static final Field FILTERED_MODS = ObfuscationReflectionHelper.findField(GuiModList.class, "mods");
    private static final Map<String, List<String>> expected = new LinkedHashMap<>();
    private static final Map<String, CreativeTabs> primaryGroups = new LinkedHashMap<>();
    private static final List<CreativeTabs> tabs = new ArrayList<>();
    private static List<GuiButton> buttons;
    private static Path report;
    private static Enchantment hiveBreak;
    private static int tabIndex, page;
    private static boolean stopping;
    private static Step step = Step.START;
    private static BrandLocale locale;
    private static GuiTextSample sample;

    private enum Step { START, START_MODS, WORLD, START_TABS, RELOAD_TABS, RELOAD_MENU, RELOAD_MODS }

    // Independent goldens, not derived from the shipped language files or mod metadata.
    private enum BrandLocale {
        EN("en_us", "Resourceful Bees: Vintage", "Vintage", " - Hives", " - Honey", " - Combs", " - Spawn Eggs"),
        ZH("zh_cn", "缤纷蜜蜂：陈酿", "陈酿", " | 蜂巢", " | 蜂蜜", " | 蜜脾", " | 刷怪蛋");

        final String code, modName, modsSearch;
        final String[] suffixes;

        BrandLocale(String code, String modName, String modsSearch, String... suffixes) {
            this.code = code;
            this.modName = modName;
            this.modsSearch = modsSearch;
            this.suffixes = suffixes;
        }

        String title(int index) { return index == 0 ? modName : modName + suffixes[index - 1]; }
        BrandLocale other() { return this == EN ? ZH : EN; }

        static BrandLocale fromCode(String code) {
            for (BrandLocale locale : values()) if (locale.code.equals(code)) return locale;
            throw new IllegalArgumentException("Unsupported smoke locale: " + code);
        }
    }

    @SubscribeEvent public static void initGui(GuiScreenEvent.InitGuiEvent.Post event) {
        GuiScreen gui = event.getGui();
        if (gui instanceof GuiMainMenu || gui instanceof GuiModList || gui instanceof GuiContainerCreative) {
            buttons = event.getButtonList();
        }
    }

    @SubscribeEvent public static void draw(GuiScreenEvent.DrawScreenEvent.Pre event) {
        if (stopping || sample == null || sample.complete || sample.screen != event.getGui()) return;
        event.setCanceled(true);
        sample.draw(event.getRenderPartialTicks());
    }

    @SubscribeEvent public static void tooltip(RenderTooltipEvent.PostText event) {
        if (sample != null) sample.observeTooltip(event);
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || stopping) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(System.nanoTime() - DEADLINE < 0, "Timed out in " + step + " (locale " + locale + ")");
            switch (step) {
                case START:
                    if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                    report = mc.mcDataDir.toPath().resolve("creative-tabs-result.txt");
                    require((DEFAULT || EXTERNAL || MINIMAL) && !Files.exists(report) && noEula(mc)
                            && !Files.exists(mc.mcDataDir.toPath().resolve("saves").resolve(WORLD)), "Expected a fresh opt-in test run");
                    verifyRuntime(mc);
                    locale = BrandLocale.fromCode(System.getProperty("rb.creativeTabs.locale", "en_us"));
                    verifyLocale(mc, "startup");
                    openMods(mc);
                    step = Step.START_MODS;
                    break;
                case START_MODS:
                    if (!sampleReady(mc)) return;
                    verifyMods();
                    clickButton(mc.currentScreen, 6);
                    require(mc.currentScreen instanceof GuiMainMenu, "Forge Mods Done did not return to the main menu");
                    mc.launchIntegratedServer(WORLD, WORLD,
                            new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT));
                    step = Step.WORLD;
                    break;
                case WORLD:
                    if (mc.world == null || mc.player == null || mc.currentScreen != null) return;
                    require(mc.isSingleplayer() && mc.playerController.isInCreativeMode(), "Not an integrated creative world");
                    collectExpected();
                    mc.displayGuiScreen(new GuiInventory(mc.player));
                    require(mc.currentScreen instanceof GuiContainerCreative && buttons != null, "Inventory did not open the real creative screen");
                    step = Step.START_TABS;
                    break;
                case START_TABS:
                case RELOAD_TABS:
                    require(mc.currentScreen instanceof GuiContainerCreative, "Creative screen closed unexpectedly");
                    GuiContainerCreative gui = (GuiContainerCreative) mc.currentScreen;
                    if (tabIndex < tabs.size()) {
                        CreativeTabs tab = tabs.get(tabIndex);
                        if (sample == null) {
                            select(gui, tab);
                            sample = new GuiTextSample(gui, tabX(gui, tab), tabY(gui, tab));
                        } else if (sampleReady(mc)) {
                            verifyTabBranding(gui, tab);
                            if (step == Step.START_TABS) verifyTab(mc, gui, tab);
                            sample = null;
                            tabIndex++;
                        }
                        return;
                    }
                    if (step == Step.START_TABS) {
                        verifySearch(gui);
                        noteBrandingPass("startup");
                        if (!LIVE_RELOAD) {
                            finish(mc);
                            return;
                        }
                        locale = locale.other();
                        reloadLanguage(mc);
                        verifyLocale(mc, "reload");
                        tabIndex = 0;
                        step = Step.RELOAD_TABS;
                    } else {
                        // Open a fresh stock Mods menu to inspect the reloaded name. Leave the
                        // test world running until shutdown so a disconnect cannot stop its server
                        // before the client's own integrated-server shutdown task is queued.
                        mc.displayGuiScreen(new GuiMainMenu());
                        step = Step.RELOAD_MENU;
                    }
                    break;
                case RELOAD_MENU:
                    openMods(mc);
                    step = Step.RELOAD_MODS;
                    break;
                case RELOAD_MODS:
                    if (!sampleReady(mc)) return;
                    verifyMods();
                    noteBrandingPass("reload");
                    finish(mc);
                    break;
            }
        } catch (Throwable error) {
            stopping = true;
            FMLLog.log.error("[creative tabs smoke] FAIL", error);
            try { if (report != null) note("FAIL: " + error); }
            catch (IOException ignored) { /* Full error already logged. */ }
            mc.shutdown();
        }
    }

    private static boolean sampleReady(Minecraft mc) {
        require(sample != null && mc.currentScreen == sample.screen, "Stock GUI closed before the paint sample");
        if (sample.error != null) throw new AssertionError("Unable to sample " + sample.screen.getClass().getName(), sample.error);
        return sample.complete;
    }

    private static void verifyLocale(Minecraft mc, String phase) throws IOException {
        String active = mc.getLanguageManager().getCurrentLanguage().getLanguageCode();
        require(locale.code.equals(active) && locale.code.equals(mc.gameSettings.language),
                "Expected locale " + locale.code + ", actual " + active + " (options: " + mc.gameSettings.language + ")");
        String translated = I18n.format(MOD_NAME_KEY);
        require(locale.modName.equals(translated), locale.code + " " + MOD_NAME_KEY + ": " + translated);
        note("Locale: " + phase + " " + active + " " + MOD_NAME_KEY + "=" + translated);
    }

    private static void reloadLanguage(Minecraft mc) {
        // Stock Forge GuiLanguage's selection/reload path, without needing a desktop cursor.
        LanguageManager manager = mc.getLanguageManager();
        Language target = manager.getLanguage(locale.code);
        require(target != null, "Missing vanilla language asset/index entry for " + locale.code);
        manager.setCurrentLanguage(target);
        mc.gameSettings.language = target.getLanguageCode();
        FMLClientHandler.instance().refreshResources(VanillaResourceType.LANGUAGES);
        mc.fontRenderer.setUnicodeFlag(manager.isCurrentLocaleUnicode() || mc.gameSettings.forceUnicodeFont);
        mc.fontRenderer.setBidiFlag(manager.isCurrentLanguageBidirectional());
        mc.gameSettings.saveOptions();
    }

    private static void openMods(Minecraft mc) throws Exception {
        require(mc.currentScreen instanceof GuiMainMenu, "Missing stock main menu");
        clickButton(mc.currentScreen, 6);
        require(mc.currentScreen instanceof GuiModList, "Main menu Mods button did not open Forge GuiModList");
        GuiModList screen = (GuiModList) mc.currentScreen;
        GuiTextField search = (GuiTextField) MOD_SEARCH.get(screen);
        // Filter using the real search box to show the target as the first visible slot (no OS mouse/scroll).
        click(screen, search.x + 4, search.y + 4);
        type(screen, locale.modsSearch);
        require(locale.modsSearch.equals(search.getText()), "Forge Mods search did not accept " + locale.modsSearch);
        screen.updateScreen();
        sample = new GuiTextSample(screen, 0, 0);
    }

    private static void verifyMods() throws Exception {
        ModContainer mod = Loader.instance().getIndexedModList().get(RB);
        // The only filtered row is vertically centered by Forge's scroll clamp. Its name is the first paint in the column.
        List<GuiTextSample.DrawnText> rendered = sample.textInColumn(13, 32, sample.screen.height - 84);
        require(mod != null && Collections.singletonList(mod).equals(FILTERED_MODS.get(sample.screen))
                        && locale.modName.equals(mod.getName()) && !rendered.isEmpty() && locale.modName.equals(rendered.get(0).value),
                "Forge Mods " + locale.code + " expected " + locale.modName + "; name="
                        + (mod == null ? "<unregistered>" : mod.getName()) + ", rendered " + rendered);
        note("Forge Mods: " + locale.code + " id=" + RB + " row=" + rendered.get(0).value + "; width="
                + rendered.get(0).fontWidth + "px");
        sample = null;
    }

    private static void verifyTabBranding(GuiContainerCreative gui, CreativeTabs tab) throws IOException {
        String label = tab.getTabLabel();
        String title = locale.title(Arrays.asList(LABELS).indexOf(label));
        require(gui.getSelectedTabIndex() == tab.getTabIndex(), "Wrong clicked tab: " + label);
        // Sample the real foreground at the stock 8,6 anchor, including matrix translations/scales.
        List<GuiTextSample.DrawnText> headings = sample.textNear(gui.getGuiLeft() + 8, gui.getGuiTop() + 6);
        require(headings.size() == 1 && title.equals(headings.get(0).value),
                locale.code + " " + label + " heading: " + headings + "; expected " + title);
        require(sample.tooltips.size() == 1, locale.code + " " + label + " did not draw one hovered tab tooltip");
        RenderTooltipEvent.PostText tooltip = sample.tooltips.get(0);
        // Forge may wrap a tooltip depending on the scaled resolution and mouse position.
        String hover = String.join(locale == BrandLocale.ZH ? "" : " ", tooltip.getLines());
        require(title.equals(hover), locale.code + " " + label + " tooltip: " + tooltip.getLines() + "; expected " + title);
        GuiTextSample.DrawnText heading = headings.get(0);
        int panelWidth = gui.getXSize() - 8;
        float end = heading.x + heading.renderedWidth;
        float overhang = Math.max(0, end - (gui.getGuiLeft() + gui.getXSize()));
        require(end <= gui.width, locale.code + " " + label + " heading clipped by the viewport");
        require(overhang < 0.01F, locale.code + " " + label + " heading overhangs the inventory by " + overhang + "px");
        require(tooltip.getX() >= 0 && tooltip.getY() >= 0 && tooltip.getX() + tooltip.getWidth() <= gui.width
                        && tooltip.getY() + tooltip.getHeight() <= gui.height, locale.code + " " + label + " tooltip clipped by the viewport");
        note(String.format(Locale.ROOT, "Tab branding: %s %s heading=%s; hover=%s; heading_px=%d panel_px=%d "
                        + "rendered_px=%.2f overhang_px=%.2f tooltip_lines=%d", locale.code, label, heading.value, hover,
                heading.fontWidth, panelWidth, heading.renderedWidth, overhang, tooltip.getLines().size()));
    }

    private static void noteBrandingPass(String phase) throws IOException {
        note("BRANDING PASS: " + phase + " locale=" + locale.code + " tabs=" + tabs.size() + " mods=1");
    }

    private static void finish(Minecraft mc) throws IOException {
        require(noEula(mc), "Unexpected EULA file");
        note("PASS: creative-tabs mode=" + MODE);
        stopping = true;
        mc.shutdown();
    }

    private static void verifyRuntime(Minecraft mc) throws IOException {
        String runtime = System.getProperty("rb.creativeTabs.runtime", "mapped");
        boolean srg = "srg".equals(runtime);
        require((srg || "mapped".equals(runtime)) && FMLLaunchHandler.isDeobfuscatedEnvironment() == !srg,
                "Wrong Forge mapping environment for " + runtime);
        Map<String, ModContainer> mods = Loader.instance().getIndexedModList();
        ModContainer ffd = mods.get(FFD);
        String ffdJar = srg ? "farmers-future-delight-9983436.jar" : "farmers-future-delight-9983436-dev.jar";
        require(ffd != null && "1.7.1".equals(ffd.getVersion()) && ffdJar.equals(ffd.getSource().getName()),
                "Missing staged FFD 9983436");
        if (srg) {
            require("1.8".equals(System.getProperty("java.specification.version")) && "14.23.5.2859".equals(ForgeVersion.getVersion()),
                    "The release probe requires Java 8 and Forge 14.23.5.2859");
            Path staged = mc.mcDataDir.toPath().resolve("mods");
            requireStaged(staged, ffd, ffdJar);
            requireStaged(staged, mods.get(RB), "resourcefulbees.jar");
            requireStaged(staged, mods.get(ID), "creative-tabs-probe.jar");
        }
        note("Runtime: " + runtime + "; Java " + System.getProperty("java.version") + "; Forge " + ForgeVersion.getVersion());
        note("FFD 1.7.1 from " + ffd.getSource().getName() + "; mode=" + MODE);
    }

    private static void requireStaged(Path staged, ModContainer mod, String name) throws IOException {
        require(mod != null && Files.isSameFile(mod.getSource().toPath(), staged.resolve(name)), "Expected mods/" + name);
    }

    private static void collectExpected() {
        List<String> main = new ArrayList<>();
        if (DEFAULT) addPaths(main, DEV_FOOD);
        addPaths(main, MAIN.split(" "));
        // If the Locator is separately ported, only its actual registered item can fill this slot.
        if (ForgeRegistries.ITEMS.containsKey(new ResourceLocation(RB, "bee_locator"))) main.add(main.indexOf(RB + ":beepedia"), RB + ":bee_locator");
        hiveBreak = ForgeRegistries.ENCHANTMENTS.getValue(HIVE_BREAK_ID);
        require(hiveBreak != null && HIVE_BREAK_ID.equals(hiveBreak.getRegistryName()), "Hive Break is not registered");
        for (int level = 1; level <= BOOK_LEVELS.length; ++level) main.add(bookId(level));
        List<String> hives = registered(item -> block(item) instanceof BlockResourcefulNest);
        require(hives.size() == 17 * 4, "Missing fixed nest tiers: " + hives);
        addPaths(hives, APIARIES_FLOW);
        List<String> honey = registered(item -> item instanceof ItemCustomHoneyBottle || item instanceof ItemHoneyBucket
                || block(item) instanceof BlockCustomHoney);
        List<String> combs = registered(item -> (item.getRegistryName().getResourceDomain().equals(RB)
                || item.getRegistryName().getResourceDomain().equals("smokepack")) && item.getRegistryName().getResourcePath().matches(".+_honeycomb(_block)?"));
        List<String> bees = registered(item -> item instanceof ItemBeeEgg);
        require(honey.contains(RB + ":honey_bucket") && (MINIMAL ? honey.size() == 1 : honey.size() > 1), "Missing real honey registrations");
        require(combs.contains(RB + ":coal_honeycomb") == !MINIMAL && combs.contains(RB + ":coal_honeycomb_block") == !MINIMAL
                && bees.contains(RB + ":coal_bee_spawn_egg") == !MINIMAL, "Missing bundled registrations or unexpected minimal registrations");
        if (MINIMAL) require(combs.isEmpty() && bees.isEmpty(), "Minimal catalog has unexpected combs or bees");
        for (String bee : DEV_EGGS) require(bees.contains(RB + ":" + bee + "_bee_spawn_egg") == DEFAULT, "Wrong dev bee gate: " + bee);
        for (String suffix : Arrays.asList("_bottle", "_block", "_bucket"))
            require(honey.contains("smokepack:orchard/third_party_honey" + suffix) == EXTERNAL, "External honey " + suffix);
        require(combs.contains("smokepack:orchard/third_party_honeycomb") == EXTERNAL
                && !combs.contains("smokepack:orchard/third_party_honeycomb_block"), "External comb or unwanted optional block");
        require(bees.contains("smokepack:orchard/third_party_bee_spawn_egg") == EXTERNAL, "External egg");
        for (String food : DEV_FOOD) require(ForgeRegistries.ITEMS.containsKey(new ResourceLocation(RB, food)), "Dev food should still be registered: " + food);
        List<List<String>> lists = Arrays.asList(main, hives, honey, combs, bees);
        for (int i = 0; i < LABELS.length; i++) if (!lists.get(i).isEmpty()) expected.put(LABELS[i], lists.get(i));
        for (CreativeTabs tab : CreativeTabs.CREATIVE_TAB_ARRAY) {
            if (tab == null) continue;
            String label = tab.getTabLabel();
            if (label.equals(RB) || label.startsWith(RB + ".")) tabs.add(tab);
        }
        require(tabs.stream().map(CreativeTabs::getTabLabel).collect(Collectors.toList()).equals(new ArrayList<>(expected.keySet())),
                "Wrong tab visibility/name/order: " + tabs.stream().map(CreativeTabs::getTabLabel).collect(Collectors.toList()));
    }

    private static void verifyTab(Minecraft mc, GuiContainerCreative gui, CreativeTabs tab) throws IOException {
        String label = tab.getTabLabel();
        int index = Arrays.asList(LABELS).indexOf(label);
        require(gui.getSelectedTabIndex() == tab.getTabIndex(), "Wrong clicked tab: " + label);
        ItemStack icon = tab.getIconItemStack();
        require(id(icon).equals(ICONS[index]), "Wrong icon for " + label + ": " + icon);
        require(mc.getRenderItem().getItemModelWithOverrides(icon, mc.world, mc.player)
                != mc.getRenderItem().getItemModelMesher().getModelManager().getMissingModel(), "Missing icon model: " + label);
        if (icon.getItem() == Items.SPAWN_EGG) {
            ResourceLocation bee = new ResourceLocation(FFD, "bee");
            require(bee.equals(ItemMonsterPlacer.getNamedIdFrom(icon)) && EntityList.ENTITY_EGGS.containsKey(bee), "Not the registered FFD bee egg");
        }
        List<ItemStack> list = container(gui).itemList;
        List<String> ids = ids(list);
        require(ids.equals(expected.get(label)), label + " expected " + expected.get(label) + ", got " + ids);
        require(new LinkedHashSet<>(ids).size() == ids.size(), "Duplicate entries in " + label);
        for (ItemStack stack : list) {
            int bookLevel = bookLevel(stack);
            if (bookLevel != 0) {
                require(index == 0, "Found A-Pick-O outside Main: " + label);
                verifyBook(stack, bookLevel);
                continue;
            }
            require(stack.getCount() == 1 && ItemStack.areItemStacksEqual(stack, stack.getItem().getDefaultInstance()), "Not a default item stack: " + stack);
            CreativeTabs primary = primaryGroups.computeIfAbsent(id(stack), id -> tab);
            require(stack.getItem().getCreativeTab() == primary, "Wrong primary group for " + id(stack));
        }
        require(ItemStack.areItemStacksEqual(container(gui).getSlot(0).getStack(), list.get(0)), "List did not populate actual slots");
        if (index < 2) require(container(gui).canScroll(), "Expected multiple scroll rows in " + label);
        note(label + " page=" + page + " entries=" + list.size() + " icon=" + id(icon)
                + " first=" + ids.get(0) + " last=" + ids.get(ids.size() - 1));
    }

    private static void verifySearch(GuiContainerCreative gui) throws Exception {
        Set<String> overlap = new LinkedHashSet<>(expected.get(RB));
        overlap.retainAll(expected.get(RB + ".hives"));
        List<String> shared = new ArrayList<>();
        addPaths(shared, APIARIES_FLOW);
        require(overlap.equals(new LinkedHashSet<>(shared)), "Wrong Main/Hives overlap: " + overlap);
        select(gui, CreativeTabs.SEARCH);
        Map<String, Long> unfiltered = ids(container(gui).itemList).stream().collect(Collectors.groupingBy(id -> id, Collectors.counting()));
        for (String id : primaryGroups.keySet()) require(Long.valueOf(1).equals(unfiltered.get(id)), "Search must list " + id + " once");
        require(unfiltered.containsKey("minecraft:stone") && unfiltered.containsKey("minecraft:enchanted_book"),
                "Vanilla search results were lost");
        for (int level = 1; level <= BOOK_LEVELS.length; ++level) {
            require(Long.valueOf(1).equals(unfiltered.get(bookId(level))), "Search must list " + bookId(level) + " once");
        }
        for (String food : DEV_FOOD) require(unfiltered.containsKey(RB + ":" + food) == DEFAULT, "Wrong dev food visibility in search: " + food);
        type(gui, RB + ":");
        List<String> matches = ids(container(gui).itemList);
        for (String id : primaryGroups.keySet()) if (id.startsWith(RB + ":")) require(matches.contains(id), "Search index missing " + id);
        for (String food : DEV_FOOD) require(matches.contains(RB + ":" + food) == DEFAULT, "Wrong dev food in typed search: " + food);
        if (!ForgeRegistries.ITEMS.containsKey(new ResourceLocation(RB, "bee_locator"))) {
            require(!matches.contains(RB + ":bee_locator") && !unfiltered.containsKey(RB + ":bee_locator"), "Unregistered Locator leaked");
        }
        if (EXTERNAL) {
            select(gui, tabs.get(0));
            select(gui, CreativeTabs.SEARCH);
            type(gui, "smokepack:");
            List<String> external = primaryGroups.keySet().stream().filter(id -> id.startsWith("smokepack:")).sorted().collect(Collectors.toList());
            List<String> actual = ids(container(gui).itemList);
            Collections.sort(actual);
            require(external.size() == 5 && actual.equals(external), "External namespace search: " + actual);
        }
        select(gui, tabs.get(0));
        select(gui, CreativeTabs.SEARCH);
        type(gui, locale == BrandLocale.EN ? "a-pick-o" : bookName());
        List<String> books = ids(container(gui).itemList);
        List<String> expectedBooks = expected.get(RB).stream().filter(id -> id.startsWith("minecraft:enchanted_book[")).collect(Collectors.toList());
        require(books.equals(expectedBooks), "A-Pick-O tooltip search: " + books);
        note("Search: unique=" + primaryGroups.size() + " (unfiltered and typed); shared=" + shared.size() + "; dev-food=" + DEFAULT
                + "; stored A-Pick-O I-X once, including tooltip search");
    }

    private static void select(GuiContainerCreative gui, CreativeTabs tab) throws Exception {
        while (tab != CreativeTabs.SEARCH && page != tab.getTabPage()) {
            int arrow = page < tab.getTabPage() ? 102 : 101;
            GuiButton button = buttons.stream().filter(b -> b.id == arrow && b.enabled && b.visible).findFirst()
                    .orElseThrow(() -> new AssertionError("Missing Forge creative page arrow"));
            click(gui, button.x + 10, button.y + 10);
            page += arrow == 102 ? 1 : -1;
        }
        click(gui, tabX(gui, tab), tabY(gui, tab));
        require(gui.getSelectedTabIndex() == tab.getTabIndex(), "Creative tab was not selectable: " + tab.getTabLabel());
    }

    private static int tabX(GuiContainerCreative gui, CreativeTabs tab) {
        int col = tab.getTabColumn();
        int x = tab.isAlignedRight() ? gui.getXSize() - 28 * (6 - col) + 2 : 29 * col;
        return gui.getGuiLeft() + x + 12;
    }

    private static int tabY(GuiContainerCreative gui, CreativeTabs tab) {
        return gui.getGuiTop() + (tab.isTabInFirstRow() ? -32 : gui.getYSize()) + 12;
    }

    private static void clickButton(GuiScreen gui, int id) throws Exception {
        GuiButton button = buttons.stream().filter(b -> b.id == id && b.enabled && b.visible).findFirst()
                .orElseThrow(() -> new AssertionError("Missing button " + id + " in " + gui.getClass().getName()));
        click(gui, button.x + button.width / 2, button.y + button.height / 2);
    }

    private static GuiContainerCreative.ContainerCreative container(GuiContainerCreative gui) {
        return (GuiContainerCreative.ContainerCreative) gui.inventorySlots;
    }

    private static void click(GuiScreen gui, int x, int y) throws Exception {
        CLICK.invoke(gui, x, y, 0);
        RELEASE.invoke(gui, x, y, 0);
    }

    private static void type(GuiScreen gui, String text) throws Exception {
        for (char c : text.toCharArray()) TYPE.invoke(gui, c, 0);
    }

    private static Method input(String srg, Class<?>... params) {
        return ObfuscationReflectionHelper.findMethod(GuiScreen.class, srg, void.class, params);
    }

    private static List<String> registered(Predicate<Item> predicate) {
        return ForgeRegistries.ITEMS.getValuesCollection().stream().filter(predicate)
                .map(item -> item.getRegistryName().toString()).sorted().collect(Collectors.toList());
    }

    private static Block block(Item item) { return item instanceof ItemBlock ? ((ItemBlock) item).getBlock() : null; }

    private static void addPaths(List<String> list, String... paths) {
        for (String path : paths) list.add(RB + ":" + path);
    }

    private static List<String> ids(List<ItemStack> stacks) {
        return stacks.stream().map(CreativeTabsProbe::id).collect(Collectors.toList());
    }

    private static String id(ItemStack stack) {
        int level = bookLevel(stack);
        if (level != 0) return bookId(level);
        return stack.isEmpty() ? "<empty>" : String.valueOf(stack.getItem().getRegistryName());
    }

    private static int bookLevel(ItemStack stack) {
        return stack.getItem() == Items.ENCHANTED_BOOK ? EnchantmentHelper.getEnchantments(stack).getOrDefault(hiveBreak, 0) : 0;
    }

    private static String bookId(int level) {
        return "minecraft:enchanted_book[hive_break=" + level + "]";
    }

    private static void verifyBook(ItemStack stack, int level) {
        require(level >= 1 && level <= BOOK_LEVELS.length && stack.getCount() == 1 && stack.hasTagCompound(),
                "Malformed A-Pick-O book: " + stack);
        NBTTagList stored = stack.getTagCompound().getTagList("StoredEnchantments", Constants.NBT.TAG_COMPOUND);
        require(stored.tagCount() == 1 && stack.getEnchantmentTagList().hasNoTags(),
                "Expected a single stored, not applied, enchantment: " + stack.getTagCompound());
        String numeral = locale == BrandLocale.EN ? BOOK_LEVELS[level - 1] : I18n.format("enchantment.level." + level);
        require((bookName() + " " + numeral).equals(hiveBreak.getTranslatedName(level)),
                "Incorrect " + locale.code + " enchantment display name: " + hiveBreak.getTranslatedName(level));
    }

    private static String bookName() {
        if (locale == BrandLocale.EN) return "A-Pick-O";
        String key = hiveBreak.getName();
        String localized = I18n.format(key);
        require(!localized.isEmpty() && !key.equals(localized), "Missing localized enchantment " + key);
        return localized;
    }

    private static boolean noEula(Minecraft mc) { return !Files.exists(mc.mcDataDir.toPath().resolve("eula.txt")); }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void note(String line) throws IOException {
        Files.write(report, Collections.singleton(line), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        FMLLog.log.info("[creative tabs smoke] {}", line);
    }
}
