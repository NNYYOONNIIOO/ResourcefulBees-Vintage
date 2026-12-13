package com.teamresourceful.resourcefulbees.network;

import com.teamresourceful.resourcefulbees.beecon.ContainerBeecon;
import com.teamresourceful.resourcefulbees.beecon.TileBeecon;
import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.breeder.ContainerBreeder;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.apiary.ContainerApiary;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.centrifuge.ContainerCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifuge;
import com.teamresourceful.resourcefulbees.generator.ContainerHoneyGenerator;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.honey.ContainerHoneyPot;
import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.solidification.ContainerSolidification;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.network.IGuiHandler;

import javax.annotation.Nullable;

public final class PortGui implements IGuiHandler {
    public static final int CENTRIFUGE = 0;
    public static final int SOLIDIFICATION = 1;
    public static final int HONEY_POT = 2;
    public static final int HONEY_GENERATOR = 3;
    public static final int APIARY = 4;
    public static final int BREEDER = 5;
    public static final int BEECON = 6;
    public static final int COLONY = 7;

    @Override
    @Nullable
    public Object getServerGuiElement(int id, EntityPlayer player, World world, int x, int y, int z) {
        TileEntity tile = world.getTileEntity(new BlockPos(x, y, z));
        if (id == CENTRIFUGE && tile instanceof TileCentrifuge) return new ContainerCentrifuge(player.inventory, (TileCentrifuge) tile);
        if (id == SOLIDIFICATION && tile instanceof TileSolidificationChamber) return new ContainerSolidification(player.inventory, (TileSolidificationChamber) tile);
        if (id == HONEY_POT && tile instanceof TileHoneyPot) return new ContainerHoneyPot(player.inventory, (TileHoneyPot) tile);
        if (id == HONEY_GENERATOR && tile instanceof TileHoneyGenerator) return new ContainerHoneyGenerator(player.inventory, (TileHoneyGenerator) tile);
        if (id == APIARY && tile instanceof TileApiary) return new ContainerApiary(player.inventory, (TileApiary) tile);
        if (id == BREEDER && tile instanceof TileBreeder) return new ContainerBreeder(player.inventory, (TileBreeder) tile);
        if (id == BEECON && tile instanceof TileBeecon) return new ContainerBeecon(player.inventory, (TileBeecon) tile);
        if (id == COLONY && tile instanceof TileColonyController) return new ContainerColonyController(player.inventory, (TileColonyController) tile);
        return null;
    }

    @Override
    @Nullable
    public Object getClientGuiElement(int id, EntityPlayer player, World world, int x, int y, int z) {
        TileEntity tile = world.getTileEntity(new BlockPos(x, y, z));
        if (id == CENTRIFUGE && tile instanceof TileCentrifuge) return ResourcefulBees.proxy.centrifugeScreen(player, (TileCentrifuge) tile);
        if (id == SOLIDIFICATION && tile instanceof TileSolidificationChamber) return ResourcefulBees.proxy.solidificationScreen(player, (TileSolidificationChamber) tile);
        if (id == HONEY_POT && tile instanceof TileHoneyPot) return ResourcefulBees.proxy.honeyPotScreen(player, (TileHoneyPot) tile);
        if (id == HONEY_GENERATOR && tile instanceof TileHoneyGenerator) return ResourcefulBees.proxy.generatorScreen(player, (TileHoneyGenerator) tile);
        if (id == APIARY && tile instanceof TileApiary) return ResourcefulBees.proxy.apiaryScreen(player, (TileApiary) tile);
        if (id == BREEDER && tile instanceof TileBreeder) return ResourcefulBees.proxy.breederScreen(player, (TileBreeder) tile);
        if (id == BEECON && tile instanceof TileBeecon) return ResourcefulBees.proxy.beeconScreen(player, (TileBeecon) tile);
        if (id == COLONY && tile instanceof TileColonyController) return ResourcefulBees.proxy.colonyScreen(player, (TileColonyController) tile);
        return null;
    }
}
