package com.teamresourceful.resourcefulbees.beepedia;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent.PlayerChangedDimensionEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent.PlayerLoggedInEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent.PlayerRespawnEvent;

import java.time.Instant;
import java.util.Collections;

/** ForgeData persistence and owner-only updates replace the upstream synchronized player attachment. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeepediaDiscovery {
    private static final String KEY = ResourcefulBees.MOD_ID + ":bee_discovery";

    private BeepediaDiscovery() {}

    public static BeeDiscovery get(EntityPlayer player) {
        return BeeDiscovery.read(tag(player));
    }

    private static NBTTagCompound tag(EntityPlayer player) {
        return player.getEntityData().getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG).getCompoundTag(KEY);
    }

    public static boolean discover(EntityPlayerMP player, ResourceLocation id) {
        return add(player, Collections.singleton(id));
    }

    static boolean add(EntityPlayerMP player, Iterable<ResourceLocation> species) {
        BeeDiscovery data = get(player);
        long now = Instant.now().getEpochSecond();
        boolean changed = false;
        for (ResourceLocation id : species) changed |= data.discover(id, now);
        if (changed) commit(player, data);
        return changed;
    }

    static boolean remove(EntityPlayerMP player, ResourceLocation id) {
        BeeDiscovery data = get(player);
        if (!data.forget(id)) return false;
        commit(player, data);
        return true;
    }

    static boolean clear(EntityPlayerMP player) {
        BeeDiscovery data = get(player);
        if (!data.clear()) return false;
        commit(player, data);
        return true;
    }

    private static void commit(EntityPlayerMP player, BeeDiscovery data) {
        NBTTagCompound replacement = data.write();
        set(player, replacement);
        PortNetwork.syncDiscoveries(player, replacement);
    }

    private static void set(EntityPlayer player, NBTTagCompound book) {
        NBTTagCompound forgeData = player.getEntityData();
        NBTTagCompound persisted = forgeData.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
        if (book.hasNoTags()) persisted.removeTag(KEY);
        else persisted.setTag(KEY, book.copy());
        if (!persisted.hasNoTags()) forgeData.setTag(EntityPlayer.PERSISTED_NBT_TAG, persisted);
    }

    /** Only invoked by the client proxy, on the Minecraft client thread. */
    public static void applySnapshot(EntityPlayer player, NBTTagCompound book) {
        if (player.world.isRemote) set(player, book);
    }

    @SubscribeEvent public static void clone(PlayerEvent.Clone event) {
        if (!event.getEntityPlayer().world.isRemote) set(event.getEntityPlayer(), tag(event.getOriginal()));
    }

    @SubscribeEvent public static void login(PlayerLoggedInEvent event) {
        sync(event.player);
    }

    @SubscribeEvent public static void respawn(PlayerRespawnEvent event) {
        sync(event.player);
    }

    @SubscribeEvent public static void changeDimension(PlayerChangedDimensionEvent event) {
        sync(event.player);
    }

    private static void sync(EntityPlayer player) {
        if (player instanceof EntityPlayerMP) PortNetwork.syncDiscoveries((EntityPlayerMP) player, tag(player));
    }
}
