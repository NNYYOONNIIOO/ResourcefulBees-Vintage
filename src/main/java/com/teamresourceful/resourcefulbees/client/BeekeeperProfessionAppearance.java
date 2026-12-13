package com.teamresourceful.resourcefulbees.client;

import com.google.common.collect.Iterators;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.trade.BeekeeperProfession;
import net.minecraft.client.model.ModelVillager;
import net.minecraft.client.model.ModelZombieVillager;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.RenderVillager;
import net.minecraft.client.renderer.entity.RenderZombieVillager;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.EntityZombieVillager;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;

import java.util.Iterator;

/** Supplies the profession overlay to one invocation of the stock renderer's layer loop. */
public final class BeekeeperProfessionAppearance {
    private BeekeeperProfessionAppearance() {}

    public static <T extends EntityLivingBase> Iterator<LayerRenderer<T>> appendOverlay(
            Iterator<LayerRenderer<T>> baseLayers, RenderLivingBase<T> renderer, T entity) {
        Kind kind = kindFor(entity);
        if (kind == null || !kind.accepts(renderer)) return baseLayers;
        // Do not add to the shared renderer's list: FFD 9963505 uses that list to decide
        // whether it can render vanilla zombie professions. The extra layer is draw-local.
        return Iterators.concat(baseLayers, Iterators.singletonIterator(new ProfessionLayer<>(renderer, kind)));
    }

    static Kind kindFor(EntityLivingBase entity) {
        if (entity.getClass() == EntityVillager.class) {
            return wearsOverlay(entity, ((EntityVillager) entity).getProfessionForge()) ? Kind.VILLAGER : null;
        }
        if (entity.getClass() == EntityZombieVillager.class) {
            return wearsOverlay(entity, ((EntityZombieVillager) entity).getForgeProfession()) ? Kind.ZOMBIE : null;
        }
        return null;
    }

    private static boolean wearsOverlay(EntityLivingBase entity, VillagerProfession profession) {
        return !entity.isChild() && !entity.isInvisible() && profession != null
                && BeekeeperProfession.ID.equals(profession.getRegistryName());
    }

    enum Kind {
        VILLAGER("villager", RenderVillager.class, ModelVillager.class),
        ZOMBIE("zombie_villager", RenderZombieVillager.class, ModelZombieVillager.class);

        final ResourceLocation texture;
        private BeekeeperProfessionMesh mesh;
        private final Class<?> rendererClass, modelClass;

        Kind(String type, Class<?> rendererClass, Class<?> modelClass) {
            this.texture = new ResourceLocation(ResourcefulBees.MOD_ID,
                    "textures/entity/" + type + "/profession/" + BeekeeperProfession.ID.getResourcePath() + ".png");
            this.rendererClass = rendererClass;
            this.modelClass = modelClass;
        }

        boolean accepts(RenderLivingBase<?> renderer) {
            return renderer.getClass() == rendererClass && renderer.getMainModel().getClass() == modelClass;
        }

        BeekeeperProfessionMesh mesh() {
            // ModelRenderer compiles display lists on first draw; reuse them across renders.
            if (mesh == null) mesh = new BeekeeperProfessionMesh(this == ZOMBIE);
            return mesh;
        }
    }

    private static final class ProfessionLayer<T extends EntityLivingBase> implements LayerRenderer<T> {
        private final RenderLivingBase<T> renderer;
        private final Kind kind;

        private ProfessionLayer(RenderLivingBase<T> renderer, Kind kind) {
            this.renderer = renderer;
            this.kind = kind;
        }

        @Override
        public void doRenderLayer(T entity, float limbSwing, float limbSwingAmount, float partialTicks,
                                  float ageInTicks, float netHeadYaw, float headPitch, float scale) {
            if (kind != kindFor(entity) || !kind.accepts(renderer)) return;
            BeekeeperProfessionMesh mesh = kind.mesh();
            if (kind == Kind.ZOMBIE) {
                mesh.follow((ModelZombieVillager) renderer.getMainModel());
            } else {
                mesh.follow((ModelVillager) renderer.getMainModel());
            }
            renderer.bindTexture(kind.texture);
            GlStateManager.pushMatrix();
            // The footprint is the original one. Bias the coplanar sleeve/jacket fragments, not their geometry.
            GlStateManager.doPolygonOffset(-1.0F, -1.0F);
            GlStateManager.enablePolygonOffset();
            try {
                // ModelBiped applies this translation around its adult model only, not around its layers.
                if (kind == Kind.ZOMBIE && entity.isSneaking()) GlStateManager.translate(0.0F, 0.2F, 0.0F);
                mesh.draw(scale);
            } finally {
                GlStateManager.disablePolygonOffset();
                GlStateManager.doPolygonOffset(0.0F, 0.0F);
                GlStateManager.popMatrix();
            }
        }

        @Override public boolean shouldCombineTextures() { return true; }
    }
}
