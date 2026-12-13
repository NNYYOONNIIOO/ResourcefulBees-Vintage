package com.teamresourceful.resourcefulbees.trade;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketChunkData;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBanner;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.network.FMLNetworkEvent;
import net.minecraftforge.fml.relauncher.Side;

import java.util.function.Consumer;

/** Mirrors the server's exact queen banner marker for Forge's client-side pick-block path. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID, value = Side.CLIENT)
public final class QueenBeeBannerClientPick {
    private static final String HANDLER = ResourcefulBees.MOD_ID + ":queen_banner_pick";
    private static final int BANNER_UPDATE = 6;

    private QueenBeeBannerClientPick() {}

    @SubscribeEvent
    public static void connected(FMLNetworkEvent.ClientConnectedToServerEvent event) {
        if (!"MODDED".equals(event.getConnectionType())) return;
        NetworkManager connection = event.getManager();
        ChannelPipeline pipeline = connection.channel().pipeline();
        if (pipeline.context(HANDLER) != null) return;
        pipeline.addBefore("packet_handler", HANDLER, new ChannelInboundHandlerAdapter() {
            @Override
            public void channelRead(ChannelHandlerContext context, Object packet) {
                // Let vanilla enqueue/apply the original packet first; never write to the world on Netty.
                context.fireChannelRead(packet);
                if (packet instanceof SPacketChunkData) {
                    SPacketChunkData chunk = (SPacketChunkData) packet;
                    if (chunk.getTileEntityTags().stream().anyMatch(QueenBeeBannerTile::hasPickMarker)) {
                        afterVanilla(connection, world -> afterChunk(world, chunk));
                    }
                } else if (packet instanceof SPacketUpdateTileEntity) {
                    SPacketUpdateTileEntity update = (SPacketUpdateTileEntity) packet;
                    if (isMarkedBannerUpdate(update)) afterVanilla(connection, world -> afterUpdate(world, update));
                }
            }
        });
    }

    private static void afterVanilla(NetworkManager connection, Consumer<World> apply) {
        Minecraft client = Minecraft.getMinecraft();
        client.addScheduledTask(() -> {
            if (client.world != null && client.getConnection() != null
                    && client.getConnection().getNetworkManager() == connection && connection.isChannelOpen()) {
                apply.accept(client.world);
            }
        });
    }

    static void afterChunk(World world, SPacketChunkData packet) {
        for (NBTTagCompound tag : packet.getTileEntityTags()) {
            if (!QueenBeeBannerTile.hasPickMarker(tag)) continue;
            BlockPos pos = new BlockPos(tag.getInteger("x"), tag.getInteger("y"), tag.getInteger("z"));
            if ((pos.getX() >> 4) == packet.getChunkX() && (pos.getZ() >> 4) == packet.getChunkZ()
                    && !world.isOutsideBuildHeight(pos) && (packet.getExtractedSize() & (1 << (pos.getY() >> 4))) != 0) {
                promote(world, pos, tag);
            }
        }
    }

    static void afterUpdate(World world, SPacketUpdateTileEntity packet) {
        if (isMarkedBannerUpdate(packet)) promote(world, packet.getPos(), packet.getNbtCompound());
    }

    private static boolean isMarkedBannerUpdate(SPacketUpdateTileEntity packet) {
        return packet.getTileEntityType() == BANNER_UPDATE && QueenBeeBannerTile.hasPickMarker(packet.getNbtCompound());
    }

    private static void promote(World world, BlockPos pos, NBTTagCompound tag) {
        if (!world.isRemote || world.isOutsideBuildHeight(pos) || !world.isBlockLoaded(pos, false)
                || !QueenBeeBannerTile.isTagAt(tag, pos)) return;
        Block block = world.getBlockState(pos).getBlock();
        if (block != Blocks.STANDING_BANNER && block != Blocks.WALL_BANNER) return;
        TileEntity previous = world.getChunkFromBlockCoords(pos).getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
        if (previous == null || previous.getClass() != TileEntityBanner.class) return;

        TileEntity banner = new QueenBeeBannerTile();
        banner.setWorld(world);
        banner.setPos(pos);
        banner.readFromNBT(tag.copy());
        world.setTileEntity(pos, banner); // This also marks the client render chunk for an update.
        world.markTileEntityForRemoval(previous);
    }
}
