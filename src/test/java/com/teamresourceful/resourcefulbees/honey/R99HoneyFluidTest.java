package com.teamresourceful.resourcefulbees.honey;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.core.HoneyBoatTransformer;
import com.teamresourceful.resourcefulbees.core.HoneyCurrentTransformer;
import com.teamresourceful.resourcefulbees.core.HoneyFallTransformer;
import com.teamresourceful.resourcefulbees.core.HoneyHorizontalTransformer;
import com.teamresourceful.resourcefulbees.core.HoneyItemTransformer;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.MoverType;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.IClassTransformer;
import net.minecraft.launchwrapper.LaunchClassLoader;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.core.FFDHeightTransformer;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

/** Runs the real transformed Forge methods in an isolated loader, not a game or a world tick. */
public final class R99HoneyFluidTest {
    private static LaunchClassLoader isolated;
    private static Class<?> cases;

    @BeforeClass public static void loadFixture() throws Throwable {
        isolated = new LaunchClassLoader(((URLClassLoader) R99HoneyFluidTest.class.getClassLoader()).getURLs());
        isolated.addClassLoaderExclusion("org.junit.");
        isolated.registerTransformer(FluidTransforms.class.getName());
        if (!Boolean.getBoolean("rb.r99.honey.baseline")) {
            isolated.registerTransformer("com.teamresourceful.resourcefulbees.core.R99HoneyContactTransformer");
        }
        cases = isolated.loadClass(Cases.class.getName());
        run("bootstrap");
    }

    @AfterClass public static void closeFixture() throws Exception {
        if (isolated != null) isolated.close();
    }

    @Test public void levelOneMissedBelowEntersAndLeavesOnTheSamePig() throws Throwable { run("lowerEntryExit"); }
    @Test public void playerBottomIncludesSurfaceEqualityButNotNextDouble() throws Throwable { run("surfaceBoundary"); }
    @Test public void levelOneMissedAboveRequiresCrossingTheInsetTopFace() throws Throwable { run("upperEntryExit"); }
    @Test public void mixedWaterAndHoneyApplyDistinctCurrentsOnceAndKeepTheirOwnContacts() throws Throwable { run("mixedCurrents"); }
    @Test public void missedVanillaWaterRetainsTheStockShortQuery() throws Throwable { run("waterControl"); }
    @Test public void incompleteNeighborChunksDoNotEnableContact() throws Throwable { run("unloadedBorder"); }
    @Test public void beesBoatPassengersAndItemsKeepTheirExistingPaths() throws Throwable { run("excludedActors"); }
    @Test public void shallowContactSelectsNativeWaterTravelAndLeavesItWhenDry() throws Throwable { run("waterTravel"); }
    @Test public void descendingIntoMissedHoneyRefreshesAndResetsDistanceDuringMove() throws Throwable { run("fallingEntry"); }
    @Test public void swimmingOptOutStaysDryButExtinguishOptOutFollowsForgeWaterBranch() throws Throwable { run("flagOptOuts"); }

    private static void run(String method) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(isolated);
            cases.getMethod(method).invoke(null);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    /** Apply the real FFD transformer and the adjacent R98 transforms only on relevant classes. */
    public static final class FluidTransforms implements IClassTransformer {
        @Override public byte[] transform(String name, String type, byte[] bytes) {
            if (bytes == null) return null;
            switch (type) {
                case "net.minecraft.world.World":
                    return new HoneyCurrentTransformer().transform(name, type, ffd(name, type, bytes));
                case "net.minecraft.entity.Entity":
                    bytes = new HoneyFallTransformer().transform(name, type, ffd(name, type, bytes));
                    return new HoneyHorizontalTransformer().transform(name, type, bytes);
                case "net.minecraft.entity.EntityLivingBase":
                case "net.minecraft.entity.player.EntityPlayer":
                    return ffd(name, type, bytes);
                case "net.minecraft.entity.item.EntityBoat":
                    return new HoneyBoatTransformer().transform(name, type, ffd(name, type, bytes));
                case "net.minecraft.entity.item.EntityItem":
                    return new HoneyItemTransformer().transform(name, type, ffd(name, type, bytes));
                default: return bytes;
            }
        }

        private static byte[] ffd(String name, String type, byte[] bytes) {
            return new FFDHeightTransformer().transform(name, type, bytes);
        }
    }

    public static final class Cases {
        private static final BlockPos AT = new BlockPos(15, 64, 7);
        private static final double EDGE = .001D, EPS = 1E-10D;
        private static final double TOP = AT.getY() + (double) (7F / 9F);
        private static BlockHoneyLiquid honey, noSwim, noExtinguish;
        private static BeeDefinition coal;

        public static void bootstrap() throws Exception {
            Bootstrap.register();
            // FFD reflects on the SRG CreativeTabs field; the dev JAR uses its MCP name.
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
            setField(FMLDeobfuscatingRemapper.class, remapper, "classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            setField(FMLDeobfuscatingRemapper.class, remapper, "fieldNameMaps",
                    ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            setField(FMLDeobfuscatingRemapper.class, remapper, "methodNameMaps", ImmutableMap.of());
            // Plain JUnit hasn't run Forge discovery, and this grid has no optional Fluidlogged API mod.
            setField(Loader.class, Loader.instance(), "namedMods", Collections.emptyMap());
            coal = BeeDefinition.load(BundledDefaults.load(false, false), new ResourceLocation("resourcefulbees", "coal_bee"));
            honey = liquid("normal", true, true);
            noSwim = liquid("no_swim", false, true);
            noExtinguish = liquid("no_extinguish", true, false);
        }

        private static void setField(Class<?> type, Object target, String name, Object value) throws ReflectiveOperationException {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        }

        public static void lowerEntryExit() {
            Grid world = shallow(honey);
            Pig pig = new Pig(world);
            pig.enableSplash();
            place(pig, .5D, TOP + EDGE);
            query(world, pig, false, false);
            place(pig, .5D, AT.getY() + .75D);
            assertTrue(pig.getEntityBoundingBox().minY + EDGE < TOP);
            query(world, pig, false, true);
            assertTrue(world.lastBox.minY >= AT.getY() + 1D);
            assertEquals(1, pig.splashes);
            query(world, pig, false, true);
            assertEquals(1, pig.splashes);
            place(pig, .5D, TOP + EDGE);
            query(world, pig, false, false);
            assertEquals(1, pig.splashes);
        }

        public static void surfaceBoundary() {
            Grid world = shallow(honey);
            Player player = new Player(world);
            double touching = TOP - EDGE;
            place(player, .5D, touching);
            assertEquals(TOP, player.getEntityBoundingBox().minY + EDGE, 0D);
            query(world, player, false, true);
            place(player, .5D, Math.nextUp(touching));
            assertTrue(player.getEntityBoundingBox().minY + EDGE > TOP);
            query(world, player, false, false);
        }

        public static void upperEntryExit() {
            Grid world = new Grid();
            BlockPos upper = AT.up();
            world.put(upper, levelOne(honey));
            Pig pig = new Pig(world);
            place(pig, .5D, AT.getY() + .2D);
            double touch = upper.getY() + EDGE;
            AxisAlignedBB box = pig.getEntityBoundingBox();
            pig.setEntityBoundingBox(withTop(box, touch));
            assertEquals(upper.getY(), pig.getEntityBoundingBox().maxY - EDGE, 0D);
            query(world, pig, false, false);
            pig.setEntityBoundingBox(withTop(box, Math.nextUp(touch)));
            assertTrue(pig.getEntityBoundingBox().maxY - EDGE > upper.getY());
            query(world, pig, false, true);
            assertTrue(world.lastBox.maxY < upper.getY());
            pig.setEntityBoundingBox(withTop(box, touch));
            query(world, pig, false, false);
        }

        public static void mixedCurrents() {
            Grid world = shallow(honey);
            world.put(AT.west(), honey.getDefaultState().withProperty(BlockHoneyLiquid.LEVEL, 3));
            BlockPos water = AT.east().up();
            world.put(water, waterLevel(2));
            world.put(water.north(), waterLevel(4));
            Pig pig = new Pig(world);
            // Pig straddles the seam: lower west honey is missed by Forge, upper east water is not.
            place(pig, 1D, AT.getY() + .75D);
            query(world, pig, true, true);
            assertMotion(pig, -.0115D, -.014D);

            world.put(water, Blocks.AIR.getDefaultState());
            world.put(water.north(), Blocks.AIR.getDefaultState());
            stop(pig);
            query(world, pig, false, true);
            assertMotion(pig, -.0115D, 0D);

            world.put(AT, Blocks.AIR.getDefaultState());
            world.put(AT.west(), Blocks.AIR.getDefaultState());
            world.put(water, waterLevel(2));
            world.put(water.north(), waterLevel(4));
            stop(pig);
            query(world, pig, true, true);
            assertMotion(pig, 0D, -.014D);
        }

        public static void waterControl() {
            Grid world = new Grid();
            world.put(AT, waterLevel(1));
            world.put(AT.west(), waterLevel(3));
            Pig pig = new Pig(world);
            place(pig, .5D, AT.getY() + .75D);
            query(world, pig, false, false);
            assertMotion(pig, 0D, 0D);
            place(pig, .5D, AT.getY() + .5D);
            query(world, pig, true, true);
            assertMotion(pig, -.014D, 0D);
        }

        public static void unloadedBorder() {
            Grid world = shallow(honey);
            world.eastLoaded = false;
            Pig pig = new Pig(world);
            place(pig, .5D, AT.getY() + .75D);
            query(world, pig, false, false);
            assertEquals("no supplemental scan across an unavailable border", 0, world.outsideWaterReads);
        }

        public static void excludedActors() {
            Grid world = shallow(honey);
            for (EntityBee bee : new EntityBee[] {new EntityBee(world), new ResourceBee(world)}) {
                place(bee, .5D, AT.getY() + .75D);
                // A native bee's short box can invert when shrunk by 0.4F on both sides.
                // Set the height explicitly to isolate the actor exclusion at the same missed row.
                bee.setEntityBoundingBox(withTop(bee.getEntityBoundingBox(), bee.posY + 1D));
                query(world, bee, false, false);
                assertTrue(world.lastBox.minY >= AT.getY() + 1D);
                // A row the legacy bee query does visit keeps its old positive result.
                place(bee, .5D, AT.getY() + .5D);
                query(world, bee, true, true);
            }
            EntityBoat boat = new EntityBoat(world);
            place(boat, .5D, AT.getY() + .75D);
            query(world, boat, true, true);
            boat.setEntityBoundingBox(withTop(boat.getEntityBoundingBox(), boat.posY + 1D));
            query(world, boat, false, false);
            Player passenger = new Player(world);
            place(passenger, .5D, AT.getY() + .75D);
            assertTrue(passenger.startRiding(boat, true));
            int before = world.waterQueries;
            assertFalse(passenger.handleWaterMovement());
            assertFalse(passenger.isInWater());
            assertEquals(before, world.waterQueries);

            EntityItem item = new EntityItem(world, AT.getX() + .5D, AT.getY() + .75D, AT.getZ() + .5D,
                    new ItemStack(Items.IRON_INGOT));
            item.fallDistance = 4F;
            query(world, item, true, true);
            assertEquals(item.getEntityBoundingBox(), world.lastBox);
            assertEquals(4F, item.fallDistance, 0F);
            place(item, .5D, TOP + EDGE);
            query(world, item, false, false);
        }

        public static void waterTravel() {
            Grid world = shallow(honey);
            Pig pig = new Pig(world);
            pig.setNoGravity(true);
            place(pig, .5D, AT.getY() + .75D);
            pig.handleWaterMovement();
            assertFalse(world.lastForgeHit);
            assertEquals(1, world.waterQueries);
            double z = pig.posZ;
            pig.travel(0F, 0F, 1F);
            assertEquals("native water travel branch", 1, pig.waterTravelCalls);

            Grid waterWorld = new Grid();
            // Put still water in a row that the legacy query visits at the same foot position.
            waterWorld.put(AT.up(), Blocks.WATER.getDefaultState());
            Pig waterPig = new Pig(waterWorld);
            waterPig.setNoGravity(true);
            place(waterPig, .5D, AT.getY() + .75D);
            query(waterWorld, waterPig, true, true);
            double waterZ = waterPig.posZ;
            waterPig.travel(0F, 0F, 1F);
            assertEquals(1, waterPig.waterTravelCalls);
            assertEquals("honey selects the native water displacement", waterPig.posZ - waterZ, pig.posZ - z, EPS);
            assertEquals("existing honey movement factor follows water travel",
                    waterPig.motionZ * .15F, pig.motionZ, EPS);

            place(pig, .5D, TOP + EDGE);
            stop(pig);
            query(world, pig, false, false);
            Grid airWorld = new Grid();
            Pig airPig = new Pig(airWorld);
            airPig.setNoGravity(true);
            place(airPig, .5D, TOP + EDGE);
            double airZ = airPig.posZ;
            z = pig.posZ;
            airPig.travel(0F, 0F, 1F);
            pig.travel(0F, 0F, 1F);
            assertEquals("dry contact leaves the native water branch", 1, pig.waterTravelCalls);
            assertEquals("dry honey position matches native air", airPig.posZ - airZ, pig.posZ - z, EPS);
            // The feet are still geometrically in the honey block, despite being above its liquid surface.
            assertEquals("existing honey factor also follows air travel above the surface",
                    airPig.motionZ * .15F, pig.motionZ, EPS);
        }

        public static void fallingEntry() {
            for (boolean liquid : new boolean[] {false, true}) {
                Grid world = liquid ? shallow(honey) : new Grid();
                Pig pig = new Pig(world);
                place(pig, .5D, AT.getY() + 1.5D);
                query(world, pig, false, false);
                pig.fallDistance = 4F;
                int before = world.waterQueries;
                pig.move(MoverType.SELF, 0D, -.75D, 0D);
                assertEquals(AT.getY() + .75D, pig.posY, 0D);
                assertFalse(pig.onGround);
                assertEquals(before + 1, world.waterQueries);
                assertFalse(world.lastForgeHit);
                assertEquals("same-move accumulated fall distance", liquid ? 0F : 4.75F, pig.fallDistance, 0F);
                assertEquals(liquid, pig.isInWater());
            }
        }

        public static void flagOptOuts() {
            Grid dryWorld = shallow(noSwim);
            Pig dry = new Pig(dryWorld);
            place(dry, .5D, AT.getY() + 1.5D);
            dry.fallDistance = 4F;
            query(dryWorld, dry, false, false);
            dry.move(MoverType.SELF, 0D, -.75D, 0D);
            assertFalse(dry.isInWater());
            assertEquals(4F, dry.fallDistance, 0F);
            dry.onEntityUpdate();
            assertFalse(dry.isInWater());
            assertEquals(0F, dry.fallDistance, 0F);

            Grid swimWorld = shallow(noExtinguish);
            Pig swimmer = new Pig(swimWorld);
            place(swimmer, .5D, AT.getY() + .75D);
            swimmer.setFire(8);
            swimmer.fallDistance = 4F;
            noExtinguish.onEntityCollidedWithBlock(swimWorld, AT, levelOne(noExtinguish), swimmer);
            assertTrue("the block collision honors its extinguish opt-out", swimmer.isBurning());
            query(swimWorld, swimmer, false, true);
            assertTrue(swimmer.isInWater());
            assertEquals("native water contact resets fall distance", 0F, swimmer.fallDistance, 0F);
            assertFalse("Forge extinguishes every positive water-material result", swimmer.isBurning());
        }

        private static void query(Grid world, Entity entity, boolean forge, boolean result) {
            int count = world.waterQueries;
            assertEquals("handleWaterMovement result", result, entity.handleWaterMovement());
            assertEquals("native flag", result, entity.isInWater());
            assertEquals("one native water query", count + 1, world.waterQueries);
            assertEquals("unmodified World result", forge, world.lastForgeHit);
        }

        private static void assertMotion(Entity entity, double x, double z) {
            assertArrayEquals(new double[] {x, 0D, z}, new double[] {entity.motionX, entity.motionY, entity.motionZ}, EPS);
        }

        private static void stop(Entity entity) { entity.motionX = entity.motionY = entity.motionZ = 0D; }

        private static void place(Entity entity, double x, double feet) {
            entity.setPosition(AT.getX() + x, feet, AT.getZ() + .5D);
        }

        private static AxisAlignedBB withTop(AxisAlignedBB box, double top) {
            return new AxisAlignedBB(box.minX, box.minY, box.minZ, box.maxX, top, box.maxZ);
        }

        private static Grid shallow(BlockHoneyLiquid block) {
            Grid world = new Grid();
            world.put(AT, levelOne(block));
            return world;
        }

        private static IBlockState levelOne(BlockHoneyLiquid block) {
            return block.getDefaultState().withProperty(BlockHoneyLiquid.LEVEL, 1);
        }

        private static IBlockState waterLevel(int level) {
            return Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, level);
        }

        private static BlockHoneyLiquid liquid(String id, boolean swim, boolean extinguish) {
            ResourceLocation tex = new ResourceLocation("resourcefulbees", "r99_test_honey");
            Fluid fluid = new Fluid("rb_r99_test_honey_" + id, tex, tex).setDensity(1450);
            assertTrue(FluidRegistry.registerFluid(fluid));
            return new BlockHoneyLiquid(fluid, LegacyColor.WHITE, false, swim, true, true, extinguish, true, false);
        }

        private static final class Pig extends EntityPig {
            int splashes, waterTravelCalls;
            Pig(World world) { super(world); rotationYaw = 0F; }
            void enableSplash() { firstUpdate = false; }
            @Override protected void doWaterSplashEffect() { splashes++; }
            @Override protected float getWaterSlowDown() { waterTravelCalls++; return super.getWaterSlowDown(); }
        }

        private static final class Player extends EntityPlayer {
            Player(World world) { super(world, new GameProfile(new UUID(0L, 1L), "R99Honey")); }
            @Override public boolean isSpectator() { return false; }
            @Override public boolean isCreative() { return false; }
        }

        private static final class ResourceBee extends EntityResourcefulBee {
            ResourceBee(World world) { super(world, coal); }
        }

        private static final class Grid extends World {
            private final Map<BlockPos, IBlockState> states = new HashMap<>();
            boolean eastLoaded = true, lastForgeHit, queryingWater;
            int waterQueries, outsideWaterReads;
            AxisAlignedBB lastBox;

            Grid() {
                super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                        "r99-honey-fluid"), new WorldProviderSurface(), new Profiler(), false);
                provider.setWorld(this);
            }

            void put(BlockPos pos, IBlockState state) { states.put(pos, state); }
            @Override public BlockPos getSpawnPoint() { return AT; }
            @Override public IBlockState getBlockState(BlockPos pos) {
                if (!eastLoaded && !queryingWater) outsideWaterReads++;
                return states.getOrDefault(pos, Blocks.AIR.getDefaultState());
            }
            @Override public List<Entity> getEntitiesWithinAABBExcludingEntity(Entity entity, AxisAlignedBB box) {
                return Collections.emptyList(); // No nearby entities; keep the real block collision path in Entity.move.
            }
            @Override protected IChunkProvider createChunkProvider() { throw new AssertionError("No chunk generation in this fixture"); }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return eastLoaded || x != 1; }
            @Override public boolean handleMaterialAcceleration(AxisAlignedBB box, Material material, Entity entity) {
                if (material != Material.WATER) return super.handleMaterialAcceleration(box, material, entity);
                waterQueries++;
                lastBox = box;
                queryingWater = true;
                try {
                    lastForgeHit = super.handleMaterialAcceleration(box, material, entity);
                    return lastForgeHit;
                } finally {
                    queryingWater = false;
                }
            }
        }
    }
}
