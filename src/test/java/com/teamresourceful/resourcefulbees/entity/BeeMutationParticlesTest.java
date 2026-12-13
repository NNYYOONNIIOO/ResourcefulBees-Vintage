package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.WorldServer;
import org.junit.Test;
import sun.reflect.ReflectionFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class BeeMutationParticlesTest {
    @Test public void beeParticleBurstUsesEntityPositionAndWorldSpread() throws Exception {
        expectBurst(.65F, .58F, 2124L, 17L);
    }

    @Test public void pollenParticleBurstKeepsBothRandomStreamsIndependent() throws Exception {
        expectBurst(.25F, .25F, 73621L, 142L);
    }

    private static void expectBurst(float width, float height, long worldSeed, long originSeed) throws Exception {
        RecordingWorld world = withoutWorldInit(RecordingWorld.class);
        world.emissions = new ArrayList<>();
        Random worldRandom = new Random(worldSeed);
        Field worldRand = net.minecraft.world.World.class.getDeclaredField("rand");
        worldRand.setAccessible(true);
        worldRand.set(world, worldRandom);

        Origin origin = withoutWorldInit(Origin.class);
        origin.posX = -4.5D;
        origin.posY = 61.375D;
        origin.posZ = 800.625D;
        origin.width = width;
        origin.height = height;
        Random entityRandom = new Random(originSeed);
        BeeMutationGoal.particles(world, origin, entityRandom);

        // The fixed donor's level stream is only used by nextGaussian; Entity.getRandomX/Y/Z
        // use the origin stream. Check that neither source consumes extra draws.
        Random spread = new Random(worldSeed);
        Random position = new Random(originSeed);
        assertEquals(5, world.emissions.size());
        for (int i = 0; i < world.emissions.size(); i++) {
            Emission actual = world.emissions.get(i);
            double[] expected = {
                    origin.posX + width * ((2D * position.nextDouble() - 1D) * 2D),
                    origin.posY + height * position.nextDouble(),
                    origin.posZ + width * ((2D * position.nextDouble() - 1D) * 2D),
                    spread.nextGaussian() * .02D, spread.nextGaussian() * .02D, spread.nextGaussian() * .02D
            };
            assertSame(EnumParticleTypes.VILLAGER_HAPPY, actual.type);
            assertEquals(10, actual.count);
            assertArrayEquals("emission " + i, expected, actual.coordinates, 0D);
            assertEquals(.1F, actual.speed, 0D);
        }
        assertEquals("world RNG after the burst", spread.nextLong(), worldRandom.nextLong());
        assertEquals("entity RNG after the burst", position.nextLong(), entityRandom.nextLong());
    }

    private static <T> T withoutWorldInit(Class<T> type) throws Exception {
        Constructor<?> constructor = ReflectionFactory.getReflectionFactory()
                .newConstructorForSerialization(type, Object.class.getDeclaredConstructor());
        constructor.setAccessible(true);
        return type.cast(constructor.newInstance());
    }

    private static final class Origin extends Entity {
        private Origin() { super(null); }
        @Override protected void entityInit() {}
        @Override protected void readEntityFromNBT(NBTTagCompound tag) {}
        @Override protected void writeEntityToNBT(NBTTagCompound tag) {}
    }

    private static final class RecordingWorld extends WorldServer {
        List<Emission> emissions;
        private RecordingWorld() { super(null, null, null, 0, null); }

        @Override public void spawnParticle(EnumParticleTypes type, double x, double y, double z,
                                            int count, double offsetX, double offsetY, double offsetZ,
                                            double speed, int... parameters) {
            emissions.add(new Emission(type, count, speed, x, y, z, offsetX, offsetY, offsetZ));
        }
    }

    private static final class Emission {
        final EnumParticleTypes type;
        final int count;
        final double speed;
        final double[] coordinates;

        private Emission(EnumParticleTypes type, int count, double speed, double... coordinates) {
            this.type = type;
            this.count = count;
            this.speed = speed;
            this.coordinates = coordinates;
        }
    }
}
