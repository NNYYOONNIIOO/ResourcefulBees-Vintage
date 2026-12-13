package com.teamresourceful.resourcefulbees.locator;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.worldgen.LocatorHabitats;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.SPacketSetSlot;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Server-thread only, one sample per job at the end of its world's tick. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeeLocatorSearch {
    private static final int RANGE = 100;
    private static final int COOLDOWN = 3000;
    private static final Map<UUID, Map<Integer, Job>> ACTIVE = new LinkedHashMap<>();

    private BeeLocatorSearch() {}

    static boolean connected(EntityPlayerMP player) {
        return player.connection != null && player.connection.player == player && player.connection.netManager.isChannelOpen();
    }

    static boolean start(EntityPlayerMP player, int slot, ResourceLocation bee) {
        return start(player, slot, bee, RANGE);
    }

    // The fixture uses this entry point for a bounded exhaustion case; normal requests always use RANGE.
    static boolean start(EntityPlayerMP player, int slot, ResourceLocation bee, int range) {
        ItemStack stack = BeeLocatorItem.inSlot(player, slot);
        if (player.world.isRemote || !connected(player) || stack.isEmpty() || !BeeContent.isDefined(bee)
                || (!player.capabilities.isCreativeMode && player.getCooldownTracker().hasCooldown(stack.getItem()))) return false;
        Map<Integer, Job> slots = ACTIVE.computeIfAbsent(player.getUniqueID(), id -> new LinkedHashMap<>());
        if (slots.containsKey(slot)) return false;
        slots.put(slot, new Job(player, slot, bee, range));
        BeeLocatorNetwork.status(player, slot, true);
        return true;
    }

    @SubscribeEvent public static void worldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.world instanceof WorldServer)) return;
        for (Iterator<Map<Integer, Job>> players = ACTIVE.values().iterator(); players.hasNext();) {
            Map<Integer, Job> slots = players.next();
            for (Iterator<Job> jobs = slots.values().iterator(); jobs.hasNext();) {
                Job job = jobs.next();
                if (job.world == event.world && !job.work()) jobs.remove();
            }
            if (slots.isEmpty()) players.remove();
        }
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!event.player.world.isRemote) ACTIVE.remove(event.player.getUniqueID());
    }

    @SubscribeEvent public static void unload(WorldEvent.Unload event) {
        if (event.getWorld().isRemote) return;
        for (Iterator<Map<Integer, Job>> players = ACTIVE.values().iterator(); players.hasNext();) {
            Map<Integer, Job> slots = players.next();
            slots.values().removeIf(job -> {
                if (job.world != event.getWorld()) return false;
                job.finish();
                return true;
            });
            if (slots.isEmpty()) players.remove();
        }
    }

    private static final class Job {
        final EntityPlayerMP player;
        final WorldServer world;
        final int slot;
        final ResourceLocation bee;
        final LocatorScan scan;
        final Set<ResourceLocation> visited = new HashSet<>();

        Job(EntityPlayerMP player, int slot, ResourceLocation bee, int range) {
            this.player = player;
            this.world = player.getServerWorld();
            this.slot = slot;
            this.bee = bee;
            this.scan = new LocatorScan(player.getPosition(), range);
        }

        boolean work() {
            if (!connected(player) || player.world != world) return finish();
            ItemStack stack = BeeLocatorItem.inSlot(player, slot);
            if (stack.isEmpty()) return finish();
            // Legacy EntityPlayerMP#getPosition rounds Y with +0.5; getBlockY in 26.3 floors.
            BlockPos sample = scan.next(MathHelper.floor(player.posY));
            LocatorBinding binding = null;
            if (sample != null) {
                Biome biome = LocatorHabitats.sample(world, sample);
                ResourceLocation id = biome.getRegistryName();
                if (id == null || !visited.add(id) || !LocatorHabitats.spawns(biome, bee)) return true;
                binding = new LocatorBinding(sample, id, bee, world);
            }
            // Null sample means exhaustion, which clears an old result rather than keeping it.
            LocatorBinding.write(stack, binding);
            player.inventory.markDirty();
            // -2 addresses the player's raw inventory even if a different container is open.
            player.connection.sendPacket(new SPacketSetSlot(-2, slot, stack));
            if (!player.capabilities.isCreativeMode) player.getCooldownTracker().setCooldown(stack.getItem(), COOLDOWN);
            return finish();
        }

        boolean finish() {
            if (connected(player)) BeeLocatorNetwork.status(player, slot, false);
            return false;
        }
    }
}
