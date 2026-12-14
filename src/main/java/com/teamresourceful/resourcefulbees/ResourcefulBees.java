package com.teamresourceful.resourcefulbees;

import com.teamresourceful.resourcefulbees.commands.ResourcefulBeesCommand;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.CreativeMachineContent;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.CraftTweakerRecipeOverrides;
import com.teamresourceful.resourcefulbees.data.MachineRecipeRuntime;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.network.PortGui;
import com.teamresourceful.resourcefulbees.registry.BeeBoxContent;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork;
import com.teamresourceful.resourcefulbees.locator.BeeLocatorNetwork;
import com.teamresourceful.resourcefulbees.proxy.CommonProxy;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.HiveTools;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyGlassContent;
import com.teamresourceful.resourcefulbees.registry.BeeconContent;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.SidedProxy;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerAboutToStartEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppedEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.fml.common.network.NetworkRegistry;

import java.io.File;
import java.io.IOException;
import java.util.Objects;
import java.util.stream.Collectors;

@Mod(modid = ResourcefulBees.MOD_ID, name = ResourcefulBees.DEFAULT_DISPLAY_NAME, useMetadata = true,
        acceptedMinecraftVersions = "[1.12.2]",
        dependencies = "required-after:forge@[14.23.5.2859,);required-after:"
                + ResourcefulBees.FFD_MOD_ID + "@[1.7.1,)")
public final class ResourcefulBees {
    public static final String MOD_ID = "resourcefulbees";
    public static final String DEFAULT_DISPLAY_NAME = "Resourceful Bees: Vintage";
    public static final String FFD_MOD_ID = "farmers_future_delight";

    public ResourcefulBees() {
        // JEI 4 resolves fluid clicks through Forge's universal bucket, enabled before preInit.
        FluidRegistry.enableUniversalBucket();
    }

    @SidedProxy(clientSide = "com.teamresourceful.resourcefulbees.proxy.ClientProxy",
            serverSide = "com.teamresourceful.resourcefulbees.proxy.CommonProxy")
    public static CommonProxy proxy;
    private static BundledDefaults bundledDefaults;

    public static BundledDefaults defaults() {
        if (bundledDefaults == null) {
            throw new IllegalStateException("Bundled defaults are not loaded yet");
        }
        return bundledDefaults;
    }

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) throws IOException {
        bundledDefaults = BundledDefaults.loadStartup(event.getModConfigurationDirectory().toPath().resolve(MOD_ID),
                PortConfig.generateDefaults, PortConfig.enableDevBees, PortConfig.enableSupporterBees,
                Loader.instance().getActiveModList().stream().map(ModContainer::getSource).filter(Objects::nonNull)
                        .map(File::toPath).collect(Collectors.toList()));
        CraftTweakerRecipeOverrides.configure(event.getModConfigurationDirectory().toPath().resolve(MOD_ID));
        BeeContent.load(bundledDefaults);
        HoneyContent.load(bundledDefaults);
        proxy.registerClientBranding(event.getModMetadata());
        proxy.registerEntityRenderers();
        PortNetwork.register();
        ColonyNetwork.register();
        BeeLocatorNetwork.register();
        BeeBoxContent.registerTile();
        CentrifugeContent.registerTiles();
        SolidificationContent.registerTile();
        HoneyPotContent.registerTile();
        GeneratorContent.registerTile();
        ApiaryContent.registerTile();
        BreederContent.registerTile();
        FlowHiveContent.registerTile();
        BeeconContent.registerTile();
        ColonyContent.registerTile();
        CreativeMachineContent.registerTiles();
        NetworkRegistry.INSTANCE.registerGuiHandler(this, new PortGui());
        GameRegistry.registerTileEntity(TileResourcefulNest.class, PortContent.id("tiered_beehive"));
        event.getModLog().info("Loaded startup definitions: {} bees, {} honeys, {} honeycombs, {} traits",
                bundledDefaults.ids(BundledDefaults.Kind.BEE).size(), bundledDefaults.ids(BundledDefaults.Kind.HONEY).size(),
                bundledDefaults.ids(BundledDefaults.Kind.HONEYCOMB).size(), bundledDefaults.ids(BundledDefaults.Kind.TRAIT).size());
        String dependencyVersion = Loader.instance().getIndexedModList().get(FFD_MOD_ID).getVersion();
        event.getModLog().info("{} initialized with Farmer's Future Delight {}", DEFAULT_DISPLAY_NAME, dependencyVersion);
    }

    @Mod.EventHandler
    public void serverAboutToStart(FMLServerAboutToStartEvent event) throws IOException {
        BeeTraitRuntime.startWorldgen(event.getServer());
    }

    @Mod.EventHandler
    public void serverStarting(FMLServerStartingEvent event) throws IOException {
        BeeTraitRuntime.start(event.getServer());
        event.registerServerCommand(new ResourcefulBeesCommand());
    }

    @Mod.EventHandler
    public void serverStopped(FMLServerStoppedEvent event) { BeeTraitRuntime.stop(); }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) throws IOException {
        PortContent.loadCombVariations(bundledDefaults);
        MachineRecipeRuntime.initialize();
        HoneyGlassContent.registerIngredients();
        CalmingContent.brewing();
        SolidificationContent.registerRecipeMaterials();
        HiveTools.registerDispenserBehaviors();
    }
}
