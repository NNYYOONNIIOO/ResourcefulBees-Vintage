package com.teamresourceful.resourcefulbees.smoke.r89forge;

import java.io.IOException;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.DimensionType;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.storage.WorldInfo;
import xy177.farmersfuturedelight.common.FFDConfig;

import static com.teamresourceful.resourcefulbees.smoke.r89forge.TerrainLane.require;

/** Non-launchable, pre-population reader for one registered Forge 2859 R89 lane. */
public final class ForgeTerrain {
    public static final class Request {
        private final TerrainLane.Design design;
        Request(TerrainLane.Design design) { this.design = design; }
        public String lane() { return design.lane; }
        public long seed() { return design.seed; }
    }

    public interface ScreenSeal {
        /** Synchronously seal both originals before returning; throw if either could not be sealed. */
        void write(byte[] screenProjection, byte[] shortlist) throws IOException;
    }

    public static final class Capture {
        private final TerrainLane.Capture data;
        private Capture(TerrainLane.Capture data) { this.data = data; }
        public byte[] exactProjection() { return data.exact.clone(); }
        public byte[] readPrefix() { return data.trace.clone(); }
    }

    /** Parse pinned, raw output of the existing planner. No native calls. */
    public static Request request(byte[] plannerDesign, String lane) {
        require(plannerDesign != null, "Missing frozen R89 design");
        return new Request(TerrainLane.request(plannerDesign.clone(), lane));
    }

    /**
     * The caller must have verified loaded sources and constructed a fresh, non-ticking world on
     * this thread. This does not create, tick, save, or shut down a world, or authenticate an archive.
     */
    public static Capture collect(Request request, WorldServer world, String saveName, ScreenSeal seal) throws IOException {
        require(request != null && world != null && seal != null && saveName != null && !saveName.isEmpty(),
                "Require a frozen request, native world, save name and host seal");
        MinecraftServer server = world.getMinecraftServer();
        ChunkProviderServer provider = world.getChunkProvider();
        checkWorld(request, world, saveName, provider);
        Runnable phase = () -> checkPhase(world, server, provider);
        TerrainLane.Capture capture = TerrainLane.collect(request.design, new NativeSurface(provider, phase),
                (screen, shortlist) -> {
                    seal.write(screen, shortlist);
                    checkWorld(request, world, saveName, provider);
                });
        checkWorld(request, world, saveName, provider);
        return new Capture(capture);
    }

    private static void checkWorld(Request request, WorldServer world, String save, ChunkProviderServer provider) {
        WorldInfo info = world.getWorldInfo();
        require(world.getClass() == WorldServer.class && !world.isRemote
                        && world.provider.getClass() == WorldProviderSurface.class && world.provider.getDimension() == 0
                        && world.provider.getDimensionType() == DimensionType.OVERWORLD && info.getTerrainType() == WorldType.DEFAULT
                        && provider != null && provider.getClass() == ChunkProviderServer.class && world.getChunkProvider() == provider
                        && provider.chunkGenerator.getClass() == ChunkGeneratorOverworld.class
                        && world.getSeed() == request.seed() && info.getSeed() == request.seed() && save.equals(info.getWorldName())
                        && info.getGeneratorOptions().isEmpty() && info.isMapFeaturesEnabled() && !info.isHardcoreModeEnabled()
                        && !info.areCommandsAllowed() && info.getDifficulty() == EnumDifficulty.NORMAL && info.getGameType() == GameType.SURVIVAL
                        && world.getActualHeight() == TerrainLane.HEIGHT && world.getHeight() == TerrainLane.HEIGHT
                        && FFDConfig.modernVillageGeneration, "Changed fixed Normal Forge/FFD Overworld");
    }

    private static void checkPhase(WorldServer world, MinecraftServer server, ChunkProviderServer provider) {
        require(server != null && world.getMinecraftServer() == server && world.getChunkProvider() == provider
                        && server.isDedicatedServer() && server.isCallingFromMinecraftThread() && server.getTickCounter() == 0
                        && server.getPlayerList() != null && server.getPlayerList().getCurrentPlayerCount() == 0
                        && world.playerEntities.isEmpty() && world.getTotalWorldTime() == 0 && world.getWorldTime() == 0
                        && FFDConfig.modernVillageGeneration,
                "Native scout left the fixed unticked, playerless dedicated server phase");
    }

    private ForgeTerrain() {}
}
