package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.block.material.Material;
import net.minecraft.entity.ai.EntityMoveHelper;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ResourcefulBeeMoveHelperTest {
    private static final double AIR_DRAG = (double) 0.91F;

    @Test public void firstMoveEnablesHoverWithoutForcingItOnFreshIdleBees() throws Exception {
        Bootstrap.register();
        World world = new MoveWorld();
        BeeDefinition coal = BeeDefinition.load(BundledDefaults.load(false, false),
                new ResourceLocation("resourcefulbees", "coal_bee"));
        EntityResourcefulBee bee = new EntityResourcefulBee(world, coal) {};
        EntityBee nativeBee = new EntityBee(world);
        EntityMoveHelper control = bee.getMoveHelper();
        bee.setMoveVertical(0.8F);
        bee.setMoveForward(0.9F);
        assertFalse(bee.hasNoGravity());
        control.onUpdateMoveHelper();
        assertFalse(bee.hasNoGravity());
        assertEquals(0F, bee.moveVertical, 0F);
        assertEquals(0F, bee.moveForward, 0F);

        control.setMoveTo(bee.posX + 1.0D, bee.posY, bee.posZ, 1.0D);
        control.onUpdateMoveHelper();
        assertTrue(bee.hasNoGravity());
        control.onUpdateMoveHelper();
        assertTrue(bee.hasNoGravity());

        assertTrue(nativeBee.hasNoGravity());
        nativeBee.getMoveHelper().onUpdateMoveHelper();
        assertTrue(nativeBee.hasNoGravity());
    }

    @Test public void wrappedUpwardFlightPitchIsThenClampedByTheDonorEntity() {
        assertEquals(90F, ResourcefulBeeMoveHelper.steeringPitch(0F, -3D, 0.002D, 0D), 0F);
        assertEquals(70F, ResourcefulBeeMoveHelper.steeringPitch(90F, -3D, 0.002D, 0D), 0F);
        assertEquals(20F, ResourcefulBeeMoveHelper.steeringPitch(0F, 0D, -1D, 0D), 0F);
    }

    @Test public void nearTickOneMatchesPinnedBearingAndAllVelocityComponents() {
        // default.near from pollination-replay-reference.json, age 200, relative to the coal block.
        float yaw = ResourcefulBeeMoveHelper.steeringYaw(0.0F, 0.5D - 4.25D, 0.0D);
        assertEquals(89.999985F, yaw, 0.0F);
        Vec3d input = ResourcefulBeeMoveHelper.relativeInput(0.0F, -0.3F, 0.3F, 0.02F, yaw);
        assertEquals(-0.005460000252276657D, input.x * AIR_DRAG, 0.0D);
        assertEquals(-0.005460000252276657D, input.y * AIR_DRAG, 0.0D);
        assertEquals(5.234709826196034E-7D, input.z * AIR_DRAG, 0.0D);
    }

    @Test public void nearReverseUsesOppositeSideOfTheRecordedLegacyTie() {
        // Tick 128 position and velocity precede the first large movement split at tick 129.
        float yaw = ResourcefulBeeMoveHelper.steeringYaw(90.00047F,
                0.5D - 0.40102134086191654D, 0.5D - 0.5000011511147022D);
        assertEquals(180.00047F, yaw, 0.0F);
        Vec3d input = ResourcefulBeeMoveHelper.relativeInput(0.0F, -0.3F, 0.3F, 0.02F, yaw);
        assertEquals(-0.012368746070291451D, (-0.013592028256952006D + input.x) * AIR_DRAG, 0.0D);
        assertEquals(-0.0015730706847865443D, (0.004271351049966454D + input.y) * AIR_DRAG, 0.0D);
        assertEquals(-0.005460000252276657D, input.z * AIR_DRAG, 0.0D);

        float legacyTie = ResourcefulBeeMoveHelper.steeringYaw(90.0F, 0.5D - 0.4010213785117003D, 0.0D);
        assertEquals(0.0F, legacyTie, 0.0F);
        assertTrue(ResourcefulBeeMoveHelper.relativeInput(0.0F, -0.3F, 0.3F, 0.02F, legacyTie).z > 0.0D);
    }

    @Test public void cosineKeepsDoubleIndexThroughQuarterTurn() {
        // Same float yaw on both paths: the quarter-turn sum truncates to 32766
        // in 26.3, versus 32767 when the 1.12 cosine rounds the sum in float.
        float yaw = 89.9945068359375F;
        assertEquals(0x1.921fb6p-14F, MathHelper.cos(yaw * 0.017453292F), 0.0F);
        Vec3d input = ResourcefulBeeMoveHelper.relativeInput(0.0F, 0.0F, 1.0F, 1.0F, yaw);
        assertEquals((double) 0x1.921fb6p-13F, input.z, 0.0D);
    }

    @Test public void relativeInputUsesDonorDeadZoneAndNormalization() {
        assertSame(Vec3d.ZERO, ResourcefulBeeMoveHelper.relativeInput(0.0F, 0.0F, 0.0001F, 1.0F, 0.0F));
        assertEquals((double) 0.001F, ResourcefulBeeMoveHelper.relativeInput(0.0F, 0.0F, 0.001F, 1.0F, 0.0F).z, 0.0D);
        Vec3d input = ResourcefulBeeMoveHelper.relativeInput(0.0F, 3.0F, 4.0F, 0.25F, 0.0F);
        assertEquals(0.15D, input.y, 0.0D);
        assertEquals(0.20D, input.z, 0.0D);
    }

    private static final class MoveWorld extends World {
        MoveWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "idle-flight"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
        }
        @Override public boolean isMaterialInBB(AxisAlignedBB box, Material material) { return false; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
