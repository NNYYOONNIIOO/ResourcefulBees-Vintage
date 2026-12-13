package com.teamresourceful.resourcefulbees.item;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.HoneyDefinition;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.item.EnumAction;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.profiler.Profiler;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.stats.StatBase;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.Assert.*;

public class CustomHoneyBottleUseTest {
    private static final long WORLD_SEED = 19223L;
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void consumptionUsesTheDrinkerAndKeepsCraftingRemaindersSeparate() throws Throwable {
        URLClassLoader worker = (URLClassLoader) getClass().getClassLoader();
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try (URLClassLoader isolated = new URLClassLoader(worker.getURLs(), null)) {
            thread.setContextClassLoader(isolated);
            isolated.loadClass(Checks.class.getName()).getMethod("run", Path.class)
                    .invoke(null, temp.newFolder().toPath());
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        public static void run(Path config) throws IOException {
            Bootstrap.register();
            ItemCustomHoneyBottle bottle = honey(config);
            ForgeRegistries.ITEMS.register(bottle.setRegistryName("resourcefulbees", "r92_drink_honey_bottle"));
            survival(bottle);
            remote(bottle);
            creative(bottle);
        }
    }

    private static void survival(ItemCustomHoneyBottle bottle) {
        DrinkWorld world = new DrinkWorld(false);
        Drinker player = new Drinker(world, 0.5F, 0.25F, 0F, 0.9F);
        world.rand.setSeed(WORLD_SEED);
        ItemStack stack = new ItemStack(bottle, 2);

        assertSame(stack, bottle.onItemUseFinish(stack, world, player));
        assertEquals("Only the drinker is rolled, including chances 0 and 1", 4, player.rolls.count);
        assertEquals(new Random(WORLD_SEED).nextFloat(), world.rand.nextFloat(), 0F);
        assertEquals(Arrays.asList(MobEffects.REGENERATION, MobEffects.SPEED), player.effects);
        assertEquals(Arrays.asList("sound", "stat", "regeneration@13", "speed@13"), player.events);
        assertEquals(13, player.getFoodStats().getFoodLevel());
        assertEquals(3F, player.getFoodStats().getSaturationLevel(), 0F);
        assertEquals(42, player.getActivePotionEffect(MobEffects.REGENERATION).getDuration());
        assertEquals(2, player.getActivePotionEffect(MobEffects.REGENERATION).getAmplifier());
        assertEquals(1, stack.getCount());
    }

    private static void remote(ItemCustomHoneyBottle bottle) {
        DrinkWorld world = new DrinkWorld(true);
        Drinker player = new Drinker(world);
        world.rand.setSeed(WORLD_SEED);
        ItemStack stack = new ItemStack(bottle);
        assertTrue(bottle.onItemUseFinish(stack, world, player).isEmpty());
        assertEquals(0, player.rolls.count);
        assertEquals(new Random(WORLD_SEED).nextFloat(), world.rand.nextFloat(), 0F);
        assertTrue(player.effects.isEmpty());
    }

    private static void creative(ItemCustomHoneyBottle bottle) {
        DrinkWorld world = new DrinkWorld(false);
        Drinker player = new Drinker(world, 0.5F, 0.25F, 0F, 0.9F);
        player.capabilities.isCreativeMode = true;
        ItemStack stack = new ItemStack(bottle);
        assertSame(stack, bottle.onItemUseFinish(stack, world, player));
        assertEquals(1, stack.getCount());
        assertEquals(Arrays.asList(MobEffects.REGENERATION, MobEffects.SPEED), player.effects);
        assertEquals(EnumAction.DRINK, bottle.getItemUseAction(stack));
        assertEquals(27, bottle.getMaxItemUseDuration(stack));
        assertEquals(16, bottle.getItemStackLimit());
        assertSame("Glass is still returned only for crafting", Items.GLASS_BOTTLE, bottle.getContainerItem(stack).getItem());
    }

    private static ItemCustomHoneyBottle honey(Path config) throws IOException {
        Path honey = Files.createDirectory(config.resolve("honey"));
        String definition = "{\"resourcefulbees:bottle/v1\":{\"food\":{\"hunger\":3,\"saturation\":0.5,"
                + "\"consumeSeconds\":1.375,\"effects\":["
                + "{\"effect\":\"speed\",\"chance\":0.5},"
                + "{\"effect\":\"missing:bottle_effect\"},"
                + "{\"effect\":\"regeneration\",\"duration\":42,\"strength\":2,\"chance\":0.5},"
                + "{\"effect\":\"strength\",\"chance\":0},"
                + "{\"effect\":\"speed\",\"chance\":1}]}}}";
        Files.write(honey.resolve("r92_drink.json"), definition.getBytes(StandardCharsets.UTF_8));
        BundledDefaults defaults = BundledDefaults.loadStartup(config, false, false, false);
        return new ItemCustomHoneyBottle(HoneyDefinition.load(defaults,
                new ResourceLocation("resourcefulbees", "r92_drink")).bottle);
    }

    private static final class DrinkWorld extends World {
        private final Scoreboard scoreboard = new Scoreboard();

        DrinkWorld(boolean remote) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "r92-drink"),
                    new WorldProviderSurface(), new Profiler(), remote);
        }

        @Override public BlockPos getSpawnPoint() { return new BlockPos(0, 64, 0); }
        @Override public Scoreboard getScoreboard() { return scoreboard; }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }

    private static final class Drinker extends EntityPlayer {
        final FloatRolls rolls;
        final List<Potion> effects = new ArrayList<>();
        final List<String> events = new ArrayList<>();

        Drinker(DrinkWorld world, float... samples) {
            super(world, new GameProfile(new UUID(0L, 92L), "r92-drink"));
            rolls = new FloatRolls(samples);
            getFoodStats().setFoodLevel(10);
            getFoodStats().setFoodSaturationLevel(0F);
        }

        @Override public Random getRNG() { return rolls; }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return capabilities.isCreativeMode; }
        @Override public void playSound(SoundEvent sound, float volume, float pitch) { events.add("sound"); }
        @Override public void addStat(StatBase stat) { events.add("stat"); }

        @Override public void addPotionEffect(PotionEffect effect) {
            super.addPotionEffect(effect);
            effects.add(effect.getPotion());
            events.add(Potion.REGISTRY.getNameForObject(effect.getPotion()).getResourcePath() + "@" + getFoodStats().getFoodLevel());
        }
    }

    private static final class FloatRolls extends Random {
        private final float[] samples;
        int count;

        FloatRolls(float[] samples) { this.samples = samples; }

        @Override public float nextFloat() {
            assertTrue("Unexpected drink RNG draw " + count, count < samples.length);
            return samples[count++];
        }
    }
}
