package local.rb112.r68data;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.client.RenderResourcefulBee;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.FlowHiveDisplay;
import com.teamresourceful.resourcefulbees.data.MachineDisplays;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import com.teamresourceful.resourcefulbees.solidification.SolidificationRecipes;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import local.rb112.r68data.r69.R69Systems;
import local.rb112.r68data.r70.R70ColdRead;
import local.rb112.r68data.r70.R70Phase;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.critereon.InventoryChangeTrigger;
import net.minecraft.advancements.critereon.ItemPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.storage.loot.LootTable;
import net.minecraftforge.advancements.critereon.ItemPredicates;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import javax.imageio.ImageIO;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Native witnesses in one private world; optional cold read in a second, serial process. */
@Mod(modid = R68DataProbe.ID, name = "RB R68 Data Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = R68DataProbe.ID, value = Side.CLIENT)
public final class R68DataProbe {
    static final String ID = "rbr68dataprobe";
    private static final String KEY = "rb.r68DataClient.", NONCE = System.getProperty(KEY + "run", "");
    private static final String WORLD = "rb112-r68-data", PACK = "datapacks/rbr68-data";
    private static final boolean INCLUDE_SYSTEMS = Boolean.getBoolean(KEY + "systems");
    private static final boolean ANVIL = Boolean.getBoolean(KEY + "anvil");
    private static final String[] VARIANTS = {"lower", "ordinal", "control", "none"};
    private static final String[] FLUIDS = {"rainbow_honey", "catnip_honey", "starry_honey"};
    private static final String[] PICKUPS = {"empty_wax", "override_wax", "ordinary_coal", "shadow_namespace_stick", "charcoal"};
    private static final ResourceLocation WAX_TAG = new ResourceLocation("c", "wax");
    private static final ResourceLocation OTHER_WAX_TAG = new ResourceLocation("minecraft", "wax");
    private static final ResourceLocation SIMPLEDUNGEON = new ResourceLocation("minecraft", "chests/simple_dungeon");
    private static final ResourceLocation RECIPE = rb("waxed_planks"), UNLOCK = rb("recipes/building_blocks/waxed_planks");
    private static final ResourceLocation SOLID = new ResourceLocation("rbr68", "solidification/fluid_intersection");
    private static final ResourceLocation HONEY_BLOCK = new ResourceLocation("farmers_future_delight", "honey_block");
    private static final long SEED = 9983436L, NIGHT = 18000L;
    private static Path profile;
    private static UUID owner;
    private static long deadline;
    private static boolean finished, coldPhase;
    private static R70Phase cold;
    private static volatile IntegratedServer server;
    private static volatile String serverProof, serverFailure, partial;
    private static volatile UUID[] beeUuids;
    private static final JsonObject CLIENT = new JsonObject();
    private static Run run;

    @SubscribeEvent public static void client(TickEvent.ClientTickEvent event) {
        if (!enabled() || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (profile == null) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                Path candidate = mc.mcDataDir.toPath().toRealPath();
                require(candidate.equals(Paths.get(System.getProperty(KEY + "profile", ""))) && NONCE.matches("[0-9a-f]{32}")
                        && "rb-active-instance".equals(candidate.getParent().getFileName().toString()), "Not the reserved profile");
                Path marker = candidate.resolve(".rb-r68-data");
                require(Files.size(marker) == 33 && (NONCE + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII)),
                        "Not an owned witness profile");
                Path saved = candidate.resolve("saves").resolve(WORLD);
                Path reader = candidate.resolve(R70Phase.REQUEST);
                require(!ANVIL || INCLUDE_SYSTEMS, "Cold read requires the combined writer");
                coldPhase = ANVIL && Files.exists(reader);
                require(coldPhase == Files.exists(saved), "Writer expected a fresh level or reader expected a saved level");
                profile = candidate;
                validateMods();
                if (coldPhase) cold = R70Phase.prepare(reader, saved, NONCE);
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(115);
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 3;
                mc.gameSettings.hideGUI = true;
                mc.gameSettings.gammaSetting = 0.0F;
                mc.launchIntegratedServer(WORLD, WORLD, coldPhase ? null
                        : new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT));
            } else if (serverFailure != null) {
                finish(mc, serverFailure);
            } else {
                require(System.nanoTime() < deadline, coldPhase ? "Timed out waiting for the original Anvil contents or client view"
                        : "Timed out waiting for native pickups, recipe book or world render");
                if (coldPhase && serverProof != null && mc.player != null && mc.world != null
                        && mc.getIntegratedServer() == server && mc.player.getRecipeBook().isUnlocked(recipe())) {
                    JsonObject view = connectedFlowHive();
                    if (view.has("amount") && view.get("amount").getAsInt() == 431 && view.has("batch")) finish(mc, null);
                }
                if (server == null && mc.player != null && mc.world != null && mc.currentScreen == null && mc.player.ticksExisted >= 20) {
                    IntegratedServer joined = mc.getIntegratedServer();
                    require(joined != null && mc.getConnection().getNetworkManager().isLocalChannel(), "Not an integrated local join");
                    owner = mc.player.getUniqueID();
                    server = joined;
                }
            }
        } catch (Exception | LinkageError | AssertionError problem) {
            FMLLog.log.error("[R68 data] client failure", problem);
            if (profile == null) finished = true;
            else finish(mc, problem.toString());
        }
    }

    @SubscribeEvent public static void world(TickEvent.WorldTickEvent event) {
        IntegratedServer joined = server;
        if (joined == null || serverProof != null || serverFailure != null || event.phase != TickEvent.Phase.END || event.side != Side.SERVER
                || !(event.world instanceof WorldServer) || event.world.getMinecraftServer() != joined
                || event.world.provider.getDimension() != 0) return;
        try {
            WorldServer world = (WorldServer) event.world;
            EntityPlayerMP player = joined.getPlayerList().getPlayerByUUID(owner);
            require(player != null && player.world == world && joined.getCurrentPlayerCount() == 1
                    && player.interactionManager.getGameType() == GameType.SURVIVAL && world.getWorldType() == WorldType.FLAT
                    && world.getSeed() == SEED && Files.isSameFile(world.getSaveHandler().getWorldDirectory().toPath(),
                    profile.resolve("saves").resolve(WORLD)), "Unexpected runtime world/player");
            if (cold != null) {
                require(world.getTotalWorldTime() > cold.writer.get("writer_end").getAsLong(), "Reader did not resume the writer clock");
                JsonObject observed = R70ColdRead.observe(world, player, cold.writer);
                if (observed != null) {
                    observed.addProperty("world_tick", world.getTotalWorldTime());
                    serverProof = observed.toString();
                }
            } else if (run == null) run = new Run(world, player);
            else run.tick(world, player);
        } catch (Exception | LinkageError | AssertionError problem) {
            FMLLog.log.error("[R68 data] server failure", problem);
            serverFailure = problem.toString();
        }
    }

    @SubscribeEvent public static void pickup(PlayerEvent.ItemPickupEvent event) {
        Run current = run;
        if (current != null && !event.player.world.isRemote && event.player == current.player && event.getStack().isItemEqual(current.expected)
                && event.getOriginalEntity() == current.drop) current.picked++;
    }

    @SubscribeEvent public static void rendered(RenderLivingEvent.Post<? extends net.minecraft.entity.EntityLivingBase> event) {
        UUID[] uuids = beeUuids;
        if (uuids == null || finished || !(event.getEntity() instanceof EntityResourcefulBee)) return;
        EntityResourcefulBee bee = (EntityResourcefulBee) event.getEntity();
        Minecraft mc = Minecraft.getMinecraft();
        if (bee.world != mc.world || !bee.world.isRemote || !mc.isCallingFromMinecraftThread()) return;
        for (int i = 0; i < VARIANTS.length; i++) {
            if (!uuids[i].equals(bee.getUniqueID()) || CLIENT.has(VARIANTS[i])) continue;
            try {
                require(event.getRenderer() instanceof RenderResourcefulBee && beeId(i).equals(EntityList.getKey(bee)), "Wrong tracked world renderer");
                String actual = effect(bee);
                require((i == 3 ? "NONE" : "GLOW").equals(actual), "Wrong client renderer's definition effect");
                JsonObject row = new JsonObject();
                row.addProperty("entity", beeId(i).toString()); row.addProperty("uuid", uuids[i].toString());
                row.addProperty("effect", actual); row.addProperty("renderer", event.getRenderer().getClass().getName());
                CLIENT.add(VARIANTS[i], row);
            } catch (Exception | LinkageError | AssertionError problem) {
                serverFailure = problem.toString();
            }
        }
    }

    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished || coldPhase || serverProof == null || CLIENT.size() != VARIANTS.length) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.player == null || mc.world == null || mc.getIntegratedServer() != server
                || mc.world.getWorldTime() != NIGHT || !mc.player.getRecipeBook().isUnlocked(recipe())) return;
        try (OutputStream out = Files.newOutputStream(profile.resolve("r68-bee-variants.png"), java.nio.file.StandardOpenOption.CREATE_NEW)) {
            require(ImageIO.write(ScreenShotHelper.createScreenshot(mc.displayWidth, mc.displayHeight, mc.getFramebuffer()), "png", out), "No PNG encoder");
        } catch (Exception | LinkageError | AssertionError problem) {
            finish(mc, problem.toString());
            return;
        }
        finish(mc, null);
    }

    private static final class Run {
        final EntityPlayerMP player;
        final Path pack;
        final long firstTick;
        final TileSolidificationChamber[] tiles = new TileSolidificationChamber[3];
        final JsonObject evidence = new JsonObject();
        final R69Systems systems;
        final JsonArray reloads = new JsonArray(), drops = new JsonArray(), liquids = new JsonArray();
        long dropTick, lastTick;
        EntityItem drop;
        ItemStack expected = ItemStack.EMPTY;
        int picked, phase;

        Run(WorldServer world, EntityPlayerMP player) throws Exception {
            this.player = player;
            firstTick = lastTick = world.getTotalWorldTime();
            AdvancementProgress before = progress(world);
            require(player.inventory.isEmpty() && !player.getRecipeBook().isUnlocked(recipe()) && !before.isDone(), "Expected clean recipe book/inventory");
            require(RecipeItemTags.matchesActive(WAX_TAG, new ItemStack(wax())), "Bundled #c:wax missing");
            world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            world.setWorldTime(NIGHT);
            pack = world.getSaveHandler().getWorldDirectory().toPath().resolve(PACK);
            require(!Files.exists(pack), "World pack already exists");
            put("pack.mcmeta", "{\"pack\":{\"pack_format\":1,\"description\":\"R68 Data Smoke\"}}");
            put("data/minecraft/tags/item/wax.json", "{\"values\":[\"minecraft:stick\"]}");
            put("data/rbr68/tags/fluid/eligible.json", "{\"values\":[\"resourcefulbees:rainbow_honey_fluid_source\",\"resourcefulbees:catnip_honey_fluid_source\"]}");
            put("data/rbr68/recipe/solidification/fluid_intersection.json", "{\"type\":\"resourcefulbees:solidification\",\"fluid\":{\"ingredient\":{"
                    + "\"type\":\"neoforge:and\",\"values\":[{\"type\":\"neoforge:or\",\"values\":[\"#rbr68:eligible\"]},"
                    + "{\"type\":\"neoforge:and\",\"values\":[[\"resourcefulbees:rainbow_honey_fluid_source\",\"resourcefulbees:starry_honey_fluid_source\"]]}]},\"amount\":250},"
                    + "\"result\":{\"id\":\"minecraft:honey_block\",\"count\":2},\"time\":2}");
            if (INCLUDE_SYSTEMS) R69Systems.writeFixtures(pack);
            require(!SolidificationRecipes.current().ids().contains(SOLID), "Fixture recipe already published");
            reload(world, false);
            MachineDisplays.Solidification row = SolidificationRecipes.current().displays().stream().filter(x -> SOLID.equals(x.id)).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Missing intersection display"));
            require(row.fluids.size() == 1 && row.fluids.contains(fluid(0)) && row.amount == 250 && output(row.result(), 2), "Wrong published fluid intersection/display");
            BlockPos base = player.getPosition();
            for (int i = 0; i < tiles.length; i++) {
                BlockPos pos = base.add(-2 + i * 2, 0, -4);
                require(world.isBlockLoaded(pos) && world.isAirBlock(pos)
                        && world.setBlockState(pos, SolidificationContent.CHAMBER.getDefaultState()), "Could not place native solidifier: " + pos);
                tiles[i] = (TileSolidificationChamber) world.getTileEntity(pos);
                require(tiles[i] != null && tiles[i].tank().fill(new FluidStack(fluid(i), 375), true) == 375, "Could not prime actual tank");
            }
            systems = INCLUDE_SYSTEMS ? new R69Systems(world, player, base, pack) : null;
            if (ANVIL) {
                JsonObject saved = new JsonObject();
                saved.addProperty("player_uuid", player.getUniqueID().toString());
                saved.add("flow_pos", R70Phase.position(R69Systems.flowHivePos(base)));
                evidence.add("anvil_writer", saved);
            }
            evidence.add("reloads", reloads); evidence.add("pickups", drops); evidence.add("solidification", liquids);
            evidence.add("server_bees", spawn(world, player));
            checkTanks(0);
            beginDrop(world);
            part();
        }

        void tick(WorldServer world, EntityPlayerMP player) throws Exception {
            long now = world.getTotalWorldTime();
            require(this.player == player && now == lastTick + 1, "Wrong player or nonconsecutive native tick");
            lastTick = now;
            int offset = (int)(now - firstTick);
            if (systems != null) systems.tick(offset);
            if (offset <= 5 || offset % 12 == 0) checkTanks(offset);
            if (now != dropTick + 12) return;
            require(picked == 1 && drop.isDead && player.inventory.hasItemStack(expected), "No native pickup for " + PICKUPS[phase]);
            boolean target = phase == PICKUPS.length - 1;
            AdvancementProgress progress = progress(world);
            InventoryChangeTrigger.Instance criterion = (InventoryChangeTrigger.Instance) world.getAdvancementManager()
                    .getAdvancement(UNLOCK).getCriteria().get("has_wax").getCriterionInstance();
            boolean predicate = criterion != null && criterion.test(player.inventory);
            boolean wax = progress.getCriterionProgress("has_wax").isObtained(), unlocked = player.getRecipeBook().isUnlocked(recipe());
            JsonObject witness = new JsonObject();
            witness.addProperty("phase", PICKUPS[phase]); witness.addProperty("sample", now); witness.addProperty("spawn", dropTick);
            witness.addProperty("native_pickups", picked); witness.addProperty("wax_criterion", wax);
            witness.addProperty("unlocked", unlocked); witness.addProperty("item", expected.getItem().getRegistryName().toString());
            witness.addProperty("meta", expected.getMetadata()); witness.addProperty("native_predicate_matches", predicate);
            witness.addProperty("advancement_done", progress.isDone());
            witness.add("stock_items", inventoryEvidence(criterion));
            drops.add(witness);
            part();
            require(predicate == target && wax == target && unlocked == target && progress.isDone() == target,
                    "Wrong stock inventory unlock for " + PICKUPS[phase] + ": " + witness + ", same-container=" + (player.openContainer == player.inventoryContainer)
                            + ", current tag=" + RecipeItemTags.matchesActive(WAX_TAG, expected));
            if (++phase == PICKUPS.length) {
                if (systems != null) evidence.add("systems", systems.finish(offset));
                evidence.addProperty("start", firstTick); evidence.addProperty("end", now);
                serverProof = evidence.toString();
            } else {
                player.inventory.clear();
                if (phase == 1) reload(world, true);
                beginDrop(world);
            }
        }

        private JsonObject inventoryEvidence(InventoryChangeTrigger.Instance criterion) throws IllegalAccessException {
            JsonObject result = new JsonObject();
            result.addProperty("registered_factory", ItemPredicates.getPredicates().containsKey(rb("item_tag")));
            result.addProperty("expected_matches_current_tag", RecipeItemTags.matchesActive(WAX_TAG, expected));
            JsonArray stacks = new JsonArray();
            ItemPredicate[] predicates = criterion == null ? new ItemPredicate[0]
                    : (ItemPredicate[]) CriterionItems.FIELD.get(criterion);
            for (int slot = 0; slot < player.inventory.getSizeInventory(); ++slot) {
                ItemStack stack = player.inventory.getStackInSlot(slot);
                if (stack.isEmpty()) continue;
                JsonObject actual = new JsonObject();
                actual.addProperty("slot", slot);
                actual.addProperty("item", stack.getItem().getRegistryName().toString());
                actual.addProperty("meta", stack.getMetadata());
                actual.addProperty("raw_damage", stack.getItemDamage());
                actual.addProperty("snbt", stack.writeToNBT(new NBTTagCompound()).toString());
                actual.addProperty("matches_current_tag", RecipeItemTags.matchesActive(WAX_TAG, stack));
                JsonArray tests = new JsonArray();
                for (ItemPredicate predicate : predicates) {
                    JsonObject test = new JsonObject();
                    test.addProperty("class", predicate.getClass().getName());
                    test.addProperty("expected", predicate.test(expected));
                    test.addProperty("stack", predicate.test(stack));
                    tests.add(test);
                }
                actual.add("predicate_tests", tests);
                stacks.add(actual);
            }
            result.add("stacks", stacks);
            return result;
        }

        private void part() { partial = evidence.toString(); }

        private void reload(WorldServer world, boolean replace) throws Exception {
            put("data/c/tags/item/wax.json", "{\"replace\":true,\"values\":[" + (replace ? "\"minecraft:charcoal\"" : "") + "]}");
            LootTable before = world.getLootTableManager().getLootTableFromLocation(SIMPLEDUNGEON);
            SolidificationRecipes.Prepared recipes = SolidificationRecipes.current();
            require(world.getMinecraftServer().getCommandManager().executeCommand(world.getMinecraftServer(), "/reload") == 1
                    && world.getLootTableManager().getLootTableFromLocation(SIMPLEDUNGEON) != before
                    && SolidificationRecipes.current() != recipes && SolidificationRecipes.current().ids().contains(SOLID), "Native reload didn't publish");
            require(!RecipeItemTags.matchesActive(WAX_TAG, new ItemStack(wax())) && !RecipeItemTags.matchesActive(WAX_TAG, new ItemStack(Items.COAL))
                    && RecipeItemTags.matchesActive(WAX_TAG, new ItemStack(Items.COAL, 1, 1)) == replace
                    && !RecipeItemTags.matchesActive(WAX_TAG, new ItemStack(Items.STICK))
                    && RecipeItemTags.matchesActive(OTHER_WAX_TAG, new ItemStack(Items.STICK))
                    && !player.getRecipeBook().isUnlocked(recipe()), "Wrong published wax tag or reload awarded directly");
            JsonObject proof = new JsonObject();
            proof.addProperty("tick", world.getTotalWorldTime()); proof.addProperty("tag", replace ? "charcoal_only" : "empty");
            proof.addProperty("vanilla_loot_refreshed", true);
            proof.addProperty("minecraft_wax_only_stick", true); reloads.add(proof);
        }

        private void put(String relative, String value) throws Exception {
            Path file = pack.resolve(relative);
            Files.createDirectories(file.getParent());
            Files.write(file, (value + "\n").getBytes(StandardCharsets.UTF_8));
        }

        private void beginDrop(WorldServer world) {
            if (phase < 2) expected = new ItemStack(wax());
            else if (phase == 3) expected = new ItemStack(Items.STICK);
            else expected = new ItemStack(Items.COAL, 1, phase == 2 ? 0 : 1);
            require(!player.inventory.hasItemStack(expected), "Expected a fresh inventory addition");
            drop = new EntityItem(world, player.posX, player.posY, player.posZ, expected.copy());
            drop.motionX = drop.motionY = drop.motionZ = 0;
            drop.setNoPickupDelay();
            require(world.spawnEntity(drop), "Couldn't spawn native item");
            picked = 0; dropTick = world.getTotalWorldTime();
        }

        private AdvancementProgress progress(WorldServer world) {
            Advancement advancement = world.getAdvancementManager().getAdvancement(UNLOCK);
            require(advancement != null, "Missing native recipe advancement");
            return player.getAdvancements().getProgress(advancement);
        }

        private void checkTanks(int offset) {
            JsonObject check = new JsonObject(); check.addProperty("offset", offset);
            for (int i = 0; i < tiles.length; i++) {
                TileSolidificationChamber tile = tiles[i];
                ItemStack out = tile.output().getStackInSlot(0);
                FluidStack contents = tile.tank().getFluid();
                boolean produced = i == 0 && offset >= 3;
                require(contents != null && contents.getFluid() == fluid(i) && contents.amount == (produced ? 125 : 375)
                        && output(out, produced ? 2 : 0), "Wrong native intersection output: " + FLUIDS[i] + " +" + offset);
                JsonObject row = new JsonObject(); row.addProperty("amount", contents.amount); row.addProperty("result_count", out.getCount());
                if (!out.isEmpty()) row.addProperty("result", out.getItem().getRegistryName().toString());
                check.add(FLUIDS[i], row);
            }
            liquids.add(check);
        }
    }

    private static final class CriterionItems {
        static final Field FIELD = ReflectionHelper.findField(InventoryChangeTrigger.Instance.class,
                new String[] {"items", "field_192269_d"});
    }

    private static JsonObject spawn(WorldServer world, EntityPlayerMP player) {
        UUID[] ids = new UUID[VARIANTS.length];
        JsonObject result = new JsonObject();
        player.connection.setPlayerLocation(player.posX, player.posY, player.posZ, 0, 0);
        for (int i = 0; i < VARIANTS.length; i++) {
            Entity entity = EntityList.createEntityByIDFromName(beeId(i), world);
            require(entity instanceof EntityResourcefulBee && beeId(i).equals(EntityList.getKey(entity)), "Missing custom bee " + beeId(i));
            EntityResourcefulBee bee = (EntityResourcefulBee) entity;
            String effect = effect(bee);
            require((i == 3 ? "NONE" : "GLOW").equals(effect), "Wrong server layer for " + beeId(i));
            bee.setNoAI(true); bee.setNoGravity(true); bee.enablePersistence();
            bee.setLocationAndAngles(player.posX - 2.4 + i * 1.6, player.posY + 1.05, player.posZ + 6.5, 180, 0);
            bee.setRenderYawOffset(180);
            bee.setRotationYawHead(180);
            require(world.spawnEntity(bee), "Could not spawn " + beeId(i));
            ids[i] = bee.getUniqueID();
            JsonObject row = new JsonObject(); row.addProperty("entity", beeId(i).toString()); row.addProperty("uuid", ids[i].toString());
            row.addProperty("effect", effect); result.add(VARIANTS[i], row);
        }
        beeUuids = ids;
        return result;
    }

    private static IRecipe recipe() {
        IRecipe item = CraftingManager.getRecipe(RECIPE);
        require(item != null && RECIPE.equals(item.getRegistryName()) && !item.isDynamic(), "Missing registered waxed planks recipe");
        return item;
    }

    private static Item wax() {
        Item item = ForgeRegistries.ITEMS.getValue(rb("wax"));
        require(item != null && rb("wax").equals(item.getRegistryName()), "Missing RB wax");
        return item;
    }

    private static Fluid fluid(int index) {
        Fluid fluid = HoneyContent.fromUpstream(rb(FLUIDS[index] + "_fluid_source"));
        require(fluid != null, "Missing fluid " + FLUIDS[index]);
        return fluid;
    }

    private static boolean output(ItemStack stack, int count) {
        return count == 0 ? stack.isEmpty() : stack.getCount() == count && HONEY_BLOCK.equals(stack.getItem().getRegistryName());
    }

    private static String effect(EntityResourcefulBee bee) {
        require(bee.definition().layers().size() == 1, "Missing authored layer");
        return bee.definition().layers().get(0).effect().name();
    }

    private static ResourceLocation beeId(int index) { return rb("r68_layer_" + VARIANTS[index] + "_bee"); }
    private static ResourceLocation rb(String name) { return new ResourceLocation("resourcefulbees", name); }
    private static boolean enabled() { return Boolean.getBoolean(KEY + "enabled"); }
    private static void require(boolean value, String reason) { if (!value) throw new IllegalStateException(reason); }

    private static void validateMods() throws Exception {
        require("1.12.2".equals(ForgeVersion.mcVersion) && "14.23.5.2859".equals(ForgeVersion.getVersion())
                && "1.8.0_202".equals(System.getProperty("java.version")), "Wrong runtime");
        for (String[] item : new String[][]{{"resourcefulbees", "resourcefulbees-port.jar"},
                {"farmers_future_delight", "farmers-future-delight-9983436.jar"}, {ID, "rb-r68-data.jar"}}) {
            ModContainer mod = Loader.instance().getIndexedModList().get(item[0]);
            require(mod != null && Files.isSameFile(mod.getSource().toPath(), profile.resolve("mods").resolve(item[1]))
                    && (!"farmers_future_delight".equals(item[0]) || "1.7.1".equals(mod.getVersion())), "Wrong loaded mod " + item[0]);
        }
    }

    private static JsonObject connectedFlowHive() {
        JsonObject result = new JsonObject();
        ResourceLocation id = rb("flowhive/honey");
        for (FlowHiveDisplay view : BeeTraitRuntime.clientFlowHives()) {
            if (!id.equals(view.id)) continue;
            FluidStack stack = view.output();
            result.addProperty("id", view.id.toString());
            result.addProperty("normal_honey", stack.getFluid() == HoneyContent.fromUpstream(rb("honey_fluid_source")));
            result.addProperty("amount", stack.amount);
            NBTTagCompound data = stack.tag == null ? null : stack.tag.getCompoundTag("minecraft:custom_data");
            if (data != null) {
                result.addProperty("batch", data.getString("batch"));
                result.addProperty("serial", data.getLong("serial"));
                result.addProperty("serial_is_long", data.hasKey("serial", NBT.TAG_LONG));
            }
            break;
        }
        return result;
    }

    private static void finish(Minecraft mc, String error) {
        finished = true;
        if (coldPhase) {
            finishCold(mc, error);
            return;
        }
        try {
            JsonObject result = new JsonObject();
            result.addProperty("schema", "rb-r68-data/v2"); result.addProperty("run", NONCE);
            result.addProperty("status", error == null ? "COMPLETE" : "FAIL");
            if (serverProof != null || partial != null) result.add("server", new JsonParser().parse(serverProof == null ? partial : serverProof));
            result.add("rendered_bees", CLIENT);
            result.addProperty("client_recipe_book", error == null);
            if (error == null) {
                result.addProperty("capture_world_time", mc.world.getWorldTime());
                if (INCLUDE_SYSTEMS) result.add("connected_flow_hive", connectedFlowHive());
            } else result.addProperty("error", error);
            Files.write(profile.resolve("r68-data-proof.json"), (new GsonBuilder().setPrettyPrinting().create().toJson(result) + "\n")
                    .getBytes(StandardCharsets.UTF_8), java.nio.file.StandardOpenOption.CREATE_NEW);
        } catch (Exception problem) { FMLLog.log.error("[R68 data] evidence write failed", problem); }
        finally { mc.shutdown(); }
    }

    private static void finishCold(Minecraft mc, String error) {
        try {
            JsonObject result = new JsonObject();
            result.addProperty("schema", "rb-r70-anvil-reader/v1"); result.addProperty("run", NONCE);
            result.addProperty("status", error == null ? "COMPLETE" : "FAIL");
            if (cold != null) {
                result.addProperty("request_sha256", cold.requestSha);
                result.add("native_files_before_open", cold.files);
            }
            if (serverProof != null) result.add("server", new JsonParser().parse(serverProof));
            if (error == null) {
                result.addProperty("client_recipe_book", mc.player.getRecipeBook().isUnlocked(recipe()));
                result.add("connected_flow_hive", connectedFlowHive());
            } else result.addProperty("error", error);
            Files.write(profile.resolve(R70Phase.REPLY), (new GsonBuilder().setPrettyPrinting().create().toJson(result) + "\n")
                    .getBytes(StandardCharsets.UTF_8), java.nio.file.StandardOpenOption.CREATE_NEW);
        } catch (Exception problem) { FMLLog.log.error("[R70 Anvil] evidence write failed", problem); }
        finally { mc.shutdown(); }
    }
}
