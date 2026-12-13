package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLiving;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import xy177.farmersfuturedelight.common.tile.TileEntityBeehive;

import java.lang.reflect.Field;

/** Uses the same observer and real goal in a mapped, memory-only World. Never a stock receipt. */
public final class OfflineWander {
    private static final BlockPos BASE = new BlockPos(8, 66, 8);

    public static void main(String[] args) throws Exception {
        Bootstrap.register();
        BeeDefinition coal = BeeDefinition.load(BundledDefaults.load(false, false), PortContent.COAL_BEE);
        if (coal == null) throw new AssertionError("Missing production coal bee definition");
        Field navigation = EntityLiving.class.getDeclaredField("navigator");
        navigation.setAccessible(true);
        MemoryWorld world = new MemoryWorld();
        for (int height = 0; height < WanderSelectionWitness.HEIGHTS.length; height++) {
            world.floorDy = WanderSelectionWitness.floorDy(height);
            for (int hive = 0; hive < WanderSelectionWitness.HIVES.length; hive++) {
                EntityResourcefulBee bee = new EntityResourcefulBee(world, coal) {};
                System.out.println("MAPPED_ONLY " + WanderSelectionWitness.observe(BASE, hive, height, bee, navigation));
            }
        }
    }

    private static final class MemoryWorld extends World {
        private final TileEntityBeehive[] hives = new TileEntityBeehive[WanderSelectionWitness.HIVES.length];

        private int floorDy;

        MemoryWorld() {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT),
                    "wander-bearing-memory"), new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
            for (int i = 0; i < hives.length; ++i) {
                hives[i] = new TileEntityBeehive();
                hives[i].setWorld(this);
                hives[i].setPos(BASE.add(WanderSelectionWitness.HIVES[i]));
            }
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            return pos.getY() == BASE.getY() + floorDy && Math.abs(pos.getX() - BASE.getX()) <= WanderSelectionWitness.RADIUS
                    && Math.abs(pos.getZ() - BASE.getZ()) <= WanderSelectionWitness.RADIUS
                    ? Blocks.STONE.getDefaultState() : Blocks.AIR.getDefaultState();
        }

        @Override public TileEntity getTileEntity(BlockPos pos) {
            for (TileEntityBeehive hive : hives) if (hive.getPos().equals(pos)) return hive;
            return null;
        }

        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
        @Override protected IChunkProvider createChunkProvider() { return null; }
    }
}
