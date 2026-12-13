package com.teamresourceful.resourcefulbees.trade;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.breeder.LegacyStackTemplate;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.village.MerchantRecipe;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;
import xy177.farmersfuturedelight.common.registry.FFDModernMerchantRecipe;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.function.Function;

import static org.junit.Assert.*;

public class JarOccupantColorTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;

    @BeforeClass public static void setUp() throws Throwable {
        isolated = new URLClassLoader(((URLClassLoader) JarOccupantColorTest.class.getClassLoader()).getURLs(), null);
        checks = isolated.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void close() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void sharedTemplatesProjectEveryAcceptedColor() throws Throwable { run("templateColors"); }
    @Test public void startupOutputsProjectEveryAcceptedColorWithoutMutatingThePrototype() throws Throwable { run("startupColors"); }
    @Test public void villagerOffersProjectEveryAcceptedColorWithoutChangingTheirNbtSchema() throws Throwable { run("tradeColors"); }
    @Test public void templatePathsRejectRequiredColorWithTheWrongShape() throws Throwable { run("templateRejects"); }
    @Test public void tradeRequiresValidColorShape() throws Throwable { run("tradeRejects"); }
    @Test public void tradeRetainsItsStrictTypeNameAndTimePolicy() throws Throwable { run("tradePolicy"); }

    private static void run(String check) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(check).invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final String JAR_COMPONENT = "resourcefulbees:jar_bee";
        private static final ResourceLocation JAR_ITEM = new ResourceLocation("resourcefulbees", "bee_jar");
        private static final String CAPTURE = "/breeder/upstream-26.3-captured-jar.json";
        private static final String CASES = "/breeder/r82-jar-occupant-color.tsv";

        public static void register() {
            Bootstrap.register();
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, FFDEntities.BEE_ID.toString())
                    .setRegistryName(FFDEntities.BEE_ID));
        }

        public static void templateColors() throws IOException { templateColors(false); }
        public static void startupColors() throws IOException { templateColors(true); }

        private static void templateColors(boolean startup) throws IOException {
            ItemStack prototype = LegacyStackTemplate.read(capturedTemplate()).create();
            assertTrue(ItemBeeJar.hasCapturedBee(prototype));
            NBTTagCompound untouched = prototype.getTagCompound().copy();
            Function<LegacyStackTemplate, ItemStack> create = startup
                    ? template -> template.createOutput(id -> prototype) : LegacyStackTemplate::create;
            for (ColorCase row : cases()) {
                if (row.rejects()) continue;
                JsonObject source = capturedTemplate();
                row.setColor(occupant(source));
                LegacyStackTemplate template = startup ? LegacyStackTemplate.readOutput(source) : LegacyStackTemplate.read(source);
                occupant(source).remove("color");
                assertEquals(row.id, row.input, occupant(template.toJson()).get("color"));
                ItemStack result = create.apply(template);
                assertColor(row, untouched, result);
                assertTrue(ItemBeeJar.hasCapturedBee(result));
                assertEquals(row.id, result.getTagCompound(), new ItemStack(result.writeToNBT(new NBTTagCompound())).getTagCompound());
                result.getSubCompound("JarBee").getCompoundTag("EntityData").setInteger("Age", 999);
                assertColor(row, untouched, create.apply(template));
                assertEquals(row.id, untouched, prototype.getTagCompound());
            }
        }

        public static void tradeColors() throws IOException {
            BeekeeperTradeTable table = BeekeeperTradeTable.load();
            BeekeeperTradeTable.Trade trade = rgbTrade(table);
            NBTTagCompound untouched = offer(bind(table), trade, false).getItemToSell().getTagCompound().copy();
            JsonObject data = trade.gives.components.getAsJsonObject(JAR_COMPONENT);
            for (ColorCase row : cases()) {
                if (row.rejects()) continue;
                row.setColor(data);
                String authored = data.toString();
                LegacyTradeOffers offers = bind(table);
                assertEquals(row.id, authored, data.toString());
                ItemStack result = offer(offers, trade, false).getItemToSell();
                assertColor(row, untouched, result);
                assertFalse(ItemBeeJar.hasCapturedBee(result));
                result.getSubCompound("JarBee").setString("DisplayName", "Not the cached name");
                MerchantRecipe persisted = offer(offers, trade, true);
                assertTrue(persisted instanceof FFDModernMerchantRecipe);
                assertColor(row, untouched, persisted.getItemToSell());
            }
        }

        public static void templateRejects() throws IOException {
            for (ColorCase row : cases()) {
                if (!row.rejects()) continue;
                JsonObject source = capturedTemplate();
                row.setColor(occupant(source));
                assertColorFailure(row, assertThrows(IllegalArgumentException.class, () -> LegacyStackTemplate.read(source).create()));
                assertColorFailure(row, assertThrows(IllegalArgumentException.class, () -> LegacyStackTemplate.readOutput(source)));
            }
        }

        public static void tradeRejects() throws IOException {
            BeekeeperTradeTable table = BeekeeperTradeTable.load();
            JsonObject data = rgbTrade(table).gives.components.getAsJsonObject(JAR_COMPONENT);
            for (ColorCase row : cases()) {
                if (!row.rejects()) continue;
                row.setColor(data);
                IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> bind(table));
                assertColorFailure(row, failure.getCause());
            }
        }

        public static void tradePolicy() {
            BeekeeperTradeTable table = BeekeeperTradeTable.load();
            JsonObject data = rgbTrade(table).gives.components.getAsJsonObject(JAR_COMPONENT);
            data.addProperty("entity_type", "minecraft:pig");
            assertThrows(IllegalArgumentException.class, () -> bind(table));
            data.addProperty("entity_type", "resourcefulbees:rgbee_bee");
            data.addProperty("insertion_game_time", 1);
            assertThrows(IllegalArgumentException.class, () -> bind(table));
            data.addProperty("insertion_game_time", 0);
            data.getAsJsonObject("display_name").addProperty("translate", "wrong.translation");
            assertThrows(IllegalArgumentException.class, () -> bind(table));
        }

        private static void assertColorFailure(ColorCase row, Throwable failure) {
            assertTrue(row.id + ": " + failure, failure instanceof IllegalArgumentException && failure.getMessage() != null
                    && failure.getMessage().toLowerCase(Locale.ROOT).contains("color"));
        }

        private static void assertColor(ColorCase row, NBTTagCompound base, ItemStack actual) {
            NBTTagCompound expected = base.copy();
            NBTTagCompound occupant = expected.getCompoundTag("JarBee");
            occupant.removeTag("Color");
            occupant.removeTag("Rainbow");
            if (row.expected.equals("rainbow")) occupant.setBoolean("Rainbow", true);
            else occupant.setInteger("Color", row.expected.equals("default") ? 0xFFFFFF : Integer.parseInt(row.expected, 16));
            assertTrue(row.id, ItemBeeJar.isFilled(actual));
            assertEquals(row.id, 1, actual.getCount());
            assertEquals(row.id, expected, actual.getTagCompound());
        }

        private static LegacyTradeOffers bind(BeekeeperTradeTable table) {
            return LegacyTradeOffers.bind(table, id -> JAR_ITEM.equals(id) ? BeeContainers.jar()
                    : "minecraft".equals(id.getResourceDomain()) ? Item.REGISTRY.getObject(id) : Items.APPLE,
                    id -> true, (id, reason) -> fail(id + ": " + reason));
        }

        private static MerchantRecipe offer(LegacyTradeOffers offers, BeekeeperTradeTable.Trade trade, boolean ffd) {
            return offers.offer(trade, new Random(82), ffd);
        }

        private static BeekeeperTradeTable.Trade rgbTrade(BeekeeperTradeTable table) {
            return table.level(5).trades.stream().filter(trade -> trade.id.equals("resourcefulbees:beekeeper/5/rgbee_bee"))
                    .findFirst().orElseThrow(AssertionError::new);
        }

        private static JsonObject capturedTemplate() throws IOException {
            try (InputStream input = Checks.class.getResourceAsStream(CAPTURE)) {
                assertNotNull(CAPTURE, input);
                return new JsonParser().parse(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject()
                        .getAsJsonArray("outputs").get(0).getAsJsonObject().getAsJsonObject("child");
            }
        }

        private static JsonObject occupant(JsonObject template) {
            return template.getAsJsonObject("components").getAsJsonObject(JAR_COMPONENT);
        }

        private static List<ColorCase> cases() throws IOException {
            List<ColorCase> rows = new ArrayList<>();
            try (InputStream input = Checks.class.getResourceAsStream(CASES)) {
                assertNotNull(CASES, input);
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.US_ASCII))) {
                    for (String line; (line = reader.readLine()) != null;) rows.add(new ColorCase(line.split("\t", 3)));
                }
            }
            assertFalse(rows.isEmpty());
            return rows;
        }
    }

    private static final class ColorCase {
        final String id;
        final String expected;
        final JsonElement input;

        ColorCase(String[] fields) {
            id = fields[0];
            expected = fields[1];
            input = fields[2].equals("-") ? null : new JsonParser().parse(fields[2]);
        }

        boolean rejects() { return expected.equals("reject"); }

        void setColor(JsonObject occupant) {
            if (input == null) occupant.remove("color");
            else occupant.add("color", input);
        }
    }
}
