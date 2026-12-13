package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import io.netty.buffer.Unpooled;
import net.minecraft.init.Bootstrap;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketChat;
import net.minecraft.profiler.Profiler;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.event.HoverEvent;
import net.minecraft.util.text.translation.LanguageMap;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class HoneyDipperChatTest {
    @Test public void englishPacketsKeepSpeciesTranslatableButNotPlayerNames() throws Throwable {
        // The fixture entries and language changes must not leak into the other Forge tests.
        URLClassLoader worker = (URLClassLoader) getClass().getClassLoader();
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try (URLClassLoader isolated = new URLClassLoader(worker.getURLs(), null)) {
            thread.setContextClassLoader(isolated);
            isolated.loadClass(Checks.class.getName()).getMethod("run").invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final String MESSAGE = "items.resourcefulbees.honey_dipper.";
        private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
        private static final BlockPos SITE = new BlockPos(4, 64, 7);
        private static BeeDefinition coalDefinition;

        public static void run() throws IOException {
            Bootstrap.register();
            register(CoalBee.class, COAL, "resourcefulbees.coal_bee");
            register(EntityBee.class, new ResourceLocation("farmers_future_delight", "bee"), "farmers_future_delight.bee");
            World world = new NameWorld();
            language("en_us");
            coalDefinition = BeeDefinition.load(BundledDefaults.load(false, false), COAL);
            EntityBee coal = new CoalBee(world);
            assertTrue(coal.getDisplayName() instanceof TextComponentString);
            assertEquals("Coal Bee", coal.getDisplayName().getUnformattedText());
            assertSelectionAndFlower(coal, "entity.resourcefulbees.coal_bee.name", "Coal Bee", "\u7164\u70ad\u871c\u8702");
            assertWire("hive_set", coal, SITE, "entity.resourcefulbees.coal_bee.name", "Hive position for [Coal Bee] has been set to 4, 64, 7",
                    "\u5df2\u5c06[\u7164\u70ad\u871c\u8702]\u7684\u8702\u5de2\u4f4d\u7f6e\u8bbe\u4e3a 4, 64, 7\u3002");
            assertSelectionAndFlower(new EntityBee(world), "entity.farmers_future_delight.bee.name", "Bee", "\u871c\u8702");
            coal.setCustomNameTag("Coal Bee"); // Exact English default, but now a literal player name.
            assertSelectionAndFlower(coal, null, "Coal Bee", "Coal Bee");
        }

        private static void register(Class<? extends EntityBee> type, ResourceLocation id, String name) {
            ForgeRegistries.ENTITIES.register(new EntityEntry(type, name).setRegistryName(id));
        }

        private static void assertSelectionAndFlower(EntityBee bee, @Nullable String key, String englishName, String chineseName) throws IOException {
            assertWire("bee_set", bee, null, key, "[" + englishName + "] has been selected!",
                    "\u5df2\u9009\u4e2d[" + chineseName + "]\uff01");
            assertWire("flower_set", bee, SITE, key, "Flower position for [" + englishName + "] has been set to 4, 64, 7",
                    "\u5df2\u5c06[" + chineseName + "]\u7684\u6388\u7c89\u4f4d\u7f6e\u8bbe\u4e3a 4, 64, 7\u3002");
        }

        private static void assertWire(String action, EntityBee bee, @Nullable BlockPos site, @Nullable String key,
                                       String english, String chinese) throws IOException {
            language("en_us");
            TextComponentTranslation message = ItemHoneyDipper.beeMessage(action, bee, site);
            assertEquals(english, message.getUnformattedText());
            PacketBuffer wire = new PacketBuffer(Unpooled.buffer());
            try {
                new SPacketChat(message).writePacketData(wire);
                language("zh_cn");
                SPacketChat packet = new SPacketChat();
                packet.readPacketData(wire); // Decode the bytes, not the cached English component.
                assertEquals(0, wire.readableBytes());
                assertTrue(packet.isSystem());
                assertTrue(packet.getChatComponent() instanceof TextComponentTranslation);
                TextComponentTranslation received = (TextComponentTranslation) packet.getChatComponent();
                assertEquals(MESSAGE + action, received.getKey());
                Object[] args = received.getFormatArgs();
                assertEquals(site == null ? 1 : 2, args.length);
                if (site != null) assertEquals("4, 64, 7", args[1]);
                if (key == null) {
                    assertTrue(args[0] instanceof TextComponentString);
                    assertEquals("Coal Bee", ((TextComponentString) args[0]).getText());
                } else {
                    assertTrue("Missing nested translation for " + key, args[0] instanceof TextComponentTranslation);
                    assertEquals(key, ((TextComponentTranslation) args[0]).getKey());
                }
                ITextComponent name = (ITextComponent) args[0];
                assertEquals(bee.getCachedUniqueIdString(), name.getStyle().getInsertion());
                assertNotNull(name.getStyle().getHoverEvent());
                assertEquals(HoverEvent.Action.SHOW_ENTITY, name.getStyle().getHoverEvent().getAction());
                assertEquals(chinese, received.getUnformattedText());
            } finally {
                wire.release();
            }
        }

        private static void language(String locale) throws IOException {
            Map<String, String> entries = readLang("resourcefulbees", locale);
            entries.putAll(readLang("farmers_future_delight", locale));
            LanguageMap.replaceWith(entries);
        }

        private static Map<String, String> readLang(String mod, String locale) throws IOException {
            String path = "/assets/" + mod + "/lang/" + locale + ".lang";
            try (InputStream stream = HoneyDipperChatTest.class.getResourceAsStream(path)) {
                assertNotNull(path, stream);
                return LanguageMap.parseLangFile(stream);
            }
        }
    }

    public static final class CoalBee extends EntityResourcefulBee {
        public CoalBee(World world) { super(world, Checks.coalDefinition); }
    }

    private static final class NameWorld extends World {
        private final Scoreboard scoreboard = new Scoreboard();

        NameWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "dipper-chat"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
        }

        @Override public Scoreboard getScoreboard() { return scoreboard; }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
