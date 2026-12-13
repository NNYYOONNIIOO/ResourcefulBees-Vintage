package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.beepedia.BeepediaContent;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
import com.teamresourceful.resourcefulbees.client.ClientBranding;
import com.teamresourceful.resourcefulbees.client.GuiBeepedia;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Actual book item, synchronized discoveries, keyboard/mouse paths and framebuffer evidence on Forge. */
final class BeepediaSidebarChecks {
    private static final ResourceLocation ABBEE = PortContent.id("abbee_bee"), COAL = PortContent.id("coal_bee");
    private static final int BEES = 10, HONEY = 11, TRAITS = 12, SORT = 1, FIRST_OPTION = 20, FIRST_ROW = 100;
    private static final Field BUTTONS = ReflectionHelper.findField(GuiScreen.class, "buttonList", "field_146292_n");
    private static final Field SEARCH = ReflectionHelper.findField(GuiBeepedia.class, "search");
    private static final Field PREVIEWS = ReflectionHelper.findField(GuiBeepedia.class, "rowPreviews");
    private static final Method CLICK = ReflectionHelper.findMethod(GuiScreen.class, "mouseClicked", "func_73864_a", int.class, int.class, int.class);
    private static final Method DRAG = ReflectionHelper.findMethod(GuiScreen.class, "mouseClickMove", "func_146273_a", int.class, int.class, int.class, long.class);
    private static final Method RELEASE = ReflectionHelper.findMethod(GuiScreen.class, "mouseReleased", "func_146286_b", int.class, int.class, int.class);
    private static final Method TYPE = ReflectionHelper.findMethod(GuiScreen.class, "keyTyped", "func_73869_a", char.class, int.class);
    private static final Method SCROLL = ReflectionHelper.findMethod(GuiBeepedia.class, "scrollAt", "scrollAt", int.class, int.class, int.class);

    private final boolean beeRowInput;
    private volatile int phase, seen;
    private int wait;

    BeepediaSidebarChecks() { this(false); }
    BeepediaSidebarChecks(boolean beeRowInput) { this.beeRowInput = beeRowInput; }

    boolean verify(WorldServer world, EntityPlayerMP player) {
        if (phase != 0 && phase != seen) {
            require(++wait < 300, "client timed out at phase " + phase);
            return false;
        }
        switch (phase) {
            case 0:
                require(BeepediaDiscovery.get(player).entries().isEmpty(), "sidebar requires an empty discovery fixture");
                give(player, BeepediaContent.SURVIVAL);
                if (beeRowInput) snapshot(player, true);
                break;
            case 1:
                if (beeRowInput) BeeRowInput.discoverAll(player);
                else snapshot(player, true);
                break;
            case 2:
                if (beeRowInput) return true;
                snapshot(player, false);
                break;
            case 3: give(player, BeepediaContent.CREATIVE); break;
            case 4:
                require(BeepediaDiscovery.get(player).entries().isEmpty(), "creative view unlocked survival species");
                FMLLog.log.info("[coal smoke] Verified Beepedia Sidebar: home, overlay, pixel wheel/drag/clipping, search/sort, synced privacy, preview and selection");
                return true;
            default: throw new AssertionError(phase);
        }
        wait = 0;
        ++phase;
        return false;
    }

    void observe(Minecraft client) {
        int current = phase;
        if (current == 0 || current == seen || client.player == null) return;
        if (beeRowInput) {
            if (BeeRowInput.observe(client, current)) seen = current;
            return;
        }
        switch (current) {
            case 1:
                if (!open(client, BeepediaContent.SURVIVAL)) return;
                checkEmpty(client, client.currentScreen);
                break;
            case 2:
                if (!BeepediaDiscovery.get(client.player).when(COAL).isPresent()) return;
                client.currentScreen.updateScreen();
                checkDiscovered(client, client.currentScreen);
                break;
            case 3:
                if (BeepediaDiscovery.get(client.player).when(COAL).isPresent()) return;
                GuiScreen screen = client.currentScreen;
                clickAt(screen, 38, 132); // Stale row coordinates cannot expose a revoked discovery.
                require(rows(screen).isEmpty() && !has(screen, 30) && previews(screen).isEmpty(), "revoked search/preview/detail leaked");
                frame(client, screen, "revoked", -1, -1);
                client.displayGuiScreen(null);
                break;
            case 4:
                if (!open(client, BeepediaContent.CREATIVE)) return;
                checkCreative(client, client.currentScreen);
                type(client.currentScreen, Keyboard.KEY_ESCAPE, '\u001b');
                require(client.currentScreen == null, "Escape did not close the book outside the sort popup");
                break;
            default: throw new AssertionError(current);
        }
        seen = current;
    }

    /** One ordinary book across two real owner snapshots, without the legacy sidebar matrix. */
    private static final class BeeRowInput {
        private static final String MARK = "[beepedia bee-row input] ";
        private static final Field PAGE = ReflectionHelper.findField(GuiBeepedia.class, "page");
        private static final Field RESULTS = ReflectionHelper.findField(GuiBeepedia.class, "results");
        private static final Field LIST = ReflectionHelper.findField(GuiBeepedia.class, "resultList");
        private static final Field FOCUS = ReflectionHelper.findField(GuiBeepedia.class, "sidebarFocus");
        private static final Field POPUP = ReflectionHelper.findField(GuiBeepedia.class, "sortOpen");
        private static final Field MOUSE_EVENTS = ReflectionHelper.findField(Mouse.class, "readBuffer");

        static void discoverAll(EntityPlayerMP player) {
            NBTTagCompound book = BeepediaDiscovery.get(player).write();
            BeeContent.definitions().forEach(bee -> {
                String id = bee.id().toString();
                if (!book.hasKey(id)) book.setLong(id, 1796078096L);
            });
            NBTTagCompound saved = player.getEntityData().getCompoundTag(EntityPlayerMP.PERSISTED_NBT_TAG);
            saved.setTag("resourcefulbees:bee_discovery", book.copy());
            player.getEntityData().setTag(EntityPlayerMP.PERSISTED_NBT_TAG, saved);
            PortNetwork.syncDiscoveries(player, book);
        }

        static boolean observe(Minecraft client, int phase) {
            Map<ResourceLocation, Long> found = BeepediaDiscovery.get(client.player).entries();
            if (phase == 1) {
                if (found.size() != 2 || !found.containsKey(ABBEE) || !found.containsKey(COAL)
                        || !open(client, BeepediaContent.SURVIVAL)) return false;
                GuiScreen screen = client.currentScreen;
                require(client.isIntegratedServerRunning() && client.getConnection() != null
                        && screen.width == 512 && screen.height == 384
                        && client.displayWidth == 1024 && client.displayHeight == 768, "expected integrated stock 1024x768 GUI scale 2");
                fullAndAnonymous(client, screen, found);
                return true;
            }
            require(phase == 2 && client.currentScreen instanceof GuiBeepedia, "lost the ordinary Beepedia screen");
            if (found.size() != BeeContent.definitions().size()) return false;
            GuiScreen screen = client.currentScreen;
            screen.updateScreen();
            clippingAndPopup(client, screen, found);
            ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
            require(ffd != null, "official FFD did not load");
            FMLLog.log.info(MARK + "PASS: language={}, Forge={}, FFD={}, Java={}; 4 cases; LWJGL queue",
                    client.getLanguageManager().getCurrentLanguage().getLanguageCode(), ForgeVersion.getVersion(),
                    ffd.getVersion(), System.getProperty("java.version"));
            client.displayGuiScreen(null);
            return true;
        }

        private static void fullAndAnonymous(Minecraft client, GuiScreen screen, Map<ResourceLocation, Long> found) {
            GuiButton first = button(screen, FIRST_ROW), second = button(screen, FIRST_ROW + 1), hidden = button(screen, FIRST_ROW + 2);
            ResourceLocation a = rowId(screen, first), b = rowId(screen, second), unseen = rowId(screen, hidden);
            require(first.enabled && second.enabled && !a.equals(b) && found.containsKey(a) && found.containsKey(b)
                    && second.y + second.height <= edge(screen), "need two discovered, fully visible rows");
            require(hidden.visible && !hidden.enabled && !found.containsKey(unseen) && !name(unseen).equals(hidden.displayString)
                    && hidden.y + hidden.height <= edge(screen),
                    "need a fully visible anonymous row");
            click(client, screen, first, 0);
            require(a.equals(selected(screen)), "left-click control did not open " + a);
            click(client, screen, second, 1);
            require(b.equals(selected(screen)) && (int) read(FOCUS, screen) == second.id,
                    "full right-click: expected " + b + ", selected " + selected(screen));
            frame(client, screen, "input-visible", -1, -1);
            FMLLog.log.info("[beepedia bee-row state] full left={} right={} focus={}", a, b, read(FOCUS, screen));
            FMLLog.log.info(MARK + "visible: left and right open distinct discovered bees; focus follows right click");

            click(client, screen, first, 0);
            require(a.equals(selected(screen)), "did not return to the first bee for the anonymous control");
            for (int code : new int[]{0, 1}) {
                click(client, screen, hidden, code);
                require(a.equals(selected(screen)) && (int) read(FOCUS, screen) == first.id,
                        "anonymous row responded to mouse button " + code);
            }
            frame(client, screen, "input-anonymous", -1, -1);
            FMLLog.log.info("[beepedia bee-row state] anonymous row={} enabled={} selected={}", hidden.id, hidden.enabled, selected(screen));
            FMLLog.log.info(MARK + "anonymous: left and right preserve the selected bee and row focus");
        }

        private static void clippingAndPopup(Minecraft client, GuiScreen screen, Map<ResourceLocation, Long> found) {
            ResourceLocation a = selected(screen);
            int edge = edge(screen), before = offset(screen);
            GuiButton clipped = rows(screen).stream().filter(row -> row.y < edge && row.y + row.height > edge + 1)
                    .findFirst().orElseThrow(() -> new IllegalStateException("No partially visible result row at y=" + edge));
            ResourceLocation b = rowId(screen, clipped);
            int x = clipped.x + 24;
            require(a != null && clipped.enabled && found.containsKey(b) && !a.equals(b), "need a different discovered bee at the clip edge");
            for (int code : new int[]{0, 1}) {
                click(client, screen, x, edge + 1, code);
                require(a.equals(selected(screen)) && offset(screen) == before, "click outside the result viewport reached a clipped row");
            }
            click(client, screen, x, edge - 1, 1);
            require(b.equals(selected(screen)) && offset(screen) > before && button(screen, clipped.id).y + clipped.height <= edge,
                    "right-click in the visible strip did not select and reveal " + b + "; selected " + selected(screen));
            frame(client, screen, "input-clipped", -1, -1);
            FMLLog.log.info("[beepedia bee-row state] clipped before={} after={} edge={} offset={}->{}", a, b, edge, before, offset(screen));
            FMLLog.log.info(MARK + "clipped: outside left and right preserve selection; visible strip opens and reveals the row");

            GuiButton target = button(screen, FIRST_ROW + 7);
            ResourceLocation c = rowId(screen, target);
            require(target.enabled && !b.equals(c), "popup needs another underlying bee row");
            click(client, screen, button(screen, SORT), 0);
            require((boolean) read(POPUP, screen), "sort popup did not open");
            // Both presses must hit the same point after dismissal resets the scroll offset.
            int shift = offset(screen), y = target.y + (shift + target.height) / 2;
            x = target.x + 24;
            require(y < edge && y >= target.y + shift && y < target.y + target.height,
                    "popup needs a visible point shared by the same row before and after its scroll reset");
            for (int id = FIRST_OPTION; id < FIRST_OPTION + 3; id++) {
                GuiButton option = button(screen, id);
                require(y >= option.y + option.height, "dismissal point overlaps a real sort option");
            }
            click(client, screen, x, y, 1);
            require(!(boolean) read(POPUP, screen) && b.equals(selected(screen)), "popup right-click dismissed and leaked to the row");
            GuiButton now = button(screen, target.id);
            require(y >= now.y && y < now.y + now.height && c.equals(rowId(screen, now)), "dismissal moved the target away from the repeated click");
            click(client, screen, x, y, 1);
            require(c.equals(selected(screen)), "same point did not reach " + c + " after dismissing the popup");
            frame(client, screen, "input-popup", -1, -1);
            FMLLog.log.info("[beepedia bee-row state] popup point={},{} first={} second={} open={}", x, y, b, c, read(POPUP, screen));
            FMLLog.log.info(MARK + "popup: first right click only dismisses; next right click at the same point opens the row");
        }

        private static void click(Minecraft client, GuiScreen screen, GuiButton widget, int code) {
            click(client, screen, widget.x + 24, widget.y + 8, code);
        }

        private static void click(Minecraft client, GuiScreen screen, int x, int y, int code) {
            require(Mouse.isCreated() && !Mouse.isGrabbed() && client.currentScreen == screen, "no live ungrabbed GUI mouse");
            int px = 2 * x + 1, py = client.displayHeight - 2 * y - 1;
            ByteBuffer queue = ByteBuffer.allocate(2 * Mouse.EVENT_SIZE);
            long time = System.nanoTime();
            for (int down = 1; down >= 0; down--) {
                queue.put((byte) code).put((byte) down).putInt(px).putInt(py).putInt(0).putLong(time++);
            }
            queue.flip();
            ByteBuffer previous = (ByteBuffer) read(MOUSE_EVENTS, null);
            try {
                MOUSE_EVENTS.set(null, queue);
                screen.handleInput(); // Stock Forge drains Mouse.next() and dispatches the actual down/up button values.
                require(!queue.hasRemaining() && client.currentScreen == screen, "stock GUI did not consume both LWJGL events");
            } catch (ReflectiveOperationException | IOException ex) {
                throw new IllegalStateException("cannot dispatch the stock GUI's mouse queue", ex);
            } finally {
                try { MOUSE_EVENTS.set(null, previous); }
                catch (IllegalAccessException ex) { throw new IllegalStateException(ex); }
            }
            screen.updateScreen();
        }

        private static ResourceLocation rowId(GuiScreen screen, GuiButton row) {
            return id(((List<?>) read(RESULTS, screen)).get(row.id - FIRST_ROW));
        }
        private static ResourceLocation selected(GuiScreen screen) { return id(read(PAGE, screen)); }
        private static ResourceLocation id(Object entry) {
            return entry == null ? null : (ResourceLocation) read(ReflectionHelper.findField(entry.getClass(), "id"), entry);
        }
        private static int edge(GuiScreen screen) {
            Object list = read(LIST, screen);
            Class<?> viewport = list.getClass().getSuperclass();
            return (int) read(ReflectionHelper.findField(viewport, "top"), list)
                    + (int) read(ReflectionHelper.findField(viewport, "height"), list);
        }
    }

    private static void checkEmpty(Minecraft client, GuiScreen screen) {
        String locale = client.getLanguageManager().getCurrentLanguage().getLanguageCode();
        require(System.getProperty("resourcefulbees.smoke.beepediaSidebarLanguage", "en_us").equals(locale), "wrong test locale");
        require(screen.width == 512 && screen.height == 384, "the reference uses a 512 x 384 logical display");
        boolean cjk = "zh_cn".equals(locale);
        String alphabetical = cjk ? "\u6309\u540d\u79f0" : "Alphabetical";
        String identifier = cjk ? "\u6309\u6807\u8bc6\u7b26" : "Identifier";
        bounds(button(screen, BEES), cjk ? "\u871c\u8702" : "Bees", 14, 52, 45, 20);
        bounds(button(screen, HONEY), cjk ? "\u8702\u871c" : "Honey", 61, 52, 45, 20);
        bounds(button(screen, TRAITS), cjk ? "\u7279\u8d28" : "Traits", 108, 52, 45, 20);
        bounds(button(screen, SORT), alphabetical, 14, 100, 140, 20);
        bounds(button(screen, FIRST_ROW), cjk ? "\u672a\u53d1\u73b0" : "Undiscovered", 14, 124, 130, 18);
        require(!has(screen, 2) && !has(screen, FIRST_OPTION), "book showed a Home control or an open popup at startup");
        require(rows(screen).size() == 11 && rows(screen).stream().noneMatch(b -> b.enabled), "including its partial last row, the initial viewport should be anonymous");

        BufferedImage home = frame(client, screen, "home", -1, -1);
        require(previews(screen).isEmpty(), "ordinary book created render entities for undiscovered bees");
        require(pixel(client, home, 14, 76) == 0x1e1e1f && pixel(client, home, 40, 85) == 0x313233,
                "missing blank recessed search field");
        require(pixel(client, home, 147, 132) == 0xf5f6f7 && pixel(client, home, 148, 301) == 0x58585a,
                "scrollbar track or handle were not rendered");
        text(client, home, ClientBranding.displayName(), 166, 162, 336, .5F, 0x555555);
        text(client, home, cjk ? "\u871c\u8702\u767e\u79d1 v3.0" : "Beepedia v3.0", 166, 193, 336, .5F, 0x555555);
        text(client, home, discoveryCount(cjk, 0, BeeContent.definitions().size()), 162, 303, 336, 1F, 0x555555);

        clickAt(screen, 60, 132);
        require(!has(screen, 30), "clicked an anonymous bee");
        wheel(screen, 35, 121, -1);
        require(button(screen, FIRST_ROW).y == 124, "wheel outside the viewport moved the sidebar");
        wheel(screen, 70, 155, -1);
        require(button(screen, FIRST_ROW).y == 114 && button(screen, FIRST_ROW + 1).y == 132, "one detent did not move ten pixels");
        BufferedImage clipped = frame(client, screen, "scroll", -1, -1);
        require(sameBand(home, clipped, 28, 287, 240, 247) && sameBand(home, clipped, 28, 287, 624, 637),
                "scrolling painted across the top or bottom clip");

        openSort(screen);
        bounds(button(screen, FIRST_OPTION), alphabetical, 16, 122, 136, 20);
        bounds(button(screen, FIRST_OPTION + 1), identifier, 16, 142, 136, 20);
        bounds(button(screen, FIRST_OPTION + 2), cjk ? "\u6309\u53d1\u73b0\u65f6\u95f4" : "Discovery Time", 16, 162, 136, 20);
        BufferedImage menu = frame(client, screen, "sort", 55, 151);
        require(pixel(client, home, 140, 107) == 0x555555 && pixel(client, menu, 140, 112) == 0x555555
                && pixel(client, menu, 40, 101) == 0x42ff55 && pixel(client, menu, 25, 143) == 0x42ff55,
                "sort anchor did not stay highlighted, or the popup arrow/highlight was at the wrong position");
        wheel(screen, 65, 200, -4);
        require(button(screen, FIRST_ROW).y == 114, "popup allowed wheel into underlying results");
        clickAt(screen, 75, 60); // would hit Honey without the popup
        require(!has(screen, FIRST_OPTION) && rows(screen).stream().noneMatch(b -> b.enabled) && offset(screen) == 0,
                "outside dismiss activated the covered screen or failed to reset the viewport");
        openSort(screen);
        type(screen, Keyboard.KEY_ESCAPE, '\u001b');
        screen.updateScreen();
        require(client.currentScreen == screen && !has(screen, FIRST_OPTION), "Escape closed the book instead of the popup");
        wheel(screen, 70, 155, -3);
        clickAt(screen, 25, 83);
        type(screen, Keyboard.KEY_TAB, '\t');
        type(screen, Keyboard.KEY_RETURN, '\r');
        screen.updateScreen();
        require(has(screen, FIRST_OPTION) && offset(screen) == 30, "keyboard could not open sort without disturbing the viewport");
        type(screen, Keyboard.KEY_DOWN, '\0');
        type(screen, Keyboard.KEY_RETURN, '\r');
        screen.updateScreen();
        require(identifier.equals(button(screen, SORT).displayString) && has(screen, FIRST_OPTION) && offset(screen) == 30,
                "keyboard sort did not update without dismissing the overlay");
        type(screen, Keyboard.KEY_ESCAPE, '\u001b');
        screen.updateScreen();
        require(!has(screen, FIRST_OPTION) && offset(screen) == 0, "overlay close did not reinitialize the results");

        wheel(screen, 70, 155, -4);
        click(screen, TRAITS);
        require(offset(screen) == 40, "category change between long lists lost its pixel offset");
        click(screen, HONEY);
        require(offset(screen) == 0, "short category failed to clamp the viewport");
        click(screen, BEES);
        require(offset(screen) == 0, "category change restored a stale offset");
        search(screen, "  ReSoUrCeFuLbEeS:CoAl_BeE  ");
        require(rows(screen).isEmpty() && !has(screen, 30), "ID search revealed an unknown bee");
    }

    private static void checkDiscovered(Minecraft client, GuiScreen screen) {
        GuiButton coal = button(screen, FIRST_ROW);
        require(coal.enabled && name(COAL).equals(coal.displayString) && coal.getButtonWidth() == 140 && coal.y == 124,
                "synced full-ID search did not expose exactly the species name or expand the row");
        long worldBees = client.world.loadedEntityList.stream().filter(EntityResourcefulBee.class::isInstance).count();
        BufferedImage frame = frame(client, screen, "discovered", -1, -1);
        Entity preview = previews(screen).get(COAL);
        require(preview instanceof EntityResourcefulBee && preview.getEntityId() < 0 && !client.world.loadedEntityList.contains(preview)
                && worldBees == client.world.loadedEntityList.stream().filter(EntityResourcefulBee.class::isInstance).count(), "row preview became a world bee");
        text(client, frame, name(COAL), 34, 129, 115, .5F, 0xffffff);

        clickAt(screen, coal.x + 29, coal.y + 8);
        require(has(screen, 30), "row click did not open Overview");
        click(screen, 31); // Production
        click(screen, HONEY);
        require(rows(screen).isEmpty() && has(screen, 31) && query(screen).contains("CoAl"), "category changed selected page or erased query");
        click(screen, BEES);
        click(screen, FIRST_ROW);
        require(has(screen, 30), "reselection did not re-open Overview");
        search(screen, "");
        sort(screen, 0);
        require(name(ABBEE).equals(button(screen, FIRST_ROW).displayString) && name(COAL).equals(button(screen, FIRST_ROW + 1).displayString),
                "alphabetical order did not rank discovered translations first");
        sort(screen, 2);
        require(name(COAL).equals(button(screen, FIRST_ROW).displayString) && name(ABBEE).equals(button(screen, FIRST_ROW + 1).displayString),
                "Discovery Time did not sort recent discoveries first");
        search(screen, name(COAL));
        require(rows(screen).size() == 1 && name(COAL).equals(button(screen, FIRST_ROW).displayString), "localized display name was not searchable");
        search(screen, "resourcefulbees:coal_bee");
    }

    private static void checkCreative(Minecraft client, GuiScreen screen) {
        boolean cjk = "zh_cn".equals(client.getLanguageManager().getCurrentLanguage().getLanguageCode());
        require(rows(screen).stream().allMatch(b -> b.enabled) && query(screen).isEmpty() && !has(screen, 30), "fresh creative book leaked previous navigation state");
        require((cjk ? "\u6309\u540d\u79f0" : "Alphabetical").equals(button(screen, SORT).displayString), "sort did not reset on reopen");
        BufferedImage creative = frame(client, screen, "creative-home", -1, -1);
        int total = BeeContent.definitions().size();
        text(client, creative, discoveryCount(cjk, total, total), 162, 303, 336, 1F, 0x555555);
        clickAt(screen, 149, 230); // track below the knob: press must not page-jump
        require(button(screen, FIRST_ROW).y == 124, "scrollbar track press jumped");
        invoke(DRAG, screen, 149, 245, 0, 100L);
        require(rows(screen).get(0).id > FIRST_ROW, "drag did not scroll the viewport");
        invoke(RELEASE, screen, 220, 246, 0);
        int first = rows(screen).get(0).id, y = button(screen, first).y;
        invoke(DRAG, screen, 149, 270, 0, 100L);
        require(button(screen, first).y == y, "released scrollbar kept capture");
        GuiButton top = rows(screen).get(0);
        if (top.y == 124) {
            wheel(screen, 30, 165, -1);
            top = rows(screen).get(0);
        }
        clickAt(screen, 50, 123);
        require(!has(screen, 30), "portion of a row above the viewport was clickable");
        clickAt(screen, 50, 312);
        require(!has(screen, 30), "portion of a row below the viewport was clickable");
        clickAt(screen, 50, Math.max(124, top.y));
        require(has(screen, 30) && rows(screen).get(0).y == 124, "visible clipped row was not selectable or was not revealed on focus");
        wheel(screen, 45, 150, 999);
        click(screen, FIRST_ROW);
        for (int i = 0; i < 10; ++i) type(screen, Keyboard.KEY_DOWN, '\0');
        type(screen, Keyboard.KEY_RETURN, '\r');
        screen.updateScreen();
        require(offset(screen) == 10 && has(screen, 30), "keyboard focus did not scroll the next partial row into full view");
        frame(client, screen, "creative-scroll", -1, -1);
        search(screen, "bee");
        wheel(screen, 40, 160, -4);
        int offset = offset(screen);
        type(screen, Keyboard.KEY_SPACE, ' ');
        require(offset > 0 && offset(screen) == offset, "changing a query without changing its matches reset scroll");
        search(screen, "");
        wheel(screen, 40, 160, -999);
        require(rows(screen).get(rows(screen).size() - 1).y + 18 == 312, "last row failed to align with viewport bottom");
        search(screen, "resourcefulbees:abbee_bee");
        require(button(screen, FIRST_ROW).y == 124 && button(screen, FIRST_ROW).getButtonWidth() == 140 && has(screen, 30),
                "search did not clamp when content shrank or unexpectedly opened another page");
        search(screen, "");
        require(rows(screen).get(0).y == 124, "clearing search recovered a stale scroll offset");
    }

    private static void snapshot(EntityPlayerMP player, boolean discovered) {
        NBTTagCompound saved = player.getEntityData().getCompoundTag(EntityPlayerMP.PERSISTED_NBT_TAG);
        NBTTagCompound book = new NBTTagCompound();
        if (discovered) {
            book.setLong(ABBEE.toString(), 1796070896L);
            book.setLong(COAL.toString(), 1796074496L);
            saved.setTag("resourcefulbees:bee_discovery", book.copy());
        } else saved.removeTag("resourcefulbees:bee_discovery");
        player.getEntityData().setTag(EntityPlayerMP.PERSISTED_NBT_TAG, saved);
        PortNetwork.syncDiscoveries(player, book);
    }

    private static String name(ResourceLocation id) { return I18n.format("bee_type." + PortContent.translationPath(id)); }

    private static boolean open(Minecraft mc, ResourceLocation id) {
        if (mc.currentScreen != null || !id.equals(mc.player.getHeldItemMainhand().getItem().getRegistryName())) return false;
        require(mc.playerController.processRightClick(mc.player, mc.world, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS, "book was not used");
        return mc.currentScreen instanceof GuiBeepedia;
    }

    private static String discoveryCount(boolean cjk, int found, int total) {
        return (cjk ? "\u5df2\u53d1\u73b0\u871c\u8702\uff1a" : "Bees Found: ") + found + " / " + total + "  ";
    }

    private static void give(EntityPlayerMP player, ResourceLocation id) {
        player.inventory.currentItem = 0;
        player.inventory.setInventorySlotContents(0, new ItemStack(ForgeRegistries.ITEMS.getValue(id)));
    }

    @SuppressWarnings("unchecked")
    private static List<GuiButton> buttons(GuiScreen screen) { return (List<GuiButton>) read(BUTTONS, screen); }
    private static List<GuiButton> rows(GuiScreen screen) { return buttons(screen).stream().filter(b -> b.id >= FIRST_ROW).collect(Collectors.toList()); }
    @SuppressWarnings("unchecked")
    private static Map<ResourceLocation, Entity> previews(GuiScreen screen) { return (Map<ResourceLocation, Entity>) read(PREVIEWS, screen); }
    private static GuiButton button(GuiScreen screen, int id) {
        return buttons(screen).stream().filter(b -> b.id == id).findFirst().orElseThrow(() -> new IllegalStateException("Missing sidebar button " + id));
    }
    private static int offset(GuiScreen screen) {
        GuiButton first = rows(screen).get(0);
        return 124 + 18 * (first.id - FIRST_ROW) - first.y;
    }
    private static boolean has(GuiScreen screen, int id) { return buttons(screen).stream().anyMatch(b -> b.id == id); }
    private static void bounds(GuiButton b, String label, int x, int y, int w, int h) {
        require(label.equals(b.displayString) && b.x == x && b.y == y && b.getButtonWidth() == w && b.height == h, "unexpected " + label + " bounds");
    }
    private static void openSort(GuiScreen screen) { click(screen, SORT); require(has(screen, FIRST_OPTION), "sort popup did not open"); }
    private static void sort(GuiScreen screen, int index) { openSort(screen); click(screen, FIRST_OPTION + index); }
    private static void click(GuiScreen screen, int id) { GuiButton b = button(screen, id); clickAt(screen, b.x + 5, b.y + 8); }
    private static void clickAt(GuiScreen screen, int x, int y) { invoke(CLICK, screen, x, y, 0); screen.updateScreen(); }
    private static void wheel(GuiScreen screen, int x, int y, int step) { invoke(SCROLL, screen, x, y, step); }
    private static void type(GuiScreen screen, int code, char text) { invoke(TYPE, screen, text, code); }
    private static String query(GuiScreen screen) { return ((GuiTextField) read(SEARCH, screen)).getText(); }
    private static void search(GuiScreen screen, String query) {
        clickAt(screen, 25, 84);
        GuiTextField field = (GuiTextField) read(SEARCH, screen);
        field.setCursorPositionEnd();
        field.setSelectionPos(0);
        type(screen, Keyboard.KEY_BACK, '\b');
        for (char c : query.toCharArray()) type(screen, Keyboard.KEY_NONE, c);
        require(query.equals(field.getText()), "search field did not accept typed query");
    }

    private static Object read(Field field, Object object) {
        try { return field.get(object); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
    private static void invoke(Method method, GuiScreen screen, Object... args) {
        try { method.invoke(screen, args); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static BufferedImage frame(Minecraft mc, GuiScreen screen, String name, int x, int y) {
        BufferedImage image = render(mc, () -> screen.drawScreen(x, y, 0));
        try { ImageIO.write(image, "png", new File(mc.mcDataDir, "beepedia-sidebar-" + name + ".png")); }
        catch (IOException e) { throw new IllegalStateException(e); }
        return image;
    }

    private static BufferedImage render(Minecraft mc, Runnable render) {
        Framebuffer buffer = mc.getFramebuffer();
        buffer.framebufferClear();
        buffer.bindFramebuffer(true);
        try {
            mc.entityRenderer.setupOverlayRendering();
            RenderHelper.disableStandardItemLighting();
            render.run();
        } finally { buffer.unbindFramebuffer(); }
        return ScreenShotHelper.createScreenshot(mc.displayWidth, mc.displayHeight, buffer);
    }

    private static int pixel(Minecraft mc, BufferedImage image, int x, int y) {
        int scale = new ScaledResolution(mc).getScaleFactor();
        return image.getRGB(x * scale + scale / 2, y * scale + scale / 2) & 0xffffff;
    }

    private static boolean sameBand(BufferedImage a, BufferedImage b, int left, int right, int top, int bottom) {
        for (int y = top; y < bottom; y++) for (int x = left; x < right; x++) {
            if (a.getRGB(x, y) != b.getRGB(x, y)) return false;
        }
        return true;
    }

    private static void text(Minecraft mc, BufferedImage image, String expect, int left, int y, int width, float align, int color) {
        int characters = mc.fontRenderer.getStringWidth(expect), x = left + Math.round(width * align) - Math.round(characters * align);
        BufferedImage glyphs = render(mc, () -> mc.fontRenderer.drawString(expect, x, y, color));
        int scale = new ScaledResolution(mc).getScaleFactor(), count = 0, match = 0;
        for (int py = y * scale; py < (y + 9) * scale; py++) for (int px = x * scale; px < (x + characters) * scale; px++) {
            if ((glyphs.getRGB(px, py) & 0xffffff) != color) continue;
            ++count;
            if ((image.getRGB(px, py) & 0xffffff) == color) ++match;
        }
        require(count > 20 && 10 * match >= 9 * count, "missing sidebar text " + expect + " at " + x + "," + y + " (" + match + "/" + count + ")");
    }

    private static void require(boolean state, String detail) { CoalSmokeMod.require(state, "Beepedia Sidebar: " + detail); }
}
