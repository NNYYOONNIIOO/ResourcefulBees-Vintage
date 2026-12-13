package local.rb112.beerender;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.client.RenderResourcefulBee;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.ResourcePackRepository;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import java.awt.image.BufferedImage;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.List;
import java.util.zip.GZIPOutputStream;

import static local.rb112.beerender.BeeRenderProbe.EDGE;
import static local.rb112.beerender.BeeRenderProbe.require;

/** Standalone replacement for the frozen host's pack branch, never installed with that host's original JAR. */
final class AngryResourcePackProbe {
    private static final String PACK = "rb-r88-live-bone.zip";
    private static final String PREFIX = "rb112_r88_live_";
    private static final String[] PHASES = {"bundled", "enabled", "restored"};
    private static final String[] SPECIES = {PREFIX + "base_bee", PREFIX + "add_bee", "diamond_bee"};
    private static final ResourceLocation MODEL = asset("geckolib/models/crystal.geo.json");
    private static final ResourceLocation BASE = asset("textures/entity/ores/diamond/diamond_bee.png");
    private static final ResourceLocation MATERIAL = asset("textures/entity/ores/diamond/diamond_bee_glint.png");
    private static final int MATTE = 24;

    private AngryResourcePackProbe() {}

    static void capture(Minecraft mc) throws IOException {
        String run = System.getProperty("rb112.liveBone.run", "");
        require(run.matches("[0-9a-f]{32}"), "Missing dedicated live-bone run ID");
        Path root = mc.mcDataDir.toPath();
        ResourcePackRepository repository = mc.getResourcePackRepository();
        repository.updateRepositoryEntriesAll();
        ResourcePackRepository.Entry pack = repository.getRepositoryEntriesAll().stream()
                .filter(entry -> PACK.equals(entry.getResourcePackName())).findFirst()
                .orElseThrow(() -> new AssertionError("Missing staged bone pack " + PACK));
        require(repository.getRepositoryEntries().isEmpty(), "The pack stack must start unmodified");

        RenderManager manager = mc.getRenderManager();
        Object resources = mc.getResourceManager();
        EntityResourcefulBee[] bees = new EntityResourcefulBee[SPECIES.length];
        RenderResourcefulBee[] renderers = new RenderResourcefulBee[bees.length];
        for (int i = 0; i < bees.length; i++) {
            bees[i] = BeeRenderProbe.makeBee(mc, SPECIES[i], false);
            Render<EntityResourcefulBee> renderer = manager.getEntityRenderObject(bees[i]);
            require(renderer instanceof RenderResourcefulBee, "Wrong registered renderer: " + SPECIES[i]);
            renderers[i] = (RenderResourcefulBee) renderer;
        }
        require(renderers[0] != renderers[1] && renderers[0] != renderers[2] && renderers[1] != renderers[2],
                "The three definitions must have independent registered renderers");

        JsonObject witness = new JsonObject();
        witness.addProperty("protocol", "rb112-live-bone/v1");
        witness.addProperty("run", run);
        witness.addProperty("gpu", GL11.glGetString(GL11.GL_RENDERER));
        witness.addProperty("driver", GL11.glGetString(GL11.GL_VERSION));
        witness.addProperty("edge", EDGE);
        JsonArray phases = new JsonArray();
        boolean shadows = manager.isRenderShadow();
        manager.setRenderShadow(false);
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(
                Files.newOutputStream(root.resolve("live-bone-frames.gz"), StandardOpenOption.CREATE_NEW))))) {
            for (int i = 0; i < PHASES.length; i++) {
                boolean enabled = i == 1;
                List<ResourcePackRepository.Entry> selected = enabled ? Collections.singletonList(pack) : Collections.emptyList();
                if (i != 0) {
                    repository.setRepositories(selected);
                    mc.refreshResources(); // The real client reload, not an injected IResource or a JSON-only reload.
                }
                require(repository.getRepositoryEntries().equals(selected), "Unexpected enabled resource packs");
                require(mc.getResourceManager() == resources && mc.getRenderManager() == manager, "Reload replaced a manager");
                for (int j = 0; j < bees.length; j++) {
                    require(manager.<EntityResourcefulBee>getEntityRenderObject(bees[j]) == renderers[j], "Reload replaced renderer " + SPECIES[j]);
                }
                JsonObject phase = new JsonObject();
                phase.addProperty("phase", PHASES[i]);
                try (IResource resource = mc.getResourceManager().getResource(MODEL)) {
                    phase.addProperty("source", resource.getResourcePackName());
                    phase.addProperty("geometry_sha256", digest(resource.getInputStream()));
                    require(enabled == PACK.equals(resource.getResourcePackName()), "Wrong active crystal geometry source");
                }
                // First capture all three with the real ordinary atlas. Then isolate the two
                // replacement routes by clearing only the uploaded base texture, never the model.
                for (int j = 0; j < bees.length; j++) writeFrame(mc, renderers[j], bees[j], out);
                try (TransparentBase ignored = new TransparentBase(mc.getTextureManager())) {
                    phase.addProperty("add_loaded_atlas", isolated(mc, renderers[1], bees[1], out));
                    phase.addProperty("remove_loaded_atlas", isolated(mc, renderers[2], bees[2], out));
                }
                phases.add(phase);
            }
        } finally {
            manager.setRenderShadow(shadows);
            if (!repository.getRepositoryEntries().isEmpty()) {
                repository.setRepositories(Collections.emptyList());
                mc.refreshResources();
            }
        }
        witness.add("phases", phases);
        Files.write(root.resolve("live-bone.json"), (witness + "\n").getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW);
    }

    private static boolean isolated(Minecraft mc, RenderResourcefulBee renderer, EntityResourcefulBee bee,
                                    DataOutputStream out) throws IOException {
        TextureManager textures = mc.getTextureManager();
        // A missing-target callback could be invisible while still running its material setup.
        // A cold lookup makes that distinct from not dispatching, even with identical clear pixels.
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        textures.deleteTexture(MATERIAL);
        require(textures.getTexture(MATERIAL) == null, "Could not evict the crystal material");
        writeFrame(mc, renderer, bee, out);
        ITextureObject loaded = textures.getTexture(MATERIAL);
        require(loaded != TextureUtil.MISSING_TEXTURE, "Failed to load the real crystal material");
        return loaded != null;
    }

    private static void writeFrame(Minecraft mc, RenderResourcefulBee renderer, EntityResourcefulBee bee,
                                   DataOutputStream out) throws IOException {
        OpenGlHelper.glUseProgram(0);
        OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
        mc.entityRenderer.disableLightmap();
        GlStateManager.setActiveTexture(OpenGlHelper.GL_TEXTURE2);
        GlStateManager.disableTexture2D();
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GlStateManager.enableTexture2D();
        RenderHelper.disableStandardItemLighting();
        GlStateManager.disableFog();
        GlStateManager.disableRescaleNormal();
        GlStateManager.enableCull();
        GlStateManager.cullFace(GlStateManager.CullFace.BACK);
        GlStateManager.enableAlpha();
        GlStateManager.alphaFunc(GL11.GL_GREATER, .1F);
        GlStateManager.enableDepth();
        GlStateManager.depthFunc(GL11.GL_LEQUAL);
        GlStateManager.depthMask(true);
        GlStateManager.colorMask(true, true, true, true);
        GlStateManager.color(1, 1, 1, 1);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL14.glBlendEquation(GL14.GL_FUNC_ADD);
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glClearDepth(1D);
        FloatBuffer depth = BufferUtils.createFloatBuffer(EDGE * EDGE);
        BufferedImage frame = BeeRenderProbe.captureFramebuffer(mc, MATTE, () -> {
            renderer.doRender(bee, 0, 0, 0, 0, .25F);
            GL11.glReadPixels(0, 0, EDGE, EDGE, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth);
        });
        int[] pixels = frame.getRGB(0, 0, EDGE, EDGE, null, 0, EDGE);
        byte[] rgb = new byte[3 * pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            rgb[3 * i] = (byte) (pixels[i] >>> 16);
            rgb[3 * i + 1] = (byte) (pixels[i] >>> 8);
            rgb[3 * i + 2] = (byte) pixels[i];
        }
        out.write(rgb);
        for (int y = 0; y < EDGE; y++) {
            for (int x = 0; x < EDGE; x++) out.writeFloat(depth.get((EDGE - 1 - y) * EDGE + x));
        }
    }

    private static String digest(InputStream input) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            for (int n; (n = input.read(buf)) != -1;) digest.update(buf, 0, n);
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest.digest()) hex.append(Character.forDigit((b >>> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static ResourceLocation asset(String path) { return new ResourceLocation("resourcefulbees", path); }

    /** Like the stock EnchantedCrystalProbe's atlas isolation; restore before the next pack reload. */
    private static final class TransparentBase implements AutoCloseable {
        private final TextureManager textures;
        private final ByteBuffer saved = BufferUtils.createByteBuffer(64 * 64 * 4);

        TransparentBase(TextureManager textures) {
            this.textures = textures;
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            textures.bindTexture(BASE);
            require(textures.getTexture(BASE) != TextureUtil.MISSING_TEXTURE
                            && GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH) == 64
                            && GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT) == 64,
                    "Expected the real 64×64 Diamond base atlas");
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, saved);
            upload(BufferUtils.createByteBuffer(saved.capacity()));
        }

        private void upload(ByteBuffer pixels) {
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            textures.bindTexture(BASE);
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 64, 64, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        }

        @Override public void close() { upload(saved); }
    }
}
