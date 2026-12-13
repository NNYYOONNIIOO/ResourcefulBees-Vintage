package com.teamresourceful.resourcefulbees.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GLContext;
import org.lwjgl.opengl.NVFogDistance;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** One solid material draw; the authored atlas is static and only the glint sampler scrolls. */
final class EnchantedBeeMaterial {
    private static final ResourceLocation GLINT = new ResourceLocation("textures/misc/enchanted_item_glint.png");
    private static final String SHADERS = "/assets/resourcefulbees/shaders/bee_material/";
    private static final float STRENGTH = .75F;
    private static final double SPEED = .50D;
    private static final float HURT_OVERLAY = 1F - 178F / 255F;
    private static final Map<ResourceLocation, TextureSize> SIZES = new HashMap<>();
    private static IResourceManager currentResources;
    @Nullable private static Program program;
    private static boolean attemptedProgram;

    private EnchantedBeeMaterial() {}

    static void draw(ResourceLocation base, ResourceLocation material, boolean hurt, Runnable drawCubes) {
        Minecraft client = Minecraft.getMinecraft();
        IResourceManager resources = client.getResourceManager();
        if (resources != currentResources) {
            currentResources = resources;
            SIZES.clear();
            if (resources instanceof IReloadableResourceManager) {
                ((IReloadableResourceManager) resources).registerReloadListener(reloaded -> SIZES.clear());
            }
        }

        // The caller just bound the base texture on unit 0. Resolve (and possibly upload) each
        // managed texture before using native binds, so the upload never touches a stale GL cache.
        TextureManager textures = client.getTextureManager();
        ITextureObject baseTexture = resolve(textures, base);
        ITextureObject materialTexture = resolve(textures, material);
        Program shader = program();
        int glint = shader == null ? 0 : resolve(textures, GLINT).getGlTextureId();
        int previousProgram = shader == null ? 0 : GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_TEXTURE_BIT | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_POLYGON_BIT | GL11.GL_CURRENT_BIT | GL11.GL_LIGHTING_BIT);
        GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
        try {
            TextureSize baseSize = size(base, baseTexture);
            TextureSize maskSize = size(material, materialTexture);
            float scaleU = (float) baseSize.width / maskSize.width;
            float scaleV = (float) baseSize.height / maskSize.height;
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glEnable(GL11.GL_CULL_FACE);
            GL11.glCullFace(GL11.GL_BACK);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glDepthMask(true);

            if (shader == null) {
                // Preserve the opaque, normally lit replacement even if GLSL is not available.
                drawStatic(scaleU, scaleV, drawCubes);
            } else {
                long millis = glintPhase(Minecraft.getSystemTime());
                OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
                boolean lightmap = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
                OpenGlHelper.setActiveTexture(OpenGlHelper.GL_TEXTURE2);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, glint);
                OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
                GL20.glUseProgram(shader.id);
                shader.setup(scaleU, scaleV, millis, hurt, lightmap);
                drawCubes.run();
            }
        } finally {
            if (shader != null) GL20.glUseProgram(previousProgram);
            GL11.glMatrixMode(matrixMode);
            GL11.glPopClientAttrib();
            GL11.glPopAttrib();
        }
    }

    static long glintPhase(long monotonicMillis) { return (long) (monotonicMillis * SPEED * 8D); }
    static float glintOffsetU(long phase) { return -(phase % 110000L) / 110000F; }
    static float glintOffsetV(long phase) { return (phase % 30000L) / 30000F; }

    private static void drawStatic(float scaleU, float scaleV, Runnable drawCubes) {
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glColor4f(1F, 1F, 1F, 1F);
        GL11.glMatrixMode(GL11.GL_TEXTURE);
        GL11.glPushMatrix();
        try {
            GL11.glLoadIdentity();
            GL11.glScalef(scaleU, scaleV, 1F);
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            drawCubes.run();
        } finally {
            GL11.glMatrixMode(GL11.GL_TEXTURE);
            GL11.glPopMatrix();
        }
    }

    private static ITextureObject resolve(TextureManager textures, ResourceLocation location) {
        ITextureObject texture = textures.getTexture(location);
        if (texture != null) return texture;
        int bound = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            textures.loadTexture(location, new SimpleTexture(location));
            return textures.getTexture(location);
        } finally {
            GlStateManager.bindTexture(bound);
        }
    }

    /** Read mip-0 dimensions from the real uploaded texture, including a pack or missing sprite. */
    private static TextureSize size(ResourceLocation location, ITextureObject texture) {
        int id = texture.getGlTextureId();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        TextureSize found = SIZES.get(location);
        if (found != null && found.texture == texture && found.id == id) return found;
        TextureSize value = new TextureSize(texture, id,
                Math.max(1, GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH)),
                Math.max(1, GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT)));
        SIZES.put(location, value);
        return value;
    }

    private static final class TextureSize {
        final ITextureObject texture;
        final int id, width, height;

        TextureSize(ITextureObject texture, int id, int width, int height) {
            this.texture = texture;
            this.id = id;
            this.width = width;
            this.height = height;
        }
    }

    @Nullable
    private static Program program() {
        if (!attemptedProgram) {
            attemptedProgram = true;
            if (GLContext.getCapabilities().OpenGL21) {
                try {
                    program = new Program(link());
                } catch (IOException | IllegalStateException e) {
                    LogManager.getLogger("ResourcefulBees").warn("Using the static enchanted bee material: {}", e.getMessage());
                }
            }
        }
        return program;
    }

    private static int link() throws IOException {
        int vertex = compile(GL20.GL_VERTEX_SHADER, "enchanted.vsh");
        int fragment = 0;
        int result = 0;
        try {
            fragment = compile(GL20.GL_FRAGMENT_SHADER, "enchanted.fsh");
            result = GL20.glCreateProgram();
            GL20.glAttachShader(result, vertex);
            GL20.glAttachShader(result, fragment);
            GL20.glLinkProgram(result);
            if (GL20.glGetProgrami(result, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                throw new IllegalStateException("Enchanted material link failed: " + GL20.glGetProgramInfoLog(result, 4096));
            }
            GL20.glDetachShader(result, vertex);
            GL20.glDetachShader(result, fragment);
            return result;
        } catch (IllegalStateException e) {
            if (result != 0) GL20.glDeleteProgram(result);
            throw e;
        } finally {
            if (fragment != 0) GL20.glDeleteShader(fragment);
            GL20.glDeleteShader(vertex);
        }
    }

    private static int compile(int type, String name) throws IOException {
        StringBuilder source = new StringBuilder();
        try (InputStream stream = EnchantedBeeMaterial.class.getResourceAsStream(SHADERS + name)) {
            if (stream == null) throw new IOException("Missing enchanted material shader " + name);
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                char[] buffer = new char[2048];
                for (int count; (count = reader.read(buffer)) != -1; ) source.append(buffer, 0, count);
            }
        }
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(shader, 4096);
            GL20.glDeleteShader(shader);
            throw new IllegalStateException(name + " compile failed: " + log);
        }
        return shader;
    }

    private static final class Program {
        final int id, material, lightmap, glint, uvScale, scroll, lightCoord, worldLight, strength,
                hurt, directional, enabledLights, fogMode, radialFog;

        Program(int id) {
            this.id = id;
            material = uniform("Material");
            lightmap = uniform("Lightmap");
            glint = uniform("Glint");
            uvScale = uniform("UvScale");
            scroll = uniform("Scroll");
            lightCoord = uniform("LightCoord");
            worldLight = uniform("WorldLight");
            strength = uniform("Strength");
            hurt = uniform("Hurt");
            directional = uniform("Directional");
            enabledLights = uniform("EnabledLights");
            fogMode = uniform("FogMode");
            radialFog = uniform("RadialFog");
        }

        private int uniform(String name) { return GL20.glGetUniformLocation(id, name); }

        void setup(float u, float v, long millis, boolean damaged, boolean useLightmap) {
            GL20.glUniform1i(material, 0);
            GL20.glUniform1i(lightmap, 1);
            GL20.glUniform1i(glint, 2);
            GL20.glUniform2f(uvScale, u, v);
            GL20.glUniform2f(scroll, glintOffsetU(millis), glintOffsetV(millis));
            GL20.glUniform2f(lightCoord, OpenGlHelper.lastBrightnessX, OpenGlHelper.lastBrightnessY);
            GL20.glUniform1i(worldLight, useLightmap ? 1 : 0);
            GL20.glUniform1f(strength, STRENGTH);
            GL20.glUniform1f(hurt, damaged ? HURT_OVERLAY : 0F);
            GL20.glUniform1i(directional, GL11.glIsEnabled(GL11.GL_LIGHTING) ? 1 : 0);
            GL20.glUniform2f(enabledLights, GL11.glIsEnabled(GL11.GL_LIGHT0) ? 1F : 0F,
                    GL11.glIsEnabled(GL11.GL_LIGHT1) ? 1F : 0F);
            int fog = GL11.glIsEnabled(GL11.GL_FOG) ? GL11.glGetInteger(GL11.GL_FOG_MODE) : 0;
            GL20.glUniform1i(fogMode, fog);
            boolean radial = fog != 0 && GLContext.getCapabilities().GL_NV_fog_distance
                    && GL11.glGetInteger(NVFogDistance.GL_FOG_DISTANCE_MODE_NV) == NVFogDistance.GL_EYE_RADIAL_NV;
            GL20.glUniform1i(radialFog, radial ? 1 : 0);
        }
    }
}
