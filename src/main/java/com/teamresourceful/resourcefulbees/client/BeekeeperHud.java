package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.potion.PotionEffect;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID, value = Side.CLIENT)
public final class BeekeeperHud {
    private BeekeeperHud() {}

    @SubscribeEvent public static void renderResolve(RenderGameOverlayEvent.Post event) {
        if (event.getType() != RenderGameOverlayEvent.ElementType.POTION_ICONS) return;
        Minecraft client = Minecraft.getMinecraft();
        if (client.player == null) return;
        PotionEffect resolve = client.player.getActivePotionEffect(BeekeeperContent.RESOLVE);
        // Unlike 26.3, 1.12 has only one flag for particles and the HUD icon.
        if (resolve == null || resolve.doesShowParticles()) return;
        int beneficial = 0;
        for (PotionEffect effect : client.player.getActivePotionEffects()) {
            if (effect.doesShowParticles() && effect.getPotion().isBeneficial() && effect.getPotion().shouldRenderHUD(effect)) beneficial++;
        }
        int x = event.getResolution().getScaledWidth() - 25 * (beneficial + 1);
        int y = client.isDemo() ? 16 : 1;
        GlStateManager.enableBlend();
        GlStateManager.color(1F, 1F, 1F, 1F);
        client.getTextureManager().bindTexture(GuiContainer.INVENTORY_BACKGROUND);
        client.ingameGUI.drawTexturedModalRect(x, y, 141, 166, 24, 24);
        BeekeeperContent.RESOLVE.renderHUDEffect(resolve, client.ingameGUI, x, y, 0F, 1F);
    }
}
