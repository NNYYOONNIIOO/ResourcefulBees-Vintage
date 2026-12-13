package com.teamresourceful.resourcefulbees.commands;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.goldrose.GoldRoseContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.trade.BeekeeperProfession;
import net.minecraft.block.Block;
import net.minecraft.command.ICommandSender;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.world.World;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.registry.FFDModernMerchantRecipe;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.*;

public class CombTradeProviderExportTest {
    private static final String NAME = "r83_range_honeycomb";
    private static final String TRADE_ID = "resourcefulbees:beekeeper/3/" + NAME;
    private static final String DATA = "resources/data/resourcefulbees/";

    @Rule public final TemporaryFolder scratch = new TemporaryFolder();

    @Test public void exportAndReloadInlineTheConstantResultBounds() throws Throwable {
        walk("\"amount\":{\"type\":\"minecraft:uniform\",\"min\":{\"type\":\"minecraft:constant\",\"value\":2},\"max\":5}",
                "{\"type\":\"minecraft:uniform\",\"min\":2,\"max\":5}", false);
    }

    @Test public void exportAndReloadInlineTheConstantPaymentBounds() throws Throwable {
        walk("\"amount\":2,\"secondaryItem\":\"minecraft:iron_ingot\","
                        + "\"secondaryItemCost\":{\"type\":\"uniform\",\"min\":3,\"max\":{\"type\":\"constant\",\"value\":6}}",
                "{\"type\":\"minecraft:uniform\",\"min\":3,\"max\":6}", true);
    }

    @Test public void stillRejectsASecondRandomProviderRatherThanSubstitutingABound() throws Throwable {
        walk("\"amount\":{\"type\":\"minecraft:uniform\","
                + "\"min\":{\"type\":\"minecraft:uniform\",\"min\":1,\"max\":2},\"max\":5}", null, false);
    }

    private void walk(String trade, String expected, boolean payment) throws Throwable {
        Path config = scratch.newFolder().toPath();
        Path source = config.resolve("resourcefulbees/honeycombs/r83_range.json");
        byte[] authored = ("{\"honeycomb\":{\"block\":false,\"tradeData\":{" + trade + "}}}").getBytes(StandardCharsets.UTF_8);
        Files.createDirectories(source.getParent());
        Files.write(source, authored);
        // Actual Forge registrations, isolated from the rest of the JUnit process.
        URLClassLoader parent = (URLClassLoader) getClass().getClassLoader();
        try (URLClassLoader isolated = new URLClassLoader(parent.getURLs(), null)) {
            Thread thread = Thread.currentThread();
            ClassLoader original = thread.getContextClassLoader();
            thread.setContextClassLoader(isolated);
            try {
                isolated.loadClass(Checks.class.getName()).getMethod("run", Path.class, String.class, boolean.class)
                        .invoke(null, config, expected, payment);
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            } finally {
                thread.setContextClassLoader(original);
            }
        }
        assertArrayEquals(authored, Files.readAllBytes(source));
    }

    public static final class Checks {
        public static void run(Path config, String expected, boolean payment) throws Exception {
            Bootstrap.register();
            Path mod = config.resolve("resourcefulbees");
            field(Loader.class, "canonicalConfigDir").set(Loader.instance(), config.toFile());
            field(ResourcefulBees.class, "bundledDefaults").set(null, BundledDefaults.loadStartup(mod, false, false, false));
            RegistryEvent.Register<Block> blocks = new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS);
            PortContent.registerBlocks(blocks);
            GoldRoseContent.registerBlock(blocks);
            RegistryEvent.Register<Item> items = new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS);
            PortContent.registerItems(items);
            GoldRoseContent.registerItem(items);
            ForgeRegistries.VILLAGER_PROFESSIONS.register(new VillagerProfession(BeekeeperProfession.ID.toString(), "", ""));
            assertNull(prepare(mod));

            new ResourcefulBeesCommand().execute(null, new Operator(), new String[]{"generate", "trade", "beekeeper"});
            Path offerFile = mod.resolve(DATA + "villager_trade/beekeeper/3/" + NAME + ".json");
            JsonObject offer = parse(new String(Files.readAllBytes(offerFile), StandardCharsets.UTF_8));
            JsonObject tag = parse(new String(Files.readAllBytes(mod.resolve(DATA + "tags/villager_trade/beekeeper/level_3.json")),
                    StandardCharsets.UTF_8));
            assertTrue(tag.getAsJsonArray("values").contains(new JsonPrimitive(TRADE_ID)));
            JsonObject count = offer.getAsJsonObject(payment ? "additional_wants" : "given_item_modifier").getAsJsonObject("count");
            if (expected == null) {
                assertEquals(parse("{\"type\":\"minecraft:uniform\",\"min\":1,\"max\":2}"), count.get("min"));
                try {
                    prepare(mod);
                    fail("An unsupported random bound was silently accepted");
                } catch (IllegalArgumentException invalid) {
                    assertTrue(invalid.getMessage(), invalid.getMessage().contains(TRADE_ID));
                    assertTrue(invalid.getMessage(), invalid.getMessage().contains("Expected a number"));
                }
                return;
            }
            // Use the real reload preparation before checking the wire shape: this is the red failure on 03f3792b.
            BeekeeperProfession.WorldOffers world = prepare(mod);
            assertNotNull(world);
            assertEquals(parse(expected), count);
            Item comb = ForgeRegistries.ITEMS.getValue(PortContent.id(NAME));
            assertNotNull(comb);
            assertNotSame(Items.AIR, comb);
            assertEquals(comb.getRegistryName().toString(), offer.getAsJsonObject("gives").get("id").getAsString());
            Object offers = field(world.getClass(), "offers").get(world);
            Method select = offers.getClass().getDeclaredMethod("select", int.class, Random.class, boolean.class);
            select.setAccessible(true);
            for (boolean high : new boolean[]{false, true}) {
                Random edge = new Random() {
                    @Override public int nextInt(int bound) { return high ? bound - 1 : 0; }
                };
                @SuppressWarnings("unchecked")
                List<MerchantRecipe> rankThree = (List<MerchantRecipe>) select.invoke(offers, 3, edge, true);
                MerchantRecipe nativeOffer = rankThree.stream().filter(entry -> entry.getItemToSell().getItem() == comb)
                        .findFirst().orElseThrow(AssertionError::new);
                assertTrue(nativeOffer instanceof FFDModernMerchantRecipe);
                assertEquals(payment || !high ? 2 : 5, nativeOffer.getItemToSell().getCount());
                assertSame(ForgeRegistries.ITEMS.getValue(GenerateContent.GOLD_ROSE), nativeOffer.getItemToBuy().getItem());
                assertEquals(high ? 16 : 8, nativeOffer.getItemToBuy().getCount());
                if (payment) {
                    assertSame(Items.IRON_INGOT, nativeOffer.getSecondItemToBuy().getItem());
                    assertEquals(high ? 6 : 3, nativeOffer.getSecondItemToBuy().getCount());
                } else {
                    assertTrue(nativeOffer.getSecondItemToBuy().isEmpty());
                }
            }
        }

        private static BeekeeperProfession.WorldOffers prepare(Path mod) throws Exception {
            return BeekeeperProfession.prepareWorldOffers(mod, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap());
        }

        private static JsonObject parse(String text) { return new JsonParser().parse(text).getAsJsonObject(); }

        private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }

        private static final class Operator implements ICommandSender {
            @Override public String getName() { return "R83Operator"; }
            @Override public void sendMessage(ITextComponent text) { }
            @Override public boolean canUseCommand(int level, String name) { return level <= 2; }
            @Override public World getEntityWorld() { return null; }
            @Override public MinecraftServer getServer() { return null; }
        }
    }
}
