package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.beepedia.BeeDiscovery;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
import com.teamresourceful.resourcefulbees.client.BeepediaCatalog.Category;
import com.teamresourceful.resourcefulbees.client.BeepediaCatalog.Entry;
import com.teamresourceful.resourcefulbees.client.BeepediaCatalog.Section;
import com.teamresourceful.resourcefulbees.client.jei.JEICompat;
import com.teamresourceful.resourcefulbees.data.BeeTraitData;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.BeeTraits;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.Loader;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import static com.teamresourceful.resourcefulbees.client.BeepediaCatalog.translate;
import static com.teamresourceful.resourcefulbees.client.BeepediaSidebarLayout.CONTROL_GAP;
import static com.teamresourceful.resourcefulbees.client.BeepediaSidebarLayout.ROW_HEIGHT;

/** The 26.3 catalog and discovery rules, rendered with its original sprites on the 1.12 GUI API. */
public final class GuiBeepedia extends GuiScreen implements BeepediaNavigator {
    private static final int MAX_WIDTH = 520, MAX_HEIGHT = 300, MARGIN = 4, INSET = 10;
    private static final int CONTROL_HEIGHT = 20, CONTROL_STRIDE = CONTROL_HEIGHT + CONTROL_GAP;
    private static final int SORT_MENU_INSET = 2;
    private static final int SORT_MENU_HEIGHT = 3 * CONTROL_HEIGHT + 3;
    private static final int BEE_PREVIEW_SIZE = 40, BEE_GAP = 5, TAB_GAP = 2;
    private static final int BEE_DETAIL_TOP = BEE_PREVIEW_SIZE + CONTROL_HEIGHT + 2 * BEE_GAP;
    private static final int TRAIT_CARD_WIDTH = 70, TRAIT_HEIGHT = 28, TRAIT_COLUMN_GAP = 6, TRAIT_ROW_GAP = 4, TRAIT_TITLE_HEIGHT = 9, TRAIT_GAP = 5;
    private static final int FIRST_TRAIT_CARD = -4, HOME_LOGO_FOCUS = -3, SEARCH = -2, NO_FOCUS = -1, SORT = 1;
    // Virtual keyboard target for the header entity; there is no GuiButton or pointer action.
    private static final int BEE_PREVIEW_FOCUS = 2;
    private static final int BEE_JEI = 3;
    private static final int FIRST_CATEGORY = 10, FIRST_SORT = 20, FIRST_SECTION = 30, FIRST_ROW = 100;
    private static final int WHITE = 0xffffff, DARK_GRAY = 0x555555;
    private static final ResourceLocation BACKGROUND = sprite("background"), LOGO = sprite("logo"), DROPDOWN = sprite("dropdown");
    private static final ItemStack JEI_BOOK = new ItemStack(Items.KNOWLEDGE_BOOK);
    private static final ResourceLocation NORMAL = sprite("button/normal"), HOVER = sprite("button/hovered"), SELECTED = sprite("button/selected");

    private static final ResourceLocation SOLID = sprite("button/solid/normal"), SOLID_HOVER = sprite("button/solid/selected");
    // 26.3 Identifier compares the path first; 1.12 ResourceLocation compares the domain first.
    private static final Comparator<Entry> BY_ID = Comparator.comparing((Entry entry) -> entry.id.getResourcePath())
            .thenComparing(entry -> entry.id.getResourceDomain());

    private enum Sort {
        NAME("alphabetical", "Alphabetical"), ID("identifier", "Identifier"), TIME("discovery_time", "Discovery Time");
        private final String key, fallback;
        Sort(String key, String fallback) { this.key = "sort." + key; this.fallback = fallback; }
        String label() { return translate(key, fallback); }
    }

    private final boolean creative;
    @Nullable private final Consumer<ResourceLocation> beeUsage;
    private final List<Entry> results = new ArrayList<>();
    private final Map<ResourceLocation, EntityLivingBase> rowPreviews = new HashMap<>();
    private List<Entry> traitEntries = Collections.emptyList();
    private BeeDiscovery discovery = new BeeDiscovery();
    private Category category = Category.BEES;
    private Section section = Section.OVERVIEW;
    private Sort sort = Sort.NAME;
    @Nullable private Entry page;
    @Nullable private ResourceLocation selectedTrait;
    @Nullable private BeeTraitData traitSnapshot;
    @Nullable private EntityLivingBase preview;
    @Nullable private BeeOverview beeOverview;
    @Nullable private BeeBreeding beeBreeding;
    @Nullable private HoneyOverview honeyOverview;
    @Nullable private TraitOverview traitOverview;
    @Nullable private BeeProduction beeProduction;
    private GuiTextField search;
    private BeepediaSidebarLayout resultList;
    private BeepediaScrollViewport detailViewport;
    @Nullable private BeepediaScrollViewport scrollDrag;
    private int x, y, panelWidth, panelHeight, sidebar, contentX, contentWidth;
    private int sidebarFocus = NO_FOCUS, rememberedResultFocus = NO_FOCUS, menuFocus = NO_FOCUS, scrollbarMouseY;
    private int rememberedDetailFocus = NO_FOCUS;
    private boolean sortOpen, rebuildWidgets, rebuildList, detailDrawn, keyboardInput;

    public GuiBeepedia(boolean creative) {
        this(creative, Loader.isModLoaded("jei") ? JEICompat::showBeeUsage : null);
    }

    GuiBeepedia(boolean creative, @Nullable Consumer<ResourceLocation> beeUsage) {
        this.creative = creative;
        this.beeUsage = beeUsage;
    }
    @Override public boolean doesGuiPauseGame() { return false; }

    @Override public void initGui() {
        panelWidth = Math.min(MAX_WIDTH, width - 2 * MARGIN);
        panelHeight = Math.min(MAX_HEIGHT, height - 2 * MARGIN);
        x = (width - panelWidth) / 2;
        y = (height - panelHeight) / 2;
        sidebar = Math.min(140, (panelWidth - INSET * 2) * 3 / 10);
        contentX = x + INSET + sidebar + 8;
        contentWidth = x + panelWidth - INSET - contentX;
        int sidebarX = x + INSET, top = y + INSET;
        int listTop = top + 3 * CONTROL_STRIDE;
        resultList = new BeepediaSidebarLayout(sidebarX, listTop, sidebar, beeDetailBottom() - listTop);
        detailViewport = new BeepediaScrollViewport(contentX, top, contentWidth, beeDetailBottom() - top);
        detailDrawn = false;
        sortOpen = false;
        scrollDrag = null;
        rowPreviews.clear();
        sidebarFocus = NO_FOCUS;
        String query = search == null ? "" : search.getText();
        search = new GuiTextField(SEARCH, fontRenderer, sidebarX + 3, searchTop() + 6, sidebar - 6, CONTROL_HEIGHT - 6);
        search.setEnableBackgroundDrawing(false);
        search.setMaxStringLength(32767);
        search.setTextColor(0xaaaaaa);
        search.setText(query);
        refreshContent();
        buildDetail();
        buildResults();
        Keyboard.enableRepeatEvents(true);
    }

    @Override public void onGuiClosed() {
        rowPreviews.clear();
        scrollDrag = null;
        Keyboard.enableRepeatEvents(false);
    }

    @Override public void updateScreen() {
        search.updateCursorCounter();
        refreshView();
        if (beeBreeding != null) beeBreeding.tick();
        if (beeProduction != null) beeProduction.tick();
    }

    private boolean refreshContent() {
        BeeTraitData traits = BeeTraitRuntime.current(true);
        BeeDiscovery current = mc.player == null ? new BeeDiscovery() : BeepediaDiscovery.get(mc.player);
        boolean traitsChanged = traits != traitSnapshot, discoveryChanged = !discovery.entries().equals(current.entries());
        if (!traitsChanged && !discoveryChanged) return false;
        traitSnapshot = traits;
        discovery = current;
        if (traitsChanged && selectedTrait != null) page = BeepediaCatalog.trait(selectedTrait);
        if (discoveryChanged) {
            if (!creative) rowPreviews.keySet().removeIf(id -> !discovery.when(id).isPresent());
            if (page != null && !visible(page)) preview = null;
            else if (preview == null) createPreview();
        }
        rebuildList = true;
        return true;
    }

    private boolean refreshView() {
        BeeTraitData previousTraits = traitSnapshot;
        boolean wasShowingBee = showingBee();
        long previousTime = wasShowingBee && section == Section.OVERVIEW ? discovered(page) : 0L;
        boolean changed = refreshContent();
        // Refresh discovery rows immediately, but don't replace unrelated details or end their active drag.
        // Only a lock/unlock, the visible discovery date, or a changed trait definition affects the body.
        boolean showingBee = showingBee();
        if (changed && (wasShowingBee != showingBee
                || showingBee && section == Section.OVERVIEW && previousTime != discovered(page)
                || previousTraits != traitSnapshot && (selectedTrait != null || showingBeeTraits()))) {
            buildDetail();
        }
        if (rebuildList) buildResults();
        else if (rebuildWidgets) buildButtons();
        return changed;
    }

    private void buildResults() {
        rebuildList = false;
        // A rebuilt list must not retain a pointer to a hidden or replaced result.
        rememberedResultFocus = NO_FOCUS;
        results.clear();
        String needle = search.getText().trim().toLowerCase(Locale.ROOT);
        for (Entry entry : BeepediaCatalog.entries(category)) {
            if (needle.isEmpty() || visible(entry) && (entry.id.toString().contains(needle)
                    || entry.name.toLowerCase(Locale.ROOT).contains(needle))) results.add(entry);
        }
        Comparator<Entry> selected = sort == Sort.NAME ? Comparator.comparing(e -> e.name.toLowerCase(Locale.ROOT))
                : sort == Sort.TIME && category == Category.BEES ? Comparator.comparingLong((Entry e) -> discovered(e)).reversed()
                : BY_ID;
        results.sort((a, b) -> {
            boolean first = visible(a), second = visible(b);
            if (first != second) return first ? -1 : 1;
            return first ? selected.compare(a, b) : 0;
        });
        resultList.setEntries(results.size());
        if (sidebarFocus >= FIRST_ROW) sidebarFocus = NO_FOCUS;
        buildButtons();
    }

    private long discovered(Entry entry) { return discovery.when(entry.id).orElse(0L); }
    private boolean visible(Entry entry) { return entry.category != Category.BEES || creative || discovery.when(entry.id).isPresent(); }
    private boolean isBeePage() { return page != null && page.bee != null; }
    private boolean showingBee() { return isBeePage() && visible(page); }
    private boolean showingBeeTraits() { return showingBee() && section == Section.TRAITS; }

    private int categoryButtonWidth() {
        int count = Category.values().length;
        return (sidebar - (count - 1) * TAB_GAP) / count;
    }

    private int searchTop() { return y + INSET + CONTROL_STRIDE; }
    private int sortTop() { return y + INSET + 2 * CONTROL_STRIDE; }
    private int sortMenuTop() { return sortTop() + CONTROL_HEIGHT; }
    private int traitRowsTop() { return beeHeaderY() + BEE_DETAIL_TOP + TRAIT_TITLE_HEIGHT + TRAIT_GAP; }
    private int traitRowTop(int row) { return traitRowsTop() + row * (TRAIT_HEIGHT + TRAIT_ROW_GAP); }
    private int traitColumns() { return Math.max(1, Math.min(2, (contentWidth + TRAIT_COLUMN_GAP) / (TRAIT_CARD_WIDTH + TRAIT_COLUMN_GAP))); }

    private int traitPageHeight() {
        if (traitEntries.isEmpty()) return BEE_DETAIL_TOP + TRAIT_TITLE_HEIGHT * 2 + TRAIT_GAP;
        int columns = traitColumns(), rows = (traitEntries.size() + columns - 1) / columns;
        return BEE_DETAIL_TOP + TRAIT_TITLE_HEIGHT + TRAIT_GAP + rows * TRAIT_HEIGHT + (rows - 1) * TRAIT_ROW_GAP;
    }

    private void buildButtons() {
        rebuildWidgets = false;
        buttonList.clear();
        int left = x + INSET, top = y + INSET;
        int categoryWidth = categoryButtonWidth();
        for (Category option : Category.values()) {
            int i = option.ordinal();
            addButton(new SidebarButton(FIRST_CATEGORY + i, left + i * (categoryWidth + TAB_GAP), top,
                    categoryWidth, CONTROL_HEIGHT, option.label()));
        }
        addButton(new SortButton(SORT, left, sortTop(), sidebar, sort));
        if (showingBee()) {
            if (hasBeeJei()) addButton(new BeeJeiButton());
            int tabs = Section.values().length;
            int tabWidth = (contentWidth - 10 - TAB_GAP * (tabs - 1)) / tabs;
            int tabTop = beeHeaderY() + BEE_PREVIEW_SIZE + BEE_GAP;
            int tabX = contentX;
            for (Section option : Section.values()) {
                // Clipping belongs to drawing and pointer hit testing, not to keyboard focus.
                if (tabWidth > 4) {
                    addButton(new BeeTab(FIRST_SECTION + option.ordinal(), tabX, tabTop, tabWidth, option));
                }
                tabX += tabWidth + TAB_GAP;
            }
        }
        for (int i = resultList.firstRow(); i < resultList.endRow(); ++i) {
            addButton(new ResultRow(i, results.get(i)));
        }
        if (sortOpen) {
            for (Sort option : Sort.values()) {
                addButton(new SortButton(FIRST_SORT + option.ordinal(), left + SORT_MENU_INSET,
                        sortMenuTop() + SORT_MENU_INSET + CONTROL_HEIGHT * option.ordinal(), sidebar - 2 * SORT_MENU_INSET, option));
            }
        }
        if (showingBeeTraits()) addTraitRows();
    }

    private void addTraitRows() {
        int columns = traitColumns();
        for (int i = 0; i < traitEntries.size(); ++i) {
            int top = traitRowTop(i / columns);
            if (top + TRAIT_HEIGHT <= detailViewport.top) continue;
            if (top >= detailViewport.bottom()) break;
            // Olympus fills the interactive width of each leaf after the nominal 70px grid is arranged.
            int left = contentX + i % columns * (TRAIT_CARD_WIDTH + TRAIT_COLUMN_GAP);
            addButton(new BeeTraitRow(FIRST_TRAIT_CARD - i, left, top, detailViewport.viewWidth(), traitEntries.get(i)));
        }
    }

    @Override protected void actionPerformed(GuiButton button) {
        int id = button.id;
        if (id == SORT) {
            sortOpen = true;
            menuFocus = NO_FOCUS;
        } else if (id == BEE_JEI) {
            if (hasBeeJei()) beeUsage.accept(page.id);
            return;
        } else if (id >= FIRST_CATEGORY && id < FIRST_CATEGORY + Category.values().length) {
            Category next = Category.values()[id - FIRST_CATEGORY];
            if (category != next) {
                category = next;
                rebuildList = true;
            }
        } else if (id >= FIRST_SORT && id < FIRST_SORT + Sort.values().length) {
            chooseSort(id - FIRST_SORT);
            closeSort(false);
        } else if (id >= FIRST_SECTION && id < FIRST_SECTION + Section.values().length) {
            Section next = Section.values()[id - FIRST_SECTION];
            // Re-activating the current tab leaves its widgets and input cycles in place.
            if (next == section) return;
            section = next;
            buildDetail();
        } else if (button instanceof ResultRow && button.enabled) {
            Entry entry = ((ResultRow) button).entry;
            if (visible(entry)) {
                resultList.reveal(id - FIRST_ROW);
                if (entry.category == Category.TRAITS) openTrait(entry.id);
                else select(entry, null);
            }
        }
        rebuildWidgets = true;
    }

    @Override public void openTrait(ResourceLocation id) {
        select(BeepediaCatalog.trait(id), id);
    }

    private void select(@Nullable Entry entry, @Nullable ResourceLocation traitId) {
        page = entry;
        selectedTrait = traitId;
        section = Section.OVERVIEW;
        createPreview();
        buildDetail();
        rebuildWidgets = true;
    }

    private void buildDetail() {
        // Preview, card indices and remembered detail focus belong to this detail, not its replacement.
        rememberedDetailFocus = NO_FOCUS;
        if (sidebarFocus <= FIRST_TRAIT_CARD || sidebarFocus == BEE_PREVIEW_FOCUS || sidebarFocus == BEE_JEI) focusSidebar(NO_FOCUS);
        traitEntries = Collections.emptyList();
        beeOverview = null;
        beeBreeding = null;
        honeyOverview = null;
        traitOverview = null;
        beeProduction = null;
        if (scrollDrag == detailViewport) scrollDrag = null;
        // Updating the shared viewport once per selection retains the offset, clamped to the new page.
        int height = 0;
        if (page != null && visible(page)) {
            if (page.honey != null) {
                honeyOverview = new HoneyOverview(fontRenderer, page, detailDrawn);
                height = honeyOverview.height();
            } else if (page.category == Category.TRAITS) {
                BeeTraits.TraitDetail detail = page.traitDetail();
                if (detail != null) {
                    traitOverview = new TraitOverview(fontRenderer, contentWidth, page, detail);
                    height = traitOverview.height();
                }
            } else if (page.bee != null) {
                switch (section) {
                    case TRAITS:
                        traitEntries = BeepediaCatalog.beeTraits(page.bee);
                        height = traitPageHeight();
                        break;
                    case PRODUCTION:
                        beeProduction = new BeeProduction(page.bee);
                        height = BEE_DETAIL_TOP + beeProduction.bodyHeight();
                        break;
                    case BREEDING:
                        beeBreeding = new BeeBreeding(mc, page.bee);
                        height = BEE_DETAIL_TOP + beeBreeding.bodyHeight();
                        break;
                    case OVERVIEW:
                        beeOverview = new BeeOverview(fontRenderer, contentWidth, page.bee, discovered(page));
                        height = BEE_DETAIL_TOP + beeOverview.height();
                        break;
                }
            }
        }
        detailViewport.setContentHeight(height);
    }

    private void createPreview() { preview = showingBee() ? newPreview(page.id) : null; }

    @Nullable private EntityLivingBase newPreview(ResourceLocation id) {
        if (mc.world == null) return null;
        Entity entity = EntityList.createEntityByIDFromName(id, mc.world);
        if (!(entity instanceof EntityLivingBase)) return null;
        EntityLivingBase view = (EntityLivingBase) entity;
        GuiEntityPreview.prepare(view);
        return view;
    }

    private void chooseSort(int option) {
        sort = Sort.values()[option];
        rebuildList = true;
    }

    private void closeSort(boolean keyboard) {
        sortOpen = false;
        // Olympus closes its overlay by reinitializing the underlying screen. Keep the
        // selected page, section, search and sort, but reset both viewport positions.
        resultList.reset();
        detailViewport.reset();
        detailDrawn = false;
        buildDetail();
        search.setCursorPositionEnd();
        focusSidebar(keyboard ? FIRST_CATEGORY : NO_FOCUS);
        rebuildList = true;
    }

    private void focusSidebar(int id) {
        sidebarFocus = id;
        if (id >= FIRST_ROW) rememberedResultFocus = id;
        if (isBeeDetailFocus(id)) rememberedDetailFocus = NO_FOCUS;
        search.setFocused(id == SEARCH);
    }

    private void focusSidebarFromClick(int id) {
        // A pointer change leaves the old child in the detail container. Key navigation out of it does not.
        if (showingBee() && isBeeDetailFocus(sidebarFocus)) rememberedDetailFocus = sidebarFocus;
        focusSidebar(id);
    }

    private static boolean isSectionTab(int id) {
        return id >= FIRST_SECTION && id < FIRST_SECTION + Section.values().length;
    }

    private static boolean isBeeDetailFocus(int id) {
        return id == BEE_PREVIEW_FOCUS || id == BEE_JEI || id <= FIRST_TRAIT_CARD || isSectionTab(id);
    }

    private boolean hasBeePreviewFocusTarget() {
        return showingBee() && detailViewport.height > 0 && beePageWidth() > 0;
    }

    private void focusWithKey(int id) {
        focusSidebar(id);
        if (id >= FIRST_ROW && resultList.reveal(id - FIRST_ROW)) buildButtons();
    }

    private boolean isFocusableResult(int id) {
        int index = id - FIRST_ROW;
        return index >= 0 && index < results.size() && visible(results.get(index));
    }

    private void restoreResultFocus() {
        if (isFocusableResult(rememberedResultFocus)) focusWithKey(rememberedResultFocus);
    }

    private List<Integer> keyboardRows() {
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < results.size(); i++) if (visible(results.get(i))) ids.add(FIRST_ROW + i);
        return ids;
    }

    private int keyboardFocus() { return search.isFocused() ? SEARCH : sidebarFocus; }

    private void tabSidebar() {
        List<Integer> focusable = new ArrayList<>();
        for (Category option : Category.values()) focusable.add(FIRST_CATEGORY + option.ordinal());
        focusable.add(SEARCH);
        focusable.add(SORT);
        focusable.addAll(keyboardRows());
        if (hasBeePreviewFocusTarget()) focusable.add(BEE_PREVIEW_FOCUS);
        if (hasBeeJei()) focusable.add(BEE_JEI);
        for (GuiButton widget : buttonList) if (widget instanceof BeeTab) focusable.add(widget.id);
        if (showingBeeTraits()) {
            // The grid follows the tabs in row order, including cards outside the pointer clip.
            for (int i = 0; i < traitEntries.size(); ++i) focusable.add(FIRST_TRAIT_CARD - i);
        }
        if (page == null && selectedTrait == null) focusable.add(HOME_LOGO_FOCUS);
        int current = keyboardFocus(), index = focusable.indexOf(current), count = focusable.size();
        int next = focusable.get(isShiftKeyDown() ? (index <= 0 ? count - 1 : index - 1) : (index + 1) % count);
        GuiButton tab = current <= FIRST_TRAIT_CARD || current == BEE_PREVIEW_FOCUS || current == BEE_JEI ? beeTab(next) : null;
        if (next == BEE_PREVIEW_FOCUS) focusBeePreview();
        else if (next == BEE_JEI) focusBeeJei();
        else if (next <= FIRST_TRAIT_CARD) focusTraitCard(FIRST_TRAIT_CARD - next);
        else if (tab != null) focusDetail(tab.id, tab.y, tab.height);
        else focusWithKey(next);
    }

    @Nullable private GuiButton beeTab(int id) {
        for (GuiButton widget : buttonList) {
            if (widget instanceof BeeTab && widget.id == id && widget.enabled && widget.visible) return widget;
        }
        return null;
    }

    private void focusBeePreview() {
        focusDetail(BEE_PREVIEW_FOCUS, beeHeaderY(), BEE_PREVIEW_SIZE);
    }

    private void focusBeeJei() {
        focusDetail(BEE_JEI, beeJeiY(), CONTROL_HEIGHT);
    }

    private void focusLeftOfPreview(int lastCategory) {
        int categories = Category.values().length;
        int categorySpan = categories * categoryButtonWidth() + (categories - 1) * TAB_GAP;
        // Both controls can overlap the header. Search wins only if its right edge is nearer;
        // with equal edges the category strip is first, or nearest when the header is clipped.
        boolean overlapsSearch = searchTop() < beeHeaderY() + BEE_PREVIEW_SIZE;
        focusWithKey(overlapsSearch && categorySpan < sidebar ? SEARCH : lastCategory);
    }

    private void focusTraitCard(int index) {
        focusDetail(FIRST_TRAIT_CARD - index, traitRowTop(index / traitColumns()), TRAIT_HEIGHT);
    }

    private void focusDetail(int id, int top, int height) {
        focusSidebar(id);
        // Reveal only the focus target. Left/Right inside the tab strip does not scroll.
        if (!detailViewport.hasScrollbar()) return;
        int above = top - detailViewport.top, below = top + height - detailViewport.bottom();
        int delta = above < 0 && below <= 0 ? above : below > 0 && above >= 0 ? below : 0;
        if (detailViewport.setOffset(detailViewport.offset() + delta)) buildButtons();
    }

    private boolean focusTraitVertically(int current, boolean up) {
        if (!showingBeeTraits() || traitEntries.isEmpty()) return false;
        int columns = traitColumns();
        if (current <= FIRST_TRAIT_CARD) {
            int next = FIRST_TRAIT_CARD - current + (up ? -columns : columns);
            if (next < 0) {
                // The reference enters the first tab, not the selected Traits tab, from the top card row.
                GuiButton overview = beeTab(FIRST_SECTION);
                if (overview != null) focusDetail(overview.id, overview.y, overview.height);
            } else if (next < traitEntries.size()) {
                focusTraitCard(next);
            }
            return true;
        }
        if (!up && isSectionTab(current)) {
            // The first row may be outside the mouse/render clip and not yet in buttonList.
            focusTraitCard(0);
            return true;
        }
        return false;
    }

    private static int rightFocusDistance(int fromTop, int fromHeight, int top, int height) {
        if (fromTop < top + height && top < fromTop + fromHeight) return 0;
        return Math.abs((2 * top + height - 1) / 2 - (2 * fromTop + fromHeight - 1) / 2);
    }

    private void focusBeeDetailToRight(int fromTop, int fromHeight) {
        if (!hasBeePreviewFocusTarget()) return;
        boolean traits = showingBeeTraits();
        int remembered = rememberedDetailFocus;
        if (remembered == BEE_PREVIEW_FOCUS) {
            focusBeePreview();
            return;
        }
        if (remembered == BEE_JEI && hasBeeJei()) {
            focusBeeJei();
            return;
        }
        if (remembered <= FIRST_TRAIT_CARD) {
            int index = FIRST_TRAIT_CARD - remembered;
            if (index < traitEntries.size()) {
                focusTraitCard(index);
                return;
            }
        } else if (isSectionTab(remembered)) {
            GuiButton tab = beeTab(remembered);
            if (tab != null) {
                if (traits) focusDetail(tab.id, tab.y, tab.height);
                return;
            }
        }
        // These rows all start on the same left edge. 26.3 prefers vertical overlap (topmost on a tie),
        // then the nearest center. Later tabs and right-column cards can't beat their leftmost peer.
        int nearest = rightFocusDistance(fromTop, fromHeight, beeHeaderY(), BEE_PREVIEW_SIZE);
        int target = BEE_PREVIEW_FOCUS;
        GuiButton overview = beeTab(FIRST_SECTION);
        if (overview != null) {
            int distance = rightFocusDistance(fromTop, fromHeight, overview.y, overview.height);
            if (distance < nearest) {
                nearest = distance;
                target = overview.id;
            }
        }
        int columns = traitColumns();
        for (int i = 0; i < traitEntries.size(); i += columns) {
            int distance = rightFocusDistance(fromTop, fromHeight, traitRowTop(i / columns), TRAIT_HEIGHT);
            if (distance < nearest) {
                nearest = distance;
                target = FIRST_TRAIT_CARD - i;
            }
        }
        if (target == BEE_PREVIEW_FOCUS) focusBeePreview();
        // Outside Traits this only ports the preview, not general cross-pane navigation.
        else if (traits && target <= FIRST_TRAIT_CARD) focusTraitCard(FIRST_TRAIT_CARD - target);
        else if (traits && overview != null) focusDetail(overview.id, overview.y, overview.height);
    }

    private boolean arrowFocus(int key) {
        boolean left = key == Keyboard.KEY_LEFT, right = key == Keyboard.KEY_RIGHT;
        boolean up = key == Keyboard.KEY_UP, down = key == Keyboard.KEY_DOWN;
        if (!(left || right || up || down)) return false;
        int current = keyboardFocus(), lastCategory = FIRST_CATEGORY + Category.values().length - 1;
        if ((up || down) && focusTraitVertically(current, up)) return true;
        boolean sectionTab = isSectionTab(current);
        if (current == BEE_PREVIEW_FOCUS) {
            if (down) {
                GuiButton overview = beeTab(FIRST_SECTION);
                if (overview != null) focusDetail(overview.id, overview.y, overview.height);
            } else if (left) focusLeftOfPreview(lastCategory);
            else if (right && hasBeeJei()) focusBeeJei();
            return true;
        }
        if (current == BEE_JEI && left) {
            focusBeePreview();
            return true;
        }
        if (up && sectionTab && hasBeePreviewFocusTarget() && beeTab(current) != null) {
            focusBeePreview();
            return true;
        }
        if (showingBeeTraits() && ((down && sectionTab && traitEntries.isEmpty()) || (left && current <= FIRST_TRAIT_CARD))) {
            // The 26.3 results container remembers its child when focus leaves the sidebar.
            restoreResultFocus();
            return true;
        }
        if (current == NO_FOCUS) focusWithKey(FIRST_CATEGORY);
        else if (current >= FIRST_CATEGORY && current <= lastCategory) {
            if (left && current > FIRST_CATEGORY) focusWithKey(current - 1);
            if (right && current < lastCategory) focusWithKey(current + 1);
            else if (right) focusBeeDetailToRight(y + INSET, CONTROL_HEIGHT);
            if (down) focusWithKey(SEARCH);
        } else if (current == SEARCH) {
            if (up) focusWithKey(FIRST_CATEGORY + 1);
            if (down) focusWithKey(SORT);
        } else if (current == SORT) {
            if (right) focusBeeDetailToRight(sortTop(), CONTROL_HEIGHT);
            if (up) focusWithKey(SEARCH);
            if (down) {
                List<Integer> rows = keyboardRows();
                if (!rows.isEmpty()) focusWithKey(rows.get(0));
            }
        } else if ((left || right) && sectionTab) {
            int next = current + (left ? -1 : 1);
            // Move focus within the tab strip without revealing it or selecting a section.
            if (beeTab(next) != null) focusWithKey(next);
        } else if (right && isFocusableResult(current)) {
            focusBeeDetailToRight(resultList.rowTop(current - FIRST_ROW), ROW_HEIGHT);
        } else if (current >= FIRST_ROW && (up || down)) {
            List<Integer> rows = keyboardRows();
            int index = rows.indexOf(current);
            if (up && index <= 0) focusWithKey(SORT);
            else if (up || index + 1 < rows.size()) focusWithKey(rows.get(index + (up ? -1 : 1)));
        }
        return true;
    }

    private void activate(GuiButton widget) {
        widget.playPressSound(mc.getSoundHandler());
        actionPerformed(widget);
    }

    @Override protected void keyTyped(char typedChar, int keyCode) throws IOException {
        keyboardInput = true;
        refreshView();
        boolean confirm = keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER || keyCode == Keyboard.KEY_SPACE;
        if (sortOpen) {
            int count = Sort.values().length;
            if (keyCode == Keyboard.KEY_ESCAPE) closeSort(true);
            else if (keyCode == Keyboard.KEY_TAB) {
                menuFocus = isShiftKeyDown() ? (menuFocus <= 0 ? count - 1 : menuFocus - 1) : (menuFocus + 1) % count;
            } else if (keyCode == Keyboard.KEY_DOWN) menuFocus = Math.min(menuFocus + 1, count - 1);
            else if (keyCode == Keyboard.KEY_UP) menuFocus = menuFocus < 0 ? count - 1 : Math.max(0, menuFocus - 1);
            else if (confirm && menuFocus >= 0) {
                // Keyboard activation changes the sort but does not dismiss the context menu.
                for (GuiButton widget : buttonList) if (widget.id == FIRST_SORT + menuFocus) widget.playPressSound(mc.getSoundHandler());
                chooseSort(menuFocus);
            }
            return;
        }
        if (keyCode == Keyboard.KEY_TAB) {
            tabSidebar();
            return;
        }
        String previous = search.getText();
        if (search.textboxKeyTyped(typedChar, keyCode)) {
            if (!previous.equals(search.getText())) buildResults();
            return;
        }
        if (arrowFocus(keyCode)) return;
        // The preview has no confirmation action; trait cards only open through their pointer handler.
        if (confirm && !search.isFocused() && sidebarFocus >= 0 && sidebarFocus != BEE_PREVIEW_FOCUS) {
            if (sidebarFocus >= FIRST_ROW && resultList.reveal(sidebarFocus - FIRST_ROW)) buildButtons();
            for (GuiButton widget : buttonList) {
                if (widget.id == sidebarFocus && widget.enabled) {
                    activate(widget);
                    if (widget.id == SORT) menuFocus = 0;
                    return;
                }
            }
        }
        super.keyTyped(typedChar, keyCode);
    }

    @Override protected void mouseClicked(int mouseX, int mouseY, int button) throws IOException {
        keyboardInput = false;
        if (refreshView()) return; // Do not retarget this click to a row replaced by a new client snapshot.
        if (sortOpen) {
            // Olympus options use one callback for every mouse button. Outside clicks still only dismiss.
            for (GuiButton widget : buttonList) {
                if (widget instanceof SortButton && ((SortButton) widget).isOption() && widget.mousePressed(mc, mouseX, mouseY)) {
                    activate(widget);
                    return;
                }
            }
            closeSort(false);
            return;
        }
        if (overSearch(mouseX, mouseY)) {
            if (button == 0) {
                focusSidebarFromClick(SEARCH);
                int textX = Math.max(search.x, Math.min(mouseX, search.x + search.getWidth() - 1));
                search.mouseClicked(textX, search.y, button);
            }
            return;
        }
        if (button == 0) {
            if (showingViewportDetail() && detailViewport.overScrollbar(mouseX, mouseY)) {
                scrollDrag = detailViewport;
                scrollbarMouseY = mouseY;
                return;
            }
            if (resultList.overScrollbar(mouseX, mouseY)) {
                scrollDrag = resultList;
                scrollbarMouseY = mouseY;
                return;
            }
            if (beeBreeding != null && beeBreeding.revealTextAt(detailViewport, beeHeaderY() + BEE_DETAIL_TOP, mouseX, mouseY)) {
                focusSidebar(NO_FOCUS);
                buildButtons();
                return;
            }
        }
        // Cards don't test the mouse button; the first card receives a click in overlapping bounds.
        if (showingBeeTraits()) for (GuiButton widget : buttonList) {
            if (widget instanceof BeeTraitRow && widget.mousePressed(mc, mouseX, mouseY)) {
                focusSidebar(NO_FOCUS);
                ((BeeTraitRow) widget).open(this);
                return;
            }
        }
        if (button == 0) {
            for (GuiButton widget : buttonList) if (widget.mousePressed(mc, mouseX, mouseY)) {
                if (widget instanceof SidebarButton) focusSidebarFromClick(widget.id);
                else focusSidebar(widget.id >= 0 ? widget.id : NO_FOCUS);
                break;
            }
        } else {
            // Olympus registers a fallback callback (not a left-button callback) for each result and the header.
            for (GuiButton widget : buttonList) {
                boolean sortOpener = widget.id == SORT;
                boolean defaultCallback = sortOpener || widget instanceof ResultRow || widget instanceof BeeJeiButton;
                if (!defaultCallback || !widget.mousePressed(mc, mouseX, mouseY)) continue;
                if (sortOpener) focusSidebarFromClick(SORT);
                else focusSidebar(widget.id);
                activate(widget);
                return;
            }
        }
        super.mouseClicked(mouseX, mouseY, button);
    }

    @Override protected void mouseClickMove(int mouseX, int mouseY, int button, long time) {
        if (button == 0 && scrollDrag != null) {
            if (scrollDrag.drag(mouseY - scrollbarMouseY)) buildButtons();
            scrollbarMouseY = mouseY;
        } else super.mouseClickMove(mouseX, mouseY, button, time);
    }

    @Override protected void mouseReleased(int mouseX, int mouseY, int button) {
        if (button == 0) scrollDrag = null;
        super.mouseReleased(mouseX, mouseY, button);
    }

    @Override public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (wheel == 0) return;
        int mouseX = Mouse.getEventX() * width / mc.displayWidth;
        int mouseY = height - Mouse.getEventY() * height / mc.displayHeight - 1;
        scrollAt(mouseX, mouseY, wheel / 120D); // LWJGL 2 reports units of 120 per detent.
    }

    private void scrollAt(int mouseX, int mouseY, int delta) { scrollAt(mouseX, mouseY, (double) delta); }

    private void scrollAt(int mouseX, int mouseY, double detents) {
        if (sortOpen) return;
        if (resultList.contains(mouseX, mouseY)) {
            if (resultList.wheel(detents)) buildButtons();
            return;
        }
        if (showingViewportDetail() && detailViewport.contains(mouseX, mouseY)
                && detailViewport.wheel(detents) && showingBee()) buildButtons();
    }

    private boolean showingViewportDetail() {
        return beeProduction != null || beeBreeding != null || beeOverview != null
                || honeyOverview != null || traitOverview != null || showingBeeTraits();
    }

    private int beePageTop() { return y + INSET; }
    private int beeHeaderY() { return beePageTop() - (showingViewportDetail() ? detailViewport.offset() : 0); }
    private int beePageWidth() { return showingViewportDetail() ? detailViewport.viewWidth() : contentWidth; }
    private int beeDetailBottom() { return y + panelHeight - INSET - CONTROL_HEIGHT; }

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        refreshView();
        drawDefaultBackground();
        nineSlice(mc, BACKGROUND, x, y, panelWidth, panelHeight, 96, 32);
        int pointerX = mouseX, pointerY = mouseY;
        if (sortOpen) mouseX = mouseY = -1; // Only the overlay receives hover while it is open.
        drawSearch();
        ItemStack detailTooltip = ItemStack.EMPTY;
        ItemStack honeyTooltip = null;
        String overviewTooltip = null;
        BeeBreeding.Tooltip breedingTooltip = null;
        if (traitOverview != null) {
            detailTooltip = drawTrait(traitOverview, mouseX, mouseY);
        } else if (honeyOverview != null) {
            honeyTooltip = drawHoney(honeyOverview, mouseX, mouseY);
        } else if (showingBee()) {
            overviewTooltip = drawBeePage(mouseX, mouseY);
            if (beeProduction != null) {
                detailTooltip = drawProduction(beeProduction, mouseX, mouseY);
            } else if (beeBreeding != null) {
                breedingTooltip = drawBreeding(beeBreeding, mouseX, mouseY);
            }
        } else drawPage();
        drawButtons(mouseX, mouseY, partialTicks);
        if (sortOpen) {
            image(mc, DROPDOWN, resultList.left, sortMenuTop(), sidebar, SORT_MENU_HEIGHT);
            for (GuiButton widget : buttonList) {
                if (widget instanceof SortButton && ((SortButton) widget).isOption()) widget.drawButton(mc, pointerX, pointerY, partialTicks);
            }
        }
        for (GuiButton button : buttonList) {
            if (button instanceof BeeTraitRow) {
                BeeTraitRow row = (BeeTraitRow) button;
                if (row.overIcon(mouseX, mouseY)) renderToolTip(row.trait.icon, mouseX, mouseY);
            }
        }
        if (!detailTooltip.isEmpty()) renderToolTip(detailTooltip, mouseX, mouseY);
        if (honeyTooltip != null) {
            if (honeyTooltip.isEmpty()) drawHoveringText(I18n.format("tile.air.name"), mouseX, mouseY);
            else renderToolTip(honeyTooltip, mouseX, mouseY);
        }
        if (overviewTooltip != null) drawHoveringText(overviewTooltip, mouseX, mouseY);
        if (overBeeJei(mouseX, mouseY)) drawHoveringText(jeiLabel(), mouseX, mouseY);
        else if (!sortOpen && keyboardInput && sidebarFocus == BEE_JEI && hasBeeJei()
                && beeJeiY() < beeDetailBottom() && beeJeiY() + CONTROL_HEIGHT > beePageTop()) {
            drawHoveringText(jeiLabel(), Math.max(contentX, beeJeiX()), Math.min(beeJeiY() + CONTROL_HEIGHT, beeDetailBottom()));
        }
        if (breedingTooltip != null) {
            if (breedingTooltip.name != null) drawHoveringText(breedingTooltip.name, mouseX, mouseY);
            else renderToolTip(breedingTooltip.stack, mouseX, mouseY);
        }
        detailDrawn = true;
    }

    private boolean overSearch(int mouseX, int mouseY) {
        return mouseX >= resultList.left && mouseX < resultList.left + sidebar
                && mouseY >= searchTop() && mouseY < searchTop() + CONTROL_HEIGHT;
    }

    private void drawSearch() {
        int left = resultList.left, right = left + sidebar, top = searchTop(), bottom = top + CONTROL_HEIGHT;
        drawRect(left, top, right, bottom, 0xff1e1e1f);
        drawRect(left + 1, top + 1, right - 1, bottom - 1, 0xff313233);
        drawRect(left + 1, top + 1, right - 1, top + 3, 0xff242425);
        search.drawTextBox();
    }

    private void drawButtons(int mouseX, int mouseY, float partialTicks) {
        for (GuiButton widget : buttonList) {
            if (!(widget instanceof ResultRow) && !(widget instanceof SortButton && ((SortButton) widget).isOption())) {
                widget.drawButton(mc, mouseX, mouseY, partialTicks);
            }
        }
        if (resultList.height > 0) {
            beginClip(resultList.left, resultList.top, resultList.rowWidth(), resultList.height);
            try {
                for (GuiButton widget : buttonList) if (widget instanceof ResultRow) widget.drawButton(mc, mouseX, mouseY, partialTicks);
            } finally { GL11.glPopAttrib(); }
        }
        if (resultList.hasScrollbar()) drawScrollbar(resultList);
        if (showingViewportDetail() && detailViewport.hasScrollbar()) drawScrollbar(detailViewport);
    }

    private void drawScrollbar(BeepediaScrollViewport viewport) {
        int left = viewport.trackLeft(), top = viewport.trackTop(), bottom = top + viewport.trackHeight();
        int thumb = viewport.thumbTop(), thumbBottom = Math.min(bottom, thumb + viewport.thumbHeight());
        drawRect(left + 2, top, left + 4, bottom, 0xff58585a);
        if (thumbBottom <= thumb) return;
        drawRect(left, thumb, left + BeepediaScrollViewport.SCROLL_WIDTH, thumbBottom, 0xff000000);
        if (thumbBottom - thumb < 6) return;
        drawRect(left + 1, thumb + 1, left + 5, thumbBottom - 1, 0xfff5f6f7);
        drawRect(left + 2, thumb + 2, left + 4, thumbBottom - 4, 0xffe6e8eb);
        drawRect(left + 4, thumb + 2, left + 5, thumbBottom - 3, 0xfff0f1f3);
        drawRect(left + 4, thumb + 1, left + 5, thumb + 2, 0xfff9fafa);
        drawRect(left + 1, thumbBottom - 4, left + 2, thumbBottom - 3, 0xfff9fafa);
        drawRect(left + 2, thumbBottom - 4, left + 5, thumbBottom - 3, 0xfff0f1f3);
        drawRect(left + 1, thumbBottom - 3, left + 5, thumbBottom - 1, 0xff58585a);
    }

    private void drawPage() {
        int top = y + INSET;
        if (page == null) {
            if (selectedTrait != null) {
                drawString(fontRenderer, translate("entry.missing_title", "Entry Not Found"), contentX, top, WHITE);
                fontRenderer.drawSplitString(translate("entry.missing_message", "The Beepedia entry \"%s\" is no longer available.", selectedTrait),
                        contentX, top + 15, contentWidth, DARK_GRAY);
                return;
            }
            int brandingX = contentX + 4; // The count row's right padding widens Olympus's home frame by 8.
            int center = brandingX + contentWidth / 2;
            int brandingTop = top + (beeDetailBottom() - top - 40) / 2;
            if (beeDetailBottom() > top && contentWidth > 0) {
                beginBeeClip(top, beeDetailBottom());
                try {
                    drawSidebarText(ClientBranding.displayName(), brandingX, brandingTop, contentWidth, 9, .5F, DARK_GRAY);
                    image(mc, LOGO, center - 52, brandingTop + 12, 104, 16);
                    drawSidebarText(I18n.format("item.resourcefulbees.beepedia.name") + " v3.0",
                            brandingX, brandingTop + 31, contentWidth, 9, .5F, DARK_GRAY);
                } finally { GL11.glPopAttrib(); }
            }
            int total = BeeContent.definitions().size();
            int found = creative ? total : (int) BeeContent.definitions().stream().filter(bee -> discovery.when(bee.id()).isPresent()).count();
            drawSidebarText(translate("home.discovery_count", "Bees Found: %s / %s", found, total) + "  ", contentX, beeDetailBottom() - 9,
                    contentWidth, 9, 1F, DARK_GRAY);
            return;
        }
        if (!visible(page)) {
            String hidden = fontRenderer.trimStringToWidth(translate("entry.bee_hidden", "This bee has not been discovered"), contentWidth);
            fontRenderer.drawString(hidden, contentX + (contentWidth - fontRenderer.getStringWidth(hidden)) / 2, top, DARK_GRAY);
        }
    }

    private ItemStack drawTrait(TraitOverview trait, int mouseX, int mouseY) {
        int width = detailViewport.viewWidth(), height = detailViewport.height;
        if (width <= 0 || height <= 0) return ItemStack.EMPTY;
        beginClip(detailViewport.left, detailViewport.top, width, height);
        try {
            return trait.draw(mc, detailViewport, mouseX, mouseY);
        } finally {
            GL11.glPopAttrib();
        }
    }

    @Nullable private ItemStack drawHoney(HoneyOverview honey, int mouseX, int mouseY) {
        int top = detailViewport.top, width = detailViewport.viewWidth(), height = detailViewport.height;
        if (width <= 0 || height <= 0) return null;
        beginClip(detailViewport.left, top, width, height);
        try {
            return honey.draw(mc, detailViewport, mouseX, mouseY);
        } finally {
            GL11.glPopAttrib();
        }
    }

    private ItemStack drawProduction(BeeProduction production, int mouseX, int mouseY) {
        int top = detailViewport.top, bottom = detailViewport.bottom(), width = beePageWidth();
        if (width <= 0 || bottom <= top) return ItemStack.EMPTY;
        int y = beeHeaderY() + BEE_DETAIL_TOP;
        beginBeeClip(top, bottom);
        try {
            if (production.isEmpty()) {
                drawSidebarText(translate("bee_subtab.production.empty", "No production data."), contentX, y, width, 9, .5F, DARK_GRAY);
                return ItemStack.EMPTY;
            }
            return production.draw(mc, detailViewport, y, mouseX, mouseY);
        } finally {
            GL11.glPopAttrib();
        }
    }

    @Nullable private BeeBreeding.Tooltip drawBreeding(BeeBreeding breeding, int mouseX, int mouseY) {
        int top = detailViewport.top, bottom = detailViewport.bottom();
        if (detailViewport.viewWidth() <= 0 || bottom <= top) return null;
        beginBeeClip(top, bottom);
        try {
            return breeding.draw(mc, detailViewport, beeHeaderY() + BEE_DETAIL_TOP, mouseX, mouseY);
        } finally {
            GL11.glPopAttrib();
        }
    }

    @Nullable private String drawBeePage(int mouseX, int mouseY) {
        int top = beePageTop(), bottom = beeDetailBottom(), header = beeHeaderY();
        if (bottom <= top || beePageWidth() <= 0) return null;
        beginBeeClip(top, bottom);
        try {
            if (header + BEE_PREVIEW_SIZE > top) {
                if (preview != null) GuiEntityPreview.drawBeepediaBee(mc, contentX, header, BEE_PREVIEW_SIZE, preview);
                int textX = BEE_PREVIEW_SIZE + 6;
                boolean jei = hasBeeJei();
                int textWidth = Math.max(0, beePageWidth() - textX - (jei ? CONTROL_HEIGHT + 2 : 0));
                int textY = header + (BEE_PREVIEW_SIZE - (fontRenderer.FONT_HEIGHT * 2 + 1)) / 2 + 1;
                fontRenderer.drawStringWithShadow(fontRenderer.trimStringToWidth(BeepediaCatalog.beeHeading(page.id), textWidth),
                        contentX + textX, textY, WHITE);
                fontRenderer.drawString(fontRenderer.trimStringToWidth(page.id.toString(), textWidth),
                        contentX + textX, textY + fontRenderer.FONT_HEIGHT + 1, DARK_GRAY);
                if (jei) item(mc, JEI_BOOK, beeJeiX(), beeJeiY());
            }
            if (beeOverview != null) return beeOverview.draw(contentX, header + BEE_DETAIL_TOP, beePageWidth(), top, bottom, mouseX, mouseY);
            if (showingBeeTraits()) {
                fontRenderer.drawStringWithShadow(Section.TRAITS.label(), contentX, header + BEE_DETAIL_TOP, 0xffff00);
                if (traitEntries.isEmpty()) {
                    drawSidebarText(translate("bee_subtab.traits.empty", "This bee has no traits."), contentX, traitRowsTop(),
                            beePageWidth(), TRAIT_TITLE_HEIGHT, .5F, DARK_GRAY);
                }
            }
            return null;
        } finally {
            GL11.glPopAttrib();
        }
    }

    private boolean hasBeeJei() { return beeUsage != null && hasBeePreviewFocusTarget(); }
    private int beeJeiX() { return contentX + beePageWidth() - CONTROL_HEIGHT; }
    private int beeJeiY() { return beeHeaderY() + (BEE_PREVIEW_SIZE - CONTROL_HEIGHT) / 2; }
    private static String jeiLabel() { return I18n.format("gui.resourcefulbees.beepedia.open_jei"); }

    private boolean overBeeJei(int mx, int my) {
        if (!hasBeeJei() || my < beePageTop() || my >= beeDetailBottom()) return false;
        int top = beeJeiY();
        return mx >= Math.max(contentX, beeJeiX()) && mx < contentX + beePageWidth() && my >= top && my < top + CONTROL_HEIGHT;
    }

    private void beginBeeClip(int top, int bottom) { beginClip(contentX, top, beePageWidth(), bottom - top); }

    private void beginClip(int left, int top, int w, int h) {
        GL11.glPushAttrib(GL11.GL_SCISSOR_BIT);
        GuiEntityPreview.clip(mc, left, top, w, h);
    }

    private void drawSidebarText(String text, int left, int top, int w, int h, float align, int color) {
        if (w <= 0 || h <= 0) return;
        int pixels = fontRenderer.getStringWidth(text), textY = top + h / 2 - fontRenderer.FONT_HEIGHT / 2;
        if (pixels <= w) {
            fontRenderer.drawString(text, left + Math.round(w * align) - Math.round(pixels * align), textY, color);
        } else {
            // Olympus scrolls long labels through their own clip instead of dropping the suffix.
            int overflow = pixels - w;
            double period = Math.max(3D, overflow * .5D);
            double phase = Math.PI * 2D * (Minecraft.getSystemTime() / 1000D) / period;
            int shift = (int) ((Math.sin(Math.PI / 2D * Math.cos(phase)) * .5D + .5D) * overflow);
            beginClip(left, top, w, h);
            try { fontRenderer.drawString(text, left - shift, textY, color); }
            finally { GL11.glPopAttrib(); }
        }
    }

    private static ResourceLocation sprite(String path) { return PortContent.id("textures/gui/sprites/beepedia/" + path + ".png"); }

    private static void image(Minecraft mc, ResourceLocation resource, int x, int y, int width, int height) {
        bind(mc, resource);
        drawScaledCustomSizeModalRect(x, y, 0, 0, width, height, width, height, width, height);
    }

    private static void bind(Minecraft mc, ResourceLocation resource) {
        GlStateManager.color(1, 1, 1, 1);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        mc.getTextureManager().bindTexture(resource);
    }

    private static void nineSlice(Minecraft mc, ResourceLocation resource, int x, int y, int w, int h, int size, int border) {
        bind(mc, resource);
        int bx = Math.min(border, w / 2), by = Math.min(border, h / 2);
        int[] xs = {0, bx, w - bx, w}, ys = {0, by, h - by, h};
        int[] coords = {0, border, size - border, size};
        for (int a = 0; a < 3; ++a) for (int b = 0; b < 3; ++b) {
            drawScaledCustomSizeModalRect(x + xs[a], y + ys[b], coords[a], coords[b], coords[a + 1] - coords[a],
                    coords[b + 1] - coords[b], xs[a + 1] - xs[a], ys[b + 1] - ys[b], size, size);
        }
    }

    private static void item(Minecraft mc, ItemStack stack, int x, int y) {
        RenderHelper.enableGUIStandardItemLighting();
        mc.getRenderItem().renderItemAndEffectIntoGUI(stack, x, y);
        RenderHelper.disableStandardItemLighting();
    }

    private final class BeeTraitRow extends GuiButton {
        private static final int ICON_X = 4, ICON_Y = 6, ICON_SIZE = 16;
        final Entry trait;

        BeeTraitRow(int id, int x, int y, int width, Entry trait) {
            super(id, x, y, width, TRAIT_HEIGHT, trait.name);
            this.trait = trait;
        }

        void open(BeepediaNavigator navigator) { navigator.openTrait(trait.id); }

        boolean overIcon(int mx, int my) {
            return visible && detailViewport.containsContent(mx, my) && !trait.icon.isEmpty()
                    && mx >= x + ICON_X && mx < x + ICON_X + ICON_SIZE && my >= y + ICON_Y && my < y + ICON_Y + ICON_SIZE;
        }

        @Override public boolean mousePressed(Minecraft mc, int mx, int my) {
            return detailViewport.containsContent(mx, my) && super.mousePressed(mc, mx, my);
        }

        @Override public void drawButton(Minecraft mc, int mouseX, int mouseY, float partialTicks) {
            if (!visible || !showingBeeTraits()) return;
            beginBeeClip(detailViewport.top, detailViewport.bottom());
            try {
                if (!sortOpen && sidebarFocus == id) drawRect(x, y + 2, x + 2, y + height - 2, 0xffaaaaaa);
                item(mc, trait.icon, x + ICON_X, y + ICON_Y);
                drawString(mc.fontRenderer, displayString, x + 24, y + 4, WHITE);
                drawString(mc.fontRenderer, trait.id.getResourcePath(), x + 24, y + 15, 0x777777);
            } finally {
                GL11.glPopAttrib();
            }
        }
    }

    private final class BeeJeiButton extends GuiButton {
        BeeJeiButton() { super(BEE_JEI, beeJeiX(), beeJeiY(), CONTROL_HEIGHT, CONTROL_HEIGHT, ""); }

        @Override public boolean mousePressed(Minecraft mc, int mouseX, int mouseY) {
            return overBeeJei(mouseX, mouseY) && super.mousePressed(mc, mouseX, mouseY);
        }

        // Rendered with the rest of the clipped bee header; Olympus shows no button background.
        @Override public void drawButton(Minecraft mc, int mouseX, int mouseY, float partialTicks) { }
    }

    private final class BeeTab extends SpriteButton {
        BeeTab(int id, int x, int y, int width, Section option) {
            super(id, x, y, width, CONTROL_HEIGHT, option.label(), option == section);
        }

        @Override ResourceLocation hoverSprite() { return NORMAL; }
        @Override boolean highlighted() { return hovered || (!sortOpen && sidebarFocus == id); }

        @Override void drawLabel(Minecraft mc, int color) {
            int textWidth = mc.fontRenderer.getStringWidth(displayString);
            float scale = Math.min(1F, (width - 4F) / Math.max(1, textWidth));
            if (scale == 1F) {
                drawCenteredString(mc.fontRenderer, displayString, x + width / 2, y + (height - 8) / 2, color);
                return;
            }
            // Retain the full label on a narrow screen instead of losing the end of "Production".
            GlStateManager.pushMatrix();
            try {
                GlStateManager.translate(x + width / 2F, y + height / 2F, 0F);
                GlStateManager.scale(scale, scale, 1F);
                drawCenteredString(mc.fontRenderer, displayString, 0, -4, color);
            } finally { GlStateManager.popMatrix(); }
        }

        @Override public boolean mousePressed(Minecraft mc, int mouseX, int mouseY) {
            return mouseY >= beePageTop() && mouseY < beeDetailBottom() && super.mousePressed(mc, mouseX, mouseY);
        }

        @Override public void drawButton(Minecraft mc, int mouseX, int mouseY, float partialTicks) {
            int top = beePageTop(), bottom = beeDetailBottom();
            if (bottom <= top || y >= bottom || y + height <= top) return;
            if (y >= top && y + height <= bottom) super.drawButton(mc, mouseX, mouseY, partialTicks);
            else {
                beginBeeClip(top, bottom);
                try { super.drawButton(mc, mouseX, mouseY >= top && mouseY < bottom ? mouseY : -1, partialTicks); }
                finally { GL11.glPopAttrib(); }
            }
        }
    }

    private class SidebarButton extends SpriteButton {
        SidebarButton(int id, int x, int y, int w, int h, String label) { super(id, x, y, w, h, label, false); }

        @Override boolean highlighted() { return hovered || (!sortOpen && sidebarFocus == id); }
        @Override ResourceLocation hoverSprite() { return SELECTED; }
        @Override void drawLabel(Minecraft mc, int color) {
            drawSidebarText(displayString, x, y, width, height, .5F, color);
        }
    }

    private final class ResultRow extends SidebarButton {
        private final Entry entry;

        ResultRow(int index, Entry entry) {
            super(FIRST_ROW + index, resultList.left, resultList.rowTop(index), resultList.rowWidth(), ROW_HEIGHT,
                    GuiBeepedia.this.visible(entry) ? entry.name : translate("entry.undiscovered", "Undiscovered"));
            this.entry = entry;
            enabled = GuiBeepedia.this.visible(entry);
        }

        @Override public boolean mousePressed(Minecraft mc, int mouseX, int mouseY) {
            return resultList.contains(mouseX, mouseY) && super.mousePressed(mc, mouseX, mouseY);
        }

        @Override public void drawButton(Minecraft mc, int mouseX, int mouseY, float partialTicks) {
            if (!enabled) {
                drawSidebarText(displayString, x, y, width, height, .5F, DARK_GRAY);
                return;
            }
            super.drawButton(mc, mouseX, mouseY, partialTicks);
        }

        @Override void drawLabel(Minecraft mc, int color) {
            if (entry.bee != null) {
                EntityLivingBase view = rowPreviews.computeIfAbsent(entry.id, GuiBeepedia.this::newPreview);
                if (view != null) GuiEntityPreview.drawBeepediaBee(mc, x, y, 20, view);
            } else if (!entry.icon.isEmpty()) item(mc, entry.icon, x, y);
            drawSidebarText(displayString, x + 20, y, width - 25, height, .5F, color);
        }
    }

    private final class SortButton extends SidebarButton {
        SortButton(int id, int x, int y, int width, Sort mode) {
            super(id, x, y, width, CONTROL_HEIGHT, mode.label());
        }

        boolean isOption() { return id != SORT; }
        @Override boolean highlighted() {
            return hovered || (isOption() ? id == FIRST_SORT + menuFocus : sidebarFocus == id);
        }
        @Override ResourceLocation hoverSprite() { return isOption() ? SOLID_HOVER : SELECTED; }
        @Override ResourceLocation idleSprite() { return isOption() ? SOLID : NORMAL; }

        @Override void drawLabel(Minecraft mc, int color) {
            if (isOption()) {
                drawSidebarText(displayString, x + 4, y, width - 8, height, 0F, color);
                return;
            }
            drawSidebarText(displayString, x + 6, y, width - 24, height, 0F, color);
            if (width < 18) return;
            int arrow = x + width - 17, arrowY = y + (sortOpen ? 9 : 7);
            for (int i = 0; i < 4; ++i) {
                int py = arrowY + (sortOpen ? 3 - i : i);
                drawRect(arrow + 3 - i, py, arrow + 4 - i, py + 1, 0xff555555);
                drawRect(arrow + 4 + i, py, arrow + 5 + i, py + 1, 0xff555555);
            }
        }
    }

    private static class SpriteButton extends GuiButton {
        final boolean selected;
        SpriteButton(int id, int x, int y, int w, int h, String label, boolean selected) {
            super(id, x, y, w, h, label);
            this.selected = selected;
        }
        boolean highlighted() { return hovered; }
        ResourceLocation idleSprite() { return NORMAL; }
        ResourceLocation hoverSprite() { return HOVER; }
        void drawLabel(Minecraft mc, int color) {
            drawCenteredString(mc.fontRenderer, mc.fontRenderer.trimStringToWidth(displayString, width - 8),
                    x + width / 2, y + (height - 8) / 2, color);
        }
        @Override public void drawButton(Minecraft mc, int mouseX, int mouseY, float partialTicks) {
            if (!visible || width <= 0) return;
            hovered = mousePressed(mc, mouseX, mouseY);
            nineSlice(mc, selected ? SELECTED : highlighted() ? hoverSprite() : idleSprite(), x, y, width, height, 20, 4);
            drawLabel(mc, WHITE);
        }
    }
}
