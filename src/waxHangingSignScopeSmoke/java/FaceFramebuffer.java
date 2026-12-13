package local.rb112.waxsignscope;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.tileentity.TileEntitySign;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLContext;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/** One depth slice of the unchanged TESR in the live client's fixed-function context. */
final class FaceFramebuffer {
    private static final int SIZE = 256;

    static byte[] read(TileEntityRendererDispatcher dispatcher, TileEntitySign sign, boolean back, float partial) {
        WaxSignScopeProbe.require(OpenGlHelper.isFramebufferEnabled() && GLContext.getCapabilities().OpenGL30
                && GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) == 0, "Needs stock compatibility-profile GL with color FBOs");
        checkGl("before isolated readback");
        State state = new State();
        int fbo = GL30.glGenFramebuffers(), tex = GL11.glGenTextures();
        try {
            GlStateManager.bindTexture(tex);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, tex, 0);
            GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
            GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            WaxSignScopeProbe.require(GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE,
                    "Could not create an isolated RGBA8 color attachment");
            GlStateManager.viewport(0, 0, SIZE, SIZE);
            GlStateManager.colorMask(true, true, true, true);
            GlStateManager.disableDepth();
            GlStateManager.disableLighting();
            GlStateManager.disableFog();
            GlStateManager.disableCull();
            GlStateManager.disableBlend();
            GlStateManager.enableAlpha();
            GlStateManager.alphaFunc(GL11.GL_GREATER, .5F);
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glDisable(GL11.GL_DITHER);
            GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
            GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
            GlStateManager.clearColor(17 / 255F, 34 / 255F, 51 / 255F, 1F);
            GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT);
            GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            GlStateManager.disableTexture2D();
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.enableTexture2D();
            GlStateManager.bindTexture(0);

            // NORTH has front z=.5-.073 and back z=.5+.073. The actual renderer draws both.
            // Look into the near plane from the matching side; the other lettering is beyond far=1.
            // 256px/.64 world units gives 5.625px per font unit: exact body/outline samples,
            // independent of the real first-person FFD camera's zoom and unchanged actor distance.
            pushIdentity(GL11.GL_TEXTURE);
            pushIdentity(GL11.GL_PROJECTION);
            GlStateManager.ortho(-.32D, .32D, .24D, .88D, .75D, 1D);
            pushIdentity(GL11.GL_MODELVIEW);
            try {
                GlStateManager.translate(0D, 0D, -1D);
                if (!back) GlStateManager.rotate(180F, 0F, 1F, 0F);
                GlStateManager.translate(-.5D, 0D, -.5D);
                dispatcher.render(sign, 0D, 0D, 0D, partial, -1, 1F);
                ByteBuffer buffer = BufferUtils.createByteBuffer(SIZE * SIZE * 3);
                GL11.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, buffer);
                checkGl("production font readback");
                byte[] bytes = new byte[buffer.capacity()];
                buffer.get(bytes);
                return bytes;
            } finally {
                GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
                pop(GL11.GL_MODELVIEW);
                pop(GL11.GL_PROJECTION);
                pop(GL11.GL_TEXTURE);
            }
        } finally {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, state.draw);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, state.read);
            GL30.glDeleteFramebuffers(fbo);
            GlStateManager.deleteTexture(tex);
            state.restore();
        }
    }

    private static void pushIdentity(int matrix) { GlStateManager.matrixMode(matrix); GlStateManager.pushMatrix(); GlStateManager.loadIdentity(); }
    private static void pop(int matrix) { GlStateManager.matrixMode(matrix); GlStateManager.popMatrix(); }
    private static void checkGl(String context) {
        int error = GL11.glGetError();
        WaxSignScopeProbe.require(error == GL11.GL_NO_ERROR, context + ": glGetError=" + Integer.toHexString(error));
    }
    private static final class State {
        final int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        final int matrix = GL11.glGetInteger(GL11.GL_MATRIX_MODE), activeUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        final IntBuffer viewport = BufferUtils.createIntBuffer(16);
        final FloatBuffer color = BufferUtils.createFloatBuffer(16), clear = BufferUtils.createFloatBuffer(16);
        final ByteBuffer colorMask = BufferUtils.createByteBuffer(16);
        final boolean depth = enabled(GL11.GL_DEPTH_TEST), lighting = enabled(GL11.GL_LIGHTING), fog = enabled(GL11.GL_FOG),
                cull = enabled(GL11.GL_CULL_FACE), blend = enabled(GL11.GL_BLEND), alpha = enabled(GL11.GL_ALPHA_TEST),
                scissor = enabled(GL11.GL_SCISSOR_TEST), dither = enabled(GL11.GL_DITHER), srgb = enabled(GL30.GL_FRAMEBUFFER_SRGB),
                depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        final int alphaFunc = GL11.glGetInteger(GL11.GL_ALPHA_TEST_FUNC);
        final float alphaRef = GL11.glGetFloat(GL11.GL_ALPHA_TEST_REF);
        final float lightX = OpenGlHelper.lastBrightnessX, lightY = OpenGlHelper.lastBrightnessY;
        final int[] packKeys = {GL11.GL_PACK_ALIGNMENT, GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_PIXELS, GL11.GL_PACK_SKIP_ROWS};
        final int[] packValues = new int[packKeys.length];
        final Unit lightmap = new Unit(OpenGlHelper.lightmapTexUnit), primary = new Unit(OpenGlHelper.defaultTexUnit);

        State() {
            GL11.glGetInteger(GL11.GL_VIEWPORT, viewport);
            GL11.glGetFloat(GL11.GL_CURRENT_COLOR, color);
            GL11.glGetFloat(GL11.GL_COLOR_CLEAR_VALUE, clear);
            GL11.glGetBoolean(GL11.GL_COLOR_WRITEMASK, colorMask);
            for (int i = 0; i < packKeys.length; i++) packValues[i] = GL11.glGetInteger(packKeys[i]);
        }
        void restore() {
            GlStateManager.viewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
            GlStateManager.colorMask(colorMask.get(0) != 0, colorMask.get(1) != 0, colorMask.get(2) != 0, colorMask.get(3) != 0);
            GlStateManager.color(color.get(0), color.get(1), color.get(2), color.get(3));
            GlStateManager.clearColor(clear.get(0), clear.get(1), clear.get(2), clear.get(3));
            GlStateManager.depthMask(depthMask);
            choose(depth, GlStateManager::enableDepth, GlStateManager::disableDepth);
            choose(lighting, GlStateManager::enableLighting, GlStateManager::disableLighting);
            choose(fog, GlStateManager::enableFog, GlStateManager::disableFog);
            choose(cull, GlStateManager::enableCull, GlStateManager::disableCull);
            choose(blend, GlStateManager::enableBlend, GlStateManager::disableBlend);
            choose(alpha, GlStateManager::enableAlpha, GlStateManager::disableAlpha);
            GlStateManager.alphaFunc(alphaFunc, alphaRef);
            raw(GL11.GL_SCISSOR_TEST, scissor);
            raw(GL11.GL_DITHER, dither);
            raw(GL30.GL_FRAMEBUFFER_SRGB, srgb);
            for (int i = 0; i < packKeys.length; i++) GL11.glPixelStorei(packKeys[i], packValues[i]);
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, lightX, lightY);
            lightmap.restore();
            primary.restore();
            GlStateManager.setActiveTexture(activeUnit);
            GlStateManager.matrixMode(matrix);
        }
    }
    private static final class Unit {
        final int unit, binding;
        final boolean on;
        Unit(int unit) {
            this.unit = unit;
            GlStateManager.setActiveTexture(unit);
            binding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            on = enabled(GL11.GL_TEXTURE_2D);
        }
        void restore() {
            GlStateManager.setActiveTexture(unit);
            GlStateManager.bindTexture(binding);
            choose(on, GlStateManager::enableTexture2D, GlStateManager::disableTexture2D);
        }
    }
    private static boolean enabled(int flag) { return GL11.glIsEnabled(flag); }
    private static void raw(int flag, boolean enabled) { if (enabled) GL11.glEnable(flag); else GL11.glDisable(flag); }
    private static void choose(boolean state, Runnable enable, Runnable disable) { if (state) enable.run(); else disable.run(); }
}
