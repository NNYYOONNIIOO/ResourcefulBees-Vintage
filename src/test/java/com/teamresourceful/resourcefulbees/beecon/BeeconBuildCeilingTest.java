package com.teamresourceful.resourcefulbees.beecon;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.config.BeeconConfig;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeeconContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.MobEffects;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fluids.FluidStack;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.*;

public class BeeconBuildCeilingTest {
    private static final BlockPos POS = new BlockPos(8, 64, 8);
    private static final double TOP_BUILD_Y = 255D;
    private static final int HONEY = 1000;
    private static final float SPEED_COST = 4F;
    private static List<HoneyContent.Variant> variants;
    private static HoneyContent.Variant honey;
    private static BeeDefinition beeDefinition;
    private int oldBase;
    private double oldMultiplier;

    @ClassRule public static final TemporaryFolder config = new TemporaryFolder();

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        Path root = config.getRoot().toPath();
        Files.write(Files.createDirectory(root.resolve("honey")).resolve("R85 Ceiling.json"),
                ("{\"resourcefulbees:bottle/v1\":{},\"resourcefulbees:fluid/v1\":{\"effects\":["
                        + "{\"effect\":\"minecraft:speed\",\"drainAmount\":" + SPEED_COST + "}]}}")
                        .getBytes(StandardCharsets.UTF_8));
        BundledDefaults defaults = BundledDefaults.loadStartup(root, false, false, false);
        JsonObject rendering = new JsonObject();
        rendering.addProperty("texture", "test/ceiling");
        JsonObject definition = new JsonObject();
        definition.add("resourcefulbees:rendering/v1", rendering);
        beeDefinition = BeeDefinition.decode(defaults, new ResourceLocation("test", "ceiling"), definition);
        variants = mutableVariants();
        List<HoneyContent.Variant> prior = new ArrayList<>(variants);
        try {
            HoneyContent.load(defaults);
            ResourceLocation stem = new ResourceLocation("resourcefulbees", "r85_ceiling_honey");
            honey = HoneyContent.variants().stream().filter(v -> stem.equals(v.stem)).findFirst().get();
            // Register only our distinct fixture, leaving the mod's other variants alone.
            Method register = HoneyContent.Variant.class.getDeclaredMethod("createBlocks");
            register.setAccessible(true);
            register.invoke(honey);
        } finally {
            variants.clear();
            variants.addAll(prior);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<HoneyContent.Variant> mutableVariants() throws ReflectiveOperationException {
        Field field = HoneyContent.class.getDeclaredField("VARIANTS");
        field.setAccessible(true);
        return (List<HoneyContent.Variant>) field.get(null);
    }

    @Before public void attachFixture() {
        variants.add(honey);
        oldBase = BeeconConfig.beeconBaseDrain;
        oldMultiplier = BeeconConfig.beeconRangeMultiplier;
        BeeconConfig.beeconBaseDrain = 1;
        BeeconConfig.beeconRangeMultiplier = 1D;
    }

    @After public void restoreFixture() {
        BeeconConfig.beeconBaseDrain = oldBase;
        BeeconConfig.beeconRangeMultiplier = oldMultiplier;
        variants.remove(honey);
    }

    @Test public void playerPulseRequiresOverlapAtTopBuildY() {
        BeeconWorld world = new BeeconWorld();
        TestPlayer overlapping = world.place(new TestPlayer(world, 1), Math.nextDown(TOP_BUILD_Y));
        TestPlayer touching = world.place(new TestPlayer(world, 2), TOP_BUILD_Y);
        world.tile.change(TileBeecon.Setting.TARGET, 1, 0);
        world.tile.change(TileBeecon.Setting.EFFECT_ON, Potion.getIdFromPotion(MobEffects.SPEED), SPEED_COST);
        assertTrue(world.tile.active());

        world.tickBeecon(79);
        assertNull(overlapping.getActivePotionEffect(MobEffects.SPEED));
        assertNull(touching.getActivePotionEffect(MobEffects.SPEED));
        assertEquals(HONEY - 5, world.tile.tank().getFluidAmount());

        world.tickBeecon(80);
        PotionEffect effect = overlapping.getActivePotionEffect(MobEffects.SPEED);
        assertNotNull("a player's bounding box overlapping the aura must receive Speed", effect);
        assertEquals(120, effect.getDuration());
        assertEquals(HONEY - 10, world.tile.tank().getFluidAmount());
        assertNull("a player touching the upper boundary must not receive Speed",
                touching.getActivePotionEffect(MobEffects.SPEED));
    }

    @Test public void inactiveBeeconDisruptsBeesOnlyIfTheirBoxesOverlap() {
        BeeconWorld world = new BeeconWorld();
        TestBee overlapping = world.place(new TestBee(world), Math.nextDown(TOP_BUILD_Y));
        TestBee touching = world.place(new TestBee(world), TOP_BUILD_Y);
        assertFalse(world.tile.active());
        assertFalse(overlapping.hasDisruptorInRange());
        assertFalse(touching.hasDisruptorInRange());

        world.tickBeecon(80);
        assertTrue("a bee overlapping the aura must be marked even without selected effects",
                overlapping.hasDisruptorInRange());
        assertEquals(HONEY, world.tile.tank().getFluidAmount());
        assertFalse("a bee touching the upper boundary must not be marked", touching.hasDisruptorInRange());
    }

    private static final class TestPlayer extends EntityPlayer {
        TestPlayer(World world, int id) { super(world, new GameProfile(new UUID(0, id), "R85Player" + id)); }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return false; }
    }

    private static final class TestBee extends EntityResourcefulBee {
        TestBee(World world) { super(world, beeDefinition); }
    }

    private static final class BeeconWorld extends World {
        private final Chunk chunk;
        private final IBlockState beeconState = BeeconContent.BEECON.getDefaultState().withProperty(BlockBeecon.SOUND, false);
        private final TileBeecon tile;

        BeeconWorld() {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "Beecon ceiling"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
            chunk = new Chunk(this, 0, 0);
            chunkProvider = createChunkProvider();
            assertEquals("ordinary in-memory world build ceiling", 256, FFDHeightHooks.maxYExclusive(this));
            tile = (TileBeecon) BeeconContent.BEECON.createTileEntity(this, beeconState);
            tile.setWorld(this);
            tile.setPos(POS);
            assertEquals(HONEY, tile.tank().fill(new FluidStack(honey.fluid(), HONEY), true));
        }

        <T extends Entity> T place(T entity, double feetY) {
            entity.setPosition(POS.getX() + 0.5D, feetY, POS.getZ() + 0.5D);
            chunk.addEntity(entity); // Keep the native World -> Chunk -> bounding-box query intact.
            assertTrue(entity.addedToChunk);
            assertEquals(feetY, entity.getEntityBoundingBox().minY, 0D);
            assertTrue(entity.getEntityBoundingBox().maxY > TOP_BUILD_Y);
            return entity;
        }

        void tickBeecon(long time) {
            setTotalWorldTime(time);
            tile.update();
        }

        @Override public IBlockState getBlockState(BlockPos pos) { return POS.equals(pos) ? beeconState : super.getBlockState(pos); }
        @Override public TileEntity getTileEntity(BlockPos pos) { return POS.equals(pos) ? tile : super.getTileEntity(pos); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return x == 0 && z == 0; }
        @Override protected IChunkProvider createChunkProvider() {
            return new IChunkProvider() {
                @Override public Chunk getLoadedChunk(int x, int z) { return isChunkLoaded(x, z, true) ? chunk : null; }
                @Override public Chunk provideChunk(int x, int z) {
                    Chunk loaded = getLoadedChunk(x, z);
                    if (loaded == null) throw new AssertionError("Unexpected chunk: " + x + ", " + z);
                    return loaded;
                }
                @Override public boolean tick() { return false; }
                @Override public String makeString() { return "one in-memory Beecon chunk"; }
                @Override public boolean isChunkGeneratedAt(int x, int z) { return getLoadedChunk(x, z) != null; }
            };
        }
    }
}
