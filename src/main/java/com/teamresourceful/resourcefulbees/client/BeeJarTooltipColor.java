package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Gives the occupant name its original RGB tint without changing the stack name or the tooltip layout. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID, value = Side.CLIENT)
public final class BeeJarTooltipColor {
    private static final String NAME_SLOT = "\u0001";
    private static final char FORMAT = '\u00a7';
    private static TooltipFont tooltipFont;

    private BeeJarTooltipColor() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void beforeTooltip(RenderTooltipEvent.Pre event) {
        if (event.getLines().isEmpty() || !ItemBeeJar.isFilled(event.getStack())) return;
        Minecraft client = Minecraft.getMinecraft();
        FontRenderer font = event.getFontRenderer();
        // Do not replace a mod-supplied font or split a line that will be reordered for bidi.
        if (font != client.fontRenderer || font.getClass() != FontRenderer.class || font.getBidiFlag()) return;
        Title title = Title.from(event.getStack(), event.getLines().get(0));
        if (title == null) return;
        if (tooltipFont == null || tooltipFont.delegate != font) tooltipFont = new TooltipFont(client, font);
        tooltipFont.begin(title);
        event.setFontRenderer(tooltipFont);
    }

    static final class Title {
        final String line;
        final int start, end, argb;

        private Title(String line, int start, int end, int argb) {
            this.line = line;
            this.start = start;
            this.end = end;
            this.argb = argb;
        }

        @Nullable static Title from(ItemStack stack, String line) {
            if (!ItemBeeJar.isFilled(stack)) return null;
            NBTTagCompound display = stack.getSubCompound("display");
            if (display != null && (display.hasKey("Name", Constants.NBT.TAG_STRING)
                    || display.hasKey("LocName", Constants.NBT.TAG_STRING))) return null;
            NBTTagCompound occupant = stack.getSubCompound("JarBee");
            if (occupant == null || (!occupant.getBoolean("Rainbow")
                    && !occupant.hasKey("Color", Constants.NBT.TAG_ANY_NUMERIC))) return null;

            // Recover the translated argument's boundaries without parsing entity-name NBT a second time.
            String template = new TextComponentTranslation("item.resourcefulbees.bee_jar_filled")
                    .appendSibling(new TextComponentTranslation("item.resourcefulbees.bee_box.entity_name", NAME_SLOT))
                    .getUnformattedText();
            return locate(stack.getDisplayName(), template, line, 0xff000000 | (ItemBeeJar.tint(stack) & 0xffffff));
        }

        @Nullable static Title locate(String name, String template, String line, int argb) {
            int slot = template.indexOf(NAME_SLOT);
            if (slot < 0 || slot != template.lastIndexOf(NAME_SLOT) || name.indexOf(FORMAT) >= 0
                    || name.indexOf('\n') >= 0 || name.indexOf('\r') >= 0) return null;
            String before = template.substring(0, slot), after = template.substring(slot + 1);
            if (!name.startsWith(before) || !name.endsWith(after) || name.length() <= before.length() + after.length()) return null;
            int padding = 0;
            // GuiScreen may have prefixed the vanilla rarity colour. Anything other than a stock title stays untouched.
            while (padding + 1 < line.length() && line.charAt(padding) == FORMAT
                    && "0123456789abcdefABCDEF".indexOf(line.charAt(padding + 1)) >= 0) padding += 2;
            int nameEnd = padding + name.length();
            if (!line.startsWith(name, padding) || (nameEnd != line.length()
                    && !line.startsWith(TextFormatting.RESET.toString(), nameEnd))) return null;
            return new Title(line, padding + before.length(), nameEnd - after.length(), argb);
        }

        List<Slice> laidOut(List<String> lines) {
            List<Slice> result = new ArrayList<>(lines.size());
            String carry = "";
            int offset = 0;
            for (String part : lines) {
                // FontRenderer carries legacy formatting and consumes one separating space at each wrap.
                if (!part.startsWith(carry) || !line.startsWith(part.substring(carry.length()), offset)) {
                    return Collections.emptyList();
                }
                int next = offset + part.length() - carry.length();
                int copyStart = carry.length() + Math.max(0, start - offset);
                int copyEnd = carry.length() + Math.min(next - offset, end - offset);
                result.add(new Slice(part, copyStart, copyEnd, argb));
                offset = next;
                if (result.size() < lines.size() && offset < line.length() && line.charAt(offset) == ' ') offset++;
                carry = FontRenderer.getFormatFromString(part);
            }
            return offset == line.length() ? result : Collections.emptyList();
        }
    }

    static final class Slice {
        final String text;
        final int start, end, argb;

        private Slice(String text, int start, int end, int argb) {
            this.text = text;
            this.start = start;
            this.end = end;
            this.argb = argb;
        }

        boolean tinted() { return start < end; }

        int draw(FontRenderer font, float x, float y, int baseColor) {
            if (!tinted()) return font.drawStringWithShadow(text, x, y, baseColor);
            String before = text.substring(0, start);
            if (!before.isEmpty()) font.drawStringWithShadow(before, x, y, baseColor);
            String name = text.substring(start, end);
            float nameX = x + font.getStringWidth(before);
            int right = font.drawStringWithShadow(name, nameX, y, argb);
            if (end < text.length()) {
                String after = FontRenderer.getFormatFromString(before) + text.substring(end);
                right = font.drawStringWithShadow(after, nameX + font.getStringWidth(name), y, baseColor);
            }
            return right;
        }
    }

    /** Used only for one Forge tooltip at a time. Geometry, wrapping and actual drawing still use the stock font. */
    private static final class TooltipFont extends FontRenderer {
        final FontRenderer delegate;
        private Title title;
        private List<Slice> slices = Collections.emptyList();
        private int drawn;

        TooltipFont(Minecraft client, FontRenderer delegate) {
            super(client.gameSettings, new ResourceLocation("textures/font/ascii.png"), client.getTextureManager(), false);
            this.delegate = delegate;
            this.FONT_HEIGHT = delegate.FONT_HEIGHT;
        }

        // The adapter does not render any glyphs itself (including the superclass constructor's initial bind).
        @Override protected void bindTexture(ResourceLocation location) {}

        void begin(Title title) {
            this.title = title;
            slices = title.laidOut(Collections.singletonList(title.line));
            drawn = 0;
        }

        @Override public int getStringWidth(String text) { return delegate.getStringWidth(text); }
        @Override public int getCharWidth(char character) { return delegate.getCharWidth(character); }
        @Override public boolean getUnicodeFlag() { return delegate.getUnicodeFlag(); }
        @Override public int getColorCode(char character) { return delegate.getColorCode(character); }
        @Override public int drawString(String text, float x, float y, int color, boolean shadow) {
            return delegate.drawString(text, x, y, color, shadow);
        }

        @Override public List<String> listFormattedStringToWidth(String text, int width) {
            List<String> lines = delegate.listFormattedStringToWidth(text, width);
            if (title != null && text == title.line) slices = title.laidOut(lines);
            return lines;
        }

        @Override public int drawStringWithShadow(String text, float x, float y, int color) {
            Slice slice = drawn < slices.size() ? slices.get(drawn) : null;
            // Forge forwards the original strings or the exact wrapped fragments. Do not style equivalent lore lines.
            boolean matches = slice != null && text == slice.text;
            if (!matches || ++drawn == slices.size()) {
                title = null;
                slices = Collections.emptyList();
            }
            return matches ? slice.draw(delegate, x, y, color) : delegate.drawStringWithShadow(text, x, y, color);
        }
    }
}
