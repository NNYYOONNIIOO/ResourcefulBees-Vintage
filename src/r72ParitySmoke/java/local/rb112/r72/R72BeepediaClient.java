package local.rb112.r72;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaContent;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
import com.teamresourceful.resourcefulbees.client.GuiBeepedia;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.OptionalLong;

/** Drives production GUI handlers, then observes a naturally rendered Forge tooltip. */
public final class R72BeepediaClient {
    private static final ResourceLocation BEE = R72BeepediaLane.BEE;
    private static final ResourceLocation TRAIT = new ResourceLocation("resourcefulbees:nether");
    private static final String SEARCH = "wither_bee";
    private static final int BEES = 10, HONEY = 11, TRAITS = 33, FIRST_ROW = 100;
    private static final Field WIDGETS = field(GuiScreen.class, "buttonList", "field_146292_n");
    private static final Method CLICK = handler("mouseClicked", "func_73864_a", int.class, int.class, int.class);
    private static final Method RELEASE = handler("mouseReleased", "func_146286_b", int.class, int.class, int.class);
    private static final Method KEY = handler("keyTyped", "func_73869_a", char.class, int.class);

    private static R72BeepediaClient probe;
    private static JsonObject completed;
    private final JsonObject row = new JsonObject();
    private final int started;
    private GuiBeepedia screen;
    private TooltipCapture tooltip;
    private int phase, hoverX, hoverY;

    private R72BeepediaClient(int started) { this.started = started; }

    public static JsonObject tick(Minecraft mc, int elapsed) {
        if (completed != null) return completed;
        if (probe == null) probe = new R72BeepediaClient(elapsed);
        try {
            completed = probe.advance(mc, elapsed - probe.started);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            probe.stopListening();
            throw new IllegalStateException("R72 Beepedia client phase " + probe.phase, ex);
        }
        if (completed != null) probe = null;
        return completed;
    }

    private JsonObject advance(Minecraft mc, int waited) throws ReflectiveOperationException {
        require(waited < 240, "Timed out waiting for Beepedia screen state or tooltip");
        if (phase == 0) {
            if (mc.world == null || mc.player == null || mc.currentScreen != null) return null;
            OptionalLong seen = BeepediaDiscovery.get(mc.player).when(BEE);
            if (!seen.isPresent()) return null;
            Item book = ForgeRegistries.ITEMS.getValue(BeepediaContent.SURVIVAL);
            require(book != null, "Survival book is not registered");
            row.addProperty("driver", "scripted-gui-handlers");
            row.addProperty("book", book.getRegistryName().toString());
            row.addProperty("first_seen_client", seen.getAsLong());
            row.addProperty("player_uuid", mc.player.getUniqueID().toString());
            // Invoke the actual item-use path, without changing the selected stack or container.
            row.addProperty("item_use_result", book.onItemRightClick(mc.world, mc.player, EnumHand.MAIN_HAND).getType().name());
            require(mc.currentScreen instanceof GuiBeepedia, "Survival book did not open Beepedia");
            screen = (GuiBeepedia) mc.currentScreen;
            row.addProperty("creative_book", (Boolean) read(screen, "creative"));
        } else {
            require(mc.currentScreen == screen, "The actual Beepedia screen was replaced");
            switch (phase) {
                case 1:
                    searchAndOpen(mc);
                    break;
                case 2:
                    click(button(TRAITS));
                    row.add("bee_traits", state());
                    break;
                case 3:
                    click(traitButton());
                    row.add("trait_open", state());
                    click(button(HONEY));
                    break;
                case 4:
                    row.add("on_honey_category", state());
                    row.add("honey_results", resultIds());
                    click(button(BEES));
                    break;
                case 5:
                    row.add("on_bees_category", state());
                    row.add("restored_results", resultIds());
                    click(beeButton());
                    row.add("reselected_bee", state());
                    break;
                case 6:
                    click(button(TRAITS));
                    break;
                case 7:
                    click(traitButton());
                    Object viewport = read(screen, "detailViewport");
                    hoverX = (Integer) read(viewport, "left") + 8;
                    hoverY = (Integer) read(viewport, "top") + 8;
                    tooltip = new TooltipCapture(screen);
                    MinecraftForge.EVENT_BUS.register(tooltip);
                    aim(mc);
                    break;
                case 8:
                    if (tooltip.observed == null) {
                        aim(mc);
                        return null;
                    }
                    row.add("tooltip", tooltip.observed);
                    stopListening();
                    row.add("final", state());
                    row.addProperty("final_screen", screen.getClass().getSimpleName());
                    row.addProperty("gui_width", screen.width);
                    row.addProperty("gui_height", screen.height);
                    row.addProperty("hover_x", hoverX);
                    row.addProperty("hover_y", hoverY);
                    boolean fbo = OpenGlHelper.isFramebufferEnabled();
                    row.addProperty("framebuffer_width", fbo ? mc.getFramebuffer().framebufferWidth : mc.displayWidth);
                    row.addProperty("framebuffer_height", fbo ? mc.getFramebuffer().framebufferHeight : mc.displayHeight);
                    // Leave this screen and cursor in place for the runner's next completed frame.
                    return row;
                default: throw new IllegalStateException("Unexpected stage " + phase);
            }
        }
        phase++;
        return null;
    }

    private void searchAndOpen(Minecraft mc) throws ReflectiveOperationException {
        GuiButton locked = null;
        for (GuiButton widget : widgets()) {
            if (widget.id >= FIRST_ROW && widget.visible && !widget.enabled) {
                locked = widget;
                break;
            }
        }
        require(locked != null, "Need an undiscovered result in the unfiltered sidebar");
        String id = entryId(read(locked, "entry"));
        JsonObject observed = new JsonObject();
        observed.addProperty("id", id);
        observed.addProperty("label", locked.displayString);
        observed.addProperty("enabled", locked.enabled);
        observed.addProperty("known", BeepediaDiscovery.get(mc.player).when(new ResourceLocation(id)).isPresent());
        observed.add("before_click", state());
        click(locked);
        observed.add("after_click", state());
        query(id);
        observed.addProperty("query", search().getText());
        observed.add("results", resultIds());
        row.add("locked", observed);

        query(SEARCH);
        row.addProperty("query", search().getText());
        row.add("search_results", resultIds());
        click(beeButton());
        row.add("opened_bee", state());
    }

    private void query(String text) throws ReflectiveOperationException {
        GuiTextField search = search();
        click(search.x + 2, search.y + 2);
        int length = search.getText().length();
        KEY.invoke(screen, '\0', Keyboard.KEY_END);
        for (int i = 0; i < length; ++i) KEY.invoke(screen, '\0', Keyboard.KEY_BACK);
        for (char c : text.toCharArray()) KEY.invoke(screen, c, 0);
    }

    private GuiTextField search() throws ReflectiveOperationException { return (GuiTextField) read(screen, "search"); }

    private JsonObject state() throws ReflectiveOperationException {
        JsonObject state = new JsonObject();
        Object entry = read(screen, "page");
        ResourceLocation trait = (ResourceLocation) read(screen, "selectedTrait");
        state.addProperty("page", entry == null ? "" : entryId(entry));
        state.addProperty("trait", trait == null ? "" : trait.toString());
        state.addProperty("category", ((Enum<?>) read(screen, "category")).name());
        state.addProperty("section", ((Enum<?>) read(screen, "section")).name());
        state.addProperty("query", search().getText());
        return state;
    }

    private JsonArray resultIds() throws ReflectiveOperationException {
        JsonArray ids = new JsonArray();
        for (Object entry : (List<?>) read(screen, "results")) ids.add(entryId(entry));
        return ids;
    }

    private static String entryId(Object entry) throws ReflectiveOperationException { return read(entry, "id").toString(); }

    private GuiButton button(int id) throws ReflectiveOperationException {
        for (GuiButton widget : widgets()) if (widget.id == id && widget.visible && widget.enabled) return widget;
        throw new IllegalStateException("Missing enabled Beepedia widget " + id);
    }

    private GuiButton beeButton() throws ReflectiveOperationException {
        for (GuiButton widget : widgets()) {
            if (widget.id >= FIRST_ROW && widget.visible && widget.enabled
                    && BEE.toString().equals(entryId(read(widget, "entry")))) return widget;
        }
        throw new IllegalStateException("The discovered Wither Bee has no visible result widget");
    }

    private GuiButton traitButton() throws ReflectiveOperationException {
        for (GuiButton widget : widgets()) {
            if (widget.id < 0 && widget.visible && widget.enabled
                    && TRAIT.toString().equals(entryId(read(widget, "trait")))) return widget;
        }
        throw new IllegalStateException("The Wither Bee's Nether trait card is missing");
    }

    @SuppressWarnings("unchecked")
    private List<GuiButton> widgets() throws ReflectiveOperationException { return (List<GuiButton>) WIDGETS.get(screen); }

    private void click(GuiButton widget) throws ReflectiveOperationException {
        click(widget.x + 8, widget.y + 8); // Left edge of the card; adjacent trait card hitboxes can overlap.
    }

    private void click(int x, int y) throws ReflectiveOperationException {
        CLICK.invoke(screen, x, y, 0);
        RELEASE.invoke(screen, x, y, 0);
    }

    private void aim(Minecraft mc) {
        int x = (int) ((hoverX + 0.5) * mc.displayWidth / screen.width);
        int y = mc.displayHeight - 1 - (int) ((hoverY + 0.5) * mc.displayHeight / screen.height);
        Mouse.setCursorPosition(x, y);
    }

    private void stopListening() {
        if (tooltip != null) {
            MinecraftForge.EVENT_BUS.unregister(tooltip);
            tooltip = null;
        }
    }

    public static final class TooltipCapture {
        private final GuiScreen screen;
        private JsonObject observed;

        private TooltipCapture(GuiScreen screen) { this.screen = screen; }

        @SubscribeEvent public void onTooltip(RenderTooltipEvent.PostText event) {
            ItemStack stack = event.getStack();
            if (Minecraft.getMinecraft().currentScreen != screen || stack.isEmpty() || observed != null) return;
            JsonArray lines = new JsonArray();
            for (String line : event.getLines()) lines.add(TextFormatting.getTextWithoutFormattingCodes(line));
            observed = new JsonObject();
            observed.addProperty("event", "RenderTooltipEvent.PostText");
            observed.addProperty("stack", stack.getItem().getRegistryName().toString());
            observed.addProperty("display_name", stack.getDisplayName());
            observed.add("lines", lines);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static Object read(Object target, String name) throws IllegalAccessException {
        return field(target.getClass(), name).get(target);
    }

    private static Field field(Class<?> owner, String... names) {
        for (String name : names) try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException ignored) { /* Try the SRG name. */ }
        throw new IllegalStateException("Field not found: " + owner.getName() + "." + names[0]);
    }

    private static Method handler(String mapped, String srg, Class<?>... params) {
        for (String name : new String[]{mapped, srg}) try {
            Method method = GuiBeepedia.class.getDeclaredMethod(name, params);
            method.setAccessible(true);
            return method;
        } catch (NoSuchMethodException ignored) { /* Try the SRG name. */ }
        throw new IllegalStateException("Beepedia handler not found: " + mapped);
    }
}
