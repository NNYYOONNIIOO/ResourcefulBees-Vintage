package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.SimpleResource;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.util.text.translation.LanguageMap;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class BeeJarTooltipColorTest {
    @Test public void capturedAndTypeOnlyJarsUseExactRgbInBothLanguages() throws Throwable { isolated("names"); }
    @Test public void ordinaryItemsAndNameOverridesKeepTheirVanillaLines() throws Throwable { isolated("controls"); }
    @Test public void stockWrappingAndDrawSpansKeepPrefixAndAdvancedSuffixUntinted() throws Throwable { isolated("layout"); }

    private void isolated(String method) throws Throwable {
        // Neither the language table nor the test font's key bindings should leak into other mapped tests.
        URLClassLoader worker = (URLClassLoader) getClass().getClassLoader();
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try (URLClassLoader child = new URLClassLoader(worker.getURLs(), null)) {
            thread.setContextClassLoader(child);
            child.loadClass(Checks.class.getName()).getMethod(method).invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
        private static final ResourceLocation FFD = new ResourceLocation("farmers_future_delight", "bee");
        private static final int COAL_ARGB = 0xff303030;

        public static void names() throws IOException {
            Bootstrap.register();
            ItemBeeJar jar = new ItemBeeJar();
            ItemStack coal = jar.displayJar(COAL, LegacyColor.solid(0x303030));
            assertFalse(ItemBeeJar.hasCapturedBee(coal));
            language("en_us");
            checkTitle(coal, "Filled Bee Jar - Coal Bee", "Coal Bee", COAL_ARGB);
            language("zh_cn");
            checkTitle(coal, "\u8702\u7f50 - \u7164\u70ad\u871c\u8702", "\u7164\u70ad\u871c\u8702", COAL_ARGB);

            NBTTagCompound entity = new NBTTagCompound();
            entity.setString("id", COAL.toString());
            entity.setString("CustomName", "Thyme");
            ItemStack captured = jar.filledJar(COAL, new TextComponentString("Thyme"), LegacyColor.solid(0x0c9f0a), 73L, entity);
            assertTrue(ItemBeeJar.hasCapturedBee(captured));
            checkTitle(captured, "\u8702\u7f50 - Thyme", "Thyme", 0xff0c9f0a);

            NBTTagCompound vanillaBee = new NBTTagCompound();
            vanillaBee.setString("id", FFD.toString());
            ItemStack ffd = jar.filledJar(FFD, new TextComponentTranslation("entity.farmers_future_delight.bee.name"),
                    LegacyColor.solid(15582019), 73L, vanillaBee);
            checkTitle(ffd, "\u8702\u7f50 - \u871c\u8702", "\u871c\u8702", 0xff000000 | 15582019);

            ItemStack rainbow = jar.filledJar(COAL, new TextComponentString("Rainbow"), LegacyColor.RAINBOW, 0L, null);
            BeeJarTooltipColor.Title title = BeeJarTooltipColor.Title.from(rainbow, line(rainbow));
            assertNotNull(title);
            assertEquals(255, title.argb >>> 24);
            int r = title.argb >> 16 & 255, g = title.argb >> 8 & 255, b = title.argb & 255;
            assertEquals(255, r + g + b); // Every frame of the shared RGB clock lies on one of these three edges.
            assertEquals(0, Math.min(r, Math.min(g, b)));
            ItemStack black = jar.filledJar(COAL, new TextComponentString("Black"), LegacyColor.solid(0), 0L, null);
            checkTitle(black, "\u8702\u7f50 - Black", "Black", 0xff000000);
        }

        public static void controls() throws IOException {
            Bootstrap.register();
            language("en_us");
            ItemBeeJar jar = new ItemBeeJar();
            ItemStack filled = jar.displayJar(COAL, LegacyColor.solid(0x303030));
            for (ItemStack stack : Arrays.asList(new ItemStack(jar), new ItemStack(Items.GLASS_BOTTLE))) {
                assertNull(BeeJarTooltipColor.Title.from(stack, line(stack)));
            }
            ItemStack renamed = filled.copy().setStackDisplayName(filled.getDisplayName());
            assertNull(BeeJarTooltipColor.Title.from(renamed, line(renamed)));
            ItemStack locName = filled.copy().setTranslatableName("item.resourcefulbees.bee_jar_filled");
            assertNull(BeeJarTooltipColor.Title.from(locName, line(locName)));
            ItemStack noColor = filled.copy();
            noColor.getSubCompound("JarBee").removeTag("Color");
            assertNull(BeeJarTooltipColor.Title.from(noColor, line(noColor)));
            ItemStack legacyFormatting = jar.filledJar(COAL, new TextComponentString("\u00a7bThyme"), LegacyColor.solid(0x303030), 0L, null);
            assertNull(BeeJarTooltipColor.Title.from(legacyFormatting, line(legacyFormatting)));
            assertNull(BeeJarTooltipColor.Title.from(filled, "Another mod's heading: " + line(filled)));
        }

        public static void layout() {
            String template = "Jar [\u0001]";
            String name = "Jar [Coal Bee With A Long Name]";
            String firstLine = TextFormatting.GOLD + name + TextFormatting.RESET + " (#1234)";
            BeeJarTooltipColor.Title title = BeeJarTooltipColor.Title.locate(name, template, firstLine, COAL_ARGB);
            assertNotNull(title);
            RecordingFont font = new RecordingFont();
            BeeJarTooltipColor.Slice full = title.laidOut(Collections.singletonList(firstLine)).get(0);
            full.draw(font, 7, 9, -1);
            assertEquals(Arrays.asList("\u00a76Jar [", "Coal Bee With A Long Name", "\u00a76]\u00a7r (#1234)"), font.text);
            assertEquals(Arrays.asList(-1, COAL_ARGB, -1), font.colors);
            assertEquals(7 + font.getStringWidth(font.text.get(0)), (int) font.x.get(1).floatValue());
            assertEquals((int) font.x.get(1).floatValue() + font.getStringWidth(font.text.get(1)), (int) font.x.get(2).floatValue());

            List<String> lines = font.listFormattedStringToWidth(firstLine, 61);
            assertTrue(lines.size() > 2);
            List<BeeJarTooltipColor.Slice> slices = title.laidOut(lines);
            assertEquals(lines.size(), slices.size());
            List<String> colored = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                BeeJarTooltipColor.Slice slice = slices.get(i);
                assertSame(lines.get(i), slice.text);
                if (slice.tinted()) colored.add(slice.text.substring(slice.start, slice.end));
            }
            assertEquals("Coal Bee With A Long Name", String.join(" ", colored));
            assertFalse(slices.get(slices.size() - 1).tinted());
            assertTrue(title.laidOut(Arrays.asList(lines.get(0), "unexpected wrap")).isEmpty());
            assertNull(BeeJarTooltipColor.Title.locate("same same", "\u0001 \u0001", "same same", COAL_ARGB));
        }

        private static void checkTitle(ItemStack stack, String name, String beeName, int rgb) {
            NBTTagCompound original = stack.getTagCompound().copy();
            assertEquals(name, stack.getDisplayName());
            String line = line(stack);
            assertEquals(TextFormatting.WHITE + name + TextFormatting.RESET, line);
            BeeJarTooltipColor.Title title = BeeJarTooltipColor.Title.from(stack, line);
            assertNotNull(title);
            assertEquals(beeName, line.substring(title.start, title.end));
            assertEquals(rgb, title.argb);
            assertEquals(name, stack.getDisplayName());
            assertEquals(original, stack.getTagCompound());
        }

        private static String line(ItemStack stack) {
            return stack.getItem().getForgeRarity(stack).getColor() + stack.getTooltip(null, ITooltipFlag.TooltipFlags.NORMAL).get(0);
        }

        private static void language(String locale) throws IOException {
            Map<String, String> language = readLang("resourcefulbees", locale);
            language.putAll(readLang("farmers_future_delight", locale));
            LanguageMap.replaceWith(language);
        }

        private static Map<String, String> readLang(String mod, String locale) throws IOException {
            String path = "/assets/" + mod + "/lang/" + locale + ".lang";
            try (InputStream stream = BeeJarTooltipColorTest.class.getResourceAsStream(path)) {
                assertNotNull(path, stream);
                return LanguageMap.parseLangFile(stream);
            }
        }
    }

    /** Records the three draw calls; wrapping and width arithmetic run the real mapped FontRenderer. */
    private static final class RecordingFont extends FontRenderer {
        final List<String> text = new ArrayList<>();
        final List<Integer> colors = new ArrayList<>();
        final List<Float> x = new ArrayList<>();

        RecordingFont() {
            super(new GameSettings(), new ResourceLocation("textures/font/ascii.png"), null, false);
            Arrays.fill(charWidth, 6);
        }

        @Override protected void bindTexture(ResourceLocation location) {}

        @Override protected IResource getResource(ResourceLocation location) {
            return new SimpleResource("jar-title-test", location, new ByteArrayInputStream(new byte[0]), null, null);
        }

        @Override public int drawStringWithShadow(String text, float x, float y, int color) {
            this.text.add(text);
            this.colors.add(color);
            this.x.add(x);
            return (int) x + getStringWidth(text);
        }
    }
}
