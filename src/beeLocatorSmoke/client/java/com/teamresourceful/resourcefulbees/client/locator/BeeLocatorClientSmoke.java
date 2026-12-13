package com.teamresourceful.resourcefulbees.client.locator;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.locator.BeeLocatorItem;
import com.teamresourceful.resourcefulbees.locator.LocatorBinding;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Biomes;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.SPacketSetSlot;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Actual client/Forge local play and GL rendering; launched only on the isolated test desktop. */
@Mod(modid = BeeLocatorClientSmoke.ID, name = "Resourceful Bees Locator client smoke", version = "1",
        clientSideOnly = true, dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
public final class BeeLocatorClientSmoke {
    static final String ID = "rblocator_client_smoke";
    private static final String WORLD = "RBLocatorClientSmoke";
    private static final String TEXT = "tooltip.resourcefulbees.bee_locator.";
    private static final ResourceLocation ZOMBEE = PortContent.id("zombee_bee");
    private static final BlockPos ORIGIN = new BlockPos(8, 70, 8), TARGET = new BlockPos(-40, 70, -40);
    private final boolean srg = Boolean.getBoolean("resourcefulbees.locatorSmoke.clientRelease");
    private final boolean read = Boolean.getBoolean("resourcefulbees.locatorSmoke.clientRead");
    private final String phase = read ? "READ" : "WRITE";
    private final Path result = Paths.get("bee-locator-client-" + (read ? "read" : "write") + ".txt");
    private final List<String> rows = new ArrayList<>();
    private final long expires = System.nanoTime() + TimeUnit.SECONDS.toNanos(160);
    private enum Stage { START, JOIN, ITEM, BASELINE, OPEN, CHOOSER, SEARCH, HUD, SAVE, RELOADED, DONE }
    private Stage stage = Stage.START;
    private Future<?> setup;
    private boolean sawSearching;

    @Mod.EventHandler public void init(FMLInitializationEvent event) {
        if (Boolean.getBoolean("resourcefulbees.locatorSmoke.client")) MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || stage == Stage.DONE) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(System.nanoTime() < expires, "Timed out in " + stage + ": " + (mc.player == null ? "no player"
                    : playerBlock(mc).toString() + " holding " + offhand(mc)) + ", screen=" + mc.currentScreen);
            if (mc.currentScreen instanceof GuiIngameMenu) mc.displayGuiScreen(null);
            switch (stage) {
                case START:
                    if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                    verifyRuntime(mc);
                    mc.gameSettings.pauseOnLostFocus = false;
                    mc.gameSettings.setSoundLevel(SoundCategory.MASTER, 0F);
                    mc.gameSettings.renderDistanceChunks = 3;
                    mc.gameSettings.limitFramerate = 30;
                    mc.gameSettings.guiScale = 2;
                    if (read) require(Files.isRegularFile(Paths.get("saves", WORLD, "level.dat")), "Missing saved integrated world");
                    stage = read ? Stage.RELOADED : Stage.JOIN;
                    enter(mc);
                    return;
                case JOIN:
                    if (mc.player == null || mc.world == null) return;
                    MinecraftServer server = mc.getIntegratedServer();
                    UUID owner = mc.player.getUniqueID();
                    setup = server.addScheduledTask(() -> stageWorld(server, owner));
                    stage = Stage.ITEM;
                    return;
                case ITEM:
                    if (!setup.isDone()) return;
                    setup.get();
                    if (!ORIGIN.equals(playerBlock(mc)) || !(offhand(mc).getItem() instanceof BeeLocatorItem)) return;
                    require(mc.getConnection().getNetworkManager().isLocalChannel(), "Not connected to the real integrated server");
                    require("Bee Locator".equals(offhand(mc).getDisplayName()) && tooltip(mc, "not_searching"), "Missing idle client item title/tooltip");
                    require(!ORIGIN.equals(mc.player.getPosition()), "Fixture must distinguish legacy rounding from floored X/Z");
                    stage = Stage.BASELINE;
                    return;
                case OPEN:
                    require(mc.playerController.processRightClick(mc.player, mc.world, EnumHand.OFF_HAND) == EnumActionResult.SUCCESS,
                            "Client item use did not succeed");
                    stage = Stage.CHOOSER;
                    return;
                case CHOOSER:
                    if (!(mc.currentScreen instanceof GuiBeeLocator)) return;
                    select(mc.currentScreen);
                    record("Client use opened the real server-fed offhand chooser; selected Zombee through its button");
                    stage = Stage.SEARCH;
                    return;
                case SEARCH:
                    if (tooltip(mc, "searching")) sawSearching = true;
                    LocatorBinding binding = LocatorBinding.read(offhand(mc));
                    if (binding == null || BeeLocatorClient.isSearching(offhand(mc))) return;
                    checkBinding(binding);
                    require(sawSearching && tooltip(mc, "position", -40, 70, -40), "Missing pending/completed client tooltips");
                    record("The actual client received transient search state, then a vanilla inventory update for " + binding.position);
                    stage = Stage.HUD;
                    return;
                case SAVE:
                    // The normal client shutdown path saves the world. A separate JVM reopens it.
                    finish(mc, true, null);
                    return;
                case RELOADED:
                    if (mc.player == null || mc.world == null || offhand(mc).isEmpty()) return;
                    require(mc.getConnection().getNetworkManager().isLocalChannel(), "Saved world did not reopen on the integrated server");
                    checkBinding(LocatorBinding.read(offhand(mc)));
                    require(!BeeLocatorClient.isSearching(offhand(mc)) && tooltip(mc, "position", -40, 70, -40), "Saved client binding did not return");
                    record("Quit/save and actual integrated world reload restored the offhand binding without a search marker");
                    finish(mc, true, null);
                    return;
                default:
            }
        } catch (Exception | AssertionError error) { finish(mc, false, error); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public void overlay(RenderGameOverlayEvent.Post event) {
        if (event.getType() != RenderGameOverlayEvent.ElementType.ALL) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.currentScreen != null || (stage != Stage.BASELINE && stage != Stage.HUD)) return;
        try {
            BufferedImage png = ScreenShotHelper.createScreenshot(mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
            int scale = new ScaledResolution(mc).getScaleFactor();
            int pixels = 0;
            for (int y = 5 * scale; y < 15 * scale; y++) for (int x = 45 * scale; x < 149 * scale; x++) {
                if ((png.getRGB(x, y) & 0xFFFFFF) == 0x1DB954) pixels++;
            }
            boolean bound = stage == Stage.HUD;
            ImageIO.write(png, "png", Paths.get(bound ? "locator-hud-bound.png" : "locator-hud-idle.png").toFile());
            require(bound ? pixels > 0 : pixels == 0, "Unexpected Locator HUD title pixels: " + pixels);
            if (bound) record("Actual GL overlay drew the green bee label (" + pixels + " title-color pixels; 0 when unbound)");
            stage = bound ? Stage.SAVE : Stage.OPEN;
        } catch (Exception | AssertionError error) { finish(mc, false, error); }
    }

    private void verifyRuntime(Minecraft mc) throws IOException {
        require(FMLLaunchHandler.isDeobfuscatedEnvironment() != srg, "Unexpected Forge mapping environment");
        if (srg) {
            require("1.8".equals(System.getProperty("java.specification.version")) && "14.23.5.2859".equals(ForgeVersion.getVersion()),
                    "Expected Java 8 and Forge 14.23.5.2859 in the SRG client");
            Path staged = mc.mcDataDir.toPath().resolve("mods");
            Map<String, ModContainer> mods = Loader.instance().getIndexedModList();
            ModContainer ffd = mods.get(ResourcefulBees.FFD_MOD_ID);
            requireStaged(ffd, staged, "farmers-future-delight-9983436.jar");
            require("1.7.1".equals(ffd.getVersion()), "Expected FFD 1.7.1");
            requireStaged(mods.get(ResourcefulBees.MOD_ID), staged, "resourcefulbees.jar");
            requireStaged(mods.get(ID), staged, "bee-locator-client-srg.jar");
        }
        record("Runtime: " + (srg ? "srg" : "mapped") + "; Forge " + ForgeVersion.getVersion()
                + (srg ? "; staged RB release, FFD 9983436 / 1.7.1 and SRG probe" : ""));
    }

    private static void requireStaged(ModContainer mod, Path stage, String file) throws IOException {
        require(mod != null && Files.isSameFile(stage.resolve(file), mod.getSource().toPath()), "Wrong mod source for " + file);
    }

    private static void enter(Minecraft mc) {
        mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT));
    }

    private static void stageWorld(MinecraftServer server, UUID owner) {
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(owner);
        require(player != null, "No actual integrated player");
        WorldServer world = player.getServerWorld();
        require(world.getBiomeProvider().isFixedBiome() && world.getBiomeProvider().getFixedBiome() == Biomes.PLAINS,
                "Expected the real flat Plains provider");
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            Biome biome = x == -3 && z == -3 ? Biomes.PLAINS : Biomes.OCEAN;
            Arrays.fill(world.getChunkProvider().provideChunk(x, z).getBiomeArray(), (byte) Biome.getIdForBiome(biome));
        }
        player.capabilities.isFlying = true;
        player.sendPlayerAbilities();
        player.connection.setPlayerLocation(8.5, 70, 8.5, 0F, 0F);
        ItemStack locator = new ItemStack(ForgeRegistries.ITEMS.getValue(BeeLocatorItem.ID));
        player.inventory.setInventorySlotContents(40, locator);
        player.connection.sendPacket(new SPacketSetSlot(-2, 40, locator));
    }

    private static void select(GuiScreen screen) throws ReflectiveOperationException {
        List<?> choices = (List<?>) field(screen, "bees");
        int index = choices.indexOf(ZOMBEE);
        require(index >= 0 && !choices.contains(PortContent.id("emerald_bee")), "Actual client received the wrong Plains choices");
        Object list = field(screen, "list");
        Method selected = ReflectionHelper.findMethod(list.getClass(), "elementClicked", "func_148144_a",
                int.class, boolean.class, int.class, int.class);
        selected.invoke(list, index, false, 0, 0);
        GuiButton search = (GuiButton) field(screen, "search");
        require(search.enabled, "Actual selection did not enable Search");
        Method click = ReflectionHelper.findMethod(screen.getClass(), "actionPerformed", "func_146284_a", GuiButton.class);
        click.invoke(screen, search);
    }

    private static Object field(Object object, String name) throws ReflectiveOperationException {
        Field field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    private static BlockPos playerBlock(Minecraft mc) { return new BlockPos(mc.player.posX, mc.player.posY, mc.player.posZ); }

    private static ItemStack offhand(Minecraft mc) { return mc.player.getHeldItemOffhand(); }

    private static boolean tooltip(Minecraft mc, String suffix, Object... args) {
        String expected = I18n.format(TEXT + suffix, args);
        return offhand(mc).getTooltip(mc.player, ITooltipFlag.TooltipFlags.NORMAL).stream()
                .map(TextFormatting::getTextWithoutFormattingCodes).anyMatch(expected::equals);
    }

    private static void checkBinding(LocatorBinding binding) {
        require(binding != null && TARGET.equals(binding.position) && ZOMBEE.equals(binding.bee) && binding.dimension == 0
                && "minecraft:overworld".equals(binding.dimensionName) && Biomes.PLAINS.getRegistryName().equals(binding.biome),
                "Client binding mismatch: " + (binding == null ? "missing" : binding.position + " " + binding.biome));
        require(binding.distance(ORIGIN) == 96, "Wrong horizontal distance");
    }

    private void record(String row) {
        rows.add(row);
        FMLLog.log.info("[locator client] {}", row);
    }

    private void finish(Minecraft mc, boolean passed, Throwable error) {
        stage = Stage.DONE;
        if (error != null) FMLLog.log.error("Locator client smoke failed", error);
        record(passed ? "PASS RB112 LOCATOR CLIENT " + phase : "FAIL RB112 LOCATOR CLIENT " + phase + ": " + error);
        try { Files.write(result, rows, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW); }
        catch (IOException io) { FMLLog.log.error("Could not write locator client evidence", io); }
        MinecraftForge.EVENT_BUS.unregister(this);
        mc.shutdown();
    }

    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
