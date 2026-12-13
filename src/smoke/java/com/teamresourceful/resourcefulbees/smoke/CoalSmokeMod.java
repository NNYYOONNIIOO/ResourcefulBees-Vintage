package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.beepedia.BeepediaContent;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.entity.BeeFlightChecks;
import com.teamresourceful.resourcefulbees.entity.EntityCoalBee;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.CombContent;
import com.teamresourceful.resourcefulbees.registry.HiveTools;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.tile.TileEntityBeehive;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.UUID;

/** Opt-in integration fixture. Only the development run's additional smoke source set loads this mod. */
@Mod(modid = "rbcoal_smoke", name = "Resourceful Bees Coal Smoke", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight", clientSideOnly = true)
public final class CoalSmokeMod {
    private final long deadline = System.nanoTime() + 720_000_000_000L;
    private volatile boolean launching;
    private volatile String result;
    private int stage;
    private int ticks;
    private BlockPos origin;
    private BlockPos flower;
    private BlockPos home;
    private UUID coalBee;
    private BeeBreedingChecks breeding;
    private BeeJarChecks jars;
    private BeeBoxChecks boxes;
    private volatile HoneyPotChecks honeyPot;
    private volatile GeneratorChecks generator;
    private volatile ApiaryChecks apiary;
    private volatile BreederChecks breeder;
    private volatile BeeconChecks beecon;
    private volatile DipperLogisticsChecks dipperLogistics;
    private volatile ColonyMenuChecks colonyMenu;
    private CourierRosterChecks courierRoster;
    private CourierFlightChecks courierFlight;
    private FlowHiveChecks flowHive;
    private MutationChecks mutations;
    private final BeekeeperChecks beekeeper = new BeekeeperChecks();
    private final BeepediaCommandChecks discovery = new BeepediaCommandChecks();
    private final BeepediaBookChecks book = new BeepediaBookChecks();
    private final BeepediaSidebarChecks sidebar = Boolean.getBoolean("resourcefulbees.smoke.beepediaSidebar")
            ? new BeepediaSidebarChecks() : null;
    private volatile CentrifugeChecks centrifuge;
    private volatile SolidificationChecks solidification;
    private final WorldPersistenceChecks persistence = System.getProperty(WorldPersistenceChecks.MODE) == null
            ? null : new WorldPersistenceChecks(System.getProperty(WorldPersistenceChecks.MODE));

    private final LocalBeeChecks localBees = System.getProperty(LocalBeeChecks.MODE) == null
            ? null : new LocalBeeChecks(System.getProperty(LocalBeeChecks.MODE));

    private final BeeFeedWorldTagChecks worldFeedTags = Boolean.getBoolean(BeeFeedWorldTagChecks.MODE)
            ? new BeeFeedWorldTagChecks() : null;

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        if (Boolean.getBoolean(BeeconClientLocaleProbe.MODE)) {
            MinecraftForge.EVENT_BUS.register(new BeeconClientLocaleProbe());
            return;
        }
        if (worldFeedTags != null) MinecraftForge.EVENT_BUS.register(worldFeedTags);
        else if (!BeepediaBookChecks.ZH_CN_ONLY) {
            DipperLogisticsChecks.registerFixture();
            CourierFlightChecks.registerFixture();
        }
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft client = Minecraft.getMinecraft();
        if (result == null) {
            try {
                if (BeepediaBookChecks.ZH_CN_ONLY) book.observe(client);
                else if (worldFeedTags != null) {
                    if (worldFeedTags.observe(client)) result = "PASS";
                } else if (persistence != null) persistence.observe(client);
                else if (localBees != null) {
                    localBees.observe(client);
                    if (localBees.passedAfterDisconnect()) {
                        FMLLog.log.info("[trait reload smoke] PASS: client applied both snapshots, Beepedia updated, and disconnect cleared the data");
                        result = "PASS";
                    }
                }
                else {
                    discovery.observe(client);
                    if (Boolean.getBoolean("resourcefulbees.smoke.beepediaOnly")) {
                        if (sidebar != null) sidebar.observe(client); else book.observe(client);
                    }
                }
            } catch (Exception ex) { fail(ex); }
        }
        DipperLogisticsChecks dipper = dipperLogistics;
        if (result == null && dipper != null) {
            try { dipper.clientTick(client); } catch (RuntimeException ex) { fail(ex); }
        }
        ColonyMenuChecks colony = colonyMenu;
        if (result == null && colony != null) {
            try { colony.clientTick(client); } catch (RuntimeException ex) { fail(ex); }
        }
        CentrifugeChecks machine = centrifuge;
        if (result == null && machine != null) {
            try {
                machine.clientTick(client);
                beekeeper.clientTick(client);
                SolidificationChecks chamber = solidification;
                if (chamber != null) chamber.clientTick(client);
                HoneyPotChecks pot = honeyPot;
                if (pot != null) pot.clientTick(client);
                GeneratorChecks gen = generator;
                if (gen != null) gen.clientTick(client);
                ApiaryChecks apiaryChecks = apiary;
                if (apiaryChecks != null) apiaryChecks.clientTick(client);
                BreederChecks breederChecks = breeder;
                if (breederChecks != null) breederChecks.clientTick(client);
                BeeconChecks beeconChecks = beecon;
                if (beeconChecks != null) beeconChecks.clientTick(client);
            } catch (RuntimeException ex) { fail(ex); }
        }
        if (result == null && System.nanoTime() - deadline >= 0) fail(new IllegalStateException("Smoke scenario timed out"));
        if (result != null) {
            if (worldFeedTags != null && !"PASS".equals(result)) {
                try { worldFeedTags.abort(client); }
                catch (Exception ex) { FMLLog.log.error("[bee feed world tags] could not clean up", ex); }
            }
            try {
                Files.write(Paths.get("coal-smoke-result.txt"), (result + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (IOException ex) {
                FMLLog.log.error("[coal smoke] could not write result", ex);
            }
            MinecraftForge.EVENT_BUS.unregister(this);
            if (worldFeedTags != null) MinecraftForge.EVENT_BUS.unregister(worldFeedTags);
            client.shutdown();
        } else if (launching && client.world != null && client.currentScreen instanceof GuiIngameMenu) {
            // This isolated fixture must keep ticking even if the window opens the pause menu.
            client.displayGuiScreen(null);
        } else if (!launching && client.currentScreen instanceof GuiMainMenu) {
            try {
                if (!BeepediaBookChecks.ZH_CN_ONLY && worldFeedTags == null && persistence == null && localBees == null) checkModels(client);
                launching = true;
                client.gameSettings.pauseOnLostFocus = false;
                client.gameSettings.renderDistanceChunks = 4;
                if (worldFeedTags != null) worldFeedTags.launch(client);
                else if (persistence != null) persistence.launch(client);
                else if (localBees != null) localBees.launch(client);
                else {
                    String name = "CoalSmoke-" + System.currentTimeMillis();
                    client.launchIntegratedServer(name, name,
                            new WorldSettings(9678659, GameType.CREATIVE, false, false, WorldType.FLAT).enableCommands());
                }
            } catch (Exception ex) {
                fail(ex);
            }
        }
    }

    private static void checkModels(Minecraft client) throws IOException {
        ItemNameChecks.verify();
        for (String path : new String[] {"sculk", "sculk_catalyst", "sculk_vein", "sculk_sensor", "sculk_shrieker", "calibrated_sculk_sensor"}) {
            require(ForgeRegistries.BLOCKS.containsKey(new ResourceLocation("farmers_future_delight", path)), "Pinned FFD did not register " + path);
        }
        for (String path : new String[] {"meadow", "grove"}) {
            require(ForgeRegistries.BIOMES.containsKey(new ResourceLocation("farmers_future_delight", path)), "Pinned FFD did not register " + path);
        }
        FMLLog.log.info("[coal smoke] Verified the native FFD sculk family and mountain biome IDs");
        ModelManager models = client.getRenderItem().getItemModelMesher().getModelManager();
        CentrifugeChecks.models(client);
        SolidificationChecks.models(client);
        BeeBoxChecks.models(client);
        HoneyPotChecks.models(client);
        GeneratorChecks.models(client);
        ApiaryChecks.models(client);
        BreederChecks.models(client);
        FlowHiveChecks.models(client);
        CreativeMachineChecks.models(client);
        MutationChecks.models(client);
        BeekeeperChecks.models(client);
        BeeconChecks.models(client);
        BeeContent.definitions().forEach(bee -> require(client.getRenderItem().getItemModelMesher()
                .getItemModel(new ItemStack(BeeContent.egg(bee.id()))) != models.getMissingModel(), "Missing egg model for " + bee.id()));
        WaxContent.items().forEach(item -> assertItemModel(client, models, item));
        WaxShapeChecks.models(client);
        assertModel(models, HiveTools.scraper());
        assertModel(models, HiveTools.smoker());
        assertModel(models, BeeContainers.jar());
        require(models.getModel(new ModelResourceLocation(PortContent.id("bee_jar_filled"), "inventory")) != models.getMissingModel(),
                "Filled bee jar model is missing");
        for (HoneyContent.Variant honey : HoneyContent.variants()) {
            if (honey.liquid() != null) {
                checkBucketModel(client, models, honey);
                IBakedModel fluid = client.getBlockRendererDispatcher().getModelForState(honey.liquid().getDefaultState());
                require(fluid != models.getMissingModel() && fluid.getParticleTexture().getIconName().equals(honey.fluid().getStill().toString()),
                        "Missing or wrong honey fluid model " + honey.stem + ": " + fluid.getParticleTexture().getIconName());
            }
            if (honey.bottle() != null) assertItemModel(client, models, honey.bottle());
            if (honey.solid() != null) {
                assertItemModel(client, models, honey.solidItem());
                require(client.getBlockRendererDispatcher().getModelForState(honey.solid().getDefaultState()) != models.getMissingModel(),
                        "Missing solid honey model");
            }
        }
        PortContent.upgrades().forEach(item -> assertModel(models, item));
        int expectedCombs = PortConfig.enableDevBees ? 19 : 17;
        require(PortContent.combs().size() == expectedCombs, "Wrong number of real honeycomb variations");
        for (String food : new String[]{"oreo_cookie", "strawbeerry_milkshake"}) {
            ResourceLocation key = PortContent.id(food);
            Item item = ForgeRegistries.ITEMS.getValue(key);
            require(item != null && key.equals(item.getRegistryName()), "Missing original food " + key);
            assertModel(models, item);
        }
        for (CombContent comb : PortContent.combs()) {
            Item item = comb.item();
            Item blockItem = Item.getItemFromBlock(comb.block());
            assertItemModel(client, models, item);
            assertItemModel(client, models, blockItem);
            require(client.getBlockRendererDispatcher().getModelForState(comb.block().getDefaultState()) != models.getMissingModel(),
                    "Missing block model for " + comb.block().getRegistryName());
            assertCraft(item, 4);
            assertCraft(blockItem, 1);
        }
        require(PortContent.nests().size() == 68, "Not all original nest blocks were registered");
        for (BlockResourcefulNest hive : PortContent.nests()) {
            assertModel(models, Item.getItemFromBlock(hive));
            for (EnumFacing facing : EnumFacing.Plane.HORIZONTAL.facings()) {
                IBlockState orientation = hive.getDefaultState().withProperty(BlockResourcefulNest.FACING, facing);
                require(hive.getStateFromMeta(hive.getMetaFromState(orientation)) == orientation,
                        "Invalid nest facing metadata for " + orientation);
                for (int honey = 0; honey <= 5; honey++) {
                    IBlockState state = hive.getDefaultState().withProperty(BlockResourcefulNest.FACING, facing)
                            .withProperty(BlockResourcefulNest.HONEY_LEVEL, honey);
                    require(client.getBlockRendererDispatcher().getModelForState(state) != models.getMissingModel(),
                            "Missing model for " + state);
                }
            }
        }
        for (ResourceLocation bookId : new ResourceLocation[]{BeepediaContent.SURVIVAL, BeepediaContent.CREATIVE}) {
            Item book = ForgeRegistries.ITEMS.getValue(bookId);
            require(book != null && bookId.equals(book.getRegistryName()), "Missing Beepedia item " + bookId);
            assertModel(models, book);
        }
        BeeContent.forEachType((id, discriminator, type) -> require(
                client.getRenderManager().getEntityClassRenderObject(type).getClass().getSimpleName().equals("RenderResourcefulBee"),
                "Bee is not using its own renderer: " + id));
        FMLLog.log.info("[coal smoke] Verified comb items and recipes, all 1,632 nest states, and {} bee egg models/renderers", BeeContent.definitions().size());
    }

    private static void checkBucketModel(Minecraft client, ModelManager models, HoneyContent.Variant honey) {
        Item bucket = honey.bucket();
        assertItemModel(client, models, bucket);
        ItemStack stack = new ItemStack(bucket);
        // The native Forge bucket chooses its mask and fluid sprite from the actual filled stack.
        IBakedModel filled = client.getRenderItem().getItemModelWithOverrides(stack, client.world, client.player);
        List<BakedQuad> quads = filled.getQuads(null, null, 0);
        require(hasLayer(quads, 0, "forge:items/bucket_base"), "Missing Forge bucket body for " + bucket.getRegistryName());
        require(hasLayer(quads, 1, honey.fluid().getStill().toString()), "Missing honey still layer for " + bucket.getRegistryName());
        require(hasLayer(quads, 2, "forge:items/bucket_cover"), "Missing Forge bucket cover for " + bucket.getRegistryName());
        int tint = client.getItemColors().colorMultiplier(stack, 1);
        boolean correctTint = honey.definition == null ? tint == -1 : honey.definition.liquid.tint.animated()
                ? (tint >>> 24) == 0xff : (tint & 0xffffff) == honey.definition.liquid.tint.rgb();
        require(client.getItemColors().colorMultiplier(stack, 0) == -1 && correctTint
                        && client.getItemColors().colorMultiplier(stack, 2) == -1,
                "Wrong base, fluid or cover tint for " + bucket.getRegistryName());
    }

    private static boolean hasLayer(List<BakedQuad> quads, int tintIndex, String sprite) {
        return quads.stream().anyMatch(quad -> quad.getTintIndex() == tintIndex && sprite.equals(quad.getSprite().getIconName()));
    }

    private static void assertCraft(Item item, int count) {
        ResourceLocation id = PortContent.id("crafting/" + item.getRegistryName().getResourcePath());
        IRecipe recipe = ForgeRegistries.RECIPES.getValue(id);
        require(recipe != null && recipe.getRecipeOutput().getItem() == item && recipe.getRecipeOutput().getCount() == count,
                "Missing or wrong crafting result for " + id);
    }

    private static IBakedModel assertItemModel(Minecraft client, ModelManager models, Item item) {
        IBakedModel model = client.getRenderItem().getItemModelMesher().getItemModel(new ItemStack(item));
        require(model != models.getMissingModel(), "Missing inventory model for " + item.getRegistryName());
        return model;
    }

    private static void assertModel(ModelManager models, Item item) {
        require(models.getModel(new ModelResourceLocation(item.getRegistryName(), "inventory")) != models.getMissingModel(),
                "Missing inventory model for " + item.getRegistryName());
    }

    @SubscribeEvent
    public void worldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !launching || result != null || !(event.world instanceof WorldServer)
                || event.world.provider.getDimension() != 0 || event.world.playerEntities.isEmpty()) return;
        WorldServer world = (WorldServer) event.world;
        EntityPlayerMP player = (EntityPlayerMP) world.playerEntities.get(0);
        try {
            if (BeepediaBookChecks.ZH_CN_ONLY) {
                if (book.verify(world, player)) result = "PASS";
                return;
            }
            if (worldFeedTags != null) {
                worldFeedTags.tick(world, player);
                return;
            }
            if (persistence != null) {
                if (persistence.tick(world, player)) result = "PASS";
                return;
            }
            if (localBees != null) {
                if (localBees.tick(world, player)) result = "PASS";
                return;
            }
            if (Boolean.getBoolean("resourcefulbees.smoke.beepediaOnly")) {
                discovery.verify(world, player);
                if (discovery.isComplete() && (sidebar == null ? book.verify(world, player) : sidebar.verify(world, player))) result = "PASS";
                return;
            }
            if (Boolean.getBoolean("resourcefulbees.smoke.logisticsOnly")) {
                if (dipperLogistics == null) {
                    BlockPos base = new BlockPos(player.posX, 78, player.posZ);
                    CourierTransferChecks.verify(world, base);
                    ColonyControllerChecks.verify(world, player, base.up(16));
                    DipperLogisticsChecks.verifySingle(world, player, base.up(20));
                    dipperLogistics = new DipperLogisticsChecks(world, player, base.up(24));
                } else if (colonyMenu == null) {
                    if (dipperLogistics.tick(player)) colonyMenu = new ColonyMenuChecks(world, player, new BlockPos(player.posX, 112, player.posZ));
                } else if (courierRoster == null) {
                    if (colonyMenu.tick(player)) courierRoster = new CourierRosterChecks(world, player, new BlockPos(player.posX, 146, player.posZ));
                } else if (courierFlight == null) {
                    if (courierRoster.tick()) courierFlight = new CourierFlightChecks(world, new BlockPos(player.posX, 183, player.posZ));
                } else if (courierFlight.tick()) result = "PASS";
                return;
            }
            discovery.verify(world, player);
            if (breeding != null) breeding.tick(world, player);
            if (jars != null) jars.tick(world, player);
            if (boxes != null) boxes.tick(world, player);
            if (honeyPot != null) honeyPot.tick(world, player);
            if (generator != null) generator.tick(world, player, honeyPot.isComplete());
            if (apiary != null) apiary.tick(world, player, generator.isComplete());
            if (breeder != null) breeder.tick(world, player, apiary.isGuiComplete());
            if (beecon != null) beecon.tick(world, player, breeder.isComplete());
            if (flowHive != null) flowHive.tick(world);
            if (mutations != null) mutations.tick(world);
            if (stage != 0) beekeeper.tick(world, player);
            if (centrifuge != null) centrifuge.tick(world, player);
            switch (stage) {
                case 0: setUp(world, player); break;
                case 1: waitForNaturalPollination(world); break;
                case 2: waitForFirstDelivery(world); break;
                case 3: waitForHarvest(world, player); break;
                case 4: waitForSolidification(world, player); break;
                default: throw new IllegalStateException("Unexpected test stage " + stage);
            }
        } catch (Exception ex) {
            fail(ex);
        }
    }

    private void setUp(WorldServer world, EntityPlayerMP player) {
        world.setWorldTime(1000);
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        origin = new BlockPos(player.posX, 64, player.posZ);
        NestProgressionChecks.verify(world, player, origin.add(8, 2, 0));
        WaxShapeChecks.verify(world, player, origin.add(8, 2, -4));
        BeeCatalogChecks.verify(world, player, origin.add(9, 2, 0));
        breeding = new BeeBreedingChecks(world, player, origin.add(16, 0, 0));
        HiveToolChecks.verify(world, player, origin.add(24, 2, 0));
        jars = new BeeJarChecks(world, player, origin.add(-12, 2, 0));
        boxes = new BeeBoxChecks(world, player, origin.add(-12, 2, 8));
        HoneyChecks.verify(world, player, origin.add(-24, 2, 0));
        honeyPot = new HoneyPotChecks(world, player, origin.add(2, 1, -8));
        generator = new GeneratorChecks(world, player, origin.add(3, 1, -8));
        centrifuge = new CentrifugeChecks(world, player, origin.add(0, 1, -8));
        solidification = new SolidificationChecks(world, player, origin.add(1, 1, -8));
        // Keep the natural apiary arena beyond the 20-block hive search of every other fixture.
        apiary = new ApiaryChecks(world, player, origin.add(5, 1, -9), origin.add(-25, 0, -36));
        breeder = new BreederChecks(world, player, origin.add(-2, 1, -9));
        flowHive = new FlowHiveChecks(world, player, origin.add(-5, 1, -10), origin.add(-24, 0, 36));
        CreativeMachineChecks.verify(world, origin.add(0, 2, -15));
        BeeCombatChecks.verify(world, player, origin.add(16, 3, -1));
        BeeFlightChecks.verify(world, player, origin.add(20, 10, -8));
        CourierTransferChecks.verify(world, origin.add(12, 20, -10));
        ColonyControllerChecks.verify(world, player, origin.add(12, 36, -10));
        DipperLogisticsChecks.verifySingle(world, player, origin.add(12, 40, -10));
        beecon = new BeeconChecks(world, player, origin.add(-6, 3, -17), origin.add(-2, 1, -6));
        mutations = new MutationChecks(world, player, origin.add(12, 2, 12), origin.add(30, 1, 30));
        flower = origin.add(2, 1, 0);
        home = origin.add(-2, 1, 0);
        for (BlockPos pos : BlockPos.getAllInBox(origin.add(-4, 0, -3), origin.add(4, 5, 3))) {
            int x = pos.getX() - origin.getX(), y = pos.getY() - origin.getY(), z = pos.getZ() - origin.getZ();
            if (Math.abs(x) == 4 || Math.abs(z) == 3 || y == 0 || y == 5) world.setBlockState(pos, Blocks.GLASS.getDefaultState());
        }
        world.setBlockState(flower, Blocks.COAL_BLOCK.getDefaultState());
        world.setBlockState(home, PortContent.nest(NestMaterial.OAK, HiveTier.ONE).getDefaultState());
        world.setBlockState(origin.add(0, 0, -6), Blocks.GLASS.getDefaultState());
        player.connection.setPlayerLocation(origin.getX() + 0.5, origin.getY() + 1, origin.getZ() - 5.5, 0, 0);

        BlockPos vanillaPos = origin.add(12, 1, 0);
        Block ffdHive = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("farmers_future_delight", "beehive"));
        require(ffdHive != null && ffdHive != Blocks.AIR, "Missing FFD beehive ID");
        world.setBlockState(vanillaPos, ffdHive.getDefaultState());
        require(world.getTileEntity(vanillaPos) instanceof TileEntityBeehive, "FFD tile no longer coexists");
        Entity nativeBee = EntityList.createEntityByIDFromName(new ResourceLocation("farmers_future_delight", "bee"), world);
        require(nativeBee != null && nativeBee.getClass() == EntityBee.class, "Wrong FFD entity class or ID");
        nativeBee.setPosition(vanillaPos.getX(), vanillaPos.getY() + 1.0, vanillaPos.getZ());
        ((EntityBee) nativeBee).setNoAI(true);
        require(world.spawnEntity(nativeBee), "Could not spawn FFD bee next to its hive");

        ItemStack egg = new ItemStack(PortContent.coalEgg());
        egg.setStackDisplayName("Coal Smoke Bee");
        player.setHeldItem(EnumHand.MAIN_HAND, egg);
        require(egg.getItem().onItemUse(player, world, flower, EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 1F, 0.5F)
                == EnumActionResult.SUCCESS, "Coal spawn egg failed");
        List<EntityCoalBee> bees = world.getEntitiesWithinAABB(EntityCoalBee.class, area());
        require(bees.size() == 1, "Expected exactly one Coal Bee from the egg");
        coalBee = bees.get(0).getUniqueID();
        stage = 1;
        FMLLog.log.info("[coal smoke] Coal Bee spawn egg and native FFD bee/hive coexist; waiting for natural pollination");
    }

    private void waitForNaturalPollination(WorldServer world) throws IOException {
        if (ticks == 20) centrifuge.requestGui(world, (EntityPlayerMP) world.playerEntities.get(0));
        TileResourcefulNest tile = nest(world);
        NBTTagCompound written = tile.writeToNBT(new NBTTagCompound());
        NBTTagList bees = written.getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        if (bees.tagCount() == 0) {
            if (++ticks > 2000) {
                Entity bee = world.getEntityFromUuid(coalBee);
                throw new IllegalStateException("Coal Bee failed to pollinate/enter the hive: "
                        + (bee == null ? "missing" : bee.writeToNBT(new NBTTagCompound())));
            }
            return;
        }
        NBTTagCompound entry = bees.getCompoundTagAt(0);
        NBTTagCompound data = entry.getCompoundTag("EntityData");
        require(data.getBoolean("HasNectar"), "Coal Bee entered without naturally gathering nectar");
        require(data.getUniqueId("UUID").equals(coalBee), "Hive lost the egg-spawned bee's UUID");
        require(entry.getInteger("MinOccupationTicks") == 1200, "Mismatched upstream tier-one occupation threshold");
        if (entry.getInteger("TicksInHive") < 200) return;
        // Round-trip the real tile snapshot through compressed NBT and reinstall it in the world.
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CompressedStreamTools.writeCompressed(written, bytes);
        TileEntity restored = TileEntity.create(world, CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray())));
        require(restored instanceof TileResourcefulNest, "Tile type missing after NBT round-trip");
        world.removeTileEntity(home);
        world.setTileEntity(home, restored);
        ticks = 0;
        stage = 2;
        FMLLog.log.info("[coal smoke] Natural nectar stored in hive with correct UUID and progress; restored the tile from NBT");
    }

    private void waitForFirstDelivery(WorldServer world) {
        if (nest(world).honeyLevel() == 0) {
            require(++ticks <= 620, "Restored hive did not release/deliver");
            return;
        }
        Entity released = world.getEntityFromUuid(coalBee);
        require(released instanceof EntityCoalBee && !((EntityCoalBee) released).hasNectar(), "Wrong bee or nectar flag after release");
        require("Coal Smoke Bee".equals(released.getCustomNameTag()), "Custom name did not survive storage");
        ticks = 0;
        stage = 3;
        FMLLog.log.info("[coal smoke] Restored bee left the nest and produced its first coal comb; filling naturally");
    }

    private void waitForHarvest(WorldServer world, EntityPlayerMP player) {
        if (nest(world).honeyLevel() != 5) {
            require(++ticks <= 5200, "Bee did not fill the hive through repeated natural pollination");
            return;
        }
        IBlockState state = world.getBlockState(home);
        require(state.getBlock().getComparatorInputOverride(state, world, home) == 5, "Comparator does not see a full nest");
        ItemStack shears = new ItemStack(Items.SHEARS);
        player.setHeldItem(EnumHand.MAIN_HAND, shears);
        require(state.getBlock().onBlockActivated(world, home, state, player, EnumHand.MAIN_HAND, EnumFacing.NORTH, 0.5F, 0.5F, 0.5F),
                "Shears failed to harvest a full hive");
        int combs = world.getEntitiesWithinAABB(EntityItem.class, area()).stream().filter(e -> e.getItem().getItem() == PortContent.coalComb())
                .mapToInt(e -> e.getItem().getCount()).sum();
        require(combs == 4 && nest(world).honeyLevel() == 0, "Tier-one harvest did not drop exactly four coal combs and reset");
        require(breeding.isComplete(), "Cross-breeding checks were not completed");
        require(jars.isComplete(), "Bee jar checks were not completed");
        require(boxes.isComplete(), "Bee Box checks were not completed");
        require(honeyPot.isComplete(), "Honey Pot GUI checks were not completed");
        require(generator.isComplete(), "Generator GUI checks were not completed");
        require(apiary.isComplete(), "Apiary natural production/GUI checks were not completed");
        require(breeder.isComplete(), "Breeder client checks were not completed");
        require(beecon.isComplete(), "Beecon client checks were not completed");
        require(flowHive.isComplete(), "Flow hive natural trial was not completed");
        require(mutations.isComplete(), "Pollen projectile and active bee mutation trials did not finish");
        require(beekeeper.isComplete(), "Beekeeper Resolve checks were not completed");
        ItemStack harvested = world.getEntitiesWithinAABB(EntityItem.class, area()).stream().map(EntityItem::getItem)
                .filter(stack -> stack.getItem() == PortContent.coalComb()).findFirst().orElse(ItemStack.EMPTY);
        solidification.beginChain(world, player, centrifuge.processHarvest(world, player, harvested));
        stage = 4;
    }

    private void waitForSolidification(WorldServer world, EntityPlayerMP player) {
        if (solidification.waitingForChain(world)) return;
        player.closeScreen();
        if (discovery.isComplete()) result = "PASS";
        FMLLog.log.info("[coal smoke] PASS: natural filling, harvesting, manual centrifuging and solidification with client sync");
    }

    private TileResourcefulNest nest(WorldServer world) {
        TileEntity tile = world.getTileEntity(home);
        require(tile instanceof TileResourcefulNest, "Port nest tile missing");
        return (TileResourcefulNest) tile;
    }

    private AxisAlignedBB area() { return new AxisAlignedBB(origin.add(-5, 0, -4), origin.add(5, 6, 4)); }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private void fail(Exception ex) {
        result = "FAIL stage " + stage + ": " + ex.getMessage();
        FMLLog.log.error("[coal smoke] " + result, ex);
    }
}
