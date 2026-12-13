package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.concurrent.atomic.AtomicInteger;

/** Draws a render-only entity into an absolute GUI slot. */
public final class GuiEntityPreview {
    static final float YAW = -135F;
    private static final int SIZE = 16;
    private static final ResourceLocation FLOWER_MOSS = new ResourceLocation("resourcefulbees", "flower_moss");
    private static final AtomicInteger NEXT_ID = new AtomicInteger(-1);
    private static final IntBuffer SCISSOR_BOX = BufferUtils.createIntBuffer(16);
    private static final FloatBuffer LIGHT_POSITION = BufferUtils.createFloatBuffer(4);

    private GuiEntityPreview() {}

    public static void prepare(EntityLivingBase entity) {
        entity.setEntityId(NEXT_ID.getAndDecrement());
        if (entity instanceof EntityLiving) ((EntityLiving) entity).setNoAI(true);
        // Use the selected GUI camera, not the entity's saved pose or a mouse-driven inventory pose.
        entity.prevRenderYawOffset = entity.renderYawOffset = 0F;
        entity.prevRotationYawHead = entity.rotationYawHead = 0F;
        entity.prevRotationYaw = entity.rotationYaw = 0F;
        entity.prevRotationPitch = entity.rotationPitch = 0F;
    }

    public static void draw(Minecraft mc, int x, int y, EntityLivingBase entity) {
        draw(mc, x, y, SIZE, entity, YAW, .75F, true);
    }

    static void drawApiaryBee(Minecraft mc, int x, int y, EntityLivingBase entity) {
        // ApiaryScreen in 26.3 uses a head-on camera and 85% of the collision-box scale.
        draw(mc, x, y, SIZE, entity, 180F, .85F, false);
    }

    static void drawBeepediaBee(Minecraft mc, int x, int y, int size, EntityLivingBase entity) {
        draw(mc, x, y, size, entity, YAW, .65F, false);
    }

    static void drawBreedingBee(Minecraft mc, int x, int y, int size, EntityLivingBase entity) {
        draw(mc, x, y, size, entity, YAW, .45F, false);
    }

    public static void drawLocatorChoice(Minecraft mc, int x, int y, int listTop, int listBottom, EntityLivingBase entity) {
        drawRect(mc, x, y, 30, 30, listTop, listBottom, entity, YAW, .5F, false);
    }

    public static void drawLocatorHud(Minecraft mc, EntityLivingBase entity) {
        drawRect(mc, 5, 5, 35, 40, 5, 45, entity, YAW, .75F, false);
    }

    private static void draw(Minecraft mc, int x, int y, int size, EntityLivingBase entity, float yaw, float slotFill,
                             boolean fitIngredientMesh) {
        drawRect(mc, x, y, size, size, y, y + size, entity, yaw, slotFill, fitIngredientMesh);
    }

    private static void drawRect(Minecraft mc, int x, int y, int width, int height, int listTop, int listBottom,
                                 EntityLivingBase entity, float yaw, float slotFill, boolean fitIngredientMesh) {
        // GuiSlot does not scissor partial rows. Clip the visible area, not the camera.
        int visibleTop = Math.max(y, listTop), visibleBottom = Math.min(y + height, listBottom);
        if (mc.player == null || visibleTop >= visibleBottom) return;
        int size = Math.min(width, height);
        float entitySize = Math.max(entity.width, entity.height);
        if (!Float.isFinite(entitySize) || entitySize <= 0F) return;
        RenderManager manager = mc.getRenderManager();
        Render<?> renderer = manager.getEntityRenderObject(entity);
        float scale = size * slotFill / entitySize;
        float centerX = 0F, centerY = -entity.height * .5F;
        RenderResourcefulBee bees = renderer instanceof RenderResourcefulBee && entity instanceof EntityResourcefulBee
                ? (RenderResourcefulBee) renderer : null;
        EntityResourcefulBee bee = bees == null ? null : (EntityResourcefulBee) entity;
        // 26.3 centers the flower-moss view on half the collision height, not the whole
        // (mostly transparent) decoration mesh. Let the 16x16 viewport clip the top exactly
        // as in JEI upstream; fitting the full bind mesh makes the body and wings too small.
        if (fitIngredientMesh && bees != null && !FLOWER_MOSS.equals(bee.definition().model())) {
            BeePreviewFrame frame = bees.previewFrame();
            float meshScale = bees.modelScale(bee);
            if (frame.valid() && meshScale > 0F) {
                scale = Math.min(scale, (size - 2F) / (frame.span() * meshScale));
                centerX = frame.centerX() * meshScale;
                centerY = frame.centerY() * meshScale;
            }
        }
        entity.ticksExisted = mc.player.ticksExisted;
        boolean shadows = manager.isRenderShadow();
        float viewY = manager.playerViewY;
        boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean depthWrites = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        int depthFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        boolean alpha = GL11.glIsEnabled(GL11.GL_ALPHA_TEST);
        int alphaFunc = GL11.glGetInteger(GL11.GL_ALPHA_TEST_FUNC);
        float alphaRef = GL11.glGetFloat(GL11.GL_ALPHA_TEST_REF);
        boolean lighting = GL11.glIsEnabled(GL11.GL_LIGHTING);
        boolean light0 = GL11.glIsEnabled(GL11.GL_LIGHT0), light1 = GL11.glIsEnabled(GL11.GL_LIGHT1);
        int colorMaterialFace = GL11.glGetInteger(GL11.GL_COLOR_MATERIAL_FACE);
        int colorMaterialMode = GL11.glGetInteger(GL11.GL_COLOR_MATERIAL_PARAMETER);
        int shade = GL11.glGetInteger(GL11.GL_SHADE_MODEL);
        boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean colorMaterial = GL11.glIsEnabled(GL11.GL_COLOR_MATERIAL);
        boolean rescaleNormal = GL11.glIsEnabled(GL12.GL_RESCALE_NORMAL);
        int activeTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        boolean texturing = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        boolean lightmap = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        GlStateManager.disableTexture2D();
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GL11.glPushAttrib(GL11.GL_SCISSOR_BIT | GL11.GL_LIGHTING_BIT);
        GlStateManager.pushMatrix();
        try {
            clip(mc, x, visibleTop, width, visibleBottom - visibleTop);
            GlStateManager.enableTexture2D();
            GlStateManager.enableAlpha();
            GlStateManager.alphaFunc(GL11.GL_GREATER, .1F);
            GlStateManager.enableDepth();
            GlStateManager.depthFunc(GL11.GL_LEQUAL);
            GlStateManager.depthMask(true);
            GlStateManager.enableColorMaterial();
            GlStateManager.color(1F, 1F, 1F, 1F);
            GlStateManager.translate(x + width * .5F - centerX * scale, y + height * .5F - centerY * scale, 50F);
            // The modern entity picture-in-picture pass has two screen-space lights. Vanilla's
            // item preview lights point down in this UI projection, darkening the backs/wings.
            RenderHelper.enableStandardItemLighting();
            light(GL11.GL_LIGHT0, .2F, -1F, 1F);
            light(GL11.GL_LIGHT1, -.2F, -1F, 0F);
            GL11.glLightModeli(GL11.GL_LIGHT_MODEL_TWO_SIDE, GL11.GL_TRUE);
            GlStateManager.scale(scale, scale, -scale);
            GlStateManager.rotate(180F, 0F, 0F, 1F);
            GlStateManager.rotate(yaw, 0F, 1F, 0F);
            manager.setPlayerViewY(180F);
            manager.setRenderShadow(false);
            float partialTicks = mc.getRenderPartialTicks();
            if (bees == null) manager.renderEntity(entity, 0, 0, 0, 0F, partialTicks, true);
            else bees.renderPreview(bee, partialTicks);
        } finally {
            manager.setRenderShadow(shadows);
            manager.setPlayerViewY(viewY);
            GlStateManager.popMatrix();
            // Restore the enables/lighting modes seen by Minecraft's state cache as well as
            // the GL light vectors, materials and the enclosing JEI clip rectangle.
            if (lighting) GlStateManager.enableLighting(); else GlStateManager.disableLighting();
            if (light0) GlStateManager.enableLight(0); else GlStateManager.disableLight(0);
            if (light1) GlStateManager.enableLight(1); else GlStateManager.disableLight(1);
            GlStateManager.colorMaterial(colorMaterialFace, colorMaterialMode);
            GlStateManager.shadeModel(shade);
            if (colorMaterial) GlStateManager.enableColorMaterial(); else GlStateManager.disableColorMaterial();
            GL11.glPopAttrib();
            GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            if (lightmap) GlStateManager.enableTexture2D(); else GlStateManager.disableTexture2D();
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            if (texturing) GlStateManager.enableTexture2D(); else GlStateManager.disableTexture2D();
            GlStateManager.color(1F, 1F, 1F, 1F);
            GlStateManager.setActiveTexture(activeTexture);
            GlStateManager.alphaFunc(alphaFunc, alphaRef);
            if (alpha) GlStateManager.enableAlpha(); else GlStateManager.disableAlpha();
            if (rescaleNormal) GlStateManager.enableRescaleNormal(); else GlStateManager.disableRescaleNormal();
            if (cull) GlStateManager.enableCull(); else GlStateManager.disableCull();
            if (depth) GlStateManager.enableDepth(); else GlStateManager.disableDepth();
            GlStateManager.depthMask(depthWrites);
            GlStateManager.depthFunc(depthFunc);
        }
    }

    private static void light(int light, float x, float y, float z) {
        float length = (float) Math.sqrt(x * x + y * y + z * z);
        LIGHT_POSITION.clear();
        LIGHT_POSITION.put(x / length).put(y / length).put(z / length).put(0F).flip();
        GL11.glLight(light, GL11.GL_POSITION, LIGHT_POSITION);
    }

    static void clip(Minecraft mc, int x, int y, int width, int height) {
        int factor = new ScaledResolution(mc).getScaleFactor();
        int left = Math.max(0, x * factor), right = Math.min(mc.displayWidth, (x + width) * factor);
        int bottom = Math.max(0, mc.displayHeight - (y + height) * factor), top = Math.min(mc.displayHeight, mc.displayHeight - y * factor);
        if (GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)) {
            GL11.glGetInteger(GL11.GL_SCISSOR_BOX, SCISSOR_BOX);
            left = Math.max(left, SCISSOR_BOX.get(0));
            bottom = Math.max(bottom, SCISSOR_BOX.get(1));
            right = Math.min(right, SCISSOR_BOX.get(0) + SCISSOR_BOX.get(2));
            top = Math.min(top, SCISSOR_BOX.get(1) + SCISSOR_BOX.get(3));
        }
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor(left, bottom, Math.max(0, right - left), Math.max(0, top - bottom));
    }
}
