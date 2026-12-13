package com.teamresourceful.resourcefulbees.commands;

import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import net.minecraft.command.CommandBase;
import net.minecraft.command.CommandHandler;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.util.text.event.ClickEvent;
import net.minecraft.util.text.event.HoverEvent;
import net.minecraft.world.World;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.fml.common.network.FMLEmbeddedChannel;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Uses the registered mod command and native dispatch without launching a world or server. */
public class R92BeepediaCommandFeedbackTest {
    private static final String PLAYER = "Apiarist";
    private static final String DISPLAY = "Honey Keeper";
    private static final ClickEvent CLICK = new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/msg " + PLAYER + " ");
    private static final HoverEvent HOVER = new HoverEvent(HoverEvent.Action.SHOW_TEXT, new TextComponentString("Apiarist details"));
    private final Operator sender = new Operator();
    private CommandHandler commands;
    private FakePlayer target;

    @BeforeClass public static void initializeOffline() {
        Bootstrap.register();
        // Stock Forge has only CLIENT and SERVER. Some mapped caches expose extra sides
        // with no channel map; never compile against or retain those fixture-only entries.
        EnumMap<Side, Map<String, FMLEmbeddedChannel>> channels = ReflectionHelper.getPrivateValue(
                NetworkRegistry.class, NetworkRegistry.INSTANCE, "channels");
        EnumSet<Side> added = EnumSet.noneOf(Side.class);
        for (Side side : Side.values()) {
            if (!channels.containsKey(side)) {
                channels.put(side, new ConcurrentHashMap<>());
                added.add(side);
            }
        }
        try {
            PortNetwork.register(); // Forge drops delivery to FakePlayer; no connection is created.
        } finally {
            added.forEach(channels::remove);
        }
    }

    @Before public void registerRoot() throws ReflectiveOperationException {
        MinecraftServer server = allocate(DedicatedServer.class);
        target = allocate(StyledPlayer.class);
        LookupList players = allocate(LookupList.class);
        players.target = target;
        server.setPlayerList(players);
        commands = new CommandHandler() {
            @Override protected MinecraftServer getServer() { return server; }
        };
        commands.registerCommand(new ResourcefulBeesCommand());
        // Same native TextComponentTranslation wrapping used by ServerCommandManager.notifyListener.
        CommandBase.setCommandListener((source, command, flags, key, args) -> {
            assertEquals(0, flags);
            source.sendMessage(new TextComponentTranslation(key, args));
        });
    }

    @After public void clearListener() { CommandBase.setCommandListener(null); }

    @Test public void successfulRemovalRetainsTheInteractiveNameInItsFeedback() {
        NBTTagCompound book = new NBTTagCompound();
        book.setLong("resourcefulbees:coal_bee", 1L);
        NBTTagCompound persisted = new NBTTagCompound();
        persisted.setTag("resourcefulbees:bee_discovery", book);
        target.getEntityData().setTag(EntityPlayer.PERSISTED_NBT_TAG, persisted);
        assertEquals(1, BeepediaDiscovery.get(target).entries().size());
        assertEquals(1, commands.executeCommand(sender, "/resourcefulbees beepedia " + PLAYER + " remove *"));
        assertTrue(BeepediaDiscovery.get(target).entries().isEmpty());
        verifyFeedback("Removed all bee discoveries for " + DISPLAY);
    }

    @Test public void noopRemovalRetainsTheInteractiveNameInItsRedError() {
        assertEquals(0, commands.executeCommand(sender, "/resourcefulbees beepedia " + PLAYER + " remove *"));
        assertTrue(BeepediaDiscovery.get(target).entries().isEmpty());
        assertNotNull(sender.feedback);
        assertEquals(TextFormatting.RED, sender.feedback.getStyle().getColor());
        verifyFeedback("No bee discoveries to remove for " + DISPLAY);
    }

    private void verifyFeedback(String plain) {
        assertNotNull(sender.feedback);
        assertEquals(plain, sender.feedback.getUnformattedText());
        // Verify the component after the same JSON round trip used by native chat packets.
        ITextComponent message = ITextComponent.Serializer.jsonToComponent(ITextComponent.Serializer.componentToJson(sender.feedback));
        for (ITextComponent part : message) {
            if (DISPLAY.equals(part.getUnformattedComponentText())) {
                assertEquals("Player name hover/click data must reach chat", CLICK, part.getStyle().getClickEvent());
                assertEquals(HOVER, part.getStyle().getHoverEvent());
                assertEquals(PLAYER, part.getStyle().getInsertion());
                assertEquals(TextFormatting.AQUA, part.getStyle().getColor());
                return;
            }
        }
        fail("Missing the player name as a separate interactive component");
    }

    private static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        // Skip constructors: the command needs only player NBT and in-memory name resolution.
        Field field = Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return type.cast(((Unsafe) field.get(null)).allocateInstance(type));
    }

    private static final class LookupList extends DedicatedPlayerList {
        EntityPlayerMP target;
        private LookupList() { super(null); throw new AssertionError("fixture is never constructed"); }
        @Override public EntityPlayerMP getPlayerByUsername(String username) {
            return PLAYER.equals(username) ? target : null;
        }
    }

    private static final class StyledPlayer extends FakePlayer {
        private StyledPlayer() { super(null, null); throw new AssertionError("fixture is never constructed"); }
        @Override public ITextComponent getDisplayName() {
            ITextComponent name = new TextComponentString(DISPLAY);
            name.getStyle().setClickEvent(CLICK).setHoverEvent(HOVER).setInsertion(PLAYER).setColor(TextFormatting.AQUA);
            return name;
        }
    }

    private static final class Operator implements ICommandSender {
        ITextComponent feedback;
        @Override public String getName() { return "R92"; }
        @Override public boolean canUseCommand(int level, String name) { return level <= 2; }
        @Override public World getEntityWorld() { return null; }
        @Override public BlockPos getPosition() { return BlockPos.ORIGIN; }
        @Override public MinecraftServer getServer() { return null; }
        @Override public void sendMessage(ITextComponent message) { feedback = message; }
    }
}
