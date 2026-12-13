package local.rb26.hivetooltip;

import com.mojang.logging.LogUtils;
import com.teamresourceful.resourcefulbees.common.blockentities.FlowHiveBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.slf4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Read the original Jar's normal-hover text after the client has loaded the requested language. */
@Mod(value = "rb26_hive_tooltip_reference", dist = Dist.CLIENT)
public final class HiveTooltipReference {
    private static final Logger LOG = LogUtils.getLogger();
    private static final String WORLD = "rb26-hive-tooltip";
    private final long deadline = System.nanoTime() + java.time.Duration.ofSeconds(90).toNanos();
    private boolean opening;
    private boolean ran;

    public HiveTooltipReference() {
        if (System.getProperty("rb.hiveTooltipSmoke.locale") != null) NeoForge.EVENT_BUS.addListener(this::tick);
    }

    private void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (ran) return;
        var game = mc.gameDirectory.toPath().toAbsolutePath().normalize();
        if (!Files.isRegularFile(game.resolve(".rb-hive-tooltip-fixture"))) return;
        try {
            require(System.nanoTime() < deadline, "Fixture world did not load");
            if (!opening) {
                if (!(mc.gui.screen() instanceof TitleScreen title) || mc.gui.overlay() != null) return;
                // In 26.3 the item prototypes/components are not bound at the title screen.
                require(Files.notExists(game.resolve("saves").resolve(WORLD)), "Not a fresh fixture world");
                opening = true;
                mc.createWorldOpenFlows().createFreshLevel(WORLD,
                        new LevelSettings(WORLD, GameType.CREATIVE,
                                new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false),
                                false, WorldDataConfiguration.DEFAULT),
                        new WorldOptions(26346L, false, false),
                        access -> access.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(), title);
                return;
            }
            if (mc.player == null || mc.level == null || mc.getSingleplayerServer() == null) return;
            ran = true;
            require(!mc.getSingleplayerServer().isPublished(), "Refusing a published world");
            String locale = mc.getLanguageManager().getSelected();
            require(locale.equals(System.getProperty("rb.hiveTooltipSmoke.locale")), "Wrong locale: " + locale);
            var mods = ModList.get();
            var rb = mods.getModFileById("resourcefulbees").getFile().getFilePath().toRealPath();
            require(rb.equals(game.resolve("mods/resourcefulbees-2.0.1-alpha.1.jar").toRealPath()), "Not the packaged RB jar: " + rb);
            var report = new ArrayList<String>();
            report.add("loaded resourcefulbees=" + rb);
            String menu = Component.translatable("menu.singleplayer").getString();
            require(("zh_cn".equals(locale) ? "\u5355\u4eba\u6e38\u620f" : "Singleplayer").equals(menu), "Language resources not loaded: " + menu);
            report.add("locale=" + locale + " menu.singleplayer=" + menu);
            verifyStack(mc, report, stack("breeder"), List.of("Max Breed Time: 2400 ticks", "Can be upgraded with breed time upgrades."));
            var hive = stack("flow_hive");
            verifyStack(mc, report, hive, List.of("Collects liquid honey from bees", "Harvest using bottles or pipes", "Capacity: 16000mb"));
            var block = ((BlockItem) hive.getItem()).getBlock();
            var tile = (FlowHiveBlockEntity) ((EntityBlock) block).newBlockEntity(BlockPos.ZERO, block.defaultBlockState());
            var honey = BuiltInRegistries.FLUID.getValue(Identifier.parse("resourcefulbees:honey_fluid_source"));
            require(honey != null, "Missing upstream honey fluid");
            int capacity = tile.fluidHandler().getCapacityAsInt(0, FluidResource.of(honey));
            require(capacity == 32000, "Unexpected real tank capacity: " + capacity);
            report.add("flow_hive tankCapacityMb=" + capacity);
            report.add("PASS RB26 HIVE ITEM TOOLTIPS " + locale);
            Files.write(game.resolve("hive-tooltip-result.txt"), report);
            for (String line : report) LOG.info(line);
        } catch (Exception | AssertionError | LinkageError e) {
            ran = true;
            LOG.error("RB26 HIVE ITEM TOOLTIPS FAIL", e);
        }
        mc.stop();
    }

    private static ItemStack stack(String id) {
        var item = BuiltInRegistries.ITEM.getValue(Identifier.parse("resourcefulbees:" + id));
        var stack = new ItemStack(item);
        require(!stack.isEmpty(), "Missing item " + id);
        return stack;
    }

    private static void verifyStack(Minecraft mc, List<String> report, ItemStack item, List<String> expected) {
        var tooltip = item.getTooltipLines(Item.TooltipContext.of(mc.level, mc.player), mc.player, TooltipFlag.NORMAL);
        var plain = tooltip.stream().map(Component::getString).toList();
        var id = BuiltInRegistries.ITEM.getKey(item.getItem());
        LOG.info("{} normal ItemStack tooltip={}", id, plain);
        require(plain.size() == 1 + expected.size() && plain.subList(1, plain.size()).equals(expected), id + " tooltip: " + plain);
        report.add(id + " normal ItemStack tooltip=" + plain);
        for (Component line : tooltip.subList(1, tooltip.size())) {
            var colorProblem = line.visit((style, text) -> text.isEmpty() || TextColor.GOLD.equals(style.getColor())
                    ? Optional.<String>empty() : Optional.of(text + ": " + style), Style.EMPTY);
            require(colorProblem.isEmpty(), id + " non-gold description span: " + colorProblem);
        }
        report.add(id + " description color=gold");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
