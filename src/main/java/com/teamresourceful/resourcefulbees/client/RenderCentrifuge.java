package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.centrifuge.BlockCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifugeCrank;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.tileentity.TileEntityItemStackRenderer;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.client.registry.ClientRegistry;

public final class RenderCentrifuge<T extends TileEntity> extends TileEntitySpecialRenderer<T> {
    private final boolean crank;
    private final Mesh mesh;

    private RenderCentrifuge(boolean crank) {
        this.crank = crank;
        mesh = new Mesh(crank, false);
    }

    public static void registerTiles() {
        ClientRegistry.bindTileEntitySpecialRenderer(TileCentrifuge.class, new RenderCentrifuge<>(false));
        ClientRegistry.bindTileEntitySpecialRenderer(TileCentrifugeCrank.class, new RenderCentrifuge<>(true));
    }

    static void registerItems() {
        registerItem(Item.getItemFromBlock(CentrifugeContent.CENTRIFUGE), false);
        registerItem(Item.getItemFromBlock(CentrifugeContent.CRANK), true);
    }

    private static void registerItem(Item item, boolean crank) {
        final Mesh mesh = new Mesh(crank, true);
        item.setTileEntityItemStackRenderer(new TileEntityItemStackRenderer() {
            @Override public void renderByItem(ItemStack stack, float partialTicks) { mesh.render(0.5, 0.51, 0.5, 0); }
        });
    }

    @Override
    public void render(T tile, double x, double y, double z, float partialTicks, int destroyStage, float alpha) {
        IBlockState state = tile.getWorld().getBlockState(crank ? tile.getPos().down() : tile.getPos());
        int step = state.getBlock() instanceof BlockCentrifuge ? state.getValue(BlockCentrifuge.ROTATION) : 1;
        mesh.render(x + 0.5, y, z + 0.5, step);
    }

    private static final class Mesh {
        private final LegacyMachineModel worldModel;
        private final CentrifugeItemMesh itemMesh;
        private final ResourceLocation texture;
        private final boolean translucent;

        Mesh(boolean crank, boolean item) {
            String file = crank ? "centrifuge_crank" : "centrifuge";
            LegacyMachineModel model = new LegacyMachineModel(file, crank ? "crank" : "centrifuge", item);
            worldModel = item ? null : model;
            itemMesh = item ? model.bakeItemMesh() : null;
            texture = PortContent.id("textures/" + (item ? "item/" : "block/") + file + ".png");
            translucent = crank;
        }

        void render(double x, double y, double z, int step) {
            GlStateManager.pushMatrix();
            try {
                GlStateManager.translate(x, y, z);
                GlStateManager.scale(-1F, -1F, 1F);
                Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
                GlStateManager.color(1F, 1F, 1F, 1F);
                GlStateManager.disableCull();
                if (translucent) {
                    GlStateManager.enableBlend();
                    GlStateManager.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
                }
                if (itemMesh != null) itemMesh.render();
                else worldModel.render(step);
            } finally {
                if (translucent) GlStateManager.disableBlend();
                GlStateManager.enableCull();
                GlStateManager.popMatrix();
            }
        }
    }
}
