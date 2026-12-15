package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.entity.RenderLiving;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class RenderResourcefulBee extends RenderLiving<EntityResourcefulBee> {
    private final Texture normal;
    private final float size;
    private final LegacyBeeModel model;
    private final List<EnchantedLayer> enchanted = new ArrayList<>();

    public RenderResourcefulBee(RenderManager manager, BeeDefinition definition) {
        this(manager, definition, definition.layers().stream().limit(6).collect(Collectors.toList()));
    }

    private RenderResourcefulBee(RenderManager manager, BeeDefinition definition, List<BeeDefinition.Layer> layers) {
        // The pinned CustomBeeRenderer leaves GeckoLib's inherited ground-shadow radius at zero.
        super(manager, new LegacyBeeModel(definition.model(), definition.animation(), layers.stream()
                .filter(layer -> layer.effect() == BeeDefinition.Layer.Effect.ENCHANTED)
                .map(BeeDefinition.Layer::bone).collect(Collectors.toSet())), 0F);
        model = (LegacyBeeModel) getMainModel();
        size = definition.sizeModifier();
        normal = new Texture(definition);
        for (BeeDefinition.Layer layer : layers) {
            if (layer.effect() == BeeDefinition.Layer.Effect.ENCHANTED) {
                enchanted.add(new EnchantedLayer(layer));
            } else {
                addLayer(new BeeLayer(layer));
            }
        }
    }

    @Override
    protected ResourceLocation getEntityTexture(EntityResourcefulBee bee) {
        return normal.pick(bee.getAnger() > 0, () -> Minecraft.getMinecraft().getResourceManager());
    }

    @Override
    public void bindTexture(ResourceLocation texture) {
        BeeperAngryTexture.prepare(texture, renderManager.renderEngine);
        super.bindTexture(texture);
    }

    @Override
    protected void preRenderCallback(EntityResourcefulBee bee, float partialTicks) {
        // 26.3 applies size * .5 for babies and then applies size to both ages.
        float scale = modelScale(bee);
        GlStateManager.scale(scale, scale, scale);
    }

    float modelScale(EntityResourcefulBee bee) {
        return bee.isChild() ? (size * .5F) * size : size;
    }

    BeePreviewFrame previewFrame() { return model.previewFrame; }

    @Override
    public void doRender(EntityResourcefulBee bee, double x, double y, double z, float yaw, float partialTicks) {
        // Keep damage, base and layer passes on the same uncached geometry during combat.
        if (bee.hurtTime > 0 || bee.deathTime > 0 || bee.getAnger() > 0 || bee.hasStung()) {
            model.withImmediatePreview(() -> super.doRender(bee, x, y, z, yaw, partialTicks));
        } else {
            super.doRender(bee, x, y, z, yaw, partialTicks);
        }
    }

    void renderPreview(EntityResourcefulBee bee, float partialTicks) {
        // This is an isolated GUI draw, not a world-manager render pass. Optimizers can
        // batch RenderManager's ModelRenderer calls and read the vanilla ModelBox UVs
        // instead of FaceUvBox's per-face UVs. Draw the registered renderer directly.
        boolean outlines = renderOutlines;
        try {
            setRenderOutlines(false);
            model.withImmediatePreview(() -> doRender(bee, 0, 0, 0, 0F, partialTicks));
        } finally {
            setRenderOutlines(outlines);
        }
    }

    @Override
    protected void renderModel(EntityResourcefulBee bee, float limb, float amount, float age, float yaw, float pitch, float scale) {
        if (renderOutlines) {
            super.renderModel(bee, limb, amount, age, yaw, pitch, scale);
            return;
        }
        // An enabled pack can add or remove an authored target after this renderer was registered.
        LegacyBeeModel geometry = enchanted.isEmpty() ? model : model.selectedGeometry();
        boolean hasEnchanted = hasEnchantedLayer(geometry);
        boolean ghost = bee.isInvisible();
        if (ghost && (!hasEnchanted || bee.isInvisibleToPlayer(Minecraft.getMinecraft().player))) {
            super.renderModel(bee, limb, amount, age, yaw, pitch, scale);
            return;
        }
        if (hasEnchanted) {
            ResourceLocation base = getEntityTexture(bee);
            bindTexture(base);
            model.pose(bee, age, scale);
            boolean hurt = bee.hurtTime > 0 || bee.deathTime > 0;
            // Solid callbacks run before the translucent full-model passes. The material atlas
            // and cached pose are independent of the layer's color, pollen flag, pulse and anger.
            for (EnchantedLayer layer : enchanted) {
                if (!geometry.hasReplacement(layer.bone)) continue;
                EnchantedBeeMaterial.draw(base, layer.texture, hurt, () -> model.renderReplacement(layer.bone, scale));
            }
        }
        if (ghost) {
            // This is the translucent-ally branch of RenderLivingBase, after the pass was admitted.
            GlStateManager.enableBlendProfile(GlStateManager.Profile.TRANSPARENT_MODEL);
            try {
                model.renderPosed(scale);
            } finally {
                GlStateManager.disableBlendProfile(GlStateManager.Profile.TRANSPARENT_MODEL);
            }
            return;
        }
        // The upstream base pass uses entityTranslucent even when the texture is fully opaque.
        // Forge's ordinary visible mesh only alpha-tests. Scope native blend state to this draw;
        // the visible/non-outline superclass path does not modify GlStateManager's blend cache.
        GL11.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
        try {
            GL11.glEnable(GL11.GL_BLEND);
            OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
            if (!hasEnchanted) super.renderModel(bee, limb, amount, age, yaw, pitch, scale);
            else model.renderPosed(scale);
        } finally {
            GL11.glPopAttrib();
        }
    }

    private boolean hasEnchantedLayer(LegacyBeeModel geometry) {
        for (EnchantedLayer layer : enchanted) {
            if (geometry.hasReplacement(layer.bone)) return true;
        }
        return false;
    }

    private static final class EnchantedLayer {
        final ResourceLocation texture;
        final String bone;

        EnchantedLayer(BeeDefinition.Layer layer) {
            texture = Texture.location(layer.texture());
            bone = layer.bone();
        }
    }


    static final class Texture {
        private static final Map<IReloadableResourceManager, Map<ResourceLocation, Boolean>> PACK_LOOKUPS = new WeakHashMap<>();
        private final ResourceLocation ordinary;
        private final ResourceLocation angry;

        Texture(BeeDefinition definition) {
            this(definition.texture(), definition.hasAuthoredTexture());
        }

        Texture(String name) { this(name, true); }

        private Texture(String name, boolean authored) {
            ordinary = location(name);
            // The upstream default LayerTexture has one location in both slots.
            angry = authored ? location(name + "_angry") : ordinary;
        }

        private static ResourceLocation location(String name) {
            return new ResourceLocation("resourcefulbees", "textures/entity/" + name + ".png");
        }

        ResourceLocation pick(boolean isAngry, Supplier<IResourceManager> resourceManager) {
            if (!isAngry || angry == ordinary) return ordinary;
            IResourceManager resources = resourceManager.get();
            if (!(resources instanceof IReloadableResourceManager)) return exists(resources, angry) ? angry : ordinary;
            Map<ResourceLocation, Boolean> present = PACK_LOOKUPS.computeIfAbsent((IReloadableResourceManager) resources,
                    Texture::trackPack);
            return present.computeIfAbsent(angry, key -> exists(resources, key)) ? angry : ordinary;
        }

        private static Map<ResourceLocation, Boolean> trackPack(IReloadableResourceManager resources) {
            Map<ResourceLocation, Boolean> present = new HashMap<>();
            // One listener per manager, not per renderer/species. Refresh misses as well as hits.
            resources.registerReloadListener(reloaded -> present.clear());
            return present;
        }

        private static boolean exists(IResourceManager resources, ResourceLocation texture) {
            // Opening the resource uses the same pack stack that will bind the chosen texture.
            try (IResource ignored = resources.getResource(texture)) {
                return true;
            } catch (IOException absent) {
                return false;
            }
        }
    }

    private final class BeeLayer implements LayerRenderer<EntityResourcefulBee> {
        private final BeeDefinition.Layer layer;
        private final ResourceLocation mask;

        private BeeLayer(BeeDefinition.Layer layer) {
            this.layer = layer;
            mask = Texture.location(layer.texture());
        }

        @Override
        public void doRenderLayer(EntityResourcefulBee bee, float limb, float amount, float partial, float age,
                                  float yaw, float pitch, float scale) {
            if (bee.isInvisible() || (layer.pollen() && !bee.hasNectar())) return;
            // The base can switch to _angry; 26.3's layers always bind their authored location.
            bindTexture(mask);
            int rgb = layer.color().rgb();
            if (layer.effect() == BeeDefinition.Layer.Effect.GLOW) {
                renderGlow(scale, rgb);
            } else {
                renderColored(bee, limb, amount, age, yaw, pitch, scale, rgb);
            }
        }

        private void renderColored(EntityResourcefulBee bee, float limb, float amount, float age, float yaw, float pitch,
                                   float scale, int rgb) {
            // 26.3's classic entityTranslucent path cuts out alpha below 0.1, lights both faces,
            // and depth-tests/writes. Keep Forge's lightmap and optional damage combiner active.
            // The model changes only its matrix; use native state here without altering cached state.
            GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT | GL11.GL_LIGHTING_BIT
                    | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            try {
                GL11.glDisable(GL11.GL_CULL_FACE);
                GL11.glLightModeli(GL11.GL_LIGHT_MODEL_TWO_SIDE, GL11.GL_TRUE);
                GL11.glEnable(GL11.GL_ALPHA_TEST);
                // Fixed-function alpha references may be quantized: 25/255 must fail, 26/255 must pass.
                GL11.glAlphaFunc(GL11.GL_GREATER, 25F / 255F);
                GL11.glEnable(GL11.GL_DEPTH_TEST);
                GL11.glDepthFunc(GL11.GL_LEQUAL);
                GL11.glDepthMask(true);
                GL11.glEnable(GL11.GL_BLEND);
                GL14.glBlendEquation(GL14.GL_FUNC_ADD);
                OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                        GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GL11.glColor4f((rgb >> 16 & 255) / 255F, (rgb >> 8 & 255) / 255F, (rgb & 255) / 255F, 1F);
                getMainModel().render(bee, limb, amount, age, yaw, pitch, scale);
            } finally {
                GL11.glPopAttrib();
            }
        }

        private void renderGlow(float scale, int rgb) {
            // GeckoLib's pinned EMISSIVE entity shader does not sample the lightmap (even with pulse
            // data), apply the damage overlay, or shade by face direction. Keep that scope on the mask.
            // Do not touch GlStateManager's caches: ModelRenderer's draw only changes the model matrix.
            GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_TEXTURE_BIT | GL11.GL_CURRENT_BIT
                    | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            try {
                OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
                GL11.glDisable(GL11.GL_TEXTURE_2D);
                OpenGlHelper.setActiveTexture(OpenGlHelper.GL_TEXTURE2);
                GL11.glDisable(GL11.GL_TEXTURE_2D);
                OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
                GL11.glDisable(GL11.GL_LIGHTING);
                GL11.glDisable(GL11.GL_ALPHA_TEST);
                GL11.glEnable(GL11.GL_DEPTH_TEST);
                GL11.glDepthFunc(GL11.GL_LEQUAL);
                GL11.glDepthMask(false);
                GL11.glEnable(GL11.GL_BLEND);
                GL14.glBlendEquation(GL14.GL_FUNC_ADD);
                OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                        GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GL11.glColor4f((rgb >> 16 & 255) / 255F, (rgb >> 8 & 255) / 255F, (rgb & 255) / 255F, 1F);
                // Keep the emissive mask on the exact vertices used by the base pass.
                model.renderPosed(scale);
            } finally {
                GL11.glPopAttrib();
            }
        }

        @Override
        public boolean shouldCombineTextures() {
            // The ordinary layer uses the damage combiner; the independent glow layer does not.
            return layer.effect() == BeeDefinition.Layer.Effect.NONE;
        }
    }
}
