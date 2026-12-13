package com.teamresourceful.resourcefulbees.shelf;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** Render the three stacks in the shelf's recess, without item entities or a GUI. */
@SideOnly(Side.CLIENT)
final class RenderWaxedShelf extends TileEntitySpecialRenderer<TileWaxedShelf> {
    @Override public void render(TileWaxedShelf shelf, double x, double y, double z, float partialTicks,
                                 int destroyStage, float alpha) {
        IBlockState state = shelf.getWorld().getBlockState(shelf.getPos());
        if (!(state.getBlock() instanceof BlockWaxedShelf) || destroyStage >= 0) return;
        GlStateManager.pushMatrix();
        try {
            GlStateManager.translate(x + 0.5, y + (shelf.alignToBottom() ? 0.375 : 0.5), z + 0.5);
            GlStateManager.rotate(-state.getValue(BlockWaxedShelf.FACING).getHorizontalAngle(), 0, 1, 0);
            for (int slot = 0; slot < TileWaxedShelf.SLOTS; slot++) {
                ItemStack stack = shelf.stackAt(slot);
                if (stack.isEmpty()) continue;
                GlStateManager.pushMatrix();
                try {
                    // 26.3 has a dedicated ON_SHELF transform; 1.12 uses FIXED instead.
                    GlStateManager.translate((slot - 1) * 0.3125, 0, -0.25);
                    GlStateManager.scale(0.25F, 0.25F, 0.25F);
                    Minecraft.getMinecraft().getRenderItem().renderItem(stack, ItemCameraTransforms.TransformType.FIXED);
                } finally {
                    GlStateManager.popMatrix();
                }
            }
        } finally {
            GlStateManager.popMatrix();
        }
    }
}
