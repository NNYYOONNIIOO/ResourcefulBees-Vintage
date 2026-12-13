package com.teamresourceful.resourcefulbees.client.locator;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.locator.BeeLocatorItem;
import com.teamresourceful.resourcefulbees.locator.BeeLocatorNetwork;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.resources.Locale;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.network.FMLEmbeddedChannel;
import net.minecraftforge.fml.common.network.FMLOutboundHandler;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.internal.FMLProxyPacket;
import net.minecraftforge.fml.relauncher.Side;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.lwjgl.input.Keyboard;
import sun.misc.Unsafe;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class BeeLocatorInputTest {
    private static final String CHANNEL = "rb_bee_locator";
    private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final ResourceLocation DIAMOND = new ResourceLocation("resourcefulbees", "diamond_bee");
    private static final List<ResourceLocation> CHOICES = Arrays.asList(COAL, DIAMOND);
    private static final Field LOCALE = field(I18n.class, "i18nLocale");
    private static final String CAPTURE = "rb_locator_input_test";
    private final List<String> requests = new ArrayList<>();
    private Map<ResourceLocation, BeeDefinition> species, oldSpecies;
    private Object oldLocale;
    private FMLEmbeddedChannel channel;
    private FMLOutboundHandler.OutboundTarget oldTarget;
    private RecordingClient client;
    private BeeLocatorItem locator;

    @BeforeClass @SuppressWarnings("unchecked") public static void bootstrap() throws Exception {
        Bootstrap.register();
        if (NetworkRegistry.INSTANCE.getChannel(CHANNEL, Side.CLIENT) != null) return;
        // Some mapped offline caches retain fixture-only Side values, without corresponding registry maps.
        EnumMap<Side, Map<String, FMLEmbeddedChannel>> channels =
                (EnumMap<Side, Map<String, FMLEmbeddedChannel>>) field(NetworkRegistry.class, "channels").get(NetworkRegistry.INSTANCE);
        EnumSet<Side> added = EnumSet.noneOf(Side.class);
        for (Side side : Side.values()) {
            if (channels.putIfAbsent(side, new ConcurrentHashMap<>()) == null) added.add(side);
        }
        try {
            BeeLocatorNetwork.register();
        } finally {
            added.forEach(channels::remove);
        }
    }

    @Before @SuppressWarnings("unchecked") public void setUp() throws Exception {
        oldLocale = LOCALE.get(null);
        LOCALE.set(null, new Locale());
        species = (Map<ResourceLocation, BeeDefinition>) field(BeeContent.class, "SPECIES").get(null);
        oldSpecies = new LinkedHashMap<>(species);
        BundledDefaults defaults = BundledDefaults.load();
        for (ResourceLocation choice : CHOICES) species.put(choice, BeeDefinition.load(defaults, choice));

        // Real Forge button, inventory, and codec; no display, native keyboard, audio engine or connection.
        Unsafe allocator = (Unsafe) field(Unsafe.class, "theUnsafe").get(null);
        client = (RecordingClient) allocator.allocateInstance(RecordingClient.class);
        client.sound = (RecordingSound) allocator.allocateInstance(RecordingSound.class);
        client.player = (EntityPlayerSP) allocator.allocateInstance(EntityPlayerSP.class);
        client.player.inventory = new InventoryPlayer(client.player);
        Constructor<BeeLocatorItem> constructor = BeeLocatorItem.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        locator = constructor.newInstance();

        channel = NetworkRegistry.INSTANCE.getChannel(CHANNEL, Side.CLIENT);
        oldTarget = channel.attr(FMLOutboundHandler.FML_MESSAGETARGET).get();
        // Intercept after the FML codec and before it dispatches to the server connection.
        channel.pipeline().addAfter("fml:outbound", CAPTURE, new ChannelOutboundHandlerAdapter() {
            @Override public void write(ChannelHandlerContext ctx, Object message, ChannelPromise promise) {
                FMLProxyPacket packet = (FMLProxyPacket) message;
                ByteBuf data = packet.payload();
                try {
                    int discriminator = data.readUnsignedByte(), slot = data.readUnsignedByte();
                    int length = data.readUnsignedByte();
                    String bee = data.readCharSequence(length, StandardCharsets.UTF_8).toString();
                    requests.add(packet.channel() + "/" + discriminator + "/" + slot + "/" + bee + "/" + data.readableBytes());
                } finally {
                    data.release();
                }
                promise.setSuccess();
            }
        });
    }

    @After public void restore() throws Exception {
        if (channel != null && channel.pipeline().get(CAPTURE) != null) {
            channel.pipeline().remove(CAPTURE);
            channel.attr(FMLOutboundHandler.FML_MESSAGETARGET).set(oldTarget);
        }
        if (oldSpecies != null) {
            species.clear();
            species.putAll(oldSpecies);
        }
        LOCALE.set(null, oldLocale);
    }

    @Test public void tabAndSelectionKeysSendTheChosenBeeFromTheOriginalOffhandSlot() throws Exception {
        for (int key : new int[]{Keyboard.KEY_RETURN, Keyboard.KEY_NUMPADENTER, Keyboard.KEY_SPACE}) {
            GuiBeeLocator screen = open(40, CHOICES);
            clickRow(screen, 1);
            tab(screen, false);
            assertSame("Tab only moves focus", screen, client.currentScreen);
            press(screen, '\0', key);
            assertNull("focused Search closes the locator for key " + key, client.currentScreen);
        }
        assertEquals(Collections.nCopies(3, CHANNEL + "/1/40/resourcefulbees:diamond_bee/0"), requests);
        assertEquals(3, client.sound.presses);
    }

    @Test public void shiftTabFromTheListCancelsWithoutSendingARequest() throws Exception {
        GuiBeeLocator screen = open(2, CHOICES);
        clickRow(screen, 0);
        tab(screen, true);
        press(screen, ' ', Keyboard.KEY_SPACE);
        assertNull("Shift+Tab reaches Cancel instead of Search", client.currentScreen);
        assertEquals(Collections.emptyList(), requests);
        assertEquals(1, client.sound.presses);
    }

    @Test public void aKeyboardFocusedCandidateDoesNotArmSearchBeforeSelectionCallback() throws Exception {
        GuiBeeLocator screen = open(2, CHOICES);
        tab(screen, false);
        assertEquals("Tab enters the list on the first candidate", 0, field(GuiBeeLocator.class, "selected").getInt(screen));
        assertFalse(((GuiButton) field(GuiBeeLocator.class, "search").get(screen)).enabled);
        press(screen, '\0', Keyboard.KEY_RETURN);
        assertSame("Enter on the list is not the Search button", screen, client.currentScreen);
        tab(screen, false);
        press(screen, '\0', Keyboard.KEY_RETURN);
        assertNull("Tab skips disabled Search and reaches Cancel", client.currentScreen);
        assertEquals(Collections.emptyList(), requests);
    }

    @Test public void emptyListTabsDirectlyToCancel() throws Exception {
        GuiBeeLocator screen = open(2, Collections.emptyList());
        tab(screen, false);
        press(screen, '\0', Keyboard.KEY_RETURN);
        assertNull("No candidate or enabled Search to focus", client.currentScreen);
        assertEquals(Collections.emptyList(), requests);
    }

    @Test public void confirmationDoesNotSendAfterTheLocatorLeavesTheOpenSlot() throws Exception {
        GuiBeeLocator screen = open(40, CHOICES);
        clickRow(screen, 0);
        tab(screen, false);
        InventoryPlayer inventory = client.player.inventory;
        inventory.setInventorySlotContents(9, inventory.getStackInSlot(40));
        inventory.setInventorySlotContents(40, ItemStack.EMPTY);
        press(screen, '\0', Keyboard.KEY_RETURN);
        assertNull("invalid-slot confirmation retains the normal close behavior", client.currentScreen);
        assertEquals(Collections.emptyList(), requests);
    }

    @Test public void mouseSearchStillUsesTheOpenSlotAndSelectedBee() throws Exception {
        GuiBeeLocator screen = open(2, CHOICES);
        clickRow(screen, 0);
        screen.actionPerformed((GuiButton) field(GuiBeeLocator.class, "search").get(screen));
        assertNull(client.currentScreen);
        assertEquals(Collections.singletonList(CHANNEL + "/1/2/resourcefulbees:coal_bee/0"), requests);
    }

    private GuiBeeLocator open(int slot, List<ResourceLocation> bees) {
        client.player.inventory.currentItem = 3;
        client.player.inventory.setInventorySlotContents(slot, new ItemStack(locator));
        GuiBeeLocator screen = new GuiBeeLocator(slot, bees);
        screen.setWorldAndResolution(client, 320, 240);
        client.currentScreen = screen;
        return screen;
    }

    private static void clickRow(GuiBeeLocator screen, int index) throws Exception {
        // Exercise the production GuiSlot callback without constructing a native mouse device.
        Object choices = field(GuiBeeLocator.class, "list").get(screen);
        Method click = choices.getClass().getDeclaredMethod("elementClicked", int.class, boolean.class, int.class, int.class);
        click.setAccessible(true);
        click.invoke(choices, index, false, 80, 36 + index * 36);
    }

    private static void press(GuiBeeLocator screen, char typed, int key) throws Exception {
        Method input = GuiScreen.class.getDeclaredMethod("keyTyped", char.class, int.class);
        input.setAccessible(true);
        input.invoke(screen, typed, key);
    }

    private static void tab(GuiBeeLocator screen, boolean reverse) throws Exception {
        Field created = field(Keyboard.class, "created");
        ByteBuffer keys = (ByteBuffer) field(Keyboard.class, "keyDownBuffer").get(null);
        boolean previous = created.getBoolean(null);
        byte left = keys.get(Keyboard.KEY_LSHIFT), right = keys.get(Keyboard.KEY_RSHIFT);
        try {
            created.setBoolean(null, true);
            keys.put(Keyboard.KEY_LSHIFT, (byte) (reverse ? 1 : 0));
            keys.put(Keyboard.KEY_RSHIFT, (byte) 0);
            press(screen, '\t', Keyboard.KEY_TAB);
        } finally {
            keys.put(Keyboard.KEY_LSHIFT, left);
            keys.put(Keyboard.KEY_RSHIFT, right);
            created.setBoolean(null, previous);
        }
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static final class RecordingClient extends Minecraft {
        RecordingSound sound;
        private RecordingClient() { super(null); }
        @Override public void displayGuiScreen(GuiScreen screen) { currentScreen = screen; }
        @Override public SoundHandler getSoundHandler() { return sound; }
    }

    private static final class RecordingSound extends SoundHandler {
        int presses;
        private RecordingSound() { super(null, null); }
        @Override public void playSound(ISound sound) { presses++; }
    }
}
