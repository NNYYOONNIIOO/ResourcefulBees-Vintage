package com.teamresourceful.resourcefulbees.smoke;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.network.play.client.CPacketCustomPayload;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.internal.FMLProxyPacket;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

@Mod(modid = "waxsign_gui_probe", name = "Wax Hanging Sign GUI Probe", version = "1",
        clientSideOnly = true, dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
public final class WaxHangingSignProbe {
    private final WaxHangingSignChecks checks = new WaxHangingSignChecks();
    private final long deadline = System.nanoTime() + 200_000_000_000L;
    private volatile boolean launching;
    private volatile String result;
    private GuiScreen capturedEditor;
    private long captureAfter;
    private int screenshots;
    private boolean observedChannel;
    private volatile int doneClicks;
    private final AtomicInteger signPayloads = new AtomicInteger();

    @Mod.EventHandler public void init(FMLInitializationEvent event) {
        if (Boolean.getBoolean(WaxHangingSignChecks.MODE)) MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft client = Minecraft.getMinecraft();
        if (result == null) {
            try {
                if (System.nanoTime() - deadline >= 0) throw new IllegalStateException("Visible sign smoke timed out");
                if (!launching && client.currentScreen instanceof GuiMainMenu) {
                    launching = true;
                    checks.launch(client);
                }
                if (launching) checks.observe(client);
            } catch (RuntimeException ex) { fail(ex); }
        }
        if (result != null) {
            Path path = client.mcDataDir.toPath().resolve("wax-hanging-sign-smoke-result.txt");
            try { Files.write(path, (result + "\n").getBytes(StandardCharsets.UTF_8)); }
            catch (IOException ex) { FMLLog.log.error("[hanging sign smoke] could not write result", ex); }
            FMLLog.log.info("[hanging sign smoke] {}", result);
            MinecraftForge.EVENT_BUS.unregister(this);
            client.shutdown();
        }
    }

    @SubscribeEvent public void worldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !launching || result != null || !(event.world instanceof WorldServer)
                || event.world.provider.getDimension() != 0 || event.world.playerEntities.isEmpty()) return;
        try {
            EntityPlayerMP player = (EntityPlayerMP) event.world.playerEntities.get(0);
            if (!observedChannel) {
                observedChannel = true;
                player.connection.getNetworkManager().channel().pipeline().addFirst("wax_gui_trace", new ChannelInboundHandlerAdapter() {
                    @Override public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
                        String name = msg instanceof FMLProxyPacket ? ((FMLProxyPacket) msg).channel()
                                : msg instanceof CPacketCustomPayload ? ((CPacketCustomPayload) msg).getChannelName() : "";
                        if ("ffd_biomes".equals(name)) {
                            ByteBuf data = msg instanceof FMLProxyPacket ? ((FMLProxyPacket) msg).payload()
                                    : ((CPacketCustomPayload) msg).getBufferData();
                            if (data.isReadable() && data.getUnsignedByte(data.readerIndex()) == 10) {
                                ByteBuf view = data.duplicate(); // do not consume the production handler's buffer
                                view.skipBytes(1);
                                BlockPos pos = BlockPos.fromLong(view.readLong());
                                boolean back = view.readBoolean();
                                String[] lines = new String[4];
                                for (int i = 0; i < lines.length; ++i) lines[i] = ByteBufUtils.readUTF8String(view);
                                FMLLog.log.info("[wax GUI trace] FFD sign custom payload #{} reached the server channel: {}, {}, lines={}",
                                        signPayloads.incrementAndGet(), pos, back ? "back" : "front", Arrays.toString(lines));
                            }
                        }
                        super.channelRead(ctx, msg);
                    }
                });
            }
            if (checks.tick((WorldServer) event.world, player)) {
                if (doneClicks != 4 || signPayloads.get() != 4) {
                    throw new IllegalStateException("Expected four real Done actions and four server-bound FFD payloads; got "
                            + doneClicks + " and " + signPayloads.get());
                }
                result = "PASS";
            }
        } catch (RuntimeException ex) { fail(ex); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public void key(GuiScreenEvent.KeyboardInputEvent.Pre event) {
        if (isEditor(event.getGui()) && (Keyboard.getEventKeyState() || Keyboard.getEventCharacter() >= ' ')) {
            FMLLog.log.info("[wax GUI trace] LWJGL key={} character={}", Keyboard.getEventKey(), (int) Keyboard.getEventCharacter());
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public void mouse(GuiScreenEvent.MouseInputEvent.Pre event) {
        if (isEditor(event.getGui()) && Mouse.getEventButton() >= 0) {
            FMLLog.log.info("[wax GUI trace] LWJGL mouse button={} pressed={} x={} y={}",
                    Mouse.getEventButton(), Mouse.getEventButtonState(), Mouse.getEventX(), Mouse.getEventY());
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public void action(GuiScreenEvent.ActionPerformedEvent.Pre event) {
        if (isEditor(event.getGui()) && event.getButton().id == 0) {
            FMLLog.log.info("[wax GUI trace] Done action #{} dispatched from GUI input", ++doneClicks);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public void close(GuiOpenEvent event) {
        Minecraft client = Minecraft.getMinecraft();
        GuiScreen old = client.currentScreen;
        if (!isEditor(old) || event.getGui() == old) return;
        try {
            Field fields = old.getClass().getDeclaredField("fields");
            fields.setAccessible(true);
            Field sign = old.getClass().getDeclaredField("sign");
            sign.setAccessible(true);
            TileEntity tile = (TileEntity) sign.get(old);
            FMLLog.log.info("[wax GUI trace] close -> {}; lines={}; same tile={}, same world={}, invalid={}",
                    event.getGui() == null ? "game" : event.getGui().getClass().getSimpleName(),
                    Arrays.toString(Arrays.stream((GuiTextField[]) fields.get(old)).map(GuiTextField::getText).toArray(String[]::new)),
                    client.world.getTileEntity(tile.getPos()) == tile, client.world == tile.getWorld(), tile.isInvalid());
        } catch (ReflectiveOperationException ex) { FMLLog.log.warn("[wax GUI trace] Could not read editor diagnostics", ex); }
    }

    private static boolean isEditor(GuiScreen gui) {
        return gui != null && "GuiWaxedHangingSign".equals(gui.getClass().getSimpleName());
    }

    @SubscribeEvent public void render(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft client = Minecraft.getMinecraft();
        GuiScreen gui = client.currentScreen;
        if (!isEditor(gui)) return;
        if (gui != capturedEditor) {
            capturedEditor = gui;
            captureAfter = System.nanoTime() + 850_000_000L;
        } else if (captureAfter != 0 && System.nanoTime() - captureAfter >= 0) {
            captureAfter = 0;
            ScreenShotHelper.saveScreenshot(client.mcDataDir, "wax-editor-" + (++screenshots) + ".png",
                    client.displayWidth, client.displayHeight, client.getFramebuffer());
        }
    }

    private void fail(RuntimeException ex) {
        result = "FAIL: " + ex.getMessage();
        FMLLog.log.error("[hanging sign smoke] failed", ex);
    }
}
