package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.ResourceLocation;

/** The controller uses Olympus 1.9.5 sprites, not a Resourceful Bees panel texture. */
enum ColonyControllerSprite {
    BUTTON("buttons/normal", 4), HOVERED("buttons/hovered", 4),
    MENU("lists/background", 3), ENTRY("lists/entry/normal", 3), ENTRY_HOVERED("lists/entry/hovered", 3),
    TRACK("lists/scroll/bar", 4), THUMB("lists/scroll/thumb", 4),
    CHEVRON_UP("icons/chevron_up", 0), CHEVRON_DOWN("icons/chevron_down", 0);

    private final ResourceLocation texture;
    private final int border;

    ColonyControllerSprite(String path, int border) {
        this.texture = new ResourceLocation(ResourcefulBees.MOD_ID, "textures/gui/colony_controller/olympus/" + path + ".png");
        this.border = border;
    }

    void draw(int x, int y, int width, int height) {
        if (width <= 0 || height <= 0) return;
        Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
        float tint = border == 0 ? 1F / 3F : 1F; // Olympus tints the chevron DARK_GRAY.
        GlStateManager.color(tint, tint, tint, 1F);
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        buffer.begin(7, DefaultVertexFormats.POSITION_TEX);
        if (border == 0) {
            quad(buffer, x, y, width, height, 0, 0, 1, 1);
        } else {
            // All nine-slice entries declare 256x256 logical UVs in the upstream .mcmeta,
            // including the 256x266 menu PNG. Keep corner sizes and tile the interior.
            int bx = Math.min(border, width / 2), by = Math.min(border, height / 2);
            int[] widths = {bx, width - 2 * bx, bx}, heights = {by, height - 2 * by, by};
            int[] us = {0, bx, 256 - bx}, vs = {0, by, 256 - by};
            int top = y;
            for (int row = 0; row < 3; ++row) {
                int left = x;
                for (int col = 0; col < 3; ++col) {
                    int tileWidth = col == 1 ? 256 - 2 * bx : widths[col];
                    int tileHeight = row == 1 ? 256 - 2 * by : heights[row];
                    for (int dy = 0; dy < heights[row]; dy += tileHeight) {
                        int h = Math.min(tileHeight, heights[row] - dy);
                        for (int dx = 0; dx < widths[col]; dx += tileWidth) {
                            int w = Math.min(tileWidth, widths[col] - dx);
                            quad(buffer, left + dx, top + dy, w, h,
                                    us[col] / 256F, vs[row] / 256F, (us[col] + w) / 256F, (vs[row] + h) / 256F);
                        }
                    }
                    left += widths[col];
                }
                top += heights[row];
            }
        }
        tessellator.draw();
        GlStateManager.color(1, 1, 1, 1);
    }

    private static void quad(BufferBuilder buffer, int x, int y, int width, int height, float u, float v, float right, float bottom) {
        buffer.pos(x, y + height, 0).tex(u, bottom).endVertex();
        buffer.pos(x + width, y + height, 0).tex(right, bottom).endVertex();
        buffer.pos(x + width, y, 0).tex(right, v).endVertex();
        buffer.pos(x, y, 0).tex(u, v).endVertex();
    }
}
