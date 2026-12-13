package com.teamresourceful.resourcefulbees.hive;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.block.BlockCampfire;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NestEnvironmentTest {
    private static final BlockPos NEST = new BlockPos(10, 64, 10);
    private static IBlockState litCampfire;
    private static IBlockState unlitCampfire;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        // The mapped FFD constructor still looks up the creative-tab index by its SRG name.
        String tabs = "net/minecraft/creativetab/CreativeTabs";
        FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
        Field classes = field(FMLDeobfuscatingRemapper.class, "classNameBiMap");
        Field fields = field(FMLDeobfuscatingRemapper.class, "fieldNameMaps");
        Field methods = field(FMLDeobfuscatingRemapper.class, "methodNameMaps");
        Object oldClasses = classes.get(remapper), oldFields = fields.get(remapper), oldMethods = methods.get(remapper);
        try {
            classes.set(remapper, ImmutableBiMap.of(tabs, tabs));
            fields.set(remapper, ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            methods.set(remapper, ImmutableMap.of());
            litCampfire = new BlockCampfire().getDefaultState().withProperty(BlockCampfire.LIT, true);
            unlitCampfire = litCampfire.withProperty(BlockCampfire.LIT, false);
        } finally {
            classes.set(remapper, oldClasses);
            fields.set(remapper, oldFields);
            methods.set(remapper, oldMethods);
        }
        // Plain JUnit has not populated the loader's mod index. Initialize FFD's optional
        // fluid lookup as it would be without Fluidlogged API in the stock fixture.
        Loader loader = Loader.instance();
        Field mods = field(Loader.class, "namedMods");
        Object previous = mods.get(loader);
        try {
            if (previous == null) mods.set(loader, Collections.emptyMap());
            SmokeColumn world = new SmokeColumn();
            world.put(6, litCampfire);
            assertTrue(BlockCampfire.isLit(litCampfire, world, NEST.down(6)));
        } finally {
            if (previous == null) mods.set(loader, previous);
        }
    }

    @Test public void obstructionAtFiveChecksTheLitCampfireDirectlyBelowIt() {
        SmokeColumn world = new SmokeColumn();
        world.put(5, Blocks.STONE.getDefaultState());
        world.put(6, litCampfire);
        assertTrue("the first obstruction at distance five still checks its underside", world.nest.isSedated());
    }

    @Test public void openColumnDoesNotScanPastFive() {
        SmokeColumn world = new SmokeColumn();
        world.put(5, litCampfire);
        assertTrue("an unobstructed campfire at distance five still works", world.nest.isSedated());
        world.put(5, Blocks.AIR.getDefaultState());
        world.put(6, litCampfire);
        assertFalse("without an obstruction at five there is no sixth-block lookup", world.nest.isSedated());
    }

    @Test public void onlyTheBlockImmediatelyBelowTheFirstObstructionCanSedate() {
        SmokeColumn world = new SmokeColumn();
        world.put(5, Blocks.STONE.getDefaultState());
        world.put(6, unlitCampfire);
        assertFalse("the fallback still requires a lit fire", world.nest.isSedated());
        world.put(6, litCampfire);
        world.put(4, Blocks.STONE.getDefaultState());
        assertFalse("the scan stops at the first obstruction", world.nest.isSedated());
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class SmokeColumn extends World {
        private final Map<BlockPos, IBlockState> states = new HashMap<>();
        final TileResourcefulNest nest = new TileResourcefulNest();

        SmokeColumn() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "smoke"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
            nest.setWorld(this);
            nest.setPos(NEST);
        }

        void put(int distance, IBlockState state) { states.put(NEST.down(distance), state); }

        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
    }
}
