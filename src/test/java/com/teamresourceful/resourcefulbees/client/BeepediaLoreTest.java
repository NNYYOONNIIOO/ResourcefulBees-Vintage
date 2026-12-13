package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextFormatting;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class BeepediaLoreTest {
    @Test public void onlyStockLiteralsAreLocalizedWithoutLosingInheritedStylesOrCredits() throws Exception {
        BundledDefaults defaults = BundledDefaults.load(true, true);
        assertLore(defaults, "kitten_bee", "Cute little baby kitty bee.", "小小的猫咪蜜蜂，真可爱。", TextFormatting.LIGHT_PURPLE);
        assertLore(defaults, "oreo_bee", "A Delicious Bee.", "一只美味的蜜蜂。", TextFormatting.AQUA);
        assertLore(defaults, "starry_bee", "Reach for the stars!", "去摘星星吧！", null);
        assertLore(defaults, "abbee_bee", "Bunny Bun Bun.", "蹦蹦小兔。", null);
    }

    @Test public void preservesEditedTextForeignIdsAndStructuredComponents() {
        assertUntouched("resourcefulbees:oreo_bee", "{\"text\":\"Custom lore.\"}", "Custom lore.");
        assertUntouched("othermod:oreo_bee", "{\"text\":\"A Delicious Bee.\"}", "A Delicious Bee.");
        assertUntouched("resourcefulbees:oreo_bee", "{\"text\":\"A Delicious Bee.\",\"extra\":[\" Or is it?\"]}",
            "A Delicious Bee. Or is it?");
        assertUntouched("resourcefulbees:oreo_bee", "{\"translate\":\"A Delicious Bee.\"}", "A Delicious Bee.");
    }

    private static void assertLore(BundledDefaults defaults, String name, String original, String localized, TextFormatting color) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", name);
        JsonObject raw = defaults.definition(BundledDefaults.Kind.BEE, id).get();
        List<String> english = BeepediaCatalog.beeLore(id, raw, key -> null);
        List<String> chinese = BeepediaCatalog.beeLore(id, raw, key -> {
            assertEquals("gui.resourcefulbees.beepedia.lore." + name, key);
            return localized;
        });
        assertEquals(2, english.size());
        assertEquals(2, chinese.size());
        assertEquals(original, TextFormatting.getTextWithoutFormattingCodes(english.get(0)));
        assertEquals(localized, TextFormatting.getTextWithoutFormattingCodes(chinese.get(0)));
        if (color != null) assertTrue(chinese.get(0).startsWith(color.toString()));
        assertEquals(english.get(1), chinese.get(1));
    }

    private static void assertUntouched(String bee, String line, String expected) {
        JsonObject raw = new JsonParser().parse("{\"resourcefulbees:core/v1\":{\"lore\":[" + line + "]}}").getAsJsonObject();
        List<String> actual = BeepediaCatalog.beeLore(new ResourceLocation(bee), raw, key -> {
            throw new AssertionError("Non-stock text asked for a translation: " + key);
        });
        assertEquals(1, actual.size());
        assertEquals(expected, TextFormatting.getTextWithoutFormattingCodes(actual.get(0)));
    }
}
