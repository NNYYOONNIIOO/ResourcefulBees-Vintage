package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.registry.BreederContent;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import com.teamresourceful.resourcefulbees.registry.BeeconContent;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.item.ItemPollen;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import com.teamresourceful.resourcefulbees.beehouse.BeeHousePart;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.BeeBoxContent;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedHangingSign;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedSign;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedSlab;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import com.teamresourceful.resourcefulbees.registry.CombContent;
import net.minecraft.block.Block;
import com.teamresourceful.resourcefulbees.registry.HiveTools;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyGlassContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import com.teamresourceful.resourcefulbees.registry.SpecialBeeFoodContent;
import net.minecraft.block.BlockDoor;
import net.minecraft.block.BlockFenceGate;
import net.minecraft.block.BlockStandingSign;
import net.minecraft.block.BlockWallSign;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiEditSign;
import net.minecraft.client.renderer.block.statemap.StateMapperBase;
import net.minecraft.client.renderer.block.statemap.StateMap;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import com.teamresourceful.resourcefulbees.registry.WaxedToolContent;
import net.minecraft.client.renderer.block.model.ModelBakery;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.item.Item;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.ColorHandlerEvent;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelDynBucket;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.client.render.RenderSign;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID, value = Side.CLIENT)
public final class LegacyModels {
    private static final ResourceLocation VANILLA_SIGN_TEXTURE = new ResourceLocation("textures/entity/sign.png");
    private static final ResourceLocation WAXED_SIGN_TEXTURE = PortContent.id("textures/entity/signs/waxed.png");

    private LegacyModels() {}

    @SubscribeEvent
    public static void registerModels(ModelRegistryEvent event) {
        for (CombContent comb : PortContent.combs()) {
            boolean catnip = PortContent.id("catnip_honeycomb").equals(comb.definition().itemId());
            modelWithFallback(comb.item(), "honeycomb", catnip);
            if (comb.block() != null) {
                modelWithFallback(Item.getItemFromBlock(comb.block()), "honeycomb_block", catnip);
                if (!catnip) singleModelState(comb.block(), new ModelResourceLocation(PortContent.id("legacy_custom_honeycomb_block"), "normal"));
            }
        }
        SpecialBeeFoodContent.items().forEach(LegacyModels::model);
        ModelResourceLocation eggModel = new ModelResourceLocation(PortContent.id("bee_spawn_egg"), "inventory");
        BeeContent.definitions().forEach(bee -> {
            Item egg = BeeContent.egg(bee.id());
            if (BeeContent.hasBundledType(bee.id())) model(egg);
            else ModelLoader.setCustomModelResourceLocation(egg, 0, eggModel);
        });
        PortContent.upgrades().forEach(LegacyModels::model);
        WaxContent.items().forEach(LegacyModels::model);
        WaxedToolContent.forEachTool(LegacyModels::model);
        for (String slab : new String[] {"waxed_slab", "double_waxed_slab"}) {
            ModelLoader.setCustomStateMapper(WaxContent.block(slab), new StateMap.Builder().ignore(BlockWaxedSlab.VARIANT).build());
        }
        registerWaxDecorationStateMappers();
        registerWaxSignModels();
        registerWaxHangingSignModels();
        for (ApiaryTier tier : ApiaryTier.values()) model(Item.getItemFromBlock(ApiaryContent.apiary(tier)));
        model(ApiaryContent.POLLEN);
        BeekeeperContent.suit().values().forEach(LegacyModels::model);
        machineModel(BeeconContent.BEECON);
        machineModel(ColonyContent.CONTROLLER);
        for (int slot = 0; slot < ColonyContent.upgradeCount(); ++slot) model(ColonyContent.upgrade(slot));
        model(ApiaryContent.POLLEN_UPGRADE);
        model(Item.getItemFromBlock(BreederContent.BREEDER));
        model(BreederContent.TIME_UPGRADE);
        model(Item.getItemFromBlock(FlowHiveContent.FLOW_HIVE));
        ModelLoader.setCustomStateMapper(BeeHouseContent.ROOF, new StateMap.Builder().ignore(BeeHousePart.FACING).build());
        model(HiveTools.scraper());
        model(HiveTools.smoker());
        model(Item.getItemFromBlock(HoneyPotContent.POT));
        model(Item.getItemFromBlock(HoneyGlassContent.BEES));
        model(Item.getItemFromBlock(HoneyGlassContent.PLAYERS));
        model(HoneyPotContent.DIPPER);
        model(Item.getItemFromBlock(GeneratorContent.GENERATOR));
        for (int i = 0; i < 4; i++) model(GeneratorContent.upgrade(i));
        ModelBakery.registerItemVariants(BeeContainers.jar(), PortContent.id("bee_jar"), PortContent.id("bee_jar_filled"));
        model(BeeContainers.jar());
        model(Item.getItemFromBlock(BeeBoxContent.REUSABLE));
        model(Item.getItemFromBlock(BeeBoxContent.TEMPORARY));
        for (HoneyContent.Variant honey : HoneyContent.variants()) {
            if (honey.liquid() != null) {
                singleModelState(honey.liquid(), HoneyFluidModels.map(honey));
                // The Forge model reads our existing fluid capability and clips the real still texture
                // into the native bucket mask/cover. The item and its saved ID are unchanged.
                ModelLoader.setCustomModelResourceLocation(honey.bucket(), 0, ModelDynBucket.LOCATION);
            }
            if (honey.bottle() != null) modelWithFallback(honey.bottle(), "honey_bottle", hasPackagedHoneyModels(honey));
            if (honey.solid() != null) {
                if (hasPackagedHoneyModels(honey)) model(honey.solidItem());
                else {
                    singleModelState(honey.solid(), new ModelResourceLocation(PortContent.id("rainbow_honey_block"), "normal"));
                    modelWithFallback(honey.solidItem(), "honey_block");
                }
            }
        }
        PortContent.nests().forEach(nest -> model(Item.getItemFromBlock(nest)));
        machineModel(CentrifugeContent.CENTRIFUGE);
        machineModel(CentrifugeContent.CRANK);
        model(Item.getItemFromBlock(SolidificationContent.CHAMBER));
        RenderCentrifuge.registerItems();
    }

    private static boolean hasPackagedHoneyModels(HoneyContent.Variant honey) {
        return honey.stem.equals(PortContent.id("honey")) || honey.stem.equals(PortContent.id("rainbow_honey"))
                || honey.stem.equals(PortContent.id("catnip_honey"));
    }

    private static void singleModelState(Block block, ModelResourceLocation model) {
        ModelLoader.setCustomStateMapper(block, new StateMapperBase() {
            @Override protected ModelResourceLocation getModelResourceLocation(IBlockState state) { return model; }
        });
    }

    private static void modelWithFallback(Item item, String fallback) {
        ModelLoader.setCustomModelResourceLocation(item, 0, new ModelResourceLocation(PortContent.id(fallback), "inventory"));
    }

    private static void modelWithFallback(Item item, String fallback, boolean packaged) {
        if (packaged) model(item);
        else modelWithFallback(item, fallback);
    }

    @SubscribeEvent
    public static void colorBlocks(ColorHandlerEvent.Block event) {
        for (HoneyContent.Variant honey : HoneyContent.variants()) {
            if (honey.definition == null) continue;
            if (honey.liquid() != null && HoneyFluidModels.usesAnimatedTint(honey)) {
                event.getBlockColors().registerBlockColorHandler(
                        (state, world, pos, layer) -> layer == 0 ? honey.fluid().getColor() : -1, honey.liquid());
            }
            if (honey.solid() != null) event.getBlockColors().registerBlockColorHandler(
                    (state, world, pos, layer) -> honey.definition.solid.tint.rgb(), honey.solid());
        }
        for (CombContent comb : PortContent.combs()) {
            if (comb.block() != null) event.getBlockColors().registerBlockColorHandler((state, world, pos, layer) ->
                    layer == 0 ? comb.definition().tint().rgb() : -1, comb.block());
        }
    }

    @SubscribeEvent
    public static void colorItems(ColorHandlerEvent.Item event) {
        for (HoneyContent.Variant honey : HoneyContent.variants()) {
            // ModelDynBucket's stock inventory model leaves its fluid layer un-tinted at bake time.
            if (honey.bucket() != null) event.getItemColors().registerItemColorHandler(
                    (stack, layer) -> layer == 1 ? honey.fluid().getColor() : -1, honey.bucket());
            if (honey.definition == null) continue;
            event.getItemColors().registerItemColorHandler((stack, layer) -> layer == 0 ? honey.definition.bottle.tint.rgb() : -1, honey.bottle());
            if (honey.solidItem() != null) event.getItemColors().registerItemColorHandler(
                    (stack, layer) -> honey.definition.solid.tint.rgb(), honey.solidItem());
        }
        event.getItemColors().registerItemColorHandler((stack, layer) -> layer == 1 ? ItemBeeJar.tint(stack) : -1, BeeContainers.jar());
        event.getItemColors().registerItemColorHandler(ItemPollen::color, ApiaryContent.POLLEN);
        for (CombContent comb : PortContent.combs()) {
            event.getItemColors().registerItemColorHandler((stack, layer) -> layer == 0 ? comb.definition().tint().rgb() : -1, comb.item());
            if (comb.block() != null) event.getItemColors().registerItemColorHandler((stack, layer) ->
                    layer == 0 ? comb.definition().tint().rgb() : -1, Item.getItemFromBlock(comb.block()));
        }
        BeeContent.definitions().forEach(bee -> event.getItemColors().registerItemColorHandler((stack, layer) ->
                layer == 0 ? bee.eggColor() : -1, BeeContent.egg(bee.id())));
    }

    private static void machineModel(Block block) {
        model(Item.getItemFromBlock(block));
        ModelLoader.setCustomStateMapper(block, new StateMapperBase() {
            @Override protected ModelResourceLocation getModelResourceLocation(IBlockState state) {
                return new ModelResourceLocation(block.getRegistryName(), "normal");
            }
        });
    }

    static void registerWaxDecorationStateMappers() {
        ModelLoader.setCustomStateMapper(WaxContent.block("waxed_fence"),
                new StateMap.Builder().ignore(WaterloggedBlockApi.UNIVERSAL_WATERLOGGED).build());
        ModelLoader.setCustomStateMapper(WaxContent.block("waxed_fence_gate"),
                new StateMap.Builder().ignore(BlockFenceGate.POWERED).build());
        ModelLoader.setCustomStateMapper(WaxContent.block("waxed_door"),
                new StateMap.Builder().ignore(BlockDoor.POWERED).build());
        ModelLoader.setCustomStateMapper(WaxContent.block("waxed_trapdoor"),
                new StateMap.Builder().ignore(WaterloggedBlockApi.UNIVERSAL_WATERLOGGED).build());
    }

    private static void registerWaxSignModels() {
        registerWaxSignStateMappers();
        // FFD 9678659 handles non-vanilla standing signs, text and breaking. Swap just the board skin.
        ClientRegistry.bindTileEntitySpecialRenderer(BlockWaxedSign.Tile.class, new RenderSign() {
            @Override protected void bindTexture(ResourceLocation texture) {
                super.bindTexture(waxSignTexture(texture));
            }
        });
    }

    static void registerWaxSignStateMappers() {
        ModelLoader.setCustomStateMapper(WaxContent.block("waxed_sign"),
                new StateMap.Builder().ignore(BlockStandingSign.ROTATION, WaterloggedBlockApi.UNIVERSAL_WATERLOGGED).build());
        ModelLoader.setCustomStateMapper(WaxContent.block("waxed_wall_sign"),
                new StateMap.Builder().ignore(BlockWallSign.FACING, WaterloggedBlockApi.UNIVERSAL_WATERLOGGED).build());
    }

    private static void registerWaxHangingSignModels() {
        for (String id : new String[] {"waxed_hanging_sign", "waxed_wall_hanging_sign"}) {
            ModelLoader.setCustomStateMapper(WaxContent.block(id),
                    new StateMap.Builder().ignore(WaterloggedBlockApi.UNIVERSAL_WATERLOGGED).build());
        }
        ClientRegistry.bindTileEntitySpecialRenderer(BlockWaxedHangingSign.Tile.class, new RenderWaxedHangingSign());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void openWaxedHangingSignEditor(GuiOpenEvent event) {
        if (!(event.getGui() instanceof GuiEditSign)) return;
        // Same SRG field used by FFD's generic replacement. Ours must run before it and only on our own tile.
        TileEntitySign sign = ObfuscationReflectionHelper.getPrivateValue(GuiEditSign.class,
                (GuiEditSign) event.getGui(), "field_146848_f");
        Minecraft mc = Minecraft.getMinecraft();
        if (!(sign instanceof BlockWaxedHangingSign.Tile) || mc.player == null || mc.world == null) return;
        IBlockState state = mc.world.getBlockState(sign.getPos());
        if (!(state.getBlock() instanceof BlockWaxedHangingSign)) return;
        boolean back = ((BlockWaxedHangingSign) state.getBlock()).isBackSide(state, sign.getPos(), mc.player.posX, mc.player.posZ);
        event.setGui(new GuiWaxedHangingSign((BlockWaxedHangingSign.Tile) sign, back));
    }

    static ResourceLocation waxSignTexture(ResourceLocation texture) {
        return VANILLA_SIGN_TEXTURE.equals(texture) ? WAXED_SIGN_TEXTURE : texture;
    }

    private static void model(Item item) {
        ModelLoader.setCustomModelResourceLocation(item, 0, new ModelResourceLocation(item.getRegistryName(), "inventory"));
    }
}
