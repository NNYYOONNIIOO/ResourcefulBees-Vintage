package local.rb26.render.mixin;

import com.geckolib.renderer.base.RenderPassInfo;
import com.teamresourceful.resourcefulbees.client.rendering.entities.CustomBeeRenderer;
import local.rb26.render.PinnedBeeRenderScaleProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Read-only observers around the real override: no argument, pose, state, or control-flow changes. */
@Mixin(value = CustomBeeRenderer.class, remap = false)
abstract class ObserveBeeScale {
    @Inject(method = "scaleModelForRender", at = @At("HEAD"))
    private void recordScaleInputs(RenderPassInfo<?> pass, float width, float height, CallbackInfo ci) {
        PinnedBeeRenderScaleProbe.beforeScale(pass, width, height);
    }

    @Inject(method = "scaleModelForRender", at = @At("RETURN"))
    private void recordScaleResult(RenderPassInfo<?> pass, float width, float height, CallbackInfo ci) {
        PinnedBeeRenderScaleProbe.afterScale(pass);
    }
}
