package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.model.ICustomModelLoader;
import net.minecraftforge.client.model.IModel;
import net.minecraftforge.client.model.ModelFluid;
import net.minecraftforge.client.model.ModelLoaderRegistry;
import net.minecraftforge.fluids.Fluid;

import java.util.HashMap;
import java.util.Map;

/** Uses Forge fluid geometry for both bundled and runtime-defined honey. */
final class HoneyFluidModels implements ICustomModelLoader {
    private static final HoneyFluidModels INSTANCE = new HoneyFluidModels();
    private final Map<ResourceLocation, ModelFluid> fluids = new HashMap<>();

    static ModelResourceLocation map(HoneyContent.Variant honey) {
        if (INSTANCE.fluids.isEmpty()) ModelLoaderRegistry.registerLoader(INSTANCE);
        ModelResourceLocation model = new ModelResourceLocation(PortContent.id(
                "runtime/honey_fluid/" + honey.stem.getResourceDomain() + "/" + honey.stem.getResourcePath()), "fluid");
        Fluid fluid = honey.fluid();
        if (usesAnimatedTint(honey)) {
            // Forge bakes Fluid#getColor() into every vertex, then multiplies by the block tint.
            // Keep only the rainbow geometry neutral so that its live tint is not multiplied by a frozen hue.
            // This render-only fluid is never registered or assigned to a block.
            fluid = new Fluid(fluid.getName(), fluid.getStill(), fluid.getFlowing(), fluid.getOverlay())
                    .setGaseous(fluid.isGaseous());
        }
        INSTANCE.fluids.put(model, new ModelFluid(fluid));
        return model;
    }

    static boolean usesAnimatedTint(HoneyContent.Variant honey) {
        return honey.definition != null && honey.definition.liquid.tint.animated();
    }

    @Override public boolean accepts(ResourceLocation model) { return fluids.containsKey(model); }
    @Override public IModel loadModel(ResourceLocation model) { return fluids.get(model); }
    @Override public void onResourceManagerReload(IResourceManager resources) { /* Registered model descriptors survive restitching. */ }
}
