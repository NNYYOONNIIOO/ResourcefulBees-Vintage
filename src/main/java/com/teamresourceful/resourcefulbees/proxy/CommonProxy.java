package com.teamresourceful.resourcefulbees.proxy;

import com.teamresourceful.resourcefulbees.beecon.TileBeecon;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifuge;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.INetHandler;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.EnumHand;
import net.minecraftforge.fml.common.ModMetadata;

import java.util.List;
import java.util.UUID;

public class CommonProxy {
    public void receiveDiscoveries(NBTTagCompound snapshot) {}
    public void receiveWorldResources(INetHandler connection, byte[] snapshot) {}
    public void receiveHoneyContact(INetHandler connection, int entityId, boolean landing) {}
    public void openBeepedia(boolean creative) {}
    public void openBeeLocator(int dimension, int slot, List<ResourceLocation> bees) {}
    public void receiveLocatorStatus(int slot, boolean active) {}
    public boolean isLocatorSearching(ItemStack stack) { return false; }
    public void showRouteChoice(EnumHand hand, UUID token, int mask) {}
    public Object colonyScreen(EntityPlayer player, TileColonyController colony) { return null; }
    public void syncColonyView(int window, ColonyNetwork.View view) {}

    public Object beeconScreen(EntityPlayer player, TileBeecon tile) { return null; }

    public Object breederScreen(EntityPlayer player, TileBreeder tile) { return null; }

    public Object apiaryScreen(EntityPlayer player, TileApiary tile) { return null; }

    public Object centrifugeScreen(EntityPlayer player, TileCentrifuge tile) { return null; }
    public Object solidificationScreen(EntityPlayer player, TileSolidificationChamber tile) { return null; }
    public Object honeyPotScreen(EntityPlayer player, TileHoneyPot tile) { return null; }
    public Object generatorScreen(EntityPlayer player, TileHoneyGenerator tile) { return null; }
    public void registerClientBranding(ModMetadata metadata) {}
    public void registerEntityRenderers() {}
    public void smokerParticles(double x, double y, double z) {}
    public void teleportParticles(Vec3d from, Vec3d to, float width, float height) {}
}
