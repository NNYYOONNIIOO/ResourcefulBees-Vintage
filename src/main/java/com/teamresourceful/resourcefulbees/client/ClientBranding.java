package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraftforge.client.resource.ISelectiveResourceReloadListener;
import net.minecraftforge.client.resource.VanillaResourceType;
import net.minecraftforge.fml.common.ModMetadata;

public final class ClientBranding {
    private static final String NAME_KEY = "mod.resourcefulbees.name";

    private ClientBranding() {}

    public static String displayName() {
        return I18n.hasKey(NAME_KEY) ? I18n.format(NAME_KEY) : ResourcefulBees.DEFAULT_DISPLAY_NAME;
    }

    public static void register(ModMetadata metadata) {
        IReloadableResourceManager resources = (IReloadableResourceManager) Minecraft.getMinecraft().getResourceManager();
        // Minecraft registers LanguageManager first; Forge's Mods screen reads metadata.name verbatim.
        ISelectiveResourceReloadListener branding = (manager, includes) -> {
            if (includes.test(VanillaResourceType.LANGUAGES)) metadata.name = displayName();
        };
        resources.registerReloadListener(branding);
    }
}
