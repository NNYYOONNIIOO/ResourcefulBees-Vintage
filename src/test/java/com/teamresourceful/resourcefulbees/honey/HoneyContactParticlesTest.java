package com.teamresourceful.resourcefulbees.honey;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.HoneyDefinition;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.EnumParticleTypes;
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
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public final class HoneyContactParticlesTest {
    private static final BlockPos AT = new BlockPos(10, 20, -3);
    private static BlockCustomHoney honey;
    private static BlockCustomHoney otherHoney;

    @BeforeClass public static void bootstrap() throws IOException {
        Bootstrap.register();
        HoneyDefinition.Solid solid = HoneyDefinition.load(BundledDefaults.load(),
                new ResourceLocation("resourcefulbees", "rainbow")).displayedSolid();
        honey = new BlockCustomHoney(solid);
        otherHoney = new BlockCustomHoney(solid);
    }

    @Test public void firstNearbyCustomHoneyWinsOverSupportAndCanTouchTheInflatedBox() {
        Grid world = new Grid(true);
        EntityPlayer player = world.player(AT.getX() + 1.33D, AT.getY() + .55D);
        world.states.put(AT, honey.getDefaultState());
        world.states.put(AT.east(), otherHoney.getDefaultState());
        assertSame(honey.getDefaultState(), HoneyContactParticles.contactState(player, () -> {
            throw new AssertionError("Should select nearby custom honey before fallback");
        }));
        world.states.remove(AT);
        assertSame(otherHoney.getDefaultState(), HoneyContactParticles.contactState(player, () -> {
            throw new AssertionError("Should still select the other nearby block");
        }));
    }

    @Test public void localNonAirSupportPrecedesTheStockHoneyFallback() {
        Grid world = new Grid(true);
        EntityPlayer player = world.player(AT.getX() + .5D, AT.getY() + 1D);
        world.states.put(AT, Blocks.DIRT.getDefaultState());
        assertSame(Blocks.DIRT.getDefaultState(), HoneyContactParticles.contactState(player, () -> {
            throw new AssertionError("Non-air support should preclude the fallback");
        }));
        world.states.clear();
        assertSame(otherHoney.getDefaultState(), HoneyContactParticles.contactState(player, otherHoney::getDefaultState));
    }

    @Test public void eventsEmitFiveOrTenAtTheClientEntityWithoutALocalRollOrJitter() {
        Grid world = new Grid(true);
        EntityPlayer player = world.player(AT.getX() + .87D, AT.getY() + .6D);
        world.states.put(AT, honey.getDefaultState());
        world.effectX = player.posX;
        world.effectY = player.posY;
        world.effectZ = player.posZ;
        world.rand.setSeed(41);
        HoneyContactParticles.render(player, false);
        assertEquals(5, world.particles);
        HoneyContactParticles.render(player, true);
        assertEquals(15, world.particles);
        assertEquals(new Random(41).nextLong(), world.rand.nextLong());
        EntityBoat boat = new EntityBoat(world, world.effectX, world.effectY, world.effectZ);
        HoneyContactParticles.render(boat, true); // The old client mustn't render living-only event 54 for a boat.
        HoneyContactParticles.render(null, false); // Entity was untracked before handling the packet.
        assertEquals(15, world.particles);
        HoneyContactParticles.render(boat, false);
        assertEquals(20, world.particles);
        Grid server = new Grid(false);
        HoneyContactParticles.render(server.player(player.posX, player.posY), false);
        assertEquals(0, server.particles);
    }

    @Test public void slideRollsOnceInPredictionAndTwiceOnTheServerEvenWithSound() {
        for (boolean remote : new boolean[] {true, false}) {
            Grid world = new Grid(remote);
            EntityPlayer player = world.player(AT.getX() + 1.245D, AT.getY() + .39D);
            player.motionY = -.5D;
            player.fallDistance = 7F;
            world.rand.setSeed(1L);
            Random reference = new Random(1L);
            assertEquals(0, reference.nextInt(5)); // Play sound.
            if (!remote) assertEquals(3, reference.nextInt(5)); // No packet for this draw.
            honey.onEntityCollidedWithBlock(world, AT, honey.getDefaultState(), player);
            assertEquals(1, world.sounds);
            assertEquals(0, world.particles);
            assertEquals(0F, player.fallDistance, 0F);
            assertEquals(reference.nextLong(), world.rand.nextLong());
        }
    }

    @Test public void physicalLandingDoesNotPredictParticlesAndKeepsFallDamageMultiplier() {
        Grid world = new Grid(true);
        EntityPlayer player = world.player(AT.getX() + .5D, AT.getY() + .9375D);
        world.states.put(AT, honey.getDefaultState());
        world.rand.setSeed(23L);
        honey.onFallenUpon(world, AT, player, 12F);
        assertEquals(1, world.sounds);
        assertEquals(12F, world.fell, 0F);
        assertEquals(.2F, world.multiplier, 0F);
        assertEquals(0, world.particles);
        assertEquals(new Random(23).nextLong(), world.rand.nextLong());
    }

    @Test public void messageRoundTripsEntityIdAndEffectWithoutPositionOrClientInput() {
        for (boolean landing : new boolean[] {false, true}) {
            ByteBuf sent = Unpooled.buffer(5).writeInt(1637097).writeBoolean(landing);
            ByteBuf encoded = Unpooled.buffer(5);
            try {
                PortNetwork.HoneyContact decoded = new PortNetwork.HoneyContact();
                decoded.fromBytes(sent);
                assertEquals(0, sent.readableBytes());
                decoded.toBytes(encoded);
                assertEquals(5, encoded.readableBytes());
                assertEquals(1637097, encoded.readInt());
                assertEquals(landing, encoded.readBoolean());
            } finally {
                sent.release();
                encoded.release();
            }
        }
    }

    private static final class Grid extends World {
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        int particles, sounds;
        float fell, multiplier;
        double effectX, effectY, effectZ;

        Grid(boolean remote) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                    "honey-contact-test"), new WorldProviderSurface(), new Profiler(), remote);
            provider.setWorld(this);
        }

        EntityPlayer player(double x, double y) {
            EntityPlayer player = new EntityPlayer(this, new GameProfile(new UUID(0L, 1L), "HoneyContact")) {
                @Override public boolean isSpectator() { return false; }
                @Override public boolean isCreative() { return false; }
                @Override public void playSound(SoundEvent sound, float volume, float pitch) { sounds++; }
                @Override public void fall(float distance, float multiplier) {
                    fell = distance;
                    Grid.this.multiplier = multiplier;
                }
            };
            player.setPosition(x, y, AT.getZ() + .5D);
            return player;
        }

        @Override public BlockPos getSpawnPoint() { return AT; }
        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override protected IChunkProvider createChunkProvider() { throw new AssertionError("No chunk provider"); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }

        @Override public void spawnParticle(EnumParticleTypes type, double x, double y, double z,
                                            double speedX, double speedY, double speedZ, int... data) {
            assertEquals(EnumParticleTypes.BLOCK_CRACK, type);
            assertEquals(effectX, x, 0D);
            assertEquals(effectY, y, 0D);
            assertEquals(effectZ, z, 0D);
            assertEquals(0D, speedX, 0D);
            assertEquals(0D, speedY, 0D);
            assertEquals(0D, speedZ, 0D);
            assertEquals(1, data.length);
            assertEquals(Block.getStateId(honey.getDefaultState()), data[0]);
            particles++;
        }
    }
}
