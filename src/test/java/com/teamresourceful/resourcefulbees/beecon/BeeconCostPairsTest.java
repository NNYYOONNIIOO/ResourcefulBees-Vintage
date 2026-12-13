package com.teamresourceful.resourcefulbees.beecon;

import com.teamresourceful.resourcefulbees.config.BeeconConfig;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.BeeconContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.MobEffects;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.potion.Potion;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class BeeconCostPairsTest {
    private static final ResourceLocation FLUID_ID = new ResourceLocation("resourcefulbees", "r82_cost_pairs_honey_fluid_source");
    private static final BlockPos POS = new BlockPos(2, 64, 3);
    private static final int START_AMOUNT = 1000;
    private static List<HoneyContent.Variant> variants;
    private static HoneyContent.Variant fixture;
    private static Fluid fluid;
    private int originalBase;
    private double originalMultiplier;

    @ClassRule public static final TemporaryFolder config = new TemporaryFolder();

    @BeforeClass public static void bootstrapAndRegisterFixture() throws Exception {
        Bootstrap.register();
        if (TileEntity.getKey(TileBeecon.class) == null) BeeconContent.registerTile();
        Path file = Files.createDirectories(config.getRoot().toPath().resolve("honey")).resolve("R82 Cost Pairs.json");
        Files.write(file, ("{\"resourcefulbees:bottle/v1\":{},\"resourcefulbees:fluid/v1\":{\"effects\":["
                + "{\"effect\":\"speed\",\"drainAmount\":3.5},{\"effect\":\"minecraft:speed\",\"drainAmount\":3.5000000001},"
                + "{\"effect\":\"glowing\",\"drainAmount\":2},{\"effect\":\":speed\",\"drainAmount\":6},"
                + "{\"effect\":\"speed\",\"drainAmount\":6},{\"effect\":\"speed\",\"drainAmount\":\"7\"},"
                + "{\"effect\":\"minecraft:oozing\",\"drainAmount\":4},{\"effect\":\"missing:potion\",\"drainAmount\":5},"
                + "{\"effect\":\"strength\",\"drainAmount\":1e100},null]}}").getBytes(StandardCharsets.UTF_8));
        variants = mutableVariants();
        List<HoneyContent.Variant> saved = new ArrayList<>(variants);
        try {
            HoneyContent.load(BundledDefaults.loadStartup(config.getRoot().toPath(), false, false, false));
            fixture = HoneyContent.variants().stream().filter(v -> FLUID_ID.equals(v.id("_fluid_source"))).findFirst().get();
            // Register only the uniquely named fixture using the real HoneyContent method. Do not
            // re-register ordinary/Rainbow honey or modify other tests' global list of variants.
            Method createBlocks = HoneyContent.Variant.class.getDeclaredMethod("createBlocks");
            createBlocks.setAccessible(true);
            createBlocks.invoke(fixture);
            fluid = HoneyContent.fromUpstream(FLUID_ID);
            assertNotNull(fluid);
            assertSame(fluid, FluidRegistry.getFluid(fluid.getName()));
        } finally {
            variants.clear();
            variants.addAll(saved);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<HoneyContent.Variant> mutableVariants() throws ReflectiveOperationException {
        Field field = HoneyContent.class.getDeclaredField("VARIANTS");
        field.setAccessible(true);
        return (List<HoneyContent.Variant>) field.get(null);
    }

    @Before public void attachFixture() {
        variants.add(fixture);
        originalBase = BeeconConfig.beeconBaseDrain;
        originalMultiplier = BeeconConfig.beeconRangeMultiplier;
        BeeconConfig.beeconBaseDrain = 1;
        BeeconConfig.beeconRangeMultiplier = 1D;
    }

    @After public void restoreFixture() {
        BeeconConfig.beeconBaseDrain = originalBase;
        BeeconConfig.beeconRangeMultiplier = originalMultiplier;
        variants.remove(fixture);
    }

    @Test public void nativeAvailableEffectsKeepsCostPairsOnceAndDoesNotInventEffects() {
        TileBeecon tile = filledBeecon();
        List<BeeconEffect> effects = tile.availableEffects();
        assertEquals(Arrays.asList(new BeeconEffect(MobEffects.SPEED, 3.5F), new BeeconEffect(MobEffects.GLOWING, 2F),
                new BeeconEffect(MobEffects.SPEED, 6F)), effects);
        assertThrows(UnsupportedOperationException.class, effects::clear);
        assertTrue(new TileBeecon().availableEffects().isEmpty());
        assertEquals(0, new TileBeecon().tank().fill(new FluidStack(FluidRegistry.WATER, 250), true));
    }

    @Test public void selectsAndChargesEachRateAndRejectsUnavailablePairs() {
        TileBeecon tile = filledBeecon();
        BeeconEffect low = new BeeconEffect(MobEffects.SPEED, 3.5F);
        BeeconEffect high = new BeeconEffect(MobEffects.SPEED, 6F);
        turnOn(tile, 3.5F);
        assertTrue("the lower cost must be independently selectable", tile.selected(low));
        assertFalse(tile.selected(high));
        assertCharge(tile, 5);

        turnOn(tile, 6F);
        turnOn(tile, 6F);
        turnOn(tile, 7F); // present only as a malformed string in the source JSON
        turnOn(tile, Float.POSITIVE_INFINITY);
        assertTrue(tile.selected(low));
        assertTrue(tile.selected(high));
        assertFalse(tile.selected(new BeeconEffect(MobEffects.SPEED, 7F)));
        assertCharge(tile, 11);

        tile.change(TileBeecon.Setting.EFFECT_OFF, Potion.getIdFromPotion(MobEffects.SPEED), 3.5F);
        assertFalse(tile.selected(low));
        assertTrue(tile.selected(high));
        assertCharge(tile, 7);
    }

    @Test public void twoRatesSurviveNativeNbtAndContinueCharging() throws IOException {
        TileBeecon tile = filledBeecon();
        turnOn(tile, 3.5F);
        turnOn(tile, 6F);
        NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
        NBTTagList selected = saved.getTagList("activeEffects", Constants.NBT.TAG_COMPOUND);
        assertEquals(2, selected.tagCount());
        assertStored(selected.getCompoundTagAt(0), 3.5F);
        assertStored(selected.getCompoundTagAt(1), 6F);

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CompressedStreamTools.writeCompressed(saved, bytes);
        NBTTagCompound decoded = CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray()));
        TileBeecon restored = new TileBeecon();
        restored.readFromNBT(decoded);
        new BeeconWorld(restored);
        assertEquals(POS, restored.getPos());
        assertSame(fluid, restored.tank().getFluid().getFluid());
        assertEquals(START_AMOUNT, restored.tank().getFluidAmount());
        assertEquals(tile.availableEffects(), restored.availableEffects());
        assertTrue(restored.selected(new BeeconEffect(MobEffects.SPEED, 3.5F)));
        assertTrue(restored.selected(new BeeconEffect(MobEffects.SPEED, 6F)));
        assertCharge(restored, 11);
        tile.change(TileBeecon.Setting.EFFECT_OFF, Potion.getIdFromPotion(MobEffects.SPEED), 6F);
        assertFalse(tile.selected(new BeeconEffect(MobEffects.SPEED, 6F)));
        assertTrue(tile.selected(new BeeconEffect(MobEffects.SPEED, 3.5F)));
        assertCharge(tile, 5);
    }

    private static TileBeecon filledBeecon() {
        TileBeecon tile = new TileBeecon();
        tile.setPos(POS);
        new BeeconWorld(tile);
        assertEquals(START_AMOUNT, tile.tank().fill(new FluidStack(fluid, START_AMOUNT), true));
        return tile;
    }

    private static void turnOn(TileBeecon tile, float value) {
        tile.change(TileBeecon.Setting.EFFECT_ON, Potion.getIdFromPotion(MobEffects.SPEED), value);
    }

    private static void assertCharge(TileBeecon tile, int charge) {
        assertTrue(tile.active());
        assertEquals(charge, tile.drainAmount());
        int before = tile.tank().getFluidAmount();
        tile.update();
        assertEquals(before - charge, tile.tank().getFluidAmount());
    }

    private static void assertStored(NBTTagCompound row, float cost) {
        assertEquals("minecraft:speed", row.getString("effect"));
        assertTrue(row.hasKey("drain", Constants.NBT.TAG_FLOAT));
        assertEquals(Float.floatToIntBits(cost), Float.floatToIntBits(row.getFloat("drain")));
    }

    private static final class BeeconWorld extends World {
        private final TileBeecon tile;

        BeeconWorld(TileBeecon tile) {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "beecon cost pairs"),
                    new WorldProviderSurface(), new Profiler(), false);
            this.tile = tile;
            tile.setWorld(this);
        }

        @Override public long getTotalWorldTime() { return 1; } // No aura scan; exercise the native tank debit.
        @Override public TileEntity getTileEntity(BlockPos pos) { return POS.equals(pos) ? tile : null; }
        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override public void notifyBlockUpdate(BlockPos pos, IBlockState old, IBlockState next, int flags) { }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
