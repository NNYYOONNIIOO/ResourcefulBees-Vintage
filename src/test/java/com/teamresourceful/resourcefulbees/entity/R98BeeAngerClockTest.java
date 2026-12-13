package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.DamageSource;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.util.Constants;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Real Forge NBT and the FFD 1.7.1 entity tick, without a launched world. */
public class R98BeeAngerClockTest {
    private static final String DEADLINE = "ResourcefulAngerEndTime";
    private static final long NOW = (1L << 33) + 100L;
    private static BeeDefinition coal;

    @BeforeClass public static void bootstrap() throws IOException {
        Bootstrap.register();
        BundledDefaults defaults = BundledDefaults.load(false, false);
        ResourceLocation id = new ResourceLocation("resourcefulbees", "coal_bee");
        coal = BeeDefinition.decode(defaults, id, defaults.definition(BundledDefaults.Kind.BEE, id).get());
        assertFalse(coal.combat().passive);
    }

    @Test public void combatStartsAnAbsoluteClockAndOnlyTotalWorldTimeAdvancesIt() {
        MemoryWorld world = new MemoryWorld(NOW);
        TestBee bee = new TestBee(world);
        EntityCow threat = new EntityCow(world);
        assertTrue(bee.attackEntityFrom(DamageSource.causeMobDamage(threat), 1F));
        int rolled = bee.getAnger();
        assertTrue(rolled >= 400 && rolled <= 780);
        assertSame(threat, bee.getAttackTarget());
        world.setWorldTime(24_000L * 100L);
        assertEquals(rolled, bee.getAnger());
        world.setTotalWorldTime(NOW + 75);
        assertEquals(rolled - 75, bee.getAnger());
        // Another accepted hit does not restart the ordinary clock on the same target.
        bee.hurtResistantTime = 0;
        assertTrue(bee.attackEntityFrom(DamageSource.causeMobDamage(threat), 1F));
        assertEquals(rolled - 75, bee.getAnger());
        assertEquals(NOW + rolled, save(bee).getLong(DEADLINE));
    }

    @Test public void chunkSnapshotDoesNotRebaseAnUnexpiredDeadlineOnEachLoad() throws IOException {
        MemoryWorld world = new MemoryWorld(NOW);
        EntityCow threat = new EntityCow(world);
        TestBee bee = new TestBee(world);
        assertTrue(bee.setBeeAttacker(threat, 480));
        NBTTagCompound saved = compressedCopy(save(bee));
        assertEquals(480, saved.getInteger("Anger"));
        MemoryWorld reopened = new MemoryWorld(NOW + 180);
        TestBee restored = restore(reopened, saved);
        assertEquals(300, restored.getAnger());
        assertEquals(threat.getUniqueID(), restored.getAngerTarget());
        assertTrue(saved.hasKey(DEADLINE, Constants.NBT.TAG_LONG));
        assertEquals(NOW + 480, saved.getLong(DEADLINE));
        NBTTagCompound resaved = compressedCopy(save(restored));
        assertEquals(NOW + 480, resaved.getLong(DEADLINE));
        assertEquals(300, resaved.getInteger("Anger"));
        reopened.setTotalWorldTime(NOW + 479);
        assertEquals(1, restore(reopened, resaved).getAnger());
    }

    @Test public void expiredChunkSnapshotCannotReviveTheLegacyAngerOrTarget() throws IOException {
        MemoryWorld world = new MemoryWorld(NOW);
        TestBee bee = new TestBee(world);
        assertTrue(bee.setBeeAttacker(new EntityCow(world), 455));
        NBTTagCompound saved = compressedCopy(save(bee));
        assertEquals(455, saved.getInteger("Anger"));
        TestBee restored = restore(new MemoryWorld(NOW + 455), saved);
        assertEquals(0, restored.getAnger());
        assertNull(restored.getAngerTarget());
        assertNull(restored.getAttackTarget());
        assertNull(restored.getRevengeTarget());
    }

    @Test public void loadedFfdTickDoesNotSubtractAgainOrClearTheFinalActiveTick() {
        MemoryWorld world = new MemoryWorld(NOW);
        TestBee bee = new TestBee(world);
        EntityCow threat = new EntityCow(world);
        assertTrue(bee.setBeeAttacker(threat, 3));
        bee.onLivingUpdate();
        assertEquals(3, bee.getAnger());
        world.setTotalWorldTime(NOW + 2);
        bee.onLivingUpdate();
        assertEquals(1, bee.getAnger());
        assertSame(threat, bee.getAttackTarget());
        world.setTotalWorldTime(NOW + 3);
        assertEquals(0, bee.getAnger());
        bee.onLivingUpdate();
        assertNull(bee.getAngerTarget());
        assertNull(bee.getAttackTarget());
        assertNull(bee.getRevengeTarget());
    }

    @Test public void settingAndSavingAngerDuringAnEntityTickUsesTheSameWorldDeadline() {
        MemoryWorld world = new MemoryWorld(NOW);
        TestBee bee = new TestBee(world);
        EntityCow threat = new EntityCow(world);
        bee.duringTravel = () -> {
            assertTrue(bee.setBeeAttacker(threat, 1));
            assertEquals(1, save(bee).getInteger("Anger"));
        };
        bee.onLivingUpdate();
        assertEquals(1, bee.getAnger());
        assertEquals(NOW + 1, save(bee).getLong(DEADLINE));
        assertSame(threat, bee.getAttackTarget());
    }

    @Test public void clientUsesExistingFfdAngerMetadataRatherThanItsOwnClock() {
        MemoryWorld world = new MemoryWorld(NOW);
        TestBee bee = new TestBee(world);
        TestBee client = new TestBee(new MemoryWorld(NOW + 1_000, true));
        bee.setAnger(4);
        world.setTotalWorldTime(NOW + 3);
        bee.onLivingUpdate();
        client.getDataManager().setEntryValues(bee.getDataManager().getAll());
        assertEquals(1, client.getAnger());
        world.setTotalWorldTime(NOW + 4);
        bee.onLivingUpdate();
        client.getDataManager().setEntryValues(bee.getDataManager().getAll());
        assertEquals(0, client.getAnger());
    }

    @Test public void legacySnapshotConvertsOnceAtTheReadingWorldsClock() {
        MemoryWorld world = new MemoryWorld(NOW);
        NBTTagCompound old = save(new TestBee(world));
        old.removeTag(DEADLINE);
        old.setInteger("Anger", 180);
        UUID threat = UUID.fromString("00000000-0000-0000-0000-000000000098");
        old.setUniqueId("AngerTarget", threat);
        TestBee restored = restore(world, old);
        assertEquals(180, restored.getAnger());
        assertEquals(threat, restored.getAngerTarget());
        world.setTotalWorldTime(NOW + 44);
        assertEquals(136, restored.getAnger());
        assertEquals(NOW + 180, save(restored).getLong(DEADLINE));
    }

    @Test public void expiredEntityWritesZeroCompatibilityTimerEvenBeforeItsNextTick() {
        MemoryWorld world = new MemoryWorld(NOW);
        TestBee bee = new TestBee(world);
        bee.setAnger(410);
        world.setTotalWorldTime(NOW + 411);
        assertEquals(0, save(bee).getInteger("Anger"));
    }

    @Test public void clearingAngerAtTheLastTickStillClearsTheSyncedClock() {
        MemoryWorld world = new MemoryWorld(NOW);
        TestBee bee = new TestBee(world);
        assertTrue(bee.setBeeAttacker(new EntityCow(world), 1));
        bee.duringTravel = () -> {
            // Equivalent to the timer/target writes made by the smoker or calming effect.
            bee.setAnger(0);
            bee.setAngerTarget(null);
            bee.setAttackTarget(null);
            bee.setRevengeTarget(null);
        };
        bee.onLivingUpdate();
        assertEquals(0, bee.getAnger());
        assertEquals(0L, save(bee).getLong(DEADLINE));
        assertNull(bee.getAngerTarget());
    }

    @Test public void ffdNativeBeeStillUsesItsUnchangedRelativeStorage() throws IOException {
        MemoryWorld world = new MemoryWorld(NOW);
        EntityBee nativeBee = new EntityBee(world);
        assertTrue(nativeBee.setBeeAttacker(new EntityCow(world), 120));
        NBTTagCompound saved = compressedCopy(save(nativeBee));
        assertFalse(saved.hasKey(DEADLINE));
        EntityBee reopened = new EntityBee(new MemoryWorld(NOW + 1_000));
        reopened.readFromNBT(saved);
        assertEquals(120, reopened.getAnger());
        assertEquals(nativeBee.getAngerTarget(), reopened.getAngerTarget());
    }

    private static NBTTagCompound save(EntityBee bee) {
        return bee.writeToNBT(new NBTTagCompound());
    }

    private static TestBee restore(World world, NBTTagCompound saved) {
        TestBee bee = new TestBee(world);
        bee.readFromNBT(saved);
        return bee;
    }

    private static NBTTagCompound compressedCopy(NBTTagCompound saved) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CompressedStreamTools.writeCompressed(saved, bytes);
        return CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray()));
    }

    private static final class TestBee extends EntityResourcefulBee {
        Runnable duringTravel;

        TestBee(World world) {
            super(world, coal);
            setPosition(.5D, 64D, .5D);
            setNoAI(true);
            ticksExisted = 1;
        }

        @Override public void travel(float strafe, float vertical, float forward) {
            if (duringTravel != null) duringTravel.run();
        }
    }

    private static final class MemoryWorld extends World {
        MemoryWorld(long now) { this(now, false); }

        MemoryWorld(long now, boolean remote) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "bee anger"),
                    new WorldProviderSurface(), new Profiler(), remote);
            provider.setWorld(this);
            setTotalWorldTime(now);
        }

        @Override public BlockPos getSpawnPoint() { return new BlockPos(0, 64, 0); }
        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override public EnumDifficulty getDifficulty() { return EnumDifficulty.NORMAL; }
        @Override public void setEntityState(Entity entity, byte state) {}
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
