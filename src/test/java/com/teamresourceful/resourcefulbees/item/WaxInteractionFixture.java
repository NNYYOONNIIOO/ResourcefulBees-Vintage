package com.teamresourceful.resourcefulbees.item;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

final class WaxInteractionFixture {
    static final BlockPos POS = new BlockPos(4, 64, 7);
    final TestWorld world;
    final EntityPlayer player;

    WaxInteractionFixture(IBlockState source) { this(source, false); }

    WaxInteractionFixture(IBlockState source, boolean remote) {
        world = new TestWorld(remote);
        world.states.put(POS, source);
        world.states.put(POS.down(), Blocks.STONE.getDefaultState());
        player = new EntityPlayer(world, new GameProfile(UUID.randomUUID(), "WaxTest")) {
            @Override public boolean isSpectator() { return false; }
            @Override public boolean isCreative() { return capabilities.isCreativeMode; }
        };
    }

    PlayerInteractEvent.RightClickBlock click(EnumHand hand, EnumFacing face) {
        return new PlayerInteractEvent.RightClickBlock(player, hand, POS, face, new Vec3d(POS)) {
            // Forge's event class transformer is not active in raw JUnit.
            @Override public boolean isCancelable() { return true; }
        };
    }

    IBlockState state() { return world.getBlockState(POS); }

    static JsonObject archivedWaxables() throws IOException {
        try (Reader reader = Files.newBufferedReader(Paths.get("upstream", "26.3", "generated", "data", "neoforge", "data_maps", "block", "waxables.json"))) {
            return new JsonParser().parse(reader).getAsJsonObject().getAsJsonObject("values");
        }
    }

    static final class TestWorld extends World {
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        final List<SoundEvent> sounds = new ArrayList<>();
        boolean rejectWrite;
        int flags;

        TestWorld(boolean remote) { super(null, null, new WorldProviderSurface(), new Profiler(), remote); }
        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public BlockPos getSpawnPoint() { return POS; }
        @Override public TileEntity getTileEntity(BlockPos pos) { return null; }
        @Override public boolean isBlockModifiable(EntityPlayer player, BlockPos pos) { return true; }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            assertEquals(POS, pos);
            if (rejectWrite) return false;
            if (captureBlockSnapshots) capturedBlockSnapshots.add(new BlockSnapshot(this, pos, getBlockState(pos), flags));
            states.put(pos, state);
            if (!captureBlockSnapshots) this.flags = flags;
            return true;
        }
        @Override public void markAndNotifyBlock(BlockPos pos, Chunk chunk, IBlockState oldState, IBlockState newState, int flags) {
            assertEquals(POS, pos);
            this.flags = flags;
        }
        @Override public void playSound(EntityPlayer player, BlockPos pos, SoundEvent sound, SoundCategory category, float volume, float pitch) {
            assertNull(player);
            assertEquals(POS, pos);
            assertSame(SoundCategory.BLOCKS, category);
            assertEquals(1F, volume, 0F);
            assertEquals(1F, pitch, 0F);
            sounds.add(sound);
        }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
