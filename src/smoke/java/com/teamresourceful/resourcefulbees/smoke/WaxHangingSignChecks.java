package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.hive.BlockWaxedHangingSign;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.SPacketSetSlot;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.Display;
import xy177.farmersfuturedelight.common.FFDSignText;

import java.awt.AWTException;
import java.awt.Robot;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Live integrated-world editor smoke. A separate opt-in sends desktop keyboard and mouse input. */
final class WaxHangingSignChecks {
    static final String MODE = "resourcefulbees.smoke.waxHangingSigns";
    static final String DESKTOP_INPUT = MODE + ".desktopInput";
    private static final String WORLD = "ResourcefulBeesWaxHangingSigns";
    private static final String EDITOR = "com.teamresourceful.resourcefulbees.client.GuiWaxedHangingSign";
    private static final String RENDERER = "com.teamresourceful.resourcefulbees.client.RenderWaxedHangingSign";
    private static final String[] EMPTY = {"", "", "", ""};
    private static final int[] DIGIT_KEYS = {Keyboard.KEY_0, Keyboard.KEY_1, Keyboard.KEY_2, Keyboard.KEY_3,
            Keyboard.KEY_4, Keyboard.KEY_5, Keyboard.KEY_6, Keyboard.KEY_7, Keyboard.KEY_8, Keyboard.KEY_9};
    private static final BlockPos CEILING = new BlockPos(5, 90, 8);
    private static final BlockPos WALL = new BlockPos(11, 90, 8);

    private enum Edit {
        CEILING_FRONT(CEILING, "waxed_hanging_sign", CEILING.up(), false, "101", "", "12", "13"),
        CEILING_BACK(CEILING, "waxed_hanging_sign", CEILING, true, "201", "22", "", "23"),
        WALL_FRONT(WALL, "waxed_wall_hanging_sign", WALL.east(), false, "301", "32", "", "33"),
        WALL_BACK(WALL, "waxed_wall_hanging_sign", WALL, true, "401", "", "42", "43");

        final BlockPos pos, click;
        final String blockId;
        final boolean back;
        final String[] lines;
        final List<Stroke> keys;

        Edit(BlockPos pos, String blockId, BlockPos click, boolean back, String... lines) {
            this.pos = pos;
            this.blockId = blockId;
            this.click = click;
            this.back = back;
            this.lines = lines;
            keys = keysFor(lines);
        }
    }

    private static final class Stroke {
        final char character;
        final int lwjgl, awt;

        Stroke(char character, int lwjgl, int awt) {
            this.character = character;
            this.lwjgl = lwjgl;
            this.awt = awt;
        }
    }

    private static final class ScreenInput {
        private static final Method TYPE = ReflectionHelper.findMethod(GuiScreen.class,
                "keyTyped", "func_73869_a", char.class, int.class);
        private static final Method CLICK = ReflectionHelper.findMethod(GuiScreen.class,
                "mouseClicked", "func_73864_a", int.class, int.class, int.class);

        static void type(GuiScreen screen, Stroke key) { invoke(TYPE, screen, key.character, key.lwjgl); }
        static void clickDone(GuiScreen screen) { invoke(CLICK, screen, screen.width / 2, screen.height - 16, 0); }

        private static void invoke(Method method, GuiScreen screen, Object... args) {
            try {
                method.invoke(screen, args);
            } catch (InvocationTargetException ex) {
                throw new IllegalStateException("Hanging sign editor input failed", ex.getCause());
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException("Could not drive the real hanging sign editor", ex);
            }
        }
    }

    private final boolean desktopInput = Boolean.getBoolean(DESKTOP_INPUT);

    // These are handed between the integrated server thread and the render/client thread.
    private volatile Edit ready, clientAccepted;
    private volatile String clientStatus = "waiting for world";
    private long deadline;
    private Edit active;
    private GuiScreen editor;
    private boolean interacted, pointedAtDone, clickedDone;
    private int keyIndex;
    private long nextInputAt;
    private Robot input;
    private int heldKey = KeyEvent.VK_UNDEFINED;
    private boolean heldMouse;

    void launch(Minecraft client) {
        require(Boolean.getBoolean(MODE), "The live hanging sign smoke must be explicitly enabled with " + MODE);
        require(!Files.exists(client.mcDataDir.toPath().resolve("saves").resolve(WORLD)),
                "Hanging sign smoke requires a fresh scratch world");
        FMLLog.log.info("[hanging sign smoke] Input: {}", desktopInput ? "desktop keyboard and mouse (AWT Robot)"
                : "the real GuiScreen key/mouse handlers (no desktop events)");
        client.gameSettings.pauseOnLostFocus = false;
        client.gameSettings.renderDistanceChunks = 4;
        client.gameSettings.thirdPersonView = 0;
        client.launchIntegratedServer(WORLD, WORLD,
                new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT));
    }

    /** Run on the integrated server's overworld tick, once its one local player is present. */
    boolean tick(WorldServer world, EntityPlayerMP player) {
        Edit edit = ready;
        if (edit == null) {
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
            world.setWorldTime(6000);
            for (int x = 3; x <= 13; ++x) for (int z = 4; z <= 12; ++z) {
                world.setBlockState(new BlockPos(x, 88, z), Blocks.STONE.getDefaultState());
            }
            world.setBlockState(CEILING.up(), Blocks.STONE.getDefaultState());
            world.setBlockState(WALL.east(), Blocks.STONE.getDefaultState());
            begin(Edit.CEILING_FRONT, player);
        } else if (clientAccepted == edit && matches(world, edit)) {
            BlockWaxedHangingSign.Tile sign = (BlockWaxedHangingSign.Tile) world.getTileEntity(edit.pos);
            // Matching text in the independent server tile rules out a client-only preview.
            require(sign.getPlayer() == null, "Server did not release editor ownership: " + edit);
            FMLLog.log.info("[hanging sign smoke] {} matched both server and client tiles", edit);
            if (edit == Edit.WALL_BACK) {
                require(matches(world, Edit.CEILING_BACK), "Wall edits changed the previously submitted ceiling text");
                return true;
            }
            begin(Edit.values()[edit.ordinal() + 1], player);
        } else {
            require(System.nanoTime() - deadline < 0, "Hanging sign " + edit + " timed out: " + clientStatus
                    + "; server " + describeTile(world, edit)
                    + (desktopInput ? ". Keep Minecraft focused with a layout that types digits." : ""));
        }
        return false;
    }

    private void begin(Edit edit, EntityPlayerMP player) {
        ItemStack held = edit.back ? ItemStack.EMPTY : new ItemStack(signItem());
        player.setHeldItem(EnumHand.MAIN_HAND, held);
        player.connection.sendPacket(new SPacketSetSlot(-2, player.inventory.currentItem, held));
        Vec3d feet = new Vec3d(edit.pos.getX() + .5, edit.pos.getY() - 1, edit.pos.getZ() + (edit.back ? 3 : -2));
        // Hit the lower face of the ceiling support, the west face of the wall support, or the board.
        Vec3d aim = new Vec3d(edit.click).addVector(edit == Edit.WALL_FRONT ? .01 : .5,
                edit == Edit.CEILING_FRONT ? .01 : .33, .5);
        Vec3d ray = aim.subtract(feet.addVector(0, player.getEyeHeight(), 0));
        float yaw = (float) Math.toDegrees(Math.atan2(-ray.x, ray.z));
        float pitch = (float) Math.toDegrees(Math.atan2(-ray.y, Math.hypot(ray.x, ray.z)));
        player.connection.setPlayerLocation(feet.x, feet.y, feet.z, yaw, pitch);
        deadline = System.nanoTime() + 25_000_000_000L;
        ready = edit;
    }

    /** Run on client tick END. Neither input mode writes tile fields or sends a fixture-created sign packet. */
    void observe(Minecraft client) {
        long now = System.nanoTime();
        if (heldKey != KeyEvent.VK_UNDEFINED || heldMouse) {
            if (now - nextInputAt < 0 && client.currentScreen == editor && Display.isActive()) return;
            releaseInput();
            nextInputAt = now + 50_000_000L;
        }
        Edit edit = ready;
        if (edit == null || clientAccepted == edit || client.player == null || client.world == null) return;
        if (active != edit) {
            active = edit;
            interacted = pointedAtDone = clickedDone = false;
            editor = null;
            keyIndex = 0;
        }
        if (!interacted) {
            clientStatus = "waiting for the in-game crosshair and held item";
            RayTraceResult hit = client.objectMouseOver;
            double relativeZ = client.player.posZ - (edit.pos.getZ() + .5);
            if (client.currentScreen != null || hit == null || hit.typeOfHit != RayTraceResult.Type.BLOCK
                    || !edit.click.equals(hit.getBlockPos()) || (edit.back ? relativeZ < 1.5 : relativeZ > -1.5)
                    || !(edit.back ? client.player.getHeldItemMainhand().isEmpty()
                            : client.player.getHeldItemMainhand().getItem() == signItem())) return;
            client.playerController.processRightClickBlock(client.player, client.world, hit.getBlockPos(), hit.sideHit,
                    hit.hitVec, EnumHand.MAIN_HAND); // The ordinary use-block CPacket, not a server-side open call.
            interacted = true;
            clientStatus = "waiting for the sign editor packet";
            return;
        }
        if (editor == null) {
            if (client.currentScreen == null) return;
            require(EDITOR.equals(client.currentScreen.getClass().getName()),
                    "Wrong GUI for " + edit + ": " + client.currentScreen.getClass().getName());
            editor = client.currentScreen;
            checkModel(client, edit);
            nextInputAt = now + 300_000_000L;
            FMLLog.log.info("[hanging sign smoke] {} opened via normal client interaction", edit);
        }
        if (clickedDone) {
            if (client.currentScreen == null) {
                clientStatus = "editor closed; client " + describeTile(client.world, edit);
                if (matches(client.world, edit)) clientAccepted = edit;
            } else {
                clientStatus = "clicked Done, but the screen is " + client.currentScreen.getClass().getSimpleName();
            }
            return;
        }
        require(client.currentScreen == editor, "Editor closed before the scripted Done click: " + edit);
        if (now - nextInputAt < 0) return;
        if (!desktopInput) {
            if (keyIndex < edit.keys.size()) {
                ScreenInput.type(editor, edit.keys.get(keyIndex++));
                nextInputAt = now + 50_000_000L;
                clientStatus = "typing through the real editor's key handler (" + keyIndex + "/" + edit.keys.size() + ")";
            } else {
                clickedDone = true;
                // Run the real button hit test and action; onGuiClosed sends the production FFD payload.
                ScreenInput.clickDone(editor);
                require(client.currentScreen == null, "The real Done button did not close the editor: " + edit);
            }
            return;
        }
        if (!Display.isActive()) {
            clientStatus = "waiting for the sign editor window to be focused";
            return;
        }
        if (input == null) {
            try { input = new Robot(); }
            catch (AWTException e) { throw new IllegalStateException("Desktop input is unavailable", e); }
        }
        if (keyIndex < edit.keys.size()) {
            // Hold each OS event through a client tick before releasing it.
            heldKey = edit.keys.get(keyIndex++).awt;
            input.keyPress(heldKey);
            clientStatus = "typing via desktop keyboard (" + keyIndex + "/" + edit.keys.size() + ")";
            nextInputAt = now + 50_000_000L;
        } else if (!pointedAtDone) {
            // LWJGL cursor Y starts at the bottom; the Done button is centered 16 GUI pixels above it.
            require(!Mouse.isGrabbed(), "Mouse still grabbed by the world in " + edit);
            Mouse.setCursorPosition(client.displayWidth / 2, 16 * client.displayHeight / editor.height);
            pointedAtDone = true;
            nextInputAt = now + 400_000_000L;
        } else {
            int x = Mouse.getX() * editor.width / client.displayWidth;
            int y = editor.height - Mouse.getY() * editor.height / client.displayHeight - 1;
            require(!Mouse.isGrabbed() && Math.abs(x - editor.width / 2) < 10 && Math.abs(y - (editor.height - 16)) < 6,
                    "Pointer moved away from Done; leave input to the fixture while it runs");
            input.mousePress(InputEvent.BUTTON1_DOWN_MASK);
            heldMouse = true;
            clickedDone = true;
            nextInputAt = now + 50_000_000L;
        }
    }

    private void releaseInput() {
        if (heldKey != KeyEvent.VK_UNDEFINED) {
            input.keyRelease(heldKey);
            heldKey = KeyEvent.VK_UNDEFINED;
        }
        if (heldMouse) {
            input.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
            heldMouse = false;
        }
    }

    private static void checkModel(Minecraft client, Edit edit) {
        IBlockState state = client.world.getBlockState(edit.pos);
        TileEntity sign = client.world.getTileEntity(edit.pos);
        require(state.getBlock() == WaxContent.block(edit.blockId) && sign instanceof BlockWaxedHangingSign.Tile,
                "Editor opened without the expected hanging sign block and tile: " + edit);
        require(client.getBlockRendererDispatcher().getModelForState(state.getActualState(client.world, edit.pos))
                        != client.getRenderItem().getItemModelMesher().getModelManager().getMissingModel(),
                "Missing baked model for " + edit);
        Object renderer = TileEntityRendererDispatcher.instance.getRenderer(sign);
        require(renderer != null && RENDERER.equals(renderer.getClass().getName()), "Wrong text renderer for " + edit);
    }

    private static boolean matches(World world, Edit edit) {
        TileEntity tile = world.getTileEntity(edit.pos);
        if (!(tile instanceof BlockWaxedHangingSign.Tile)
                || world.getBlockState(edit.pos).getBlock() != WaxContent.block(edit.blockId)) return false;
        BlockWaxedHangingSign.Tile sign = (BlockWaxedHangingSign.Tile) tile;
        Edit front = edit.back ? Edit.values()[edit.ordinal() - 1] : edit;
        return matchesLines(sign.signText, front.lines) && matchesLines(FFDSignText.getBackText(sign), edit.back ? edit.lines : EMPTY);
    }

    private static String describeTile(World world, Edit edit) {
        TileEntity tile = world.getTileEntity(edit.pos);
        if (!(tile instanceof BlockWaxedHangingSign.Tile)) return "tile missing or replaced";
        BlockWaxedHangingSign.Tile sign = (BlockWaxedHangingSign.Tile) tile;
        ITextComponent[] lines = edit.back ? FFDSignText.getBackText(sign) : sign.signText;
        return (edit.back ? "back" : "front") + " lines=" + Arrays.toString(Arrays.stream(lines)
                .map(line -> line == null ? null : line.getUnformattedText()).toArray(String[]::new));
    }

    private static boolean matchesLines(ITextComponent[] actual, String[] expected) {
        if (actual.length != expected.length) return false;
        for (int line = 0; line < expected.length; ++line) {
            if (actual[line] == null || !expected[line].equals(actual[line].getUnformattedText())) return false;
        }
        return true;
    }

    private static List<Stroke> keysFor(String[] lines) {
        List<Stroke> keys = new ArrayList<>();
        for (int i = 0; i < lines.length; ++i) {
            // Digits avoid depending on the active IME converting Roman letter input.
            if (i == 0) {
                keys.add(new Stroke('9', Keyboard.KEY_9, KeyEvent.VK_9));
                keys.add(new Stroke('\b', Keyboard.KEY_BACK, KeyEvent.VK_BACK_SPACE));
            }
            for (int j = 0; j < lines[i].length(); ++j) {
                char c = lines[i].charAt(j);
                keys.add(new Stroke(c, DIGIT_KEYS[c - '0'], KeyEvent.VK_0 + c - '0'));
            }
            if (i < lines.length - 1) {
                keys.add(i == 0 ? new Stroke('\t', Keyboard.KEY_TAB, KeyEvent.VK_TAB)
                        : new Stroke('\r', Keyboard.KEY_RETURN, KeyEvent.VK_ENTER));
            }
        }
        return keys;
    }

    private static Item signItem() { return Item.getItemFromBlock(WaxContent.block("waxed_hanging_sign")); }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
