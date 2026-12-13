package com.teamresourceful.resourcefulbees.smoke.hivetooltip;

import com.teamresourceful.resourcefulbees.flowhive.TileFlowHive;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Separate reobfuscated client-only probe; no input, world or gameplay patch. */
@Mod(modid = "rbhivetooltipsmoke", name = "RB Hive Tooltip Smoke", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
public final class HiveTooltipProbe {
    private static final Logger LOG = LogManager.getLogger("RB112 Hive Tooltip Smoke");
    private boolean ran;

    @Mod.EventHandler public void init(FMLInitializationEvent event) {
        if (System.getProperty("rb.hiveTooltipSmoke.locale") != null) MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void tick(TickEvent.ClientTickEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (event.phase != TickEvent.Phase.END || ran || !(mc.currentScreen instanceof GuiMainMenu)) return;
        ran = true;
        Path game = mc.mcDataDir.toPath().toAbsolutePath().normalize();
        if (!Files.isRegularFile(game.resolve(".rb-hive-tooltip-fixture"))) return;
        try {
            verify(game, mc.gameSettings.language);
        } catch (IOException | RuntimeException | AssertionError | LinkageError e) {
            LOG.error("RB112 HIVE ITEM TOOLTIPS FAIL", e);
        } finally {
            mc.shutdown();
        }
    }

    private static void verify(Path game, String locale) throws IOException {
        String mode = System.getProperty("rb.hiveTooltipSmoke.expect");
        require("baseline".equals(mode) || "parity".equals(mode), "Unknown expectation: " + mode);
        String lang = System.getProperty("rb.hiveTooltipSmoke.locale");
        require(("en_us".equals(lang) || "zh_cn".equals(lang)) && lang.equals(locale), "Unexpected locale: " + locale);
        String menu = I18n.format("menu.singleplayer");
        require(("zh_cn".equals(locale) ? "\u5355\u4eba\u6e38\u620f" : "Singleplayer").equals(menu), "Language resources not loaded: " + menu);

        List<String> report = new ArrayList<>();
        require("1.8".equals(System.getProperty("java.specification.version")), "Expected Java 8");
        require("14.23.5.2859".equals(loaded("forge").getVersion()), "Unexpected Forge version");
        verifyJar(report, game, "resourcefulbees", "resourcefulbees-port.jar");
        verifyJar(report, game, "farmers_future_delight", "farmers-future-delight-9983436.jar");
        report.add("locale=" + locale + " menu.singleplayer=" + menu);
        boolean parity = "parity".equals(mode);
        verifyStack(report, stack("breeder"), parity, "Max Breed Time: 2400 ticks", "Can be upgraded with breed time upgrades.");
        ItemStack hive = stack("flow_hive");
        verifyStack(report, hive, parity, "Collects liquid honey from bees", "Harvest using bottles or pipes", "Capacity: 16000mb");
        Block block = ((ItemBlock) hive.getItem()).getBlock();
        TileFlowHive tile = (TileFlowHive) block.createTileEntity(null, block.getDefaultState());
        IFluidTankProperties[] tanks = tile.tank().getTankProperties();
        require(tanks.length == 1 && tanks[0].getCapacity() == 32000, "Expected the actual 32000 mB tank");
        report.add("flow_hive tankCapacityMb=" + tanks[0].getCapacity());
        report.add("PASS RB112 HIVE ITEM TOOLTIPS " + mode + " " + locale);
        Files.write(game.resolve("hive-tooltip-result.txt"), report, StandardCharsets.UTF_8);
        for (String line : report) LOG.info(line);
    }

    private static ModContainer loaded(String id) {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null, "Missing mod: " + id);
        return mod;
    }

    private static void verifyJar(List<String> report, Path game, String id, String filename) throws IOException {
        ModContainer mod = loaded(id);
        Path jar = mod.getSource().toPath().toRealPath();
        require(jar.equals(game.resolve("mods").resolve(filename).toRealPath()), "Not the staged jar for " + id + ": " + jar);
        report.add("loaded " + id + " " + mod.getVersion() + "=" + jar);
    }

    private static ItemStack stack(String id) {
        ResourceLocation key = new ResourceLocation("resourcefulbees", id);
        Item item = ForgeRegistries.ITEMS.getValue(key);
        require(item instanceof ItemBlock && key.equals(item.getRegistryName()), "Missing block item: " + key);
        return new ItemStack(item);
    }

    private static void verifyStack(List<String> report, ItemStack stack, boolean parity, String... descriptions) {
        List<String> tooltip = stack.getTooltip(null, ITooltipFlag.TooltipFlags.NORMAL);
        List<String> expected = parity ? Stream.of(descriptions).map(line -> TextFormatting.GOLD + line).collect(Collectors.toList())
                : Collections.emptyList();
        String id = stack.getItem().getRegistryName().toString();
        LOG.info("{} normal ItemStack tooltip={}", id, tooltip);
        require(tooltip.size() == 1 + expected.size() && tooltip.subList(1, tooltip.size()).equals(expected), id + " tooltip: " + tooltip);
        report.add(id + " normal ItemStack tooltip=" + tooltip);
        if (parity) report.add(id + " description color=gold");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
