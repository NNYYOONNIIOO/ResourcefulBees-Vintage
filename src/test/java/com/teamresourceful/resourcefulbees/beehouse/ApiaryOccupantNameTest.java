package com.teamresourceful.resourcefulbees.beehouse;

import net.minecraft.entity.Entity;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextComponentTranslation;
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
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ApiaryOccupantNameTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;

    @BeforeClass public static void start() throws Throwable {
        // Keep the fixture entity entries and language swaps out of other Forge tests.
        isolated = new URLClassLoader(((URLClassLoader) ApiaryOccupantNameTest.class.getClassLoader()).getURLs(), null);
        checks = isolated.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void close() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void newCapturesKeepBothSpeciesTranslatableAcrossNbt() throws Throwable { run("capture"); }
    @Test public void oldVanillaNameIsLocalizedWithoutRewritingOccupancyNbt() throws Throwable { run("legacy"); }
    @Test public void customDecoratedAndUnprovenNamesKeepTheirDisplay() throws Throwable { run("keepNames"); }

    private static void run(String name) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(name).invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final String COAL_NAME = "entity.resourcefulbees.coal_bee.name";
        private static final String NATIVE_NAME = "entity.farmers_future_delight.bee.name";

        public static void register() {
            Bootstrap.register();
            // Use the production Forge registry names with a minimal coal entity fixture.
            ForgeRegistries.ENTITIES.register(new EntityEntry(CoalBee.class, "resourcefulbees.coal_bee")
                    .setRegistryName(new ResourceLocation("resourcefulbees", "coal_bee")));
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "farmers_future_delight.bee")
                    .setRegistryName(new ResourceLocation("farmers_future_delight", "bee")));
        }

        public static void capture() throws IOException {
            language("en_us");
            NameWorld world = new NameWorld();
            NBTTagCompound coal = save(new CoalBee(world));
            NBTTagCompound nativeBee = save(new EntityBee(world));
            assertTranslation(ITextComponent.Serializer.jsonToComponent(coal.getString("DisplayName")), COAL_NAME, "Coal Bee");
            assertTranslation(ITextComponent.Serializer.jsonToComponent(nativeBee.getString("DisplayName")), NATIVE_NAME, "Bee");
            language("zh_cn");
            assertTranslation(ApiaryOccupant.read(coal).name(), COAL_NAME, "\u7164\u70ad\u871c\u8702");
            assertTranslation(ApiaryOccupant.read(nativeBee).name(), NATIVE_NAME, "\u871c\u8702");
        }

        public static void legacy() throws IOException {
            language("en_us");
            EntityBee bee = new CoalBee(new NameWorld());
            NBTTagCompound saved = oldSave(bee);
            assertEquals("Coal Bee", ITextComponent.Serializer.jsonToComponent(saved.getString("DisplayName")).getUnformattedText());
            saved.setInteger("TicksInHive", 137);
            saved.setBoolean("Locked", true);
            NBTTagCompound original = saved.copy();
            ApiaryOccupant reloaded = ApiaryOccupant.read(saved);
            assertEquals("Coal Bee", reloaded.name().getUnformattedText());
            language("zh_cn");
            assertTranslation(reloaded.name(), COAL_NAME, "\u7164\u70ad\u871c\u8702");
            assertEquals(bee.getUniqueID(), reloaded.id());
            assertEquals(137, reloaded.ticks());
            assertEquals(863, reloaded.ticksLeft());
            assertTrue(reloaded.locked());
            assertEquals(original, reloaded.write());
        }

        public static void keepNames() throws IOException {
            language("en_us");
            NameWorld world = new NameWorld();
            EntityBee named = new CoalBee(world);
            named.setCustomNameTag("Coal Bee"); // Intentionally identical to the English species name.
            NBTTagCompound custom = save(named);
            EntityBee teamBee = new CoalBee(world);
            world.getScoreboard().createTeam("fixture").setPrefix("[Hive] ");
            world.getScoreboard().addPlayerToTeam(teamBee.getCachedUniqueIdString(), "fixture");
            NBTTagCompound team = oldSave(teamBee);
            NBTTagCompound edited = oldSave(new CoalBee(world));
            edited.setString("DisplayName", ITextComponent.Serializer.componentToJson(new TextComponentString("Edited roster label")));
            language("zh_cn");
            assertLiteral(custom, "Coal Bee");
            assertLiteral(team, "[Hive] Coal Bee");
            assertLiteral(edited, "Edited roster label");
        }

        private static void assertLiteral(NBTTagCompound saved, String expected) {
            ApiaryOccupant reloaded = ApiaryOccupant.read(saved);
            ITextComponent name = reloaded.name();
            assertTrue(name instanceof TextComponentString);
            assertEquals(expected, name.getUnformattedText());
            assertEquals(saved, reloaded.write());
        }

        private static void assertTranslation(ITextComponent name, String key, String expected) {
            assertTrue(name instanceof TextComponentTranslation);
            assertEquals(key, ((TextComponentTranslation) name).getKey());
            assertEquals(expected, name.getUnformattedText());
        }

        private static NBTTagCompound save(EntityBee bee) {
            ApiaryOccupant captured = ApiaryOccupant.capture(bee, 1000);
            assertNotNull(captured);
            return captured.write();
        }

        private static NBTTagCompound oldSave(EntityBee bee) {
            NBTTagCompound saved = save(bee);
            saved.setString("DisplayName", ITextComponent.Serializer.componentToJson(((Entity) bee).getDisplayName()));
            return saved;
        }

        private static void language(String locale) throws IOException {
            Map<String, String> entries = readLang("resourcefulbees", locale);
            entries.putAll(readLang("farmers_future_delight", locale));
            LanguageMap.replaceWith(entries);
        }

        private static Map<String, String> readLang(String mod, String locale) throws IOException {
            String path = "/assets/" + mod + "/lang/" + locale + ".lang";
            try (InputStream stream = ApiaryOccupantNameTest.class.getResourceAsStream(path)) {
                assertNotNull(path, stream);
                return LanguageMap.parseLangFile(stream);
            }
        }
    }

    public static final class CoalBee extends EntityBee {
        public CoalBee(World world) { super(world); }
    }

    private static final class NameWorld extends World {
        private final Scoreboard scoreboard = new Scoreboard();

        NameWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "apiary-name"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
        }

        @Override public Scoreboard getScoreboard() { return scoreboard; }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
