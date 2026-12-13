package com.teamresourceful.resourcefulbees.smoke;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.beepedia.BeeDiscovery;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandSenderWrapper;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.fml.common.FMLLog;

import java.util.UUID;

/** Exercise the real command manager, owner's network connection and Forge player persistence hooks. */
final class BeepediaCommandChecks {
    private static final ResourceLocation COAL = PortContent.id("coal_bee");
    private volatile int phase;
    private volatile int seen;
    private int ticks;
    private long firstSeen;

    void verify(WorldServer world, EntityPlayerMP player) {
        if (phase == 4) return;
        CoalSmokeMod.require(++ticks < 240, "Beepedia did not sync for phase " + phase);
        MinecraftServer server = world.getMinecraftServer();
        String prefix = "resourcefulbees beepedia " + player.getName() + ' ';
        if (phase == 0) {
            CoalSmokeMod.require(BeepediaDiscovery.get(player).entries().isEmpty(), "fresh player already knows bees");
            String command = prefix + "add " + COAL;
            CoalSmokeMod.require(server.getCommandManager().executeCommand(CommandSenderWrapper.create(player).withPermissionLevel(0), command) == 0,
                    "non-operator changed Beepedia discoveries");
            CoalSmokeMod.require(server.getCommandManager().executeCommand(server, command) == 1, "Beepedia command did not discover coal bee");
            firstSeen = BeepediaDiscovery.get(player).when(COAL).getAsLong();
            CoalSmokeMod.require(firstSeen > 0 && server.getCommandManager().executeCommand(server, command) == 0,
                    "duplicate Beepedia command did not fail");
            phase = 1;
        } else if (phase == 1 && seen == 1) {
            NBTTagCompound serialized = player.writeToNBT(new NBTTagCompound());
            NBTTagCompound storage = serialized.getCompoundTag("ForgeData").getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
            CoalSmokeMod.require(BeeDiscovery.read(storage.getCompoundTag("resourcefulbees:bee_discovery")).when(COAL).orElse(-1) == firstSeen,
                    "first discovery did not reach normal player saving");
            FakePlayer respawned = new FakePlayer(world, new GameProfile(UUID.randomUUID(), "BeeDiscoveryClone"));
            MinecraftForge.EVENT_BUS.post(new PlayerEvent.Clone(respawned, player, true));
            CoalSmokeMod.require(BeepediaDiscovery.get(respawned).when(COAL).orElse(-1) == firstSeen && BeepediaDiscovery.get(player).entries().size() == 1,
                    "respawn copy lost or changed the original discovery");
            CoalSmokeMod.require(server.getCommandManager().executeCommand(server, prefix + "add *") == 1
                    && BeepediaDiscovery.get(player).entries().size() == BeeContent.definitions().size(), "add * did not use the registered catalog");
            phase = 2;
        } else if (phase == 2 && seen == 2) {
            CoalSmokeMod.require(server.getCommandManager().executeCommand(server, prefix + "remove " + COAL) == 1
                    && !BeepediaDiscovery.get(player).when(COAL).isPresent(), "could not remove the selected discovery");
            CoalSmokeMod.require(server.getCommandManager().executeCommand(server, prefix + "remove *") == 1
                    && BeepediaDiscovery.get(player).entries().isEmpty(), "could not clear the player discoveries");
            phase = 3;
        } else if (phase == 3 && seen == 3) {
            phase = 4;
            FMLLog.log.info("[coal smoke] Verified Beepedia discovery commands, operator guard, owner sync, save and respawn copy");
        }
    }

    void observe(Minecraft client) {
        int target = phase;
        if (client.player == null || target <= seen || target == 4) return;
        BeeDiscovery received = BeepediaDiscovery.get(client.player);
        if (target == 1 && received.when(COAL).orElse(-1) == firstSeen && received.entries().size() == 1) seen = 1;
        if (target == 2 && received.entries().size() == BeeContent.definitions().size() && received.when(COAL).orElse(-1) == firstSeen) seen = 2;
        if (target == 3 && received.entries().isEmpty()) seen = 3;
    }

    boolean isComplete() { return phase == 4; }
}
