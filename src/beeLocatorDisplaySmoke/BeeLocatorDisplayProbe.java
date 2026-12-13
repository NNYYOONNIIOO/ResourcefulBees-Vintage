package local.rb112.locatordisplay;

import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.client.RenderResourcefulBee;
import com.teamresourceful.resourcefulbees.locator.BeeLocatorItem;
import com.teamresourceful.resourcefulbees.locator.LocatorBinding;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiSlot;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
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
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderLivingEvent;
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
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Witness production draw events; never call the camera helper or construct a preview or binding. */
@Mod(modid = BeeLocatorDisplayProbe.ID, name = "RB Locator Display Witness", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
public final class BeeLocatorDisplayProbe {
    static final String ID = "rblocator_display_smoke";
    private static final String WORLD = "RBLocatorDisplaySmoke";
    private static final String PROPERTY = "rb112.locatorDisplay.runId";
    private static final String SCREEN = "com.teamresourceful.resourcefulbees.client.locator.GuiBeeLocator";
    private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final ResourceLocation ICY = new ResourceLocation("resourcefulbees", "icy_bee");
    private static final int SAMPLES = GL15.GL_SAMPLES_PASSED;
    private enum Stage { START, JOIN, ITEM, OPENED, ROW_FULL, SCROLL, ROW_CLIPPED, SELECT, WAIT_BOUND, HUD, FINISH, DONE }

    private final String runId = System.getProperty(PROPERTY, "");
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
    private final List<Map<String, Object>> frames = new ArrayList<>();
    private final Map<String, Object> result = new LinkedHashMap<>();
    private final IntBuffer clip = BufferUtils.createIntBuffer(16);
    private final FloatBuffer modelView = BufferUtils.createFloatBuffer(16);
    private Stage stage = Stage.START;
    private Future<?> setup;
    private GuiScreen chooser;
    private GuiSlot list;
    private int coal, icy, query;
    private EntityLivingBase drawing;
    private Map<String, Object> observation;

    @Mod.EventHandler public void init(FMLInitializationEvent event) {
        if (!runId.isEmpty()) MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || stage == Stage.DONE) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(System.nanoTime() < deadline, "Timed out in " + stage);
            if (mc.currentScreen instanceof GuiIngameMenu) mc.displayGuiScreen(null);
            switch (stage) {
                case START:
                    if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                    runtime(mc);
                    result.put("gpu", GL11.glGetString(GL11.GL_RENDERER));
                    mc.gameSettings.pauseOnLostFocus = false;
                    mc.gameSettings.setSoundLevel(SoundCategory.MASTER, 0F);
                    mc.gameSettings.renderDistanceChunks = 3;
                    mc.gameSettings.limitFramerate = 30;
                    mc.gameSettings.guiScale = 2;
                    stage = Stage.JOIN;
                    mc.launchIntegratedServer(WORLD, WORLD,
                            new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT)
                                    .setGeneratorOptions("3;minecraft:bedrock,2*minecraft:dirt,minecraft:grass;12;"));
                    return;
                case JOIN:
                    if (mc.player == null || mc.world == null) return;
                    require(mc.getConnection().getNetworkManager().isLocalChannel(), "No integrated player connection");
                    MinecraftServer server = mc.getIntegratedServer();
                    UUID user = mc.player.getUniqueID();
                    setup = server.addScheduledTask(() -> giveLocator(server, user));
                    stage = Stage.ITEM;
                    return;
                case ITEM:
                    if (!setup.isDone()) return;
                    setup.get();
                    if (!(mc.player.getHeldItemMainhand().getItem() instanceof BeeLocatorItem)) return;
                    require(LocatorBinding.read(mc.player.getHeldItemMainhand()) == null, "Expected unbound item");
                    require(mc.playerController.processRightClick(mc.player, mc.world, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS,
                            "Real mainhand locator use did not succeed");
                    stage = Stage.OPENED;
                    return;
                case OPENED:
                    if (mc.currentScreen == null || !SCREEN.equals(mc.currentScreen.getClass().getName())) return;
                    chooser = mc.currentScreen;
                    List<?> offered = (List<?>) field(chooser, "bees");
                    list = (GuiSlot) field(chooser, "list");
                    coal = offered.indexOf(COAL);
                    icy = offered.indexOf(ICY);
                    require(coal >= 0 && icy >= 0 && list.getAmountScrolled() == 0, "Missing actual cold-world choices");
                    result.put("offered", offered.stream().map(Object::toString).toArray(String[]::new));
                    stage = Stage.ROW_FULL;
                    return;
                case SCROLL:
                    // Call the real list scroll path; after 16 px past the coal row origin, the icon is 10 px above top.
                    list.scrollBy(coal * list.getSlotHeight() + 16 - list.getAmountScrolled());
                    require(rowY(coal) == list.top - 10, "Native scroll clamp made the planned partial row unreachable");
                    stage = Stage.ROW_CLIPPED;
                    return;
                case SELECT:
                    int x = rowX() + 38, y = rowY(icy) + 10;
                    require(y >= list.top && y < list.bottom && list.getSlotIndexFromScreenCoords(x, y) == icy,
                            "The planned selection must hit the actual Icy row");
                    ReflectionHelper.findMethod(list.getClass(), "elementClicked", "func_148144_a",
                            int.class, boolean.class, int.class, int.class).invoke(list, icy, false, x, y);
                    GuiButton search = (GuiButton) field(chooser, "search");
                    require(search.enabled, "Actual locator selection did not enable Search");
                    ReflectionHelper.findMethod(GuiScreen.class, "mouseClicked", "func_73864_a", int.class, int.class, int.class)
                            .invoke(chooser, search.x + 10, search.y + 10, 0);
                    require(mc.currentScreen == null, "Search button did not close the chooser");
                    result.put("action", "mainhand-use -> cold-world server chooser -> native scroll -> Icy row hit -> Search button");
                    stage = Stage.WAIT_BOUND;
                    return;
                case WAIT_BOUND:
                    LocatorBinding binding = LocatorBinding.read(mc.player.getHeldItemMainhand());
                    if (binding == null) return;
                    require(ICY.equals(binding.bee) && Biomes.ICE_PLAINS.getRegistryName().equals(binding.biome)
                            && binding.dimension == 0, "Actual world search returned a wrong binding");
                    result.put("binding_biome", binding.biome.toString());
                    result.put("binding_bee", binding.bee.toString());
                    result.put("binding_pos", new int[]{binding.position.getX(), binding.position.getY(), binding.position.getZ()});
                    stage = Stage.HUD;
                    return;
                case FINISH:
                    finish(mc, null);
                    return;
                default:
            }
        } catch (Exception | AssertionError error) { finish(mc, error); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public void before(RenderLivingEvent.Pre<?> event) {
        ResourceLocation expected = stage == Stage.HUD ? ICY : stage == Stage.ROW_FULL || stage == Stage.ROW_CLIPPED ? COAL : null;
        if (expected == null || observation != null || !(event.getRenderer() instanceof RenderResourcefulBee)) return;
        Minecraft mc = Minecraft.getMinecraft();
        EntityLivingBase bee = event.getEntity();
        if (!expected.equals(EntityList.getKey(bee)) || mc.world == null || mc.world.getEntityByID(bee.getEntityId()) == bee
                || (stage == Stage.HUD ? mc.currentScreen != null : mc.currentScreen != chooser)) return;
        observation = new LinkedHashMap<>();
        observation.put("bee", expected.toString());
        observation.put("renderer", event.getRenderer().getClass().getName());
        observation.put("entity_box", new float[]{bee.width, bee.height});
        if (GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)) {
            GL11.glGetInteger(GL11.GL_SCISSOR_BOX, clip);
            observation.put("scissor", new int[]{clip.get(0), clip.get(1), clip.get(2), clip.get(3)});
        }
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, modelView);
        float[] matrix = new float[16];
        for (int i = 0; i < matrix.length; i++) matrix[i] = modelView.get(i);
        observation.put("modelview", matrix);
        // Samples inside this registered renderer only, not surrounding GUI text/background. Don't touch another query.
        if (GL15.glGetQueryi(SAMPLES, GL15.GL_CURRENT_QUERY) == 0) {
            query = GL15.glGenQueries();
            drawing = bee;
            GL15.glBeginQuery(SAMPLES, query);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST) public void after(RenderLivingEvent.Post<?> event) {
        if (query == 0 || event.getEntity() != drawing) return;
        GL15.glEndQuery(SAMPLES);
        observation.put("samples_passed", GL15.glGetQueryObjecti(query, GL15.GL_QUERY_RESULT));
        GL15.glDeleteQueries(query);
        query = 0;
        drawing = null;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public void draw(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (event.getGui() != chooser || (stage != Stage.ROW_FULL && stage != Stage.ROW_CLIPPED)) return;
        capture(stage == Stage.ROW_FULL ? "row-full" : "row-clipped", stage == Stage.ROW_FULL ? Stage.SCROLL : Stage.SELECT);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public void overlay(RenderGameOverlayEvent.Post event) {
        if (stage == Stage.HUD && event.getType() == RenderGameOverlayEvent.ElementType.ALL
                && Minecraft.getMinecraft().currentScreen == null) capture("hud-bound", Stage.FINISH);
    }

    private void capture(String name, Stage next) {
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(query == 0, "Renderer did not reach Post");
            Map<String, Object> frame = new LinkedHashMap<>();
            frame.put("name", name);
            frame.put("framebuffer", new int[]{mc.displayWidth, mc.displayHeight});
            frame.put("gui_scale", new ScaledResolution(mc).getScaleFactor());
            if (stage != Stage.HUD) {
                frame.put("list_bounds", new int[]{list.top, list.bottom});
                frame.put("row_origin", new int[]{rowX(), rowY(coal)});
                frame.put("scroll", list.getAmountScrolled());
            }
            frame.put("draw", observation);
            require(ImageIO.write(ScreenShotHelper.createScreenshot(mc.displayWidth, mc.displayHeight, mc.getFramebuffer()),
                    "png", Paths.get(name + ".png").toFile()), "PNG writer unavailable");
            frames.add(frame);
            observation = null;
            stage = next;
        } catch (IOException | AssertionError error) { finish(mc, error); }
    }

    private int rowX() { return list.left + list.width / 2 - list.getListWidth() / 2 + 4; }
    private int rowY(int index) { return list.top + 6 + list.headerPadding + index * list.getSlotHeight() - list.getAmountScrolled(); }

    private static Object field(Object object, String name) throws ReflectiveOperationException {
        Field field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    private static void giveLocator(MinecraftServer server, UUID id) {
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(id);
        require(player != null && player.getServerWorld().getBiomeProvider().isFixedBiome()
                && player.getServerWorld().getBiomeProvider().getFixedBiome() == Biomes.ICE_PLAINS,
                "Expected the native fixed Ice Plains provider");
        player.world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        ItemStack item = new ItemStack(ForgeRegistries.ITEMS.getValue(BeeLocatorItem.ID));
        int slot = player.inventory.currentItem;
        player.inventory.setInventorySlotContents(slot, item);
        player.connection.sendPacket(new SPacketSetSlot(-2, slot, item));
    }

    private static void runtime(Minecraft mc) throws IOException {
        require(!FMLLaunchHandler.isDeobfuscatedEnvironment() && "1.8".equals(System.getProperty("java.specification.version"))
                && "14.23.5.2859".equals(ForgeVersion.getVersion()), "Expected stock SRG Forge 2859 / Java 8");
        Path modsPath = mc.mcDataDir.toPath().resolve("mods");
        Map<String, ModContainer> mods = Loader.instance().getIndexedModList();
        mod(mods, modsPath, "resourcefulbees", "resourcefulbees.jar");
        require("1.7.1".equals(mod(mods, modsPath, "farmers_future_delight", "farmers-future-delight-9983436.jar").getVersion()),
                "Expected FFD 1.7.1");
        mod(mods, modsPath, ID, "rb-locator-display-probe.jar");
    }

    private static ModContainer mod(Map<String, ModContainer> mods, Path dir, String id, String jar) throws IOException {
        ModContainer mod = mods.get(id);
        require(mod != null && Files.isSameFile(dir.resolve(jar), mod.getSource().toPath()), "Wrong mod source for " + id);
        return mod;
    }

    private void finish(Minecraft mc, Throwable error) {
        if (error != null) FMLLog.log.error("Locator Display stopped in " + stage, error);
        if (query != 0) {
            GL15.glEndQuery(SAMPLES);
            GL15.glDeleteQueries(query);
            query = 0;
        }
        result.put("run_id", runId);
        result.put("frames", frames);
        result.put("stage", stage.name());
        if (error != null) result.put("error", error.toString());
        stage = Stage.DONE;
        try { Files.write(Paths.get("locator-display-result.json"), new Gson().toJson(result).getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW); }
        catch (IOException failure) { FMLLog.log.error("Could not publish Locator Display witness", failure); }
        MinecraftForge.EVENT_BUS.unregister(this);
        mc.shutdown();
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
