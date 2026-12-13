package com.teamresourceful.resourcefulbees.smoke.assets;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/** Independent client only: read the real inventory tooltip after the release resource reload. */
@Mod(modid = "rbassettooltipsmoke", name = "RB Machine Tooltip Smoke", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
public final class MachineTooltipProbe {
    private static final Logger LOG = LogManager.getLogger("RB112 Machine Tooltip Smoke");
    private static final String GEN = "block.resourcefulbees.generator.tooltip.info";
    private static final String BEECON = "block.resourcefulbees.beecon.tooltip.info";
    private static final String REFERENCE_EN_GEN = "Generates RF using honey";
    private static final String REFERENCE_EN_BEECON = "Consumes honey, grants bees safety.";
    private static final String REFERENCE_EN_RANGE = "[Prevents bees from teleporting in effect range]";
    private boolean ran;

    @Mod.EventHandler public void init(FMLInitializationEvent event) { MinecraftForge.EVENT_BUS.register(this); }

    @SubscribeEvent public void tick(TickEvent.ClientTickEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (event.phase != TickEvent.Phase.END || ran || !(mc.currentScreen instanceof GuiMainMenu)) return;
        ran = true;
        try {
            verify(mc.gameSettings.language);
        } catch (IOException | RuntimeException | AssertionError | LinkageError e) {
            LOG.error("RB112 MACHINE TOOLTIPS FAIL", e);
        } finally {
            mc.shutdown();
        }
    }

    private static void verify(String locale) throws IOException {
        String mode = System.getProperty("rb.assetTooltipSmoke.expected", "parity");
        require("baseline".equals(mode) || "parity".equals(mode), "Unknown probe expectation: " + mode);
        boolean baseline = "baseline".equals(mode);
        String lang = System.getProperty("rb.assetTooltipSmoke.locale", "en_us");
        require(lang.equals(locale) && ("en_us".equals(locale) || "zh_cn".equals(locale)), "Unexpected locale: " + locale);
        boolean chinese = "zh_cn".equals(locale);
        String gen = original(GEN, chinese ? "用蜂蜜瓶产出RF能量。" : REFERENCE_EN_GEN);
        String beecon = original(BEECON, chinese ? "消耗蜂蜜, 换取蜜蜂们的安全。" : REFERENCE_EN_BEECON);
        String range = original(BEECON + ".1", chinese ? "[在有效范围内防止蜜蜂传送]" : REFERENCE_EN_RANGE);
        List<String> originalLines = Arrays.asList(gen, beecon, range);
        List<String> report = new ArrayList<>();
        verifyStack(report, "honey_generator", originalLines, baseline ? new String[0] : new String[]{TextFormatting.GOLD + gen});
        verifyStack(report, "ender_beecon", originalLines, baseline ? new String[0] : new String[]{
                TextFormatting.LIGHT_PURPLE + beecon, TextFormatting.LIGHT_PURPLE + range});
        verifyStack(report, "honey_pot", originalLines);
        List<String> smoker = verifyStack(report, "smoker", originalLines);
        require(smoker.contains(TextFormatting.GOLD + I18n.format("item.resourcefulbees.smoker.tooltip")),
                "Expected existing smoker tooltip as a positive control");
        String pass = "PASS RB112 MACHINE TOOLTIPS " + mode + " " + locale + ": original keys, generator, beecon, honey pot, smoker";
        report.add(pass);
        Files.write(Paths.get("machine-tooltip-result.txt"), report, StandardCharsets.UTF_8);
        for (String line : report) LOG.info(line);
    }

    private static String original(String key, String expected) {
        String actual = I18n.format(key);
        require(I18n.hasKey(key) && expected.equals(actual), key + " should resolve to " + expected + ", got " + actual);
        return actual;
    }

    private static List<String> verifyStack(List<String> report, String id, List<String> knownLines, String... expected) {
        Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation("resourcefulbees", id));
        require(item != null, "Missing item: " + id);
        List<String> tooltip = new ItemStack(item).getTooltip(null, ITooltipFlag.TooltipFlags.NORMAL);
        require(!tooltip.isEmpty(), "Missing tooltip: " + id);
        List<String> actual = tooltip.stream().filter(line -> knownLines.contains(TextFormatting.getTextWithoutFormattingCodes(line)))
                .collect(Collectors.toList());
        require(actual.equals(Arrays.asList(expected)), id + " machine lines differ: " + tooltip);
        report.add(id + " tooltip=" + tooltip);
        return tooltip;
    }

    private static void require(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }
}
