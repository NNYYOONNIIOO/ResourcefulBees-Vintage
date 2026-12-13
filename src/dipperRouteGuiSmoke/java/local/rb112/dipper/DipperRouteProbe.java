package local.rb112.dipper;

import com.teamresourceful.resourcefulbees.client.GuiCourierType;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.EnergyStorage;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.ItemStackHandler;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

@Mod(modid = DipperRouteProbe.ID, name = "Honey Dipper Route Choice Probe", version = "1.0", clientSideOnly = true,
        acceptedMinecraftVersions = "[1.12.2]", dependencies = "required-after:resourcefulbees")
@Mod.EventBusSubscriber(modid = DipperRouteProbe.ID, value = Side.CLIENT)
public final class DipperRouteProbe {
    public static final String ID = "rb_dipper_route_gui_probe";
    private static final String WORLD = "rb112-dipper-route-fixture";
    private static final long START = System.nanoTime();
    private static final boolean BASELINE = Boolean.getBoolean("rb.dipper-route.baseline");
    private static boolean finished, guards;
    private static int step, frames;
    private static String shot;
    private static BlockPos base, source, destination;

    @Mod.EventHandler public void preinit(FMLPreInitializationEvent event) {
        GameRegistry.registerTileEntity(PortTile.class, new ResourceLocation(ID, "route_port"));
    }

    @SubscribeEvent public static void draw(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (!(event.getGui() instanceof GuiCourierType) || shot == null || finished) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            GuiScreen gui = event.getGui();
            int left = (gui.width - 220) / 2, top = (gui.height - 130) / 2;
            boolean fluidHover = shot.equals("02-fluid-hover");
            if (fluidHover) {
                if (event.getMouseX() < left + 12 || event.getMouseX() >= left + 208
                        || event.getMouseY() < top + 51 || event.getMouseY() >= top + 71) return;
            } else if (event.getMouseX() >= left + 12 && event.getMouseX() < left + 208
                    && event.getMouseY() >= top + 26 && event.getMouseY() < top + 96) return;
            require(mc.displayWidth == gui.width * 2 && mc.displayHeight == gui.height * 2, "fixture GUI scale must be two");
            ScreenShotHelper.saveScreenshot(mc.mcDataDir, shot + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
            require(new File(mc.mcDataDir, "screenshots/" + shot + ".png").isFile(), "missing frame " + shot);
            FMLLog.log.info("RBDIPPERROUTE saved {} ({},{})", shot, event.getMouseX(), event.getMouseY());
            shot = null;
            next();
        } catch (Throwable failure) { finish(mc, failure); }
    }

    @SubscribeEvent public static void render(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.END && !finished) ++frames;
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished || !Boolean.getBoolean("rb.dipper-route.probe")
                || Boolean.getBoolean("rb.dipper.pending-retry")) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (!guards) {
                require(mc.mcDataDir.getCanonicalPath().equals(new File(System.getProperty("rb.dipper-route.game")).getCanonicalPath())
                        && new File(mc.mcDataDir, ".rb-dipper-route-fixture").isFile()
                        && !new File(mc.mcDataDir, "saves/" + WORLD).exists(), "expected fresh isolated fixture");
                guards = true;
            }
            require(System.nanoTime() - START < TimeUnit.SECONDS.toNanos(145L), "timeout step " + step);
            if (step == 0 && mc.currentScreen instanceof GuiMainMenu) {
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 3;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT).enableCommands());
                next();
            } else if (step == 1 && mc.currentScreen == null && mc.world != null && mc.player.ticksExisted > 35) {
                server(mc, () -> {
                    EntityPlayerMP player = serverPlayer(mc);
                    base = player.getPosition().east(2);
                    source = base.east(3);
                    destination = base.east(5);
                    WorldServer world = player.getServerWorld();
                    world.setBlockState(base, ColonyContent.CONTROLLER.getDefaultState());
                    world.setBlockState(base.east(4).down(), Blocks.STONE.getDefaultState());
                    player.connection.setPlayerLocation(base.getX() + 4.5, base.getY(), base.getZ() + .5, 0, 0);
                    tile(mc).upgrades().setStackInSlot(TileColonyController.ROUTES_SLOT, new ItemStack(ColonyContent.upgrade(TileColonyController.ROUTES_SLOT)));
                    require(tile(mc).maxRoutes() >= 3, "fixture lacks route capacity");
                    return true;
                });
                open(mc, 7);
                next();
            } else if (frames > 2 && shot == null) {
                switch (step) {
                    case 2: verify(mc, Resource.ITEM, Resource.FLUID, Resource.ENERGY); shot(mc, "01-three-normal", 1, 1); break;
                    case 3: shot(mc, "02-fluid-hover", left(mc) + 20, top(mc) + 52); break;
                    case 4:
                        if (BASELINE) { finish(mc, null); break; }
                        click(mc, left(mc) + 20, top(mc) + 49, 0); // gap below ITEM
                        require(mc.currentScreen instanceof GuiCourierType, "gap selected a route");
                        click(mc, left(mc) + 208, top(mc) + 52, 1); // exclusive right bound
                        require(mc.currentScreen instanceof GuiCourierType, "outside clicked a route");
                        key(mc, Keyboard.KEY_RIGHT);
                        focused(mc, Resource.ITEM);
                        key(mc, Keyboard.KEY_LEFT);
                        focused(mc, Resource.ITEM);
                        key(mc, Keyboard.KEY_DOWN);
                        focused(mc, Resource.FLUID);
                        shot(mc, "03-fluid-keyboard-focus", 1, 1);
                        break;
                    case 5:
                        key(mc, Keyboard.KEY_DOWN); focused(mc, Resource.ENERGY);
                        key(mc, Keyboard.KEY_DOWN); focused(mc, Resource.ENERGY);
                        key(mc, Keyboard.KEY_TAB); focused(mc, Resource.ITEM);
                        key(mc, Keyboard.KEY_UP); focused(mc, Resource.ITEM);
                        key(mc, Keyboard.KEY_ESCAPE);
                        require(mc.currentScreen == null, "Escape did not close");
                        next(); break;
                    case 6:
                        require(server(mc, () -> tile(mc).routes().isEmpty()), "Escape created a route");
                        open(mc, 5); next(); break;
                    case 7: verify(mc, Resource.ITEM, Resource.ENERGY); shot(mc, "04-item-energy", 1, 1); break;
                    case 8:
                        key(mc, Keyboard.KEY_TAB); focused(mc, Resource.ITEM);
                        key(mc, Keyboard.KEY_TAB); focused(mc, Resource.ENERGY);
                        key(mc, Keyboard.KEY_RETURN);
                        require(mc.currentScreen == null, "Enter did not close");
                        next(); break;
                    case 9:
                        if (!assertRoute(mc, 1, Resource.ENERGY)) return;
                        open(mc, 7); next(); break;
                    case 10:
                        verify(mc, Resource.ITEM, Resource.FLUID, Resource.ENERGY);
                        click(mc, left(mc) + 20, top(mc) + 52, 1);
                        require(mc.currentScreen == null, "secondary click did not close");
                        next(); break;
                    case 11:
                        if (!assertRoute(mc, 2, Resource.FLUID)) return;
                        open(mc, 7); next(); break;
                    case 12:
                        verify(mc, Resource.ITEM, Resource.FLUID, Resource.ENERGY);
                        click(mc, left(mc) + 20, top(mc) + 27, 0);
                        require(mc.currentScreen == null, "primary click did not close");
                        next(); break;
                    case 13: if (assertRoute(mc, 3, Resource.ITEM)) finish(mc, null); break;
                    default: break;
                }
            }
        } catch (Throwable failure) { finish(mc, failure); }
    }

    private static void open(Minecraft mc, int mask) throws Exception {
        server(mc, () -> {
            EntityPlayerMP player = serverPlayer(mc);
            WorldServer world = player.getServerWorld();
            for (BlockPos p : new BlockPos[] {source, destination}) {
                world.setBlockState(p, Blocks.FURNACE.getDefaultState());
                PortTile tile = new PortTile(); tile.mask = mask;
                world.setTileEntity(p, tile);
            }
            ItemStack dipper = new ItemStack(HoneyPotContent.DIPPER);
            player.setHeldItem(EnumHand.OFF_HAND, dipper);
            use(player, base, EnumFacing.NORTH);
            use(player, source, EnumFacing.UP);
            use(player, destination, EnumFacing.WEST);
            require(dipper.getTagCompound().getCompoundTag("DipperLogistics").getCompoundTag("Choice").hasUniqueId("Token"), "no real server choice token");
            return true;
        });
    }

    private static void use(EntityPlayerMP player, BlockPos pos, EnumFacing side) {
        require(HoneyPotContent.DIPPER.onItemUseFirst(player, player.world, pos, side, .5F, .5F, .5F, EnumHand.OFF_HAND)
                == EnumActionResult.SUCCESS, "dipper use at " + pos + "/" + side);
    }

    private static boolean assertRoute(Minecraft mc, int count, Resource type) throws Exception {
        return server(mc, () -> {
            List<CourierRoute> routes = new java.util.ArrayList<>(tile(mc).routes().values());
            if (routes.size() < count) return false;
            require(routes.size() == count, "created wrong number of routes");
            CourierRoute route = routes.get(count - 1);
            require(route.resource == type && route.source.pos.equals(source) && route.source.side == EnumFacing.UP
                    && route.destination.pos.equals(destination) && route.destination.side == EnumFacing.WEST,
                    "route does not match original off-hand choice " + type);
            FMLLog.log.info("RBDIPPERROUTE server confirmed {} using the original off-hand choice", type);
            return true;
        });
    }

    private static void verify(Minecraft mc, Resource... types) throws Exception {
        GuiCourierType gui = (GuiCourierType) mc.currentScreen;
        require(gui.doesGuiPauseGame(), "pause behavior changed");
        @SuppressWarnings("unchecked") List<GuiButton> buttons = (List<GuiButton>) field(GuiScreen.class, "buttonList", "field_146292_n").get(gui);
        require(buttons.size() == types.length, "wrong button count");
        for (int i = 0; i < types.length; ++i) {
            GuiButton b = buttons.get(i);
            require(b.id == types[i].ordinal() && b.displayString.equals(types[i].name()) && b.width == 196 && b.height == 20
                    && b.x == left(mc) + 12 && b.y == top(mc) + 26 + i*25, "wrong label, order, size, or position at " + types[i]);
        }
    }

    private static void focused(Minecraft mc, Resource type) throws Exception {
        GuiButton b = (GuiButton) field(GuiCourierType.class, "focused", "focused").get(mc.currentScreen);
        require(b != null && b.id == type.ordinal(), "wrong focused resource, expected " + type);
    }

    private static Field field(Class<?> owner, String mcp, String srg) throws Exception {
        Field f;
        try { f = owner.getDeclaredField(mcp); } catch (NoSuchFieldException e) { f = owner.getDeclaredField(srg); }
        f.setAccessible(true);
        return f;
    }

    private static Method method(String mcp, String srg, Class<?>... args) throws Exception {
        Method method;
        try { method = GuiScreen.class.getDeclaredMethod(mcp, args); } catch (NoSuchMethodException e) { method = GuiScreen.class.getDeclaredMethod(srg, args); }
        method.setAccessible(true);
        return method;
    }

    private static void click(Minecraft mc, int x, int y, int button) throws Exception {
        method("mouseClicked", "func_73864_a", int.class, int.class, int.class).invoke(mc.currentScreen, x, y, button);
    }

    private static void key(Minecraft mc, int key) throws Exception {
        method("keyTyped", "func_73869_a", char.class, int.class).invoke(mc.currentScreen, (char) 0, key);
    }

    private static void shot(Minecraft mc, String name, int x, int y) {
        GuiScreen gui = mc.currentScreen;
        Mouse.setCursorPosition(x * mc.displayWidth / gui.width, (gui.height - y - 1) * mc.displayHeight / gui.height);
        shot = name;
    }

    private static int left(Minecraft mc) { return (mc.currentScreen.width - 220) / 2; }
    private static int top(Minecraft mc) { return (mc.currentScreen.height - 130) / 2; }
    private static EntityPlayerMP serverPlayer(Minecraft mc) { return mc.getIntegratedServer().getPlayerList().getPlayerByUUID(mc.player.getUniqueID()); }
    private static TileColonyController tile(Minecraft mc) { return (TileColonyController) serverPlayer(mc).world.getTileEntity(base); }

    private static <T> T server(Minecraft mc, Callable<T> callable) throws Exception {
        FutureTask<T> task = new FutureTask<>(callable);
        mc.getIntegratedServer().addScheduledTask(task);
        return task.get(6, TimeUnit.SECONDS);
    }

    private static void next() { ++step; frames = 0; }
    private static void require(boolean ok, String reason) { if (!ok) throw new IllegalStateException(reason); }
    private static void finish(Minecraft mc, Throwable failure) {
        finished = true;
        String result = failure == null ? "PASS " + (BASELINE ? "baseline frames" : "geometry; focus; gap/edge; Escape; server off-hand ITEM/FLUID/ENERGY")
                : "FAIL step=" + step + ": " + failure;
        try { Files.write(new File(mc.mcDataDir, "dipper-route-gui-result.txt").toPath(), result.getBytes(StandardCharsets.UTF_8)); }
        catch (Exception error) { FMLLog.log.error("Could not record the chooser verdict", error); }
        if (failure == null) FMLLog.log.info("RBDIPPERROUTE {}", result);
        else FMLLog.log.error("RBDIPPERROUTE " + result, failure);
        mc.shutdown();
    }

    public static final class PortTile extends TileEntity {
        private final ItemStackHandler items = new ItemStackHandler(1);
        private final FluidTank fluids = new FluidTank(1000);
        private final EnergyStorage energy = new EnergyStorage(1000);
        int mask;
        @Override public <T> T getCapability(Capability<T> type, EnumFacing side) {
            if (type == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY && (mask & 1) != 0) return CapabilityItemHandler.ITEM_HANDLER_CAPABILITY.cast(items);
            if (type == CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY && (mask & 2) != 0) return CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY.cast(fluids);
            if (type == CapabilityEnergy.ENERGY && (mask & 4) != 0) return CapabilityEnergy.ENERGY.cast(energy);
            return super.getCapability(type, side);
        }
    }
}
