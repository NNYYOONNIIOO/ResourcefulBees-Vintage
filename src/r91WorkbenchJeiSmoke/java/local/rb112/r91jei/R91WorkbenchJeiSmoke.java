package local.rb112.r91jei;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import io.netty.buffer.ByteBuf;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.config.KeyBindings;
import mezz.jei.config.ServerInfo;
import mezz.jei.gui.recipes.RecipeLayout;
import mezz.jei.gui.recipes.RecipeTransferButton;
import mezz.jei.gui.recipes.RecipesGui;
import mezz.jei.network.PacketIdServer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiCrafting;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.loot.LootTable;
import net.minecraft.world.storage.loot.LootTableList;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLLoadCompleteEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.FMLEventChannel;
import net.minecraftforge.fml.common.network.FMLNetworkEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.Display;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.UUID;

/** Optional, manually driven witness. Only its own world pack and a server-side /reload are automated. */
@Mod(modid = R91WorkbenchJeiSmoke.MOD, name = "RB R91 Native Workbench JEI Witness", version = "1",
        clientSideOnly = true, dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1];required-after:jei@[4.16.1.1013]")
public final class R91WorkbenchJeiSmoke {
    static final String MOD = "rbr91workbenchjeismoke";
    static final String A = "farmers_future_delight:iron_chain", B = "minecraft:iron_bars";
    static final String PLANK = "resourcefulbees:waxed_planks", SIGN = "resourcefulbees:waxed_hanging_sign";
    static final ResourceLocation TARGET = new ResourceLocation(SIGN);
    private static final String BASELINE = "00-r91-jei-chain-a.zip", REPLACE = "10-r91-jei-chain-b.zip";
    private static final String RUN = System.getProperty("rb.r91Jei.run", "");
    private static final String WORLD = System.getProperty("rb.r91Jei.world", "");
    private static final Path PROFILE = Paths.get("D:/codex/2026-12-01/qi-wa/work/forge-validation/run/rb-active-instance/client");
    private enum Step { A_USE, A_RECIPE, HOLD, A_REMOVED, B_USE, B_RECIPE, TRANSFER, DONE }
    private volatile boolean invalid, finished, reloadRequested, updated, transferRequested, serverPrepared, serverAccepted;
    private volatile Bench bench;           // Published on the integrated server thread.
    private volatile Click click;           // Published before JEI's native action executes.
    private volatile Click received;        // Read-only tap on the existing JEI channel (before its normal handler).
    private NativeJei jei;
    private boolean packetTap, transferReady;
    private Step step = Step.A_USE;
    private int clientTick, keyTick;
    private long keyNanos, mouseNanos;
    private ItemStack focusInput;
    private GuiCrafting parent;
    private NetworkManager connection;
    private RecipesGui heldGui;
    private RecipeLayout held, transferable;

    @Mod.EventHandler public void init(FMLLoadCompleteEvent event) {
        if (RUN.isEmpty() && WORLD.isEmpty()) return;
        try {
            require(RUN.matches("[0-9a-f]{32}") && WORLD.matches("rb112-[A-Za-z0-9_-]{1,48}"), "invalid witness properties");
            Path profile = Minecraft.getMinecraft().mcDataDir.toPath().toRealPath();
            Path marker = profile.resolve(".rb-r91-workbench-jei");
            require(PROFILE.equals(profile) && marker.equals(marker.toRealPath()) && Files.size(marker) <= 96
                    && new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII).equals(RUN + "\n" + WORLD + "\n"), "wrong profile/lease marker");
            require(!FMLLaunchHandler.isDeobfuscatedEnvironment() && "14.23.5.2859".equals(ForgeVersion.getVersion()),
                    "not stock Forge 2859");
            pin("resourcefulbees", "ae549860befd53572424e9413a40a3b977ada475e6d4c6f1caaa79dfef85c088");
            pin("farmers_future_delight", "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76");
            pin("jei", "52d0782ad805c20b1061711faa64a5fdc4640639738f7cedb1e5b0be46fc8685");
            jei = new NativeJei();
            try {
                FMLEventChannel channel = NativeJei.channel();
                if (channel != null) {
                    channel.register(new PacketTap());
                    packetTap = true;
                }
            } catch (RuntimeException unsupported) {
                mark("TRANSFER_TAP_UNAVAILABLE", unsupported.toString());
            }
            MinecraftForge.EVENT_BUS.register(this);
            mark("ARMED", "world=" + WORLD + " inputs=sealed_r91+ffd_1.7.1_9983436+jei_4.16.1.1013 packet_tap=" + packetTap);
        } catch (Exception error) { fail(error); }
    }

    @SubscribeEvent public void serverTick(TickEvent.PlayerTickEvent event) {
        if (invalid || finished || serverAccepted || event.phase != TickEvent.Phase.END || !(event.player instanceof EntityPlayerMP)) return;
        EntityPlayerMP player = (EntityPlayerMP) event.player;
        if (!(player.getServer() instanceof IntegratedServer)) return;
        IntegratedServer server = (IntegratedServer) player.getServer();
        if (!WORLD.equals(server.getFolderName())) return;
        try {
            require(server.isCallingFromMinecraftThread() && !server.getPublic() && server.getPlayerList().getPlayers().size() == 1
                    && player.connection.getNetworkManager().isLocalChannel(), "not an isolated local server player");
            if (bench == null) {
                if (player.dimension != 0 || player.isCreative() || player.isSpectator()
                        || !(player.openContainer instanceof ContainerWorkbench)) return;
                ContainerWorkbench table = (ContainerWorkbench) player.openContainer;
                if (!untouched(player, table)) return;
                Bench initial = new Bench(server, player, table);
                Path baseline = initial.pack(BASELINE);
                byte[] expected = fixture(BASELINE);
                require(tagIs(A) && Files.size(baseline) == expected.length && Arrays.equals(Files.readAllBytes(baseline), expected)
                        && !Files.exists(initial.pack(REPLACE)), "wrong baseline pack or server chain tag");
                mark("SERVER_A", initial.snapshot(A).toString());
                bench = initial;
            } else {
                Bench current = bench;
                require(current.server == server && current.player == player && player.world == current.world
                        && current.table == player.openContainer && current.table.windowId == current.window
                        && !player.isCreative() && !player.isSpectator(), "original survival workbench/session lost");
                if (received == null) {
                    require(untouched(player, current.table), "inventory, cursor, result or grid changed before JEI packet");
                } else if (!untouched(player, current.table)) {
                    require(updated && tagIs(B) && current.transferred(), "unexpected authoritative JEI transfer state");
                    mark("SERVER_TRANSFER", current.snapshot(B) + " mouse_ns=" + received.nanos);
                    serverAccepted = true;
                    return;
                }
                if (reloadRequested && !updated) {
                    require(tagIs(A), "server tag changed before the controlled reload");
                    Files.write(current.pack(REPLACE), fixture(REPLACE), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                    LootTable old = current.world.getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON);
                    int count = server.getCommandManager().executeCommand(server, "/reload");
                    require(count == 1 && old != current.world.getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON)
                            && tagIs(B) && untouched(player, current.table), "native /reload did not publish B and leave the original bench untouched");
                    mark("SERVER_B", current.snapshot(B) + " command=/reload source=sidecar_server_thread");
                    updated = true;
                }
                if (transferRequested && !serverPrepared) {
                    require(updated && tagIs(B) && untouched(player, current.table), "wrong pre-transfer server snapshot");
                    mark("SERVER_PRE_TRANSFER", current.snapshot(B).toString());
                    serverPrepared = true;
                }
            }
        } catch (Exception error) { fail(error); }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void keyboard(GuiScreenEvent.KeyboardInputEvent.Pre event) {
        if (invalid || focusInput != null || !(event.getGui() instanceof GuiCrafting) || !Display.isActive()
                || !Keyboard.getEventKeyState() || Keyboard.isRepeatEvent() || mode() == null) return;
        try {
            Minecraft mc = Minecraft.getMinecraft();
            GuiCrafting gui = (GuiCrafting) event.getGui();
            if (!inSession(mc, gui) || !tagIs(updated ? B : A)) return;
            IJeiRuntime runtime = NativeJei.runtime();
            if (runtime == null || runtime.getIngredientListOverlay().hasKeyboardFocus()) return;
            int key = Keyboard.getEventKey();
            ItemStack query;
            if (mode() == IFocus.Mode.OUTPUT) {
                if (!KeyBindings.showRecipe.isActiveAndMatches(key)) return;
                Object hovered = runtime.getIngredientListOverlay().getIngredientUnderMouse();
                if (!is(hovered, SIGN, 0)) return;
                query = (ItemStack) hovered;
            } else {
                if (!KeyBindings.showUses.isActiveAndMatches(key)) return;
                Slot slot = gui.getSlotUnderMouse();
                if (slot == null || slot.inventory != mc.player.inventory || !is(slot.getStack(), focusItem(), 0)) return;
                query = slot.getStack();
            }
            if (parent == null) { parent = gui; connection = mc.getConnection().getNetworkManager(); }
            focusInput = query.copy();
            keyNanos = Keyboard.getEventNanoseconds();
            keyTick = clientTick;
            mark("KEY", step + " source=lwjgl_keyboard_pre key=" + key + " ns=" + keyNanos + " focus=" + stack(query));
        } catch (Exception error) { fail(error); }
    }

    @SubscribeEvent public void draw(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (invalid || !(event.getGui() instanceof RecipesGui) || parent == null || step == Step.DONE) return;
        try {
            Minecraft mc = Minecraft.getMinecraft();
            RecipesGui gui = (RecipesGui) event.getGui();
            require(inSession(mc, parent) && gui.getParentScreen() == parent && mc.currentScreen == gui, "wrong JEI parent/window/session");
            RecipeLayout layout = jei.sign(gui);
            if (step == Step.HOLD) {
                require(gui == heldGui && layout == held, "pre-opened layout was replaced or left");
                if (updated && tagIs(B)) {
                    mark("HELD_STALE_A", "same_layout=true client_tag=" + B + " cells=" + NativeJei.cells(layout, A));
                    step = Step.A_REMOVED;
                }
                return;
            }
            if (step == Step.A_REMOVED && focusInput != null && jei.focused(gui, IFocus.Mode.INPUT, A))
                require(layout == null, "native retired A screen still displays the sign");
            if (focusInput == null || step == Step.A_REMOVED || mode() == null || layout == null
                    || !jei.focused(gui, mode(), focusItem())) return;
            require(layout != held && tagIs(updated ? B : A), "lookup reused held layout or wrong client tag");
            mark("RENDERED", step + " key_ns=" + keyNanos + " recipe=" + SIGN + " cells=" + NativeJei.cells(layout, updated ? B : A));
            focusInput = null;
            switch (step) {
                case A_USE: step = Step.A_RECIPE; break;
                case A_RECIPE:
                    heldGui = gui;
                    held = layout;
                    step = Step.HOLD;
                    reloadRequested = true;
                    break;
                case B_USE: step = Step.B_RECIPE; break;
                case B_RECIPE:
                    transferable = layout;
                    step = Step.TRANSFER;
                    mark("LOOKUPS_OK", "native A and B recipe/use; held page is explicitly stale");
                    RecipeTransferButton button = layout.getRecipeTransferButton();
                    transferRequested = packetTap && ServerInfo.isJeiOnServer() && button != null && button.visible && button.enabled;
                    if (!transferRequested) {
                        mark("TRANSFER_UNAVAILABLE", "no safe native button/channel; lookups only");
                        finished = true;
                        step = Step.DONE;
                    }
                    break;
                default: throw new IllegalStateException("unexpected render step");
            }
        } catch (Exception error) { fail(error); }
    }

    @SubscribeEvent public void clientTick(TickEvent.ClientTickEvent event) {
        if (invalid || event.phase != TickEvent.Phase.END || parent == null || step == Step.DONE) return;
        clientTick++;
        try {
            Minecraft mc = Minecraft.getMinecraft();
            require(inSession(mc, parent), "lost the bound local workbench or connection");
            require(step != Step.HOLD || mc.currentScreen == heldGui, "left old layout before post-reload paint");
            if (step == Step.A_REMOVED && focusInput != null && clientTick - keyTick >= 4) {
                boolean opened = mc.currentScreen instanceof RecipesGui;
                require((!opened && mc.currentScreen == parent) || (opened
                        && jei.focused((RecipesGui) mc.currentScreen, IFocus.Mode.INPUT, A)), "old A lookup had no matching observation");
                require(tagIs(B) && !NativeJei.signUsage(focusInput), "new JEI usage for retired A still contains the sign");
                mark("RETIRED_A", "key_ns=" + keyNanos + " native_screen_opened=" + opened + " registry_crosscheck_target_absent=true");
                focusInput = null;
                step = Step.B_USE;
            }
            if (serverPrepared && !transferReady) {
                require(mc.currentScreen == heldGui && jei.sign(heldGui) == transferable, "left B layout before transfer was armed");
                transferReady = true;
                mark("TRANSFER_READY", "click the enabled + once, unmodified");
            }
            if (click != null) {
                require(clientTick - click.tick <= 120, "native button click did not yield a verified server receipt");
                if (serverAccepted && mc.currentScreen == parent) {
                    mark("COMPLETE", "same_window=" + bench.window + " native_button_return=true mouse_ns=" + click.nanos);
                    finished = true;
                    step = Step.DONE;
                }
            }
        } catch (Exception error) { fail(error); }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void mouse(GuiScreenEvent.MouseInputEvent.Pre event) {
        if (invalid || step != Step.TRANSFER || !transferReady || click != null || event.getGui() != heldGui) return;
        mouseNanos = Display.isActive() && Mouse.getEventButton() == 0 && Mouse.getEventButtonState() ? Mouse.getEventNanoseconds() : 0;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void action(GuiScreenEvent.ActionPerformedEvent.Pre event) {
        if (invalid || step != Step.TRANSFER || !transferReady || click != null || event.getGui() != heldGui
                || event.getButton() != transferable.getRecipeTransferButton()) return;
        try {
            GuiScreen gui = event.getGui();
            Minecraft mc = Minecraft.getMinecraft();
            require(mouseNanos != 0 && mouseNanos == Mouse.getEventNanoseconds() && Mouse.getEventButton() == 0
                    && Mouse.getEventButtonState() && Display.isActive() && !GuiScreen.isShiftKeyDown()
                    && !GuiScreen.isCtrlKeyDown() && !GuiScreen.isAltKeyDown() && inSession(mc, parent), "not the qualified unmodified native left click");
            require(jei.sign((RecipesGui) gui) == transferable && jei.focused((RecipesGui) gui, IFocus.Mode.OUTPUT, SIGN)
                    && tagIs(B) && event.getButton().enabled && event.getButton().visible, "not the armed B recipe transfer button");
            int x = Mouse.getEventX() * gui.width / mc.displayWidth;
            int y = gui.height - Mouse.getEventY() * gui.height / mc.displayHeight - 1;
            require(x >= event.getButton().x && x < event.getButton().x + event.getButton().width
                    && y >= event.getButton().y && y < event.getButton().y + event.getButton().height, "mouse event is outside the real transfer button");
            mark("NATIVE_PLUS_PRE", "source=lwjgl_mouse_pre+forge_action_pre x=" + x + " y=" + y + " mouse_ns=" + mouseNanos);
            click = new Click(mouseNanos, clientTick);
        } catch (Exception error) { fail(error); }
    }

    public final class PacketTap {
        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void receive(FMLNetworkEvent.ServerCustomPacketEvent event) {
            Bench owner = bench;
            if (invalid || finished || owner == null || !"jei".equals(event.getPacket().channel())
                    || !(event.getHandler() instanceof NetHandlerPlayServer)
                    || ((NetHandlerPlayServer) event.getHandler()).player != owner.player) return;
            // These absolute reads leave indices, lifetime, event and actual JEI handling untouched.
            ByteBuf buffer = event.getPacket().payload();
            int size = buffer.readableBytes(), start = buffer.readerIndex();
            if (size < 1 || buffer.getUnsignedByte(start) != PacketIdServer.RECIPE_TRANSFER.ordinal()) return;
            try {
                Click action = click;
                require(serverPrepared && action != null && received == null && size >= 4 && size <= 256
                        && buffer.getUnsignedByte(start + size - 2) == 0, "unexpected or max JEI transfer packet");
                mark("JEI_SERVER_PACKET", "channel=jei kind=RECIPE_TRANSFER bytes=" + size + " mouse_ns=" + action.nanos);
                received = action;
            } catch (Exception error) { fail(error); }
        }
    }

    private IFocus.Mode mode() {
        switch (step) {
            case A_USE: case A_REMOVED: case B_USE: return IFocus.Mode.INPUT;
            case A_RECIPE: case B_RECIPE: return IFocus.Mode.OUTPUT;
            default: return null;
        }
    }

    private String focusItem() { return mode() == IFocus.Mode.OUTPUT ? SIGN : step == Step.B_USE ? B : A; }

    private boolean inSession(Minecraft mc, GuiCrafting gui) {
        Bench known = bench;
        return known != null && mc.player != null && mc.world != null && mc.world.isRemote && mc.player.dimension == 0
                && mc.getIntegratedServer() == known.server && mc.getConnection() != null
                && mc.getConnection().getNetworkManager().isLocalChannel() && mc.player.getUniqueID().equals(known.owner)
                && gui.inventorySlots instanceof ContainerWorkbench && gui.inventorySlots == mc.player.openContainer
                && gui.inventorySlots.windowId == known.window
                && (parent == null || (parent == gui && connection == mc.getConnection().getNetworkManager()));
    }

    private static boolean tagIs(String item) {
        IRecipe recipe = CraftingManager.REGISTRY.getObject(TARGET);
        require(recipe != null && recipe.getIngredients().size() == 9, "missing production sign recipe");
        for (int slot : new int[]{0, 2}) {
            Ingredient ingredient = recipe.getIngredients().get(slot);
            ItemStack[] stacks = ingredient.getMatchingStacks(); // Native Ingredient selects client/server by logical side.
            if (stacks.length != 1 || !is(stacks[0], item, 1)) return false;
        }
        return true;
    }

    static boolean is(Object value, String id, int count) {
        if (!(value instanceof ItemStack)) return false;
        ItemStack stack = (ItemStack) value;
        return !stack.isEmpty() && stack.getMetadata() == 0 && !stack.hasTagCompound()
                && id.equals(String.valueOf(stack.getItem().getRegistryName())) && (count == 0 || stack.getCount() == count);
    }

    static JsonElement stack(ItemStack stack) {
        if (stack.isEmpty()) return JsonNull.INSTANCE;
        JsonArray row = new JsonArray();
        row.add(String.valueOf(stack.getItem().getRegistryName()));
        row.add(stack.getMetadata());
        row.add(stack.getCount());
        row.add(stack.hasTagCompound());
        return row;
    }

    private static JsonArray stacks(Iterable<ItemStack> source) {
        JsonArray rows = new JsonArray();
        for (ItemStack item : source) rows.add(stack(item));
        return rows;
    }

    private static boolean supplies(EntityPlayerMP player, boolean moved) {
        if (!player.inventory.getItemStack().isEmpty() || player.inventory.armorInventory.stream().anyMatch(s -> !s.isEmpty())
                || player.inventory.offHandInventory.stream().anyMatch(s -> !s.isEmpty())) return false;
        int a = 0, b = 0, planks = 0;
        for (ItemStack stack : player.inventory.mainInventory) {
            if (stack.isEmpty()) continue;
            if (is(stack, A, 0)) a += stack.getCount();
            else if (is(stack, B, 0)) b += stack.getCount();
            else if (is(stack, PLANK, 0)) planks += stack.getCount();
            else return false;
        }
        return a == 2 && b == (moved ? 0 : 2) && planks == (moved ? 0 : 6);
    }

    private static boolean untouched(EntityPlayerMP player, ContainerWorkbench table) {
        return table.craftMatrix.isEmpty() && table.getSlot(0).getStack().isEmpty() && supplies(player, false);
    }

    private static final class Bench {
        final IntegratedServer server;
        final EntityPlayerMP player;
        final WorldServer world;
        final ContainerWorkbench table;
        final UUID owner;
        final int window;
        final Path packs;

        Bench(IntegratedServer server, EntityPlayerMP player, ContainerWorkbench table) throws IOException {
            this.server = server;
            this.player = player;
            this.world = player.getServerWorld();
            this.table = table;
            owner = player.getUniqueID();
            window = table.windowId;
            packs = PROFILE.resolve("saves").resolve(WORLD).resolve("datapacks");
            require(packs.equals(packs.toRealPath()) && packs.getParent().equals(world.getSaveHandler()
                    .getWorldDirectory().toPath().toRealPath()), "redirected or wrong world/datapacks folder");
        }

        Path pack(String name) throws IOException {
            Path path = packs.resolve(name);
            require(packs.equals(packs.toRealPath()) && (!Files.exists(path) || path.equals(path.toRealPath())), "redirected pack");
            return path;
        }

        boolean transferred() {
            for (int i = 0; i < 9; i++) {
                ItemStack slot = table.craftMatrix.getStackInSlot(i);
                if (!(i == 1 ? slot.isEmpty() : is(slot, i < 3 ? B : PLANK, 1))) return false;
            }
            return supplies(player, true) && is(table.getSlot(0).getStack(), SIGN, 6)
                    && table.craftResult.getRecipeUsed() == CraftingManager.REGISTRY.getObject(TARGET);
        }

        JsonObject snapshot(String tag) {
            JsonObject row = new JsonObject();
            row.addProperty("server_tick", world.getTotalWorldTime());
            row.addProperty("window", window);
            row.addProperty("player", owner.toString());
            row.addProperty("chains", tag);
            row.add("inventory", stacks(player.inventory.mainInventory));
            row.add("armor", stacks(player.inventory.armorInventory));
            row.add("offhand", stacks(player.inventory.offHandInventory));
            row.add("cursor", stack(player.inventory.getItemStack()));
            JsonArray grid = new JsonArray();
            for (int i = 0; i < 9; i++) grid.add(stack(table.craftMatrix.getStackInSlot(i)));
            row.add("grid", grid);
            row.add("result", stack(table.getSlot(0).getStack()));
            IRecipe recipe = table.craftResult.getRecipeUsed();
            row.addProperty("recipe_used", recipe == null ? null : String.valueOf(recipe.getRegistryName()));
            return row;
        }
    }

    private static byte[] fixture(String name) throws IOException {
        try (InputStream input = R91WorkbenchJeiSmoke.class.getResourceAsStream(name)) {
            require(input != null, "missing embedded pack " + name);
            byte[] bytes = new byte[2048];
            int n = 0, read;
            while (n < bytes.length && (read = input.read(bytes, n, bytes.length - n)) != -1) n += read;
            require(n > 0 && n < bytes.length, "unexpected fixture size");
            return Arrays.copyOf(bytes, n);
        }
    }

    private static void pin(String mod, String expected) throws Exception {
        Path jar = Loader.instance().getIndexedModList().get(mod).getSource().toPath().toRealPath();
        require(jar.getParent().equals(PROFILE.resolve("mods")) && Files.isRegularFile(jar), "unexpected loaded JAR path for " + mod);
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (InputStream input = Files.newInputStream(jar)) {
            byte[] bytes = new byte[65536];
            for (int n; (n = input.read(bytes)) != -1;) sha.update(bytes, 0, n);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : sha.digest()) hex.append(String.format("%02x", b & 255));
        require(expected.contentEquals(hex), "wrong loaded JAR SHA-256 for " + mod);
    }

    static void require(boolean value, String reason) { if (!value) throw new IllegalStateException(reason); }
    private static void mark(String event, String details) { FMLLog.log.info("[R91_WORKBENCH_JEI] {} {} {}", RUN, event, details); }
    private synchronized void fail(Exception cause) {
        if (!invalid) { invalid = true; mark("INVALID", cause.toString()); }
    }

    private static final class Click {
        final long nanos;
        final int tick;
        Click(long nanos, int tick) { this.nanos = nanos; this.tick = tick; }
    }
}
