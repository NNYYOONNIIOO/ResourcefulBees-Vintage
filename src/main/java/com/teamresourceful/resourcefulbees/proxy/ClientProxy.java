package com.teamresourceful.resourcefulbees.proxy;

import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
import com.teamresourceful.resourcefulbees.client.ClientBranding;
import com.teamresourceful.resourcefulbees.client.GuiBeepedia;
import com.teamresourceful.resourcefulbees.client.WorkbenchRecipeBookRefresh;
import com.teamresourceful.resourcefulbees.client.locator.BeeLocatorClient;
import net.minecraft.nbt.NBTTagCompound;

import com.teamresourceful.resourcefulbees.beecon.TileBeecon;
import com.teamresourceful.resourcefulbees.beecon.ContainerBeecon;
import com.teamresourceful.resourcefulbees.client.GuiBeecon;
import com.teamresourceful.resourcefulbees.client.GuiCourierType;
import com.teamresourceful.resourcefulbees.client.GuiColonyController;
import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork;
import com.teamresourceful.resourcefulbees.client.RenderBeecon;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import com.teamresourceful.resourcefulbees.breeder.ContainerBreeder;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.client.GuiBreeder;
import com.teamresourceful.resourcefulbees.apiary.ContainerApiary;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.client.GuiApiary;
import com.teamresourceful.resourcefulbees.entity.EntityThrownPollen;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import net.minecraft.client.renderer.entity.RenderSnowball;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import com.teamresourceful.resourcefulbees.centrifuge.ContainerCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifuge;
import com.teamresourceful.resourcefulbees.client.GuiCentrifuge;
import com.teamresourceful.resourcefulbees.client.GuiHoneyGenerator;
import com.teamresourceful.resourcefulbees.client.GuiHoneyPot;
import com.teamresourceful.resourcefulbees.generator.ContainerHoneyGenerator;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.honey.ContainerHoneyPot;
import com.teamresourceful.resourcefulbees.honey.HoneyContactParticles;
import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.client.RenderResourcefulBee;
import com.teamresourceful.resourcefulbees.client.RenderCentrifuge;
import com.teamresourceful.resourcefulbees.client.GuiSolidification;
import com.teamresourceful.resourcefulbees.client.RenderHoneyGenerator;
import com.teamresourceful.resourcefulbees.client.RenderSolidificationFluid;
import com.teamresourceful.resourcefulbees.solidification.ContainerSolidification;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.entity.player.EntityPlayer;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.INetHandler;
import net.minecraft.network.NetworkManager;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModMetadata;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.network.FMLNetworkEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.math.Vec3d;
import java.util.List;
import java.util.Random;
import net.minecraftforge.fml.client.registry.RenderingRegistry;
import xy177.farmersfuturedelight.FarmerFutureDelight;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID, value = Side.CLIENT)
public final class ClientProxy extends CommonProxy {
    private static NetworkManager worldResourceConnection;

    @Override public void registerClientBranding(ModMetadata metadata) {
        ClientBranding.register(metadata);
    }

    public static boolean awaitingWorldResourceView() {
        NetHandlerPlayClient handler = Minecraft.getMinecraft().getConnection();
        NetworkManager channel = handler == null ? null : handler.getNetworkManager();
        return channel != null && channel.isChannelOpen() && channel != worldResourceConnection;
    }

    @Override public void receiveHoneyContact(INetHandler connection, int entityId, boolean landing) {
        Minecraft client = Minecraft.getMinecraft();
        client.addScheduledTask(() -> {
            if (client.world != null && client.getConnection() == connection) {
                HoneyContactParticles.render(client.world.getEntityByID(entityId), landing);
            }
        });
    }

    @Override public void receiveWorldResources(INetHandler connection, byte[] snapshot) {
        Minecraft client = Minecraft.getMinecraft();
        client.addScheduledTask(() -> {
            NetHandlerPlayClient handler = client.getConnection();
            if (handler != null && handler == connection && BeeTraitRuntime.applyClient(snapshot)) {
                worldResourceConnection = handler.getNetworkManager();
                WorkbenchRecipeBookRefresh.afterSnapshotApplied(client.currentScreen);
            }
        });
    }

    @SubscribeEvent
    public static void worldResourceDisconnect(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        Minecraft.getMinecraft().addScheduledTask(() -> {
            if (worldResourceConnection == event.getManager()) {
                BeeTraitRuntime.clearClient();
                worldResourceConnection = null;
            }
        });
    }

    @Override public void openBeepedia(boolean creative) {
        Minecraft.getMinecraft().displayGuiScreen(new GuiBeepedia(creative));
    }

    @Override public void openBeeLocator(int dimension, int slot, List<ResourceLocation> bees) {
        BeeLocatorClient.open(dimension, slot, bees);
    }

    @Override public void receiveLocatorStatus(int slot, boolean active) {
        BeeLocatorClient.status(slot, active);
    }

    @Override public boolean isLocatorSearching(ItemStack stack) {
        return BeeLocatorClient.isSearching(stack);
    }

    @Override public void receiveDiscoveries(NBTTagCompound snapshot) {
        Minecraft client = Minecraft.getMinecraft();
        client.addScheduledTask(() -> {
            if (client.player != null) BeepediaDiscovery.applySnapshot(client.player, snapshot);
        });
    }

    @Override public Object colonyScreen(EntityPlayer player, TileColonyController colony) { return new GuiColonyController(new ContainerColonyController(player.inventory, colony)); }
    @Override public void syncColonyView(int window, ColonyNetwork.View view) {
        Minecraft client = Minecraft.getMinecraft();
        client.addScheduledTask(() -> {
            if (client.player != null && client.player.openContainer instanceof ContainerColonyController && client.player.openContainer.windowId == window) {
                ((ContainerColonyController) client.player.openContainer).receiveView(view);
            }
        });
    }

    @Override public void showRouteChoice(net.minecraft.util.EnumHand hand, java.util.UUID token, int mask) {
        Minecraft client = Minecraft.getMinecraft();
        client.addScheduledTask(() -> { if (client.player != null) client.displayGuiScreen(new GuiCourierType(hand, token, mask)); });
    }

    @Override public Object beeconScreen(EntityPlayer player, TileBeecon tile) { return new GuiBeecon(new ContainerBeecon(player.inventory, tile)); }

    @Override
    public Object centrifugeScreen(EntityPlayer player, TileCentrifuge tile) {
        return new GuiCentrifuge(new ContainerCentrifuge(player.inventory, tile));
    }

    @Override
    public Object solidificationScreen(EntityPlayer player, TileSolidificationChamber tile) {
        return new GuiSolidification(new ContainerSolidification(player.inventory, tile), tile);
    }

    @Override
    public Object honeyPotScreen(EntityPlayer player, TileHoneyPot tile) {
        return new GuiHoneyPot(new ContainerHoneyPot(player.inventory, tile));
    }

    @Override
    public Object generatorScreen(EntityPlayer player, TileHoneyGenerator tile) {
        return new GuiHoneyGenerator(new ContainerHoneyGenerator(player.inventory, tile));
    }

    @Override public Object breederScreen(EntityPlayer player, TileBreeder tile) {
        return new GuiBreeder(new ContainerBreeder(player.inventory, tile));
    }

    @Override public Object apiaryScreen(EntityPlayer player, TileApiary tile) {
        return new GuiApiary(new ContainerApiary(player.inventory, tile));
    }

    @Override
    public void registerEntityRenderers() {
        ClientRegistry.bindTileEntitySpecialRenderer(TileBeecon.class, new RenderBeecon());
        RenderingRegistry.registerEntityRenderingHandler(EntityThrownPollen.class,
                manager -> new RenderSnowball<EntityThrownPollen>(manager, ApiaryContent.POLLEN, Minecraft.getMinecraft().getRenderItem()) {
                    @Override public ItemStack getStackToRender(EntityThrownPollen entity) { return entity.pollen(); }
                });
        ClientRegistry.bindTileEntitySpecialRenderer(TileHoneyGenerator.class, new RenderHoneyGenerator());
        RenderSolidificationFluid.register();
        RenderCentrifuge.registerTiles();
        BeeContent.forEachType((id, discriminator, type) -> RenderingRegistry.registerEntityRenderingHandler(type,
                manager -> new RenderResourcefulBee(manager, BeeContent.definition(id))));
    }

    @Override
    public void teleportParticles(Vec3d from, Vec3d to, float width, float height) {
        Minecraft minecraft = Minecraft.getMinecraft();
        minecraft.addScheduledTask(() -> {
            if (minecraft.world == null) return;
            Random random = minecraft.world.rand;
            for (int i = 0; i < 128; i++) {
                double t = i / 127D;
                double vx = (random.nextFloat() - 0.5F) * 0.2F;
                double vy = (random.nextFloat() - 0.5F) * 0.2F;
                double vz = (random.nextFloat() - 0.5F) * 0.2F;
                minecraft.world.spawnParticle(EnumParticleTypes.PORTAL,
                        from.x + (to.x - from.x) * t + (random.nextDouble() - 0.5D) * width * 2D,
                        from.y + (to.y - from.y) * t + random.nextDouble() * height,
                        from.z + (to.z - from.z) * t + (random.nextDouble() - 0.5D) * width * 2D,
                        vx, vy, vz);
            }
        });
    }

    @Override
    public void smokerParticles(double x, double y, double z) {
        Minecraft minecraft = Minecraft.getMinecraft();
        minecraft.addScheduledTask(() -> {
            if (minecraft.world == null) return;
            for (int i = 0; i < 50; i++) FarmerFutureDelight.proxy.spawnCampfireSmoke(minecraft.world, x, y, z, false);
        });
    }
}
