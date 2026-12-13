package com.teamresourceful.resourcefulbees.client.locator;

import net.minecraft.client.resources.I18n;
import net.minecraft.client.resources.Locale;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.translation.LanguageMap;
import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class BeeLocatorHudTest {
    @Test public void hudDoesNotTrimBeeNameOrCoordinatesToTheBackdrop() throws Exception {
        List<String> trimmed = new ArrayList<>();
        try (InputStream bytes = BeeLocatorClient.class.getResourceAsStream("BeeLocatorClient.class")) {
            assertNotNull(bytes);
            // Inspect the real drawing path without starting Minecraft or requiring an OpenGL context.
            new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM5) {
                @Override public MethodVisitor visitMethod(int access, String name, String descriptor,
                        String signature, String[] exceptions) {
                    return new MethodVisitor(Opcodes.ASM5) {
                        @Override public void visitMethodInsn(int opcode, String owner, String method,
                                String descriptor, boolean itf) {
                            if (owner.equals("net/minecraft/client/gui/FontRenderer") && method.equals("trimStringToWidth")) {
                                trimmed.add(name);
                            }
                        }
                    };
                }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        assertTrue("Locator must draw complete values, but trims text in " + trimmed, trimmed.isEmpty());
    }

    @Test public void legacyNetherWastesUsesTheRealEnglishAndChineseBiomeLabels() throws Exception {
        Bootstrap.register();
        Field current = I18n.class.getDeclaredField("i18nLocale");
        current.setAccessible(true);
        Object previous = current.get(null);
        try {
            Map<String, String> english = installLanguage(current, "en_us");
            assertEquals("Nether Wastes", biomeName("minecraft", "hell"));
            assertEquals("Warped Forest", biomeName("farmers_future_delight", "warped_forest"));
            english.put("biome.minecraft.nether_wastes", "Modern Pack Override");
            assertEquals("Modern Pack Override", biomeName("minecraft", "hell"));
            english.put("biome.minecraft.hell", "Legacy Pack Override");
            assertEquals("Legacy Pack Override", biomeName("minecraft", "hell"));
            english.remove("biome.minecraft.hell");
            english.remove("biome.minecraft.nether_wastes");
            english.remove("biome.farmers_future_delight.nether_wastes");
            assertEquals("Hell", biomeName("minecraft", "hell"));

            installLanguage(current, "zh_cn");
            assertEquals("\u4e0b\u754c\u8352\u5730", biomeName("minecraft", "hell"));
            assertEquals("\u8be1\u5f02\u68ee\u6797", biomeName("farmers_future_delight", "warped_forest"));
        } finally {
            current.set(null, previous);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> installLanguage(Field current, String language) throws Exception {
        Locale locale = new Locale();
        Field properties = Locale.class.getDeclaredField("properties");
        properties.setAccessible(true);
        Map<String, String> translations = (Map<String, String>) properties.get(locale);
        for (String mod : new String[]{"resourcefulbees", "farmers_future_delight"}) {
            String file = "/assets/" + mod + "/lang/" + language + ".lang";
            try (InputStream stream = BeeLocatorHudTest.class.getResourceAsStream(file)) {
                assertNotNull(file, stream);
                translations.putAll(LanguageMap.parseLangFile(stream));
            }
        }
        current.set(null, locale);
        return translations;
    }

    private static String biomeName(String namespace, String path) throws Exception {
        Method name = BeeLocatorClient.class.getDeclaredMethod("biomeName", ResourceLocation.class);
        name.setAccessible(true);
        return (String) name.invoke(null, new ResourceLocation(namespace, path));
    }
}
