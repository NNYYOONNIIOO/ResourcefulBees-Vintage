package com.teamresourceful.resourcefulbees.worldgen;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;

/** Call sites are confined to Forge's player-driven ambient spawner. */
public final class LooseBeeSpawnHooks {
    private static final int SCAN_RADIUS = 8;
    private static final int WINDOW_AREA = (2 * SCAN_RADIUS + 1) * (2 * SCAN_RADIUS + 1);
    private static final double LOCAL_DISTANCE_SQUARED = 128.0 * 128.0;

    private LooseBeeSpawnHooks() {}

    public static double initialRandom(WorldServer world, EnumCreatureType category) {
        return BeeNaturalSpawns.isLooseBeeCategory(category) ? world.rand.nextFloat() : Math.random();
    }

    public static int selectedBudget(int initial, Biome.SpawnListEntry row, WorldServer world, EnumCreatureType category) {
        if (!BeeNaturalSpawns.isLooseBeeCategory(category) || row == null
                || !EntityResourcefulBee.class.isAssignableFrom(row.entityClass)) return initial;
        return selectedCount(initial, row, world.rand);
    }

    static int selectedCount(int initial, Biome.SpawnListEntry row, Random random) {
        if (row.minGroupCount > 0 && row.minGroupCount == row.maxGroupCount
                && row instanceof BeeNaturalSpawns.SpawnEntry && ((BeeNaturalSpawns.SpawnEntry) row).uniform) {
            // Unlike a constant, UniformInt(n, n) still calls the world's nextInt(1).
            return row.minGroupCount + random.nextInt(1);
        }
        return sampleCount(initial, row.minGroupCount, row.maxGroupCount, random);
    }

    static int sampleCount(int initial, int min, int max, Random random) {
        if (min < 1 || max < min) return initial;
        return min == max ? min : min + random.nextInt(max - min + 1);
    }

    public static int highestAllowedCount(int forgeLimit, WorldServer world, EnumCreatureType category) {
        if (!BeeNaturalSpawns.isLooseBeeCategory(category)) return forgeLimit;
        LongOpenHashSet centers = new LongOpenHashSet();
        for (EntityPlayer player : world.playerEntities) {
            if (!player.isSpectator()) centers.add(ChunkPos.asLong(chunk(player.posX), chunk(player.posZ)));
        }
        // Forge compares count <= operand. The modern pass admits count < scaled cap once per sweep.
        return (int) ((long) category.getMaxNumberOfCreature() * windowUnionSize(centers) / WINDOW_AREA) - 1;
    }

    static int windowUnionSize(LongOpenHashSet centers) {
        if (centers.size() <= 1) return centers.size() * WINDOW_AREA;
        LongOpenHashSet covered = new LongOpenHashSet();
        for (LongIterator it = centers.iterator(); it.hasNext();) {
            long center = it.nextLong();
            int x = (int) center;
            int z = (int) (center >>> 32);
            for (int dx = -SCAN_RADIUS; dx <= SCAN_RADIUS; dx++) {
                for (int dz = -SCAN_RADIUS; dz <= SCAN_RADIUS; dz++) {
                    covered.add(ChunkPos.asLong(x + dx, z + dz));
                }
            }
        }
        return covered.size();
    }

    public static Iterator<ChunkPos> eligibleChunks(Iterator<ChunkPos> chunks, WorldServer world, EnumCreatureType category) {
        if (!BeeNaturalSpawns.isLooseBeeCategory(category) || !chunks.hasNext()) return chunks;
        LocalCaps caps = new LocalCaps(category.getMaxNumberOfCreature());
        for (EntityPlayer player : world.playerEntities) {
            if (!player.isSpectator()) caps.addPlayer(player.posX, player.posZ);
        }
        for (Entity entity : world.loadedEntityList) {
            if (entity instanceof EntityResourcefulBee && entity.isCreatureType(category, true)) {
                caps.addMob(chunk(entity.posX), chunk(entity.posZ));
            }
        }
        return new LocalChunks(chunks, caps);
    }

    public static int insertionDelta(boolean inserted, Iterator<ChunkPos> chunks, EntityLiving entity) {
        // Native categories increment the legacy chunk counter even if Forge cancels the join.
        if (!(chunks instanceof LocalChunks)) return 1;
        if (!inserted) return 0;
        if (entity instanceof EntityResourcefulBee) {
            ((LocalChunks) chunks).caps.addMob(chunk(entity.posX), chunk(entity.posZ));
        }
        return 1;
    }

    private static int chunk(double coordinate) {
        return MathHelper.floor(coordinate) >> 4;
    }

    static final class LocalCaps {
        private final int limit;
        private final List<PlayerCount> players = new ArrayList<>();

        LocalCaps(int limit) {
            this.limit = limit;
        }

        void addPlayer(double x, double z) {
            players.add(new PlayerCount(x, z));
        }

        void addMob(int x, int z) {
            for (PlayerCount player : players) {
                if (player.near(x, z)) player.count++;
            }
        }

        boolean allows(ChunkPos chunk) {
            for (PlayerCount player : players) {
                if (player.count < limit && player.near(chunk.x, chunk.z)) return true;
            }
            return false;
        }
    }

    private static final class PlayerCount {
        private final double x;
        private final double z;
        private int count;

        PlayerCount(double x, double z) {
            this.x = x;
            this.z = z;
        }

        boolean near(int chunkX, int chunkZ) {
            double dx = chunkX * 16.0 + 8.0 - x;
            double dz = chunkZ * 16.0 + 8.0 - z;
            return dx * dx + dz * dz < LOCAL_DISTANCE_SQUARED;
        }
    }

    static final class LocalChunks implements Iterator<ChunkPos> {
        private final Iterator<ChunkPos> chunks;
        private final LocalCaps caps;
        private ChunkPos next;

        LocalChunks(Iterator<ChunkPos> chunks, LocalCaps caps) {
            this.chunks = chunks;
            this.caps = caps;
        }

        @Override public boolean hasNext() {
            while (next == null && chunks.hasNext()) {
                ChunkPos candidate = chunks.next();
                if (caps.allows(candidate)) next = candidate;
            }
            return next != null;
        }

        @Override public ChunkPos next() {
            if (!hasNext()) throw new NoSuchElementException();
            ChunkPos accepted = next;
            next = null;
            return accepted;
        }
    }
}
