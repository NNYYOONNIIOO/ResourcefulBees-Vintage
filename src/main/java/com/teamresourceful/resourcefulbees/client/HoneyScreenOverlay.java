package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.data.HoneyDefinition;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraftforge.client.resource.IResourceType;
import net.minecraftforge.client.resource.ISelectiveResourceReloadListener;
import net.minecraftforge.client.resource.VanillaResourceType;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

import javax.annotation.Nullable;
import java.io.IOException;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

public final class HoneyScreenOverlay {
    private static final OverlayTextures TEXTURES = new OverlayTextures();
    private static final float ALPHA = 25F / 255F; // 26.3 ARGB floors 0.1F * 255.

    private HoneyScreenOverlay() {}

    public static boolean renderOrUseWater(EntityPlayerSP player, Material water) {
        Minecraft client = Minecraft.getMinecraft();
        return resolve(player, water, client.getRenderViewEntity() == player, (block, pos) -> {
            for (HoneyContent.Variant variant : HoneyContent.variants()) {
                if (variant.liquid() == block) {
                    HoneyDefinition.Liquid custom = variant.definition == null ? null : variant.definition.liquid;
                    ResourceLocation id = TEXTURES.resolve(client.getResourceManager(), custom);
                    float light = MathHelper.floor(player.world.getLightBrightness(pos) * 255F) / 255F;
                    draw(client.getTextureManager(), id, light, -player.rotationYaw / 64F, player.rotationPitch / 64F);
                    return;
                }
            }
        });
    }

    static boolean resolve(EntityPlayer player, Material water, boolean localView, BiConsumer<BlockHoneyLiquid, BlockPos> draw) {
        // Like EntityFluidInteraction in 26.3, use the actual tick eye, not the feet,
        // the body box, the render-interpolated camera or the legacy drowning flag.
        double y = player.posY + player.getEyeHeight();
        BlockPos pos = new BlockPos(player.posX, y, player.posZ);
        IBlockState state = player.world.getBlockState(pos);
        // The donor includes an eye exactly on the closed top of a full cell.
        // At an integer seam scan the lower cell first, but leave vanilla water's priority alone.
        if (localView && y == pos.getY() && state.getMaterial() != water) {
            BlockPos below = pos.down();
            IBlockState lower = player.world.getBlockState(below);
            if (lower.getBlock() instanceof BlockHoneyLiquid) {
                BlockHoneyLiquid honey = (BlockHoneyLiquid) lower.getBlock();
                if (honey.cameraSurfaceHeight(lower, player.world, below) == 1F) {
                    draw.accept(honey, pos);
                    return false;
                }
            }
        }
        if (!(state.getBlock() instanceof BlockHoneyLiquid)) return player.isInsideOfMaterial(water);
        BlockHoneyLiquid honey = (BlockHoneyLiquid) state.getBlock();
        if (localView && y <= pos.getY() + (double) honey.cameraSurfaceHeight(state, player.world, pos)) draw.accept(honey, pos);
        return false; // Never substitute vanilla's underwater texture for honey, even when it can drown.
    }

    static final class OverlayTextures implements ISelectiveResourceReloadListener {
        private static final ResourceLocation ORDINARY_RAW = new ResourceLocation("resourcefulbees", "block/honey/honey_underwater");
        private static final ResourceLocation ORDINARY_PNG = new ResourceLocation("resourcefulbees", "textures/block/honey/honey_underwater.png");
        private IResourceManager resources;
        @Nullable private ResourceLocation ordinary;

        ResourceLocation resolve(IResourceManager manager, @Nullable HoneyDefinition.Liquid custom) {
            if (custom != null) return custom.screenOverlay;
            if (manager != resources) {
                resources = manager;
                ordinary = null;
                if (manager instanceof IReloadableResourceManager) {
                    ((IReloadableResourceManager) manager).registerReloadListener(this);
                }
            }
            if (ordinary == null) ordinary = resolveOrdinary(manager);
            return ordinary;
        }

        @Override public void onResourceManagerReload(IResourceManager manager, Predicate<IResourceType> includes) {
            if (manager == resources && includes.test(VanillaResourceType.TEXTURES)) ordinary = null;
        }

        private static ResourceLocation resolveOrdinary(IResourceManager manager) {
            // 26.3 submits the bare ID. Honor a pack that supplies it; the original bundled PNG lives elsewhere.
            try (IResource ignored = manager.getResource(ORDINARY_RAW)) {
                return ORDINARY_RAW;
            } catch (IOException missing) {
                return ORDINARY_PNG;
            }
        }
    }

    private static void draw(TextureManager textures, ResourceLocation id, float light, float u, float v) {
        int unit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        try {
            int bound = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            try {
                // First-time loads can bind the texture too. Preload so bindTexture sees the
                // manager's missing-texture object if an explicit custom override fails to load.
                if (textures.getTexture(id) == null) textures.loadTexture(id, new SimpleTexture(id));
                textures.bindTexture(id);
                drawQuad(light, u, v);
            } finally {
                // The upload/bind ran through the vanilla cache; restore through it as well.
                GlStateManager.bindTexture(bound);
            }
        } finally {
            GlStateManager.setActiveTexture(unit);
        }
    }

    private static void drawQuad(float light, float u, float v) {
        GL11.glPushAttrib(GL11.GL_CURRENT_BIT | GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        try {
            // Only uncached GL calls in this scope. No BufferBuilder/client-array state is touched.
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_COLOR_MATERIAL);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glEnable(GL11.GL_BLEND);
            GL14.glBlendEquation(GL14.GL_FUNC_ADD);
            OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glColor4f(light, light, light, ALPHA);
            GL11.glBegin(GL11.GL_QUADS);
            try {
                vertex(-1, -1, 4F + u, 4F + v);
                vertex(1, -1, u, 4F + v);
                vertex(1, 1, u, v);
                vertex(-1, 1, 4F + u, v);
            } finally {
                GL11.glEnd();
            }
        } finally {
            GL11.glPopAttrib();
        }
    }

    private static void vertex(float x, float y, float u, float v) {
        GL11.glTexCoord2f(u, v);
        GL11.glVertex3f(x, y, -.5F);
    }
}
