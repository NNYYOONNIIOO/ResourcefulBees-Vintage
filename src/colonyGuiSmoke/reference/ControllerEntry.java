package local.rb26.controller;

import com.google.gson.GsonBuilder;
import com.mojang.blaze3d.platform.InputConstants;
import com.teamresourceful.resourcefulbees.client.screen.ColonyControllerScreen;
import com.teamresourceful.resourcefulbees.common.blockentities.ColonyControllerBlockEntity;
import com.teamresourceful.resourcefulbees.common.blocks.ColonyControllerBlock;
import com.teamresourceful.resourcefulbees.common.entities.entity.ResourcefulBee;
import com.teamresourceful.resourcefulbees.common.lib.constants.ColonyConstants;
import com.teamresourceful.resourcefulbees.common.logistics.ColonyCourierSnapshot;
import com.teamresourceful.resourcefulbees.common.logistics.ColonyRouteSnapshot;
import com.teamresourceful.resourcefulbees.common.logistics.CourierEndpoint;
import com.teamresourceful.resourcefulbees.common.logistics.CourierFilter;
import com.teamresourceful.resourcefulbees.common.logistics.CourierResourceType;
import com.teamresourceful.resourcefulbees.common.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.common.logistics.CourierRouteExecutionMode;
import com.teamresourceful.resourcefulbees.common.menus.ColonyControllerMenu;
import com.teamresourceful.resourcefulbees.common.registries.minecraft.ModBlocks;
import com.teamresourceful.resourcefulbees.common.registries.minecraft.ModItems;
import earth.terrarium.olympus.client.components.buttons.Button;
import earth.terrarium.olympus.client.components.compound.LayoutWidget;
import earth.terrarium.olympus.client.components.dropdown.DropdownState;
import earth.terrarium.olympus.client.components.string.TextWidget;
import earth.terrarium.olympus.client.ui.Overlay;
import earth.terrarium.olympus.client.ui.context.ContextMenu;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.FutureTask;

/** Native Controller capture in a private integrated world. */
@Mod(value = "rb26_controller_entry", dist = Dist.CLIENT)
public final class ControllerEntry {
    private static final String WORLD = "rb26-controller-fixture";
    private static final long SEED = 9963505L;
    private static final int SCALE = 2, CANVAS_WIDTH = 256, CANVAS_HEIGHT = 300;
    static final UUID BEE = new UUID(0xBEEL, 1);
    private static final Identifier BEE_TYPE = Identifier.parse("resourcefulbees:courier_bee");
    private static final Map<String, String> PINS = Map.of("minecraft", "26.3", "neoforge", "26.3.0.46-beta",
            "resourcefulbees", "2.0.1-alpha.1", "olympus", "1.9.5", "jei", "31.9.0.56");

    enum Scene {
        OVERVIEW("01-overview-empty.png", 0), ROUTES("02-routes-empty.png", 1), COURIERS("03-couriers-empty.png", 2),
        AUTOMATIC("04-courier-automatic.png", 2), ACTIVE_ROUTES("05-routes-unscrolled.png", 1),
        ROUTE_POPUP("06-route-dropdown-scrolled.png", 1), ROUTE_ACTIONS("07-route-actions-scrolled.png", 1),
        ROUTE_CONFIRM("08-route-confirmation.png", 1), PREFERRED_POPUP("09-manual-preferred-route-dropdown.png", 2),
        COURIER_MANUAL("10-courier-manual-synced.png", 2), UPGRADES("11-upgrades-before.png", 3),
        UPGRADES_SYNCED("12-upgrades-synced.png", 3), REOPENED("13-reopened-overview.png", 0);

        final String png;
        final int tab;

        Scene(String png, int tab) {
            this.png = png;
            this.tab = tab;
        }

        boolean requiresRoutes() {
            return ordinal() >= AUTOMATIC.ordinal();
        }

        boolean isJourney() {
            return ordinal() >= ROUTE_POPUP.ordinal() && ordinal() <= ROUTE_CONFIRM.ordinal();
        }

        boolean isContinuation() { return this == PREFERRED_POPUP || this == COURIER_MANUAL || this == UPGRADES_SYNCED || this == REOPENED; }
    }

    record Box(int x, int y, int w, int h) {
        List<Integer> coordinates() { return List.of(x, y, w, h); }

        Box intersect(Box other) {
            int left = Math.max(x, other.x), top = Math.max(y, other.y);
            return new Box(left, top, Math.max(0, Math.min(x + w, other.x + other.w) - left),
                    Math.max(0, Math.min(y + h, other.y + other.h) - top));
        }
    }

    record Ink(Box bounds, int rgb) {}

    private final long started = System.nanoTime();
    private final Map<String, Object> receipt = new LinkedHashMap<>();
    private final Map<String, Object> screenshots = new LinkedHashMap<>();
    private final Map<String, String> nativeUnavailable = new LinkedHashMap<>();
    private Path game;
    private List<Scene> requested;
    private Field widgetText, routeSelection, courierSelection, overlayBackground;
    private int width, height, frames, foregroundAt, readyAt = -1, activeTab, cursorX, cursorY;
    private boolean created, saving, finished;
    private FutureTask<BlockPos> placement;
    private FutureTask<Void> opening;
    private FutureTask<Void> seeded;
    private ColonyControllerScreen rendered;
    private Screen foreground;
    private ControllerJourney journey;
    private ControllerContinuation continuation;

    public ControllerEntry() {
        if (System.getProperty("rb26.controller.game") != null) {
            NeoForge.EVENT_BUS.addListener(this::tick);
            NeoForge.EVENT_BUS.addListener(this::beforeRender);
            NeoForge.EVENT_BUS.addListener(this::afterRender);
        }
    }

    static void require(boolean condition, String why) {
        if (!condition) throw new IllegalStateException(why);
    }

    static void trace(String message) {
        System.out.println("RB26CONTROLLER [" + Thread.currentThread().getName() + "] " + message);
    }

    static Field pinnedField(Class<?> type, String name) throws NoSuchFieldException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private void initialize(Minecraft mc) throws Exception {
        Path actual = mc.gameDirectory.toPath().toRealPath();
        require(actual.equals(Path.of(System.getProperty("rb26.controller.game")).toRealPath())
                        && Files.isRegularFile(actual.resolve(".rb26-controller-fixture"))
                        && !Files.exists(actual.resolve("saves").resolve(WORLD))
                        && !Files.exists(actual.resolve("controller-entry.json"))
                        && !Files.exists(actual.resolve("screenshots")),
                "Expected the fresh private Controller fixture directory");
        game = actual;
        String profile = System.getProperty("rb26.controller.profile", "");
        require(profile.equals("full") || profile.equals("compact"), "Missing capture profile");
        width = profile.equals("full") ? 1024 : 854;
        height = profile.equals("full") ? 768 : 480;
        List<String> ids = List.of(System.getProperty("rb26.controller.scenes", "01,02,03,04,05,11").split(",", -1));
        requested = Arrays.stream(Scene.values()).filter(scene -> ids.contains(scene.png.substring(0, 2))).toList();
        require(requested.size() == ids.size(), "Expected unique scene IDs from 01 through 13");
        boolean followup = requested.stream().anyMatch(Scene::isContinuation);
        if (followup || requested.stream().anyMatch(Scene::isJourney)) {
            overlayBackground = pinnedField(Overlay.class, "background");
            journey = new ControllerJourney(this, followup ? Scene.ROUTE_CONFIRM : requested.stream().filter(Scene::isJourney).toList().getLast());
            receipt.put("nativeActions", journey.actions);
            if (followup) {
                continuation = new ControllerContinuation(this, journey);
                journey.actions.put("continuation", continuation.actions);
            }
        }
        // Read the actual upstream screen state and Olympus labels for the checkpoint assertions.
        widgetText = pinnedField(TextWidget.class, "text");
        routeSelection = pinnedField(ColonyControllerScreen.class, "routeSelection");
        courierSelection = pinnedField(ColonyControllerScreen.class, "courierSelection");
        var actualMods = new LinkedHashMap<String, String>();
        for (var id : PINS.keySet().stream().sorted().toList()) {
            var version = ModList.get().getModContainerById(id).orElseThrow().getModInfo().getVersion().toString();
            require(PINS.get(id).equals(version), "Wrong loaded version for " + id + ": " + version);
            actualMods.put(id, version);
        }
        receipt.put("scope", "Controller native capture, review required");
        receipt.put("profile", profile);
        receipt.put("requested", requested.stream().map(scene -> scene.png).toList());
        receipt.put("versions", actualMods);
        receipt.put("java", System.getProperty("java.runtime.version"));
        receipt.put("seed", SEED);
        receipt.put("toastPolicy", "Clear toast queue on the private Controller renders");
        trace("loaded " + actualMods + ", profile " + profile + ", scenes " + ids);
    }

    private void tick(ClientTickEvent.Post ignored) {
        if (finished) return;
        var mc = Minecraft.getInstance();
        try {
            if (game == null) initialize(mc);
            require(System.nanoTime() - started < 180_000_000_000L, "Controller fixture timed out after " + screenshots.keySet()
                    + (journey == null ? "" : "; journey step " + journey.step)
                    + (continuation == null ? "" : "; continuation step " + continuation.step));
            if (continuation != null) continuation.checkDeadline();
            if (saving) return;
            if (!created) {
                if (!(mc.gui.screen() instanceof TitleScreen title) || mc.gui.overlay() != null) return;
                created = true;
                mc.createWorldOpenFlows().createFreshLevel(WORLD, new LevelSettings(WORLD, GameType.CREATIVE,
                        new LevelSettings.DifficultySettings(Difficulty.PEACEFUL, false, false), false, WorldDataConfiguration.DEFAULT),
                        new WorldOptions(SEED, false, false), lookup -> lookup.lookupOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.FLAT).value().createWorldDimensions(), title);
                return;
            }
            if (mc.player == null || mc.level == null || mc.getSingleplayerServer() == null || mc.gui.overlay() != null) return;
            if (placement == null) {
                if (mc.gui.screen() == null && mc.player.tickCount >= 30) place(mc);
                return;
            }
            if (!placement.isDone()) return;
            var pos = placement.get();
            if (opening == null) {
                // An in-world player cannot open the just-placed Controller until its client block entity exists.
                if (mc.level.getBlockEntity(pos) instanceof ColonyControllerBlockEntity entity && !entity.isRemoved()) {
                    trace("client observed the synchronized Controller block entity at " + pos);
                    use(mc, pos);
                }
                return;
            }
            if (!opening.isDone()) return;
            opening.get();
            if (continuation != null && continuation.step == ControllerContinuation.Step.CLOSED) {
                continuation.whileClosed(mc, pos);
                return;
            }
            if (rendered == null || mc.gui.screen() != foreground || frames < foregroundAt + 2) return;
            checkDisplay(mc);
            var next = requested.stream().filter(s -> !screenshots.containsKey(s.png) && !nativeUnavailable.containsKey(s.png))
                    .findFirst().orElse(null);
            if (journey != null && !journey.done() && (next == null || next.ordinal() >= Scene.ROUTE_POPUP.ordinal())) {
                if (showTab(mc, rendered, Scene.ROUTE_POPUP.tab) && ensureSeeded(mc, pos)) journey.tick(mc, rendered, pos);
            } else if (continuation != null && !continuation.done() && (next == null || next.ordinal() >= Scene.PREFERRED_POPUP.ordinal())) {
                continuation.tick(mc, rendered, pos);
            } else if (next == null) {
                finish(mc, null);
            } else {
                require(foreground == rendered, "Unexpected popup in baseline capture");
                runScene(mc, rendered, pos, next);
            }
        } catch (Exception error) {
            finish(mc, error);
        }
    }

    private void runScene(Minecraft mc, ColonyControllerScreen screen, BlockPos pos, Scene scene) throws Exception {
        var menu = screen.getMenu();
        require(menu == mc.player.containerMenu && pos.equals(menu.getEntity().getBlockPos()), "Wrong live client menu");
        if (!showTab(mc, screen, scene.tab) || (scene.requiresRoutes() && !ensureSeeded(mc, pos))) return;
        LayoutWidget<?> tabs = tabStrip(screen);
        boolean courier = scene.requiresRoutes() && hasCourier();
        var routes = !scene.requiresRoutes() ? List.<ColonyRouteSnapshot>of() :
                (journey == null ? ControllerJourney.Routes.INITIAL : journey.routes).snapshots(pos);
        if (!menuReady(menu, scene, courier, routes) || !selectionReady(screen, scene)) {
            readyAt = -1;
            return;
        }
        var expected = labelsFor(scene, menu);
        var labels = visibleLabels(screen, expected);
        if (labels.size() != expected.size()) {
            readyAt = -1;
            return;
        }
        if (readyAt < 0) {
            parkMouse(mc);
            readyAt = frames;
            return;
        }
        if (frames < readyAt + 2) return;
        capture(mc, scene, tabs, labels, menu, pos, Map.of(), Map.of());
    }

    boolean showTab(Minecraft mc, ColonyControllerScreen screen, int tab) {
        if (activeTab == tab) return true;
        require(foreground == screen, "A tab cannot be selected through the popup");
        clickTab(screen, (Button) tabStrip(screen).children().get(tab));
        activeTab = tab;
        parkMouse(mc);
        foregroundAt = frames;
        return false;
    }

    private boolean ensureSeeded(Minecraft mc, BlockPos pos) throws Exception {
        if (seeded == null) seed(mc, pos, hasCourier());
        if (!seeded.isDone()) return false;
        seeded.get();
        return true;
    }

    private boolean hasCourier() {
        return requested.contains(Scene.AUTOMATIC) || journey != null;
    }

    void awaitForegroundFrames() { foregroundAt = frames; }

    boolean wantsAny(Scene... scenes) { return Arrays.stream(scenes).anyMatch(requested::contains); }

    void markUnavailable(Scene scene, String reason) {
        if (!requested.contains(scene)) return;
        require(!screenshots.containsKey(scene.png) && nativeUnavailable.putIfAbsent(scene.png, reason) == null,
                "Checkpoint is already accounted for: " + scene.png);
        trace("native checkpoint not reached: " + scene.png + " (" + reason + ")");
    }

    boolean captureJourney(Minecraft mc, ColonyControllerScreen screen, BlockPos pos, Scene scene,
                           Map<String, Object> evidence, Map<String, Ink> ink) {
        if (!requested.contains(scene) || screenshots.containsKey(scene.png)) return true;
        if (readyAt < 0) {
            parkMouse(mc);
            readyAt = frames;
        } else if (frames >= readyAt + 2) {
            capture(mc, scene, tabStrip(screen), Map.of(), screen.getMenu(), pos, evidence, ink);
        }
        return false;
    }

    private boolean selectionReady(ColonyControllerScreen screen, Scene scene) throws IllegalAccessException {
        return switch (scene) {
            case AUTOMATIC -> BEE.equals(((DropdownState<?>) courierSelection.get(screen)).get());
            case ACTIVE_ROUTES -> new UUID(0xC0L, 1).equals(((DropdownState<?>) routeSelection.get(screen)).get());
            default -> true;
        };
    }

    private boolean menuReady(ColonyControllerMenu menu, Scene scene, boolean courier, List<ColonyRouteSnapshot> expected) {
        int routes = expected.size();
        int couriers = courier ? 1 : 0;
        if (menu.getOperatingRadius() != 16 || menu.getMaxRoutes() != (scene.requiresRoutes() ? 8 : 2) || menu.getMaxBees() != 2
                || menu.getRegisteredCourierCount() != couriers || menu.getStoredBeeCount() != 0
                || menu.getRouteCount() != routes || menu.getRouteSnapshots().size() != routes
                || menu.getCourierSnapshots().size() != couriers) return false;
        require(menu.getRouteSnapshots().equals(expected), "Wrong synced baseline routes");
        if (courier) {
            var snapshot = menu.getCourierSnapshots().getFirst();
            require(ControllerJourney.isAutomaticCourier(snapshot), "Wrong synced courier: " + snapshot);
        }
        boolean upgrades = scene == Scene.UPGRADES;
        require(menu.isInventoryVisible() == upgrades && menu.areUpgradeSlotsActive() == upgrades && menu.slots.size() == 39
                        && menu.slots.stream().allMatch(slot -> slot.isActive() == upgrades) && menu.getCarried().isEmpty(),
                "Wrong live tab inventory or upgrade slot gates");
        if (upgrades) {
            var routeStack = menu.getSlot(ColonyConstants.ROUTES_SLOT).getItem();
            var radiusItem = menu.getSlot(ColonyConstants.SLOT_COUNT + 27 + 1).getItem();
            return routeStack.is(ModItems.COLONY_ROUTE_UPGRADE.get()) && routeStack.getCount() == 2
                    && menu.getSlot(ColonyConstants.RADIUS_SLOT).getItem().isEmpty()
                    && menu.getSlot(ColonyConstants.BEES_SLOT).getItem().isEmpty()
                    && radiusItem.is(ModItems.COLONY_RADIUS_UPGRADE.get()) && radiusItem.getCount() == 1;
        }
        return true;
    }

    private void place(Minecraft mc) {
        var server = mc.getSingleplayerServer();
        var uuid = mc.player.getUUID();
        placement = new FutureTask<>(() -> {
            ServerPlayer player = server.getPlayerList().getPlayer(uuid);
            require(player != null, "Missing integrated server player");
            var level = player.level();
            var pos = player.blockPosition().east(2);
            var block = (ColonyControllerBlock) ModBlocks.COLONY_CONTROLLER.get();
            var state = block.defaultBlockState();
            require(level.setBlockAndUpdate(pos, state) && level.getBlockEntity(pos) instanceof ColonyControllerBlockEntity,
                    "Controller block entity was not placed");
            player.getInventory().setItem(1, new ItemStack(ModItems.COLONY_RADIUS_UPGRADE.get()));
            player.getInventory().setItem(Inventory.SLOT_OFFHAND, new ItemStack(ModItems.HONEY_DIPPER.get()));
            return pos;
        });
        server.execute(placement);
    }

    private void use(Minecraft mc, BlockPos pos) {
        var server = mc.getSingleplayerServer();
        var uuid = mc.player.getUUID();
        opening = new FutureTask<>(() -> {
            ServerPlayer player = server.getPlayerList().getPlayer(uuid);
            require(player != null, "Missing integrated server player");
            var level = player.level();
            var state = level.getBlockState(pos);
            require(state.getBlock() instanceof ColonyControllerBlock, "Missing server Controller block");
            var block = (ColonyControllerBlock) state.getBlock();
            block.useWithoutItem(state, level, pos, player, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
            require(player.containerMenu instanceof ColonyControllerMenu menu && menu.slots.size() == 39 && menu.stillValid(player),
                    "Controller block did not open a valid server menu");
            trace("real server block use opened a Controller menu at " + pos);
            return null;
        });
        server.execute(opening);
    }

    private void seed(Minecraft mc, BlockPos pos, boolean spawnCourier) {
        var server = mc.getSingleplayerServer();
        var uuid = mc.player.getUUID();
        seeded = new FutureTask<>(() -> {
            ServerPlayer player = server.getPlayerList().getPlayer(uuid);
            require(player != null && player.containerMenu instanceof ColonyControllerMenu menu
                            && pos.equals(menu.getEntity().getBlockPos()) && menu.stillValid(player), "Missing server Controller menu");
            var level = player.level();
            var controller = (ColonyControllerBlockEntity) level.getBlockEntity(pos);
            require(controller != null && controller.getRouteCount() == 0 && controller.getRegisteredCourierCount() == 0,
                    "Controller is not empty before seeding");
            try (var transaction = Transaction.openRoot()) {
                var upgrade = ItemResource.of(new ItemStack(ModItems.COLONY_ROUTE_UPGRADE.get()));
                require(controller.getUpgradeInventory().insert(ColonyConstants.ROUTES_SLOT, upgrade, 2, transaction) == 2,
                        "Could not insert both route upgrades");
                transaction.commit();
            }
            require(level.setBlockAndUpdate(pos.east(3), Blocks.CHEST.defaultBlockState())
                            && level.setBlockAndUpdate(pos.east(5), Blocks.CHEST.defaultBlockState()), "Could not place route endpoints");
            for (int i = 1; i <= 7; i++) {
                require(controller.addRoute(route(i, pos)), "Could not add server route " + i);
            }
            if (spawnCourier) {
                var type = BuiltInRegistries.ENTITY_TYPE.getValue(BEE_TYPE);
                require(type != null && BEE_TYPE.equals(BuiltInRegistries.ENTITY_TYPE.getKey(type)), "Missing registered courier bee");
                var entity = type.create(level, EntitySpawnReason.COMMAND);
                require(entity instanceof ResourcefulBee, "Wrong registered courier type");
                ResourcefulBee bee = (ResourcefulBee) entity;
                bee.setUUID(BEE);
                bee.setNoAi(true);
                bee.setNoGravity(true);
                bee.setPos(pos.getX() + 1.5, pos.getY() + 3.5, pos.getZ() + 0.5);
                require(level.addFreshEntity(bee) && controller.recruitOrTransferCourier(bee), "Could not recruit the real courier");
                var state = controller.getCourierSnapshots();
                require(state.size() == 1 && state.getFirst().id().equals(BEE) && !state.getFirst().manualMode(),
                        "Missing automatic courier in server snapshot");
            }
            trace("seeded " + controller.getRouteCount() + " native routes and " + controller.getRegisteredCourierCount() + " courier(s)");
            return null;
        });
        server.execute(seeded);
    }

    static CourierRoute route(int number, BlockPos pos) {
        return new CourierRoute(new UUID(0xC0L, number), CourierResourceType.ITEM,
                new CourierEndpoint(pos.east(3), Direction.UP), new CourierEndpoint(pos.east(5), Direction.UP),
                number != 2, 5, number == 3 ? CourierRouteExecutionMode.INSTANT : CourierRouteExecutionMode.COURIER, CourierFilter.NONE);
    }

    private static LayoutWidget<?> tabStrip(ColonyControllerScreen screen) {
        for (var child : screen.children()) {
            if (child instanceof LayoutWidget<?> layout && layout.visible && layout.children().size() == 4
                    && layout.children().stream().allMatch(Button.class::isInstance)) return layout;
        }
        throw new IllegalStateException("Missing Controller radio widget");
    }

    private static void clickTab(ColonyControllerScreen screen, Button tab) {
        int x = tab.getX() + tab.getWidth() / 2;
        int y = Math.max(1, tab.getY() + tab.getHeight() / 2);
        require(x >= 0 && x < screen.width && y < screen.height && tab.isMouseOver(x, y), "Tab clipped out of the viewport");
        var click = new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
        require(screen.mouseClicked(click, false), "Controller tab click was not handled");
        screen.mouseReleased(click);
    }

    private static void parkMouse(Minecraft mc) {
        moveMouse(mc, 2, 2);
    }

    static void moveMouse(Minecraft mc, int x, int y) {
        var window = mc.getWindow();
        mc.mouseHandler.onMove(window.handle(), x * (double) window.getScreenWidth() / window.getGuiScaledWidth(),
                y * (double) window.getScreenHeight() / window.getGuiScaledHeight(), 0, 0);
    }

    private ColonyControllerScreen controller(Screen screen) {
        if (screen instanceof ColonyControllerScreen base) return base;
        if (screen instanceof ContextMenu && overlayBackground != null) {
            try {
                if (overlayBackground.get(screen) == rendered) return rendered;
            } catch (IllegalAccessException error) {
                throw new IllegalStateException(error);
            }
        }
        return null;
    }

    private void beforeRender(ScreenEvent.Render.Pre event) {
        if (placement != null && !finished && controller(event.getScreen()) != null) {
            Minecraft.getInstance().gui.toastManager().clear();
        }
    }

    private void afterRender(ScreenEvent.Render.Post event) {
        var front = event.getScreen();
        if (front != Minecraft.getInstance().gui.screen()) return;
        var screen = controller(front);
        if (screen == null) return;
        if (screen != rendered || front != foreground) {
            if (screen != rendered) activeTab = 0; // Track the new screen's default, do not set its native tab.
            rendered = screen;
            foreground = front;
            foregroundAt = frames;
            readyAt = -1;
        }
        cursorX = event.getMouseX();
        cursorY = event.getMouseY();
        ++frames;
    }

    private static List<String> labelsFor(Scene scene, ColonyControllerMenu menu) {
        return switch (scene) {
            case OVERVIEW -> List.of("Operating radius: 16 blocks", "Routes: 0 / 2", "Registered couriers: 0 / 2", "Stored bees: 0");
            case ROUTES -> List.of("Routes: 0 / 2", "No routes configured.");
            case COURIERS -> List.of("Couriers: 0 / 2", "No couriers registered.", "Select a courier.");
            case AUTOMATIC -> List.of("Couriers: 1 / 2", "Courier: " + menu.getCourierSnapshots().getFirst().name(), "Scheduling: Automatic");
            case ACTIVE_ROUTES -> List.of("Routes: 7 / 8", "Selected route", "Status: Enabled", "Resource: ITEM", "Priority: 5");
            case UPGRADES -> List.of("Radius: 16 blocks", "Routes: 8", "Bees: 2");
            default -> throw new IllegalArgumentException("Expected a baseline scene: " + scene);
        };
    }

    private Map<String, Box> visibleLabels(ColonyControllerScreen screen, List<String> expected) throws Exception {
        var labels = new LinkedHashMap<String, Box>();
        for (var child : screen.children()) {
            if (!(child instanceof LayoutWidget<?> panel) || !panel.visible) continue;
            for (var widget : panel.children()) {
                if (!(widget instanceof TextWidget text) || !text.visible) continue;
                String value = ((Component) widgetText.get(text)).getString();
                if (expected.contains(value)) labels.put(value, box(text));
            }
        }
        return labels;
    }

    static Box box(AbstractWidget widget) {
        return new Box(widget.getX(), widget.getY(), widget.getWidth(), widget.getHeight());
    }

    private void checkDisplay(Minecraft mc) {
        var window = mc.getWindow();
        var target = mc.gameRenderer.mainRenderTarget();
        require(window.getGuiScale() == SCALE && window.getGuiScaledWidth() == width / SCALE
                        && window.getGuiScaledHeight() == height / SCALE && target.width == width && target.height == height
                        && "en_us".equals(mc.options.languageCode) && "en_us".equals(mc.getLanguageManager().getSelected()),
                "Unexpected native framebuffer, GUI scale or loaded language");
    }

    private void capture(Minecraft mc, Scene scene, LayoutWidget<?> tabs, Map<String, Box> labels,
                         ColonyControllerMenu menu, BlockPos pos, Map<String, Object> witness, Map<String, Ink> ink) {
        Box canvas = new Box(tabs.getX() - 16, tabs.getY() - 25, CANVAS_WIDTH, CANVAS_HEIGHT);
        require(cursorX >= 0 && cursorX < canvas.x, "Mouse over Controller during capture");
        saving = true;
        var info = new LinkedHashMap<String, Object>();
        info.put("renderEvents", frames);
        info.put("mouseGui", List.of(cursorX, cursorY));
        var layout = new LinkedHashMap<String, Object>();
        layout.put("canvas", canvas.coordinates());
        var buttons = tabs.children().stream().map(Button.class::cast).map(ControllerEntry::box).toList();
        Box first = buttons.getFirst(), last = buttons.getLast();
        layout.put("tab_strip", List.of(first.x - canvas.x, first.y - canvas.y, last.x + last.w - first.x, first.h));
        layout.put("slot_positions", menu.slots.stream().map(slot -> List.of(slot.x, slot.y)).toList());
        info.put("layout", layout);
        var textBounds = new LinkedHashMap<String, List<Integer>>();
        labels.forEach((text, bounds) -> textBounds.put(text, bounds.coordinates()));
        ink.forEach((text, sample) -> textBounds.put(text, sample.bounds.coordinates()));
        info.put("labels", textBounds);
        if (!witness.isEmpty()) info.put("checkpoint", witness);
        if (scene == Scene.AUTOMATIC) {
            var bee = menu.getCourierSnapshots().getFirst();
            info.put("courier", Map.of("type", BEE_TYPE.toString(), "uuid", bee.id().toString(), "name", bee.name(),
                    "location", bee.location().name(), "state", bee.deliveryState(), "manual", bee.manualMode(), "routes",
                    menu.getRouteSnapshots().stream().map(route -> route.id().toString()).toList()));
        }
        if (scene == Scene.ACTIVE_ROUTES) {
            info.put("selectedRoute", menu.getRouteSnapshots().getFirst().id().toString());
        }
        receipt.put("screen", rendered.getClass().getName());
        receipt.put("framebuffer", List.of(width, height));
        receipt.put("gui", List.of(width / SCALE, height / SCALE, SCALE));
        receipt.put("language", "en_us");
        receipt.put("controller", List.of(pos.getX(), pos.getY(), pos.getZ()));
        Path png = game.resolve("screenshots").resolve(scene.png);
        require(!Files.exists(png), "Refusing a stale capture at " + png);
        Screenshot.grab(mc.gameDirectory, scene.png, mc.gameRenderer.mainRenderTarget(), 1, message -> mc.execute(() -> {
            try {
                if (finished) return;
                require(Files.isRegularFile(png), "Native screenshot was not written: " + message.getString());
                BufferedImage image = ImageIO.read(png.toFile());
                require(image != null && image.getWidth() == width && image.getHeight() == height, "Wrong native PNG size");
                require(rgb(image, SCALE * (canvas.x + 4), SCALE * Math.max(canvas.y + 4, 0)) == 0x20242c,
                        "Expected the real Controller canvas in " + scene.png);
                for (var label : labels.entrySet()) {
                    require(hasTextInk(image, label.getValue(), 0x555555), "Missing visible pixel ink for " + label.getKey());
                }
                for (var label : ink.entrySet()) {
                    require(hasTextInk(image, label.getValue().bounds, label.getValue().rgb),
                            "Missing native checkpoint ink for " + label.getKey() + " in " + scene.png);
                }
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(png));
                info.put("sha256", HexFormat.of().formatHex(hash));
                screenshots.put(scene.png, info);
                trace("captured " + scene.png + " after native snapshot and label checks");
                readyAt = -1;
                saving = false;
            } catch (Exception error) {
                finish(mc, error);
            }
        }));
    }

    private static int rgb(BufferedImage image, int x, int y) {
        return image.getRGB(x, y) & 0xffffff;
    }

    private static boolean hasTextInk(BufferedImage image, Box box, int color) {
        int left = Math.max(0, SCALE * box.x), top = Math.max(0, SCALE * box.y);
        int right = Math.min(image.getWidth(), SCALE * (box.x + box.w));
        int bottom = Math.min(image.getHeight(), SCALE * (box.y + box.h));
        int ink = 0;
        for (int y = top; y < bottom; ++y) {
            for (int x = left; x < right; ++x) {
                if (rgb(image, x, y) == color && ++ink >= 12) return true;
            }
        }
        return false;
    }

    private void finish(Minecraft mc, Exception error) {
        if (finished) return;
        finished = true;
        try {
            if (game != null) {
                var unavailable = new LinkedHashMap<String, String>();
                for (var scene : Scene.values()) {
                    if (requested == null || !requested.contains(scene)) unavailable.put(scene.png, "Scene was not selected");
                    else if (nativeUnavailable.containsKey(scene.png)) unavailable.put(scene.png, nativeUnavailable.get(scene.png));
                    else if (!screenshots.containsKey(scene.png)) unavailable.put(scene.png, "Requested checkpoint did not complete");
                }
                receipt.put("screenshots", screenshots);
                receipt.put("unavailable", unavailable);
                if (!nativeUnavailable.isEmpty()) receipt.put("nativeUnavailable", nativeUnavailable);
                receipt.put("status", error != null ? "fixture_failed"
                        : nativeUnavailable.isEmpty() ? "captured_review_required" : "partial_capture_review_required");
                if (error != null) receipt.put("error", error.toString());
                Files.writeString(game.resolve("controller-entry.json"), new GsonBuilder().setPrettyPrinting().create().toJson(receipt) + "\n",
                        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            }
        } catch (Exception writing) {
            if (error == null) error = writing;
        }
        if (error != null) {
            trace("FAIL " + error);
            error.printStackTrace(System.out);
        } else {
            trace("captured " + screenshots.keySet() + "; native screenshot review required");
        }
        if (game != null) mc.stop();
    }
}
