package com.teamresourceful.resourcefulbees.smoke.beekeepergeneratedtrade;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import net.minecraft.command.CommandReload;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.event.entity.living.LivingEvent.LivingUpdateEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;

import java.io.File;
import java.io.IOException;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Headless stock Forge. Do not invoke a mod loader/command/advancement method as a test hook. */
public final class BeekeeperGeneratedTradeProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final String PREFIX = "RB_BEEKEEPER_GENERATED_TRADE";
    private static final String WORLD = "beekeeper-generated-trades-world";
    private static final String PORT = "resourcefulbees-port.jar";
    private static final String FFD = "farmers-future-delight-9983436.jar";
    private static final String STATE = "farmers_future_delight:modern_trades";
    private static final String FFD_OFFER = "farmers_future_delight:offer";
    private static final String GENERATE = "/resourcefulbees generate trade beekeeper";
    private static final String REJECTION = "Resourceful Bees kept the previous server resources:";
    private static final String STEM = "rb_generated_trade_witness";
    private static final ResourceLocation ITEM = new ResourceLocation("resourcefulbees", STEM + "_honeycomb");
    private static final ResourceLocation BUCKET = new ResourceLocation("minecraft", "bucket");
    private static final ResourceLocation BEEKEEPER = new ResourceLocation("resourcefulbees", "beekeeper");
    private static final String DATA = "data/resourcefulbees/";
    private static final String DEFINITION = DATA + "villager_trade/beekeeper/3/" + STEM + "_honeycomb.json";
    private static final String COVER = "{\"wants\":{\"id\":\"resourcefulbees:gold_rose_bush\",\"count\":7},"
            + "\"gives\":{\"id\":\"" + ITEM + "\",\"count\":5},\"max_uses\":9,\"xp\":6}\n";
    private static final String[] PHASES = {"before", "written", "reloaded", "shadowed"};

    public static void main(String[] args) {
        new Thread(SidedThreadGroups.SERVER, BeekeeperGeneratedTradeProbe::run, "Server thread").start();
    }

    private static void run() {
        JsonObject proof = new JsonObject();
        String runId = System.getProperty("rb.beekeeperGeneratedTrade.runId", "");
        boolean cover = Boolean.getBoolean("rb.beekeeperGeneratedTrade.cover");
        boolean nullBucket = Boolean.getBoolean("rb.beekeeperGeneratedTrade.nullBucket");
        int phases = cover ? 4 : 3;
        proof.addProperty("schema", 1);
        proof.addProperty("run_id", runId);
        proof.addProperty("cover", cover);
        if (nullBucket) proof.addProperty("variant", "null-bucket");
        proof.addProperty("java", System.getProperty("java.version"));
        int exit = 1;
        try {
            require(UUID.fromString(runId).toString().equals(runId), "Missing run ID");
            require(FML.getEffectiveSide() == Side.SERVER && Boolean.getBoolean("java.awt.headless"), "Expected stock logical server");
            require(!nullBucket || !cover, "Null-bucket witness has no shadow frame");
            inWorld(proof, phases, nullBucket);
            exit = 0; // Host independently grades native observations, not this exit alone.
        } catch (Throwable failure) {
            proof.addProperty("error", failure.toString());
            FMLLog.log.error("[beekeeper generated trade] witness failed", failure);
        }
        try {
            proof.addProperty("status", exit == 0 ? "OBSERVED" : "FAILED");
            writeNew(Paths.get("beekeeper-generated-trade-witness.json"),
                    new GsonBuilder().serializeNulls().setPrettyPrinting().create().toJson(proof) + "\n");
            if (exit == 0) System.out.println(PREFIX + " OBSERVED " + runId + " phases=" + phases);
        } catch (IOException failure) {
            FMLLog.log.error("[beekeeper generated trade] could not write witness", failure);
            exit = 1;
        }
        FML.exitJava(exit, false);
    }

    private static void inWorld(JsonObject proof, int phases, boolean nullBucket) throws IOException {
        Bootstrap.register();
        File here = new File(".");
        ProbeServer observer = new ProbeServer(here, new YggdrasilAuthenticationService(Proxy.NO_PROXY, WORLD));
        MinecraftServer server = observer;
        ReflectionHelper.setPrivateValue(DedicatedServer.class, observer,
                new PropertyManager(new File(here, "beekeeper-generated-trade-fixture.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(observer));
        server.setCanSpawnAnimals(true);
        FML.onServerStart(server);
        FML.onServerStarted();
        require("14.23.5.2859".equals(ForgeVersion.getVersion()), "Expected Forge 2859");
        checkSource("resourcefulbees", PORT, null);
        checkSource("farmers_future_delight", FFD, "1.7.1");
        proof.addProperty("forge", ForgeVersion.getVersion());
        proof.addProperty("ffd", "1.7.1:9983436");
        proof.addProperty("port", PORT);
        Path config = Loader.instance().getConfigDir().toPath().toRealPath();
        require(config.equals(here.getCanonicalFile().toPath().resolve("config")), "Forge config not under this profile");
        config = config.resolve("resourcefulbees");
        Path root = config.resolve("resources");
        proof.addProperty("comb_fixture_sha256", fileSha(config.resolve("honeycombs/" + STEM + ".json")));
        Item item = ForgeRegistries.ITEMS.getValue(ITEM);
        ResourceLocation storage = new ResourceLocation("resourcefulbees", STEM + "_honeycomb_block");
        require(item != null && ITEM.equals(item.getRegistryName()) && !ForgeRegistries.ITEMS.containsKey(storage)
                && !ForgeRegistries.BLOCKS.containsKey(storage), "Fixture comb not registered by production as a blockless item");
        proof.addProperty("registered_item", item.getRegistryName().toString());
        if (nullBucket) {
            Item bucket = ForgeRegistries.ITEMS.getValue(BUCKET);
            require(bucket != null && bucket == Items.BUCKET && BUCKET.equals(bucket.getRegistryName()),
                    "Missing registered vanilla bucket");
            proof.addProperty("registered_secondary_item", bucket.getRegistryName().toString());
        }
        require(FML.handleServerAboutToStart(server), "Forge rejected headless setup");
        WorldSettings settings = new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, false, server.getDataFixer());
        WorldServer world = (WorldServer) new WorldServer(server, save, new WorldInfo(settings, WORLD), 0, new Profiler()).init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(FML.handleServerStarting(server), "Forge rejected world start");
        FML.handleServerStarted();
        try {
            require(server.getWorld(0) == world && server.isCallingFromMinecraftThread()
                    && server.getCommandManager().getCommands().get("reload") instanceof CommandReload
                    && server.getCommandManager().getCommands().containsKey("resourcefulbees")
                    && server.canUseCommand(2, "resourcefulbees"), "Wrong overworld, administrator, or command dispatch");
            runPhases(world, observer, config, root, item, proof, phases, nullBucket);
        } finally {
            FML.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            FML.handleServerStopped();
        }
    }

    private static void runPhases(World world, ProbeServer server, Path config, Path root, Item item,
                                  JsonObject proof, int phases, boolean nullBucket) throws IOException {
        Path pack = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/beekeeper-generated-trade-witness");
        Path shadow = pack.resolve(DEFINITION);
        Path trade = root.resolve(DEFINITION);
        Path tag3 = root.resolve(DATA + "tags/villager_trade/beekeeper/level_3.json");
        Path tag5 = root.resolve(DATA + "tags/villager_trade/beekeeper/level_5.json");
        Path draw = pack.resolve(DATA + "trade_set/beekeeper/level_3.json");
        proof.addProperty("draw_set_sha256", fileSha(draw));
        proof.addProperty("pack_meta_sha256", fileSha(pack.resolve("pack.mcmeta")));
        require(Files.isRegularFile(draw) && Files.notExists(shadow) && Files.notExists(trade)
                && Files.notExists(tag3) && Files.notExists(tag5), "Expected only the seeded draw set, no generated resources or shadow");
        require(root.startsWith(config), "Config output escaped the expected directory");
        VillagerProfession profession = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(BEEKEEPER);
        require(profession != null && BEEKEEPER.equals(profession.getRegistryName()), "No registered RB profession");
        world.getChunkFromChunkCoords(0, 0);
        List<EntityVillager> retained = new ArrayList<>();
        List<Integer> rankTwoSizes = new ArrayList<>();
        JsonArray rows = new JsonArray();
        proof.add("phases", rows);
        for (int phase = 0; phase < phases; phase++) {
            JsonObject command = null;
            if (phase == 1) command = dispatch(server, GENERATE);
            else if (phase == 2) command = dispatch(server, "/reload");
            else if (phase == 3) {
                Files.createDirectories(shadow.getParent());
                writeNew(shadow, COVER);
                command = dispatch(server, "/reload");
            }
            EntityVillager villager = new EntityVillager(world);
            villager.setProfession(profession);
            Entity entity = villager;
            entity.setLocationAndAngles(2.5 + phase * 2, 64, 8.5, 0, 0);
            require(world.spawnEntity(entity), "Could not spawn fresh beekeeper for " + PHASES[phase]);
            EntityLivingBase living = villager;
            living.getRNG().setSeed(1719983436L); // Only stabilize the draws; the unique offer need not win a lottery.
            require(!save(villager).hasKey("Offers", NBT.TAG_COMPOUND), "Fresh villager already had offers");
            MerchantRecipeList first = villager.getRecipes(null);
            require(first != null && !first.isEmpty() && save(villager).getInteger("CareerLevel") == 1
                    && first.get(0).writeToTags().hasKey(FFD_OFFER, NBT.TAG_COMPOUND), "Expected rank one in stock FFD modern mode");
            NBTTagList rankOne = ledger(save(villager));
            NBTTagList rankTwo = advance(villager, 10, 2, rankOne);
            advance(villager, 70, 3, rankTwo);
            JsonObject row = new JsonObject();
            row.addProperty("phase", PHASES[phase]);
            row.add("command", command);
            row.addProperty("definition_sha256", fileSha(trade));
            row.addProperty("level3_tag_sha256", fileSha(tag3));
            row.addProperty("level5_tag_sha256", fileSha(tag5));
            row.addProperty("shadow_sha256", fileSha(shadow));
            row.add("fresh", readOffers(world, villager, item, rankTwo.tagCount(), nullBucket));
            JsonArray old = new JsonArray();
            for (int i = 0; i < retained.size(); i++) {
                old.add(readOffers(world, retained.get(i), item, rankTwoSizes.get(i), nullBucket));
            }
            row.add("retained", old);
            retained.add(villager);
            rankTwoSizes.add(rankTwo.tagCount());
            rows.add(row);
            System.out.println(PREFIX + " PHASE " + row);
        }
    }

    private static NBTTagList advance(EntityVillager villager, int xp, int rank, NBTTagList previous) {
        Entity entity = villager;
        NBTTagCompound data = entity.getEntityData(), state = data.getCompoundTag(STATE);
        state.setInteger("experience", xp); // XP fixture only. Never plant offers, Forge rank, or FFD display level.
        data.setTag(STATE, state);
        require(!MinecraftForge.EVENT_BUS.post(new LivingUpdateEvent(villager)), "Unexpected canceled living update");
        NBTTagCompound saved = save(villager);
        require(saved.getInteger("CareerLevel") == rank && data.getCompoundTag(STATE).getInteger("level") == rank,
                "Expected stock FFD/RB progression to " + rank + " at XP " + xp + ", actual Forge "
                        + saved.getInteger("CareerLevel") + " / FFD " + data.getCompoundTag(STATE).getInteger("level"));
        NBTTagList next = ledger(saved);
        require(next.tagCount() > previous.tagCount(), "Rank " + rank + " added no offers");
        for (int i = 0; i < previous.tagCount(); i++) {
            require(previous.getCompoundTagAt(i).equals(next.getCompoundTagAt(i)), "Promotion recreated an earlier offer");
        }
        return next;
    }

    private static JsonObject readOffers(World world, EntityVillager villager, Item item, int rankTwoSize, boolean nullBucket) {
        Entity entity = villager;
        require(world.getEntityByID(entity.getEntityId()) == entity && !entity.isDead, "Beekeeper missing from real world index");
        NBTTagCompound before = save(villager);
        MerchantRecipeList offers = villager.getRecipes(null);
        NBTTagCompound after = save(villager);
        NBTTagList ledger = ledger(after);
        require(offers != null && ledger.tagCount() == offers.size()
                && before.getCompoundTag("Offers").equals(after.getCompoundTag("Offers")), "getRecipes changed the real ledger");
        JsonObject result = new JsonObject();
        result.addProperty("uuid", entity.getUniqueID().toString());
        result.addProperty("entity_id", entity.getEntityId());
        result.addProperty("profession", after.getString("ProfessionName"));
        result.addProperty("rank", after.getInteger("CareerLevel"));
        NBTTagCompound state = entity.getEntityData().getCompoundTag(STATE);
        result.addProperty("ffd_level", state.getInteger("level"));
        result.addProperty("xp", state.getInteger("experience"));
        result.addProperty("rank2_size", rankTwoSize);
        result.addProperty("offer_count", offers.size());
        result.addProperty("ledger_sha256", digest(ledger.toString().getBytes(StandardCharsets.UTF_8)));
        JsonArray target = new JsonArray();
        result.add("target", target);
        for (int i = 0; i < offers.size(); i++) {
            MerchantRecipe offer = offers.get(i);
            NBTTagCompound nativeOffer = offer.writeToTags();
            require(nativeOffer.equals(ledger.getCompoundTagAt(i)), "Returned recipe differed from native ledger");
            if (offer.getItemToSell().getItem() != item) continue;
            JsonObject found = new JsonObject();
            found.addProperty("index", i);
            found.add("sell", stack(offer.getItemToSell()));
            found.add("buy", stack(offer.getItemToBuy()));
            found.add("buy_b", stack(offer.getSecondItemToBuy()));
            found.addProperty("uses", offer.getToolUses());
            found.addProperty("max_uses", offer.getMaxTradeUses());
            boolean hasModernOffer = nativeOffer.hasKey(FFD_OFFER, NBT.TAG_COMPOUND);
            NBTTagCompound modern = nativeOffer.getCompoundTag(FFD_OFFER);
            found.addProperty("experience", hasModernOffer ? modern.getInteger("experience") : null);
            if (nullBucket) {
                require(hasModernOffer && modern.hasKey("priceMultiplier", NBT.TAG_FLOAT), "Missing native FFD priceMultiplier");
                found.addProperty("price_multiplier", modern.getFloat("priceMultiplier"));
            }
            found.addProperty("nbt", nativeOffer.toString());
            target.add(found);
        }
        return result;
    }

    private static NBTTagCompound save(EntityVillager villager) {
        NBTTagCompound tag = new NBTTagCompound();
        villager.writeEntityToNBT(tag);
        return tag;
    }

    private static NBTTagList ledger(NBTTagCompound saved) {
        require(saved.hasKey("Offers", NBT.TAG_COMPOUND), "No native Offers ledger");
        return saved.getCompoundTag("Offers").getTagList("Recipes", NBT.TAG_COMPOUND);
    }

    private static JsonObject stack(ItemStack stack) {
        if (stack.isEmpty()) return null;
        JsonObject row = new JsonObject();
        row.addProperty("id", String.valueOf(stack.getItem().getRegistryName()));
        row.addProperty("count", stack.getCount());
        row.addProperty("meta", stack.getMetadata());
        return row;
    }

    private static JsonObject dispatch(ProbeServer observer, String input) {
        MinecraftServer admin = observer;
        int before = observer.reloads;
        observer.feedback = null;
        observer.rejection = null;
        int result = admin.getCommandManager().executeCommand(admin, input);
        JsonObject command = new JsonObject();
        command.addProperty("input", input);
        command.addProperty("result", result);
        command.addProperty("vanilla_completed", observer.reloads - before);
        command.addProperty("feedback", observer.feedback);
        command.addProperty("rejection", observer.rejection);
        return command;
    }

    private static final class ProbeServer extends DedicatedServer {
        int reloads;
        String feedback;
        String rejection;

        ProbeServer(File here, YggdrasilAuthenticationService auth) {
            super(here, DataFixesManager.createFixer(), auth, auth.createMinecraftSessionService(), auth.createProfileRepository(),
                    new PlayerProfileCache(auth.createProfileRepository(), new File(here, "beekeeper-generated-trade-usercache.json")));
        }

        @Override public boolean init() { throw new AssertionError("Never start the normal dedicated server"); }

        @Override public void reload() {
            super.reload();
            reloads++;
        }

        @Override public void sendMessage(ITextComponent component) {
            super.sendMessage(component);
            String message = component.getUnformattedText();
            if (message.startsWith("Generated Resourceful Bees ")) feedback = message;
            if (message.startsWith(REJECTION)) rejection = message;
        }
    }

    private static void writeNew(Path path, String content) throws IOException {
        Files.write(path, content.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    private static String fileSha(Path path) throws IOException {
        return Files.notExists(path) ? null : digest(Files.readAllBytes(path));
    }

    private static String digest(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder text = new StringBuilder(64);
            for (byte b : digest) text.append(String.format("%02x", b & 0xff));
            return text.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static void checkSource(String id, String name, String version) throws IOException {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && (version == null || version.equals(mod.getVersion()))
                && mod.getSource().getCanonicalFile().equals(new File("mods", name).getCanonicalFile()), "Wrong loaded " + id);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
