package com.teamresourceful.resourcefulbees.honey;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.core.HoneyFallTransformer;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.HoneyDefinition;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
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
import org.junit.BeforeClass;
import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.block.BlockBubbleColumn;
import xy177.farmersfuturedelight.common.block.BlockSculkVein;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class HoneyFallHooksTest {
    private static final BlockPos AT = new BlockPos(2, 191, -3);
    private static final String FALL = "(DZLnet/minecraft/block/state/IBlockState;Lnet/minecraft/util/math/BlockPos;)V";
    private static final String ACCUMULATION_HOOK = "skipAirborneDistance";
    private static BlockHoneyLiquid swimmable;
    private static BlockHoneyLiquid noSwim;

    @BeforeClass public static void bootstrap() {
        Bootstrap.register();
        swimmable = honey("rb_honey_fall_unit_swim", true);
        noSwim = honey("rb_honey_fall_unit_no_swim", false);
    }

    private static BlockHoneyLiquid honey(String id, boolean swim) {
        ResourceLocation texture = new ResourceLocation("resourcefulbees", id);
        Fluid fluid = new Fluid(id, texture, texture);
        assertTrue(FluidRegistry.registerFluid(fluid));
        return new BlockHoneyLiquid(fluid, LegacyColor.WHITE, false, swim, false, false, false, false, false);
    }

    @Test public void everyHoneyTypeResetsDistanceWithoutChangingItsSwimFlag() {
        Grid world = new Grid();
        EntityPlayer player = world.player(AT.getX() + .5D);
        for (BlockHoneyLiquid honey : new BlockHoneyLiquid[] { swimmable, noSwim }) {
            world.put(AT, honey.getDefaultState());
            player.fallDistance = 16F;
            HoneyFallHooks.resetDistanceOnContact(player);
            assertEquals(0F, player.fallDistance, 0F);
            assertFalse(player.isInWater()); // Neither simulates nor changes legacy wetness.
        }
        world.put(AT, Blocks.AIR.getDefaultState());
        HoneyFallHooks.resetDistanceOnContact(player);
        assertEquals("Already-earned reset survives leaving the fluid", 0F, player.fallDistance, 0F);
    }

    @Test public void leavesNonHoneyMediaAndDryDistanceToVanilla() {
        Grid world = new Grid();
        EntityPlayer player = world.player(AT.getX() + .5D);
        for (Block block : new Block[] { Blocks.AIR, Blocks.WATER, Blocks.LAVA }) {
            world.put(AT, block.getDefaultState());
            player.fallDistance = 16F;
            HoneyFallHooks.resetDistanceOnContact(player);
            assertEquals(16F, player.fallDistance, 0F);
        }
    }

    @Test public void scansOnlyTheDeflatedBoxAndActualFlowHeightInLoadedColumns() {
        Grid world = new Grid();
        world.put(AT, noSwim.getDefaultState().withProperty(BlockHoneyLiquid.LEVEL, 7));
        EntityPlayer player = world.player(AT.getX() + .5D);
        assertFalse(HoneyFallHooks.intersectsHoney(world, player.getEntityBoundingBox()));

        player.setPosition(player.posX, AT.getY() + .05D, player.posZ);
        assertTrue(HoneyFallHooks.intersectsHoney(world, player.getEntityBoundingBox()));
        AxisAlignedBB body = player.getEntityBoundingBox();
        AxisAlignedBB barelyTouching = body.offset(AT.getX() + 1D - body.minX - .0005D, 0D, 0D);
        assertFalse(HoneyFallHooks.intersectsHoney(world, barelyTouching));

        world.loaded = false;
        assertFalse(HoneyFallHooks.intersectsHoney(world, body));
    }

    @Test public void submergedDescentDoesNotRebuildDistanceAfterTheTickReset() throws Exception {
        Grid world = new Grid();
        EntityPlayer player = world.player(AT.getX() + .5D);
        Method before = executableFallState(forgeEntity());
        Method after = executableFallState(patched(forgeEntity()));
        for (BlockHoneyLiquid honey : new BlockHoneyLiquid[] { swimmable, noSwim }) {
            world.put(AT, honey.getDefaultState());
            for (float previous : new float[] { 0F, 4F }) {
                player.fallDistance = previous;
                before.invoke(null, player, -.75D, false, Blocks.STONE.getDefaultState(), AT.down());
                assertEquals("Forge 2859 adds the resolved descent", previous + .75F, player.fallDistance, 0F);
                player.fallDistance = previous;
                after.invoke(null, player, -.75D, false, Blocks.STONE.getDefaultState(), AT.down());
                assertEquals("The guard omits only this descent, independent of canSwim", previous, player.fallDistance, 0F);
                assertFalse(player.isInWater());
            }
        }
    }

    @Test public void dryAndForeignMediaStillUseForgeDistance() throws Exception {
        Grid world = new Grid();
        EntityPlayer player = world.player(AT.getX() + .5D);
        Method update = executableFallState(patched(forgeEntity()));
        IBlockState bubbleColumn = new BlockBubbleColumn().getDefaultState();
        IBlockState wetVein = WaterloggedBlockApi.withWaterlogged(new BlockSculkVein(1).getDefaultState(), true);
        assertTrue(WaterloggedBlockApi.isWaterlogged(wetVein));
        for (IBlockState state : new IBlockState[] { Blocks.AIR.getDefaultState(), Blocks.WATER.getDefaultState(),
                Blocks.LAVA.getDefaultState(), bubbleColumn, wetVein, solidHoney().getDefaultState(),
                noSwim.getDefaultState().withProperty(BlockHoneyLiquid.LEVEL, 7) }) {
            world.put(AT, state);
            player.fallDistance = 4F;
            update.invoke(null, player, -.75D, false, Blocks.STONE.getDefaultState(), AT.down());
            assertEquals(state.toString(), 4.75F, player.fallDistance, 0F);
        }
        world.loaded = false;
        player.fallDistance = 4F;
        update.invoke(null, player, -.75D, false, Blocks.STONE.getDefaultState(), AT.down());
        assertEquals(4.75F, player.fallDistance, 0F);
    }

    @Test public void upwardGroundedAndNonLivingPathsStaySeparate() throws Exception {
        Grid world = new Grid();
        Method update = executableFallState(patched(forgeEntity()));
        EntityPlayer player = world.player(AT.getX() + .5D);
        world.put(AT, swimmable.getDefaultState());
        EntityItem item = new EntityItem(world, player.posX, player.posY, player.posZ);
        update.invoke(null, item, -.75D, false, Blocks.STONE.getDefaultState(), AT.down());
        assertEquals("Nonliving entities do not get a move-time scan", .75F, item.fallDistance, 0F);
        EntityBoat boat = new EntityBoat(world);
        assertTrue(player.startRiding(boat, true));
        try {
            update.invoke(null, player, -.75D, false, Blocks.STONE.getDefaultState(), AT.down());
            assertEquals("Preserve the boat passenger exclusion", .75F, player.fallDistance, 0F);
        } finally {
            player.dismountRidingEntity();
        }
        world.loaded = false; // Any scan here would attempt the disallowed chunk checks below.
        world.failOnLoadCheck = true;
        player.fallDistance = 4F;
        update.invoke(null, player, .75D, false, Blocks.STONE.getDefaultState(), AT.down());
        assertEquals(4F, player.fallDistance, 0F);
        update.invoke(null, player, -.75D, true, solidHoney().getDefaultState(), AT.down());
        assertEquals(4F, world.landedDistance, 0F);
        assertEquals(.2F, world.landingMultiplier, 0F);
        assertEquals(0F, player.fallDistance, 0F);
    }

    @Test public void transformerInstallsAtTheRealForgeAnchors() throws IOException {
        ClassNode patched = patched(forgeEntity());
        assertEquals(0, calls(patched, "handleWaterMovement", "resetDistanceOnContact"));
        assertEquals(1, calls(patched, "onEntityUpdate", "resetDistanceOnContact"));
        assertEquals(0, calls(patched, "fall", "resetDistanceOnContact"));
        assertEquals(1, calls(patched, "updateFallState", ACCUMULATION_HOOK));
    }

    @Test public void unrecognizedAirborneLayoutLeavesTheTickResetInstalled() throws IOException {
        ClassNode forge = forgeEntity();
        MethodNode fall = findFallState(forge);
        fall.instructions.insert(new InsnNode(Opcodes.NOP));
        ClassNode patched = patched(forge);
        assertEquals(1, calls(patched, "onEntityUpdate", "resetDistanceOnContact"));
        assertEquals(0, calls(patched, "updateFallState", ACCUMULATION_HOOK));
    }

    private static BlockCustomHoney solidHoney() throws IOException {
        return new BlockCustomHoney(HoneyDefinition.load(BundledDefaults.load(),
                new ResourceLocation("resourcefulbees", "rainbow")).displayedSolid());
    }

    private static ClassNode forgeEntity() throws IOException {
        try (InputStream archive = Entity.class.getResourceAsStream("Entity.class")) {
            assertTrue("Forge Entity.class fixture", archive != null);
            ClassNode forge = new ClassNode();
            new ClassReader(archive).accept(forge, 0);
            return forge;
        }
    }

    private static ClassNode patched(ClassNode forge) {
        ClassWriter writer = new ClassWriter(0);
        forge.accept(writer);
        byte[] bytes = new HoneyFallTransformer().transform(Entity.class.getName(), Entity.class.getName(), writer.toByteArray());
        ClassNode patched = new ClassNode();
        new ClassReader(bytes).accept(patched, 0);
        return patched;
    }

    private static MethodNode findFallState(ClassNode forge) {
        return forge.methods.stream().filter(method -> "updateFallState".equals(method.name) && FALL.equals(method.desc))
                .findFirst().orElseThrow(() -> new AssertionError("Missing Forge updateFallState"));
    }

    private static Method executableFallState(ClassNode forge) throws NoSuchMethodException {
        // Run the real instruction list, with its receiver occupying the same local slot as an explicit parameter.
        // This checks the transform and callback together without launching Minecraft or changing Entity's classloader.
        String probeName = "HoneyFallStateBytecode";
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, probeName, null, "java/lang/Object", null);
        findFallState(forge).accept(writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "run", "(Lnet/minecraft/entity/Entity;" + FALL.substring(1), null, null));
        writer.visitEnd();
        Class<?> probe = new ClassLoader(HoneyFallHooksTest.class.getClassLoader()) {
            Class<?> define(byte[] bytes) { return defineClass(probeName, bytes, 0, bytes.length); }
        }.define(writer.toByteArray());
        return probe.getMethod("run", Entity.class, double.class, boolean.class, IBlockState.class, BlockPos.class);
    }

    private static int calls(ClassNode type, String methodName, String hookName) {
        int count = 0;
        for (MethodNode method : type.methods) {
            if (!method.name.equals(methodName)) continue;
            for (AbstractInsnNode node : method.instructions.toArray()) {
                if (node instanceof MethodInsnNode) {
                    MethodInsnNode call = (MethodInsnNode) node;
                    if (call.owner.endsWith("/HoneyFallHooks") && call.name.equals(hookName)) count++;
                }
            }
        }
        return count;
    }

    private static final class Grid extends World {
        private final Map<BlockPos, IBlockState> states = new HashMap<>();
        private boolean loaded = true;
        private boolean failOnLoadCheck;
        private float landedDistance, landingMultiplier;

        Grid() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                    "honey-fall-unit"), new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
        }

        EntityPlayer player(double x) {
            EntityPlayer player = new EntityPlayer(this, new GameProfile(new UUID(0L, 1L), "HoneyFall")) {
                @Override public boolean isSpectator() { return false; }
                @Override public boolean isCreative() { return false; }
                @Override public void fall(float distance, float multiplier) {
                    landedDistance = distance;
                    landingMultiplier = multiplier;
                }
            };
            player.setPosition(x, AT.getY() + .2D, AT.getZ() + .5D);
            return player;
        }

        void put(BlockPos pos, IBlockState state) { states.put(pos, state); }

        @Override public BlockPos getSpawnPoint() { return AT; }
        @Override public IBlockState getBlockState(BlockPos pos) {
            if (!loaded) throw new AssertionError("Unloaded block read");
            return states.getOrDefault(pos, Blocks.AIR.getDefaultState());
        }
        @Override protected IChunkProvider createChunkProvider() { throw new AssertionError("No chunk access expected"); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            if (failOnLoadCheck) throw new AssertionError("Unexpected liquid scan outside the downward airborne path");
            return loaded;
        }
    }
}
