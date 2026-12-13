package com.teamresourceful.resourcefulbees.smoke.beekeeperworldtrade;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import net.minecraft.command.CommandReload;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.init.Bootstrap;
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
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants.NBT;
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
import java.util.UUID;

/** Stock server-side headless lifecycle. No direct call to the mod's career, loader or reload listener. */
public final class BeekeeperWorldTradeProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final String WORLD = "beekeeper-world-trades-world";
    private static final String PORT = "resourcefulbees-port.jar";
    private static final String FFD = "farmers-future-delight-9983436.jar";
    private static final String FFD_OFFER = "farmers_future_delight:offer";
    private static final String PREFIX = "RB_BEEKEEPER_WORLD_TRADE";
    private static final String REJECTION = "Resourceful Bees kept the previous server resources:";
    private static final String[] PHASES = {"initial", "edited", "applied", "rejected", "restored"};
    private static final ResourceLocation BEEKEEPER = new ResourceLocation("resourcefulbees", "beekeeper");
    private static final long DRAW_SEED = 1719983436L;
    private static final String PACK_META = "{\"pack\":{\"pack_format\":3,\"description\":\"Beekeeper world trade stock witness\"}}\n";
    private static final String TRADE_SET = "{\"trades\":[\"rb_trade_witness:paper\"],\"amount\":1}\n";
    private static final String TRADE = "{\"wants\":{\"id\":\"resourcefulbees:gold_rose_bush\",\"count\":2},"
            + "\"gives\":{\"id\":\"minecraft:paper\",\"count\":1},\"max_uses\":7,\"xp\":5,"
            + "\"given_item_modifier\":{\"type\":\"minecraft:set_count\",\"count\":3}}\n";
    private static final String BROKEN_TRADE = TRADE.replace("minecraft:set_count", "rb_trade_witness:not_a_modifier");

    private BeekeeperWorldTradeProbe() {}

    public static void main(String[] args) {
        new Thread(SidedThreadGroups.SERVER, BeekeeperWorldTradeProbe::run, "Server thread").start();
    }

    private static void run() {
        JsonObject proof = new JsonObject();
        proof.addProperty("schema", 1);
        String runId = System.getProperty("rb.beekeeperWorldTrade.runId", "");
        proof.addProperty("run_id", runId);
        proof.addProperty("java", System.getProperty("java.version"));
        int exit = 1;
        try {
            require(UUID.fromString(runId).toString().equals(runId), "Missing run ID");
            require(FML.getEffectiveSide() == Side.SERVER && Boolean.getBoolean("java.awt.headless"), "Expected stock logical server");
            require(noDedicatedFiles() && Files.notExists(Paths.get(WORLD)), "Expected fresh private profile");
            inWorld(proof);
            require(noDedicatedFiles(), "Normal dedicated startup files appeared");
            exit = 0; // The independent host grades measured rows, not hard-coded Java verdicts.
        } catch (Throwable failure) {
            proof.addProperty("error", failure.toString());
            FMLLog.log.error("[beekeeper world trade] witness failed", failure);
        }
        try {
            proof.addProperty("status", exit == 0 ? "OBSERVED" : "FAILED");
            String json = new GsonBuilder().serializeNulls().setPrettyPrinting().create().toJson(proof);
            Files.write(Paths.get("beekeeper-world-trade-witness.json"), (json + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
            if (exit == 0) System.out.println(PREFIX + " OBSERVED " + runId + " phases=" + PHASES.length);
        } catch (IOException failure) {
            FMLLog.log.error("[beekeeper world trade] could not write witness", failure);
            exit = 1;
        }
        FML.exitJava(exit, false);
    }

    private static void inWorld(JsonObject proof) throws IOException, NoSuchAlgorithmException {
        Bootstrap.register();
        File here = new File(".");
        ProbeServer observed = new ProbeServer(here, new YggdrasilAuthenticationService(Proxy.NO_PROXY, WORLD));
        MinecraftServer server = observed;
        ReflectionHelper.setPrivateValue(DedicatedServer.class, observed,
                new PropertyManager(new File(here, "beekeeper-trade-fixture.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(observed));
        server.setCanSpawnAnimals(true);
        FML.onServerStart(server);
        FML.onServerStarted();
        require("14.23.5.2859".equals(ForgeVersion.getVersion()), "Expected Forge 2859");
        checkSource("resourcefulbees", PORT, null);
        checkSource("farmers_future_delight", FFD, "1.7.1");
        proof.addProperty("forge", ForgeVersion.getVersion());
        proof.addProperty("ffd", "1.7.1:9983436");
        proof.addProperty("port", PORT);
        require(FML.handleServerAboutToStart(server), "Forge rejected headless setup");
        WorldSettings settings = new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, false, server.getDataFixer());
        WorldServer world = (WorldServer) new WorldServer(server, save, new WorldInfo(settings, WORLD), 0, new Profiler()).init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(FML.handleServerStarting(server), "Forge rejected world start");
        FML.handleServerStarted();
        try {
            require(server.getWorld(0) == world && server.isCallingFromMinecraftThread()
                    && server.getCommandManager().getCommands().get("reload") instanceof CommandReload,
                    "Wrong overworld, command or server thread");
            runPhases(world, observed, proof);
        } finally {
            FML.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            FML.handleServerStopped();
        }
    }

    private static void runPhases(World world, ProbeServer server, JsonObject proof) throws IOException, NoSuchAlgorithmException {
        Path pack = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/beekeeper-world-trade-witness");
        Path meta = pack.resolve("pack.mcmeta");
        Path set = pack.resolve("data/resourcefulbees/trade_set/beekeeper/level_1.json");
        Path trade = pack.resolve("data/rb_trade_witness/villager_trade/paper.json");
        require(Files.notExists(pack), "Pack already exists");
        VillagerProfession profession = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(BEEKEEPER);
        require(profession != null && BEEKEEPER.equals(profession.getRegistryName()), "No registered RB profession");
        world.getChunkFromChunkCoords(0, 0);
        EntityVillager original = null, overridden = null;
        JsonArray phases = new JsonArray();
        proof.add("phases", phases);
        for (int phase = 0; phase < PHASES.length; phase++) {
            JsonObject command = null;
            if (phase == 1) {
                Files.createDirectories(set.getParent());
                Files.createDirectories(trade.getParent());
                writeNew(meta, PACK_META);
                writeNew(set, TRADE_SET);
                writeNew(trade, TRADE);
            } else if (phase == 2) {
                command = dispatch(server);
            } else if (phase == 3) {
                Files.write(trade, BROKEN_TRADE.getBytes(StandardCharsets.UTF_8), StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE);
                command = dispatch(server);
            } else if (phase == 4) {
                removePack(pack, meta, set, trade);
                command = dispatch(server);
            }
            EntityVillager villager = new EntityVillager(world);
            villager.setProfession(profession);
            Entity entity = villager;
            entity.setLocationAndAngles(2.5 + phase * 2, 64, 8.5, 0, 0);
            require(world.spawnEntity(entity), "Could not spawn fresh beekeeper for " + PHASES[phase]);
            EntityLivingBase living = villager;
            living.getRNG().setSeed(DRAW_SEED); // Same real career draw before/after failure and restore.
            JsonObject row = new JsonObject();
            row.addProperty("phase", PHASES[phase]);
            row.addProperty("pack_present", Files.isDirectory(pack));
            row.addProperty("meta_sha256", fileSha(meta));
            row.addProperty("set_sha256", fileSha(set));
            row.addProperty("trade_sha256", fileSha(trade));
            row.add("command", command);
            row.add("fresh", readOffers(world, villager, false));
            row.add("retained_default", original == null ? null : readOffers(world, original, true));
            row.add("retained_applied", overridden == null ? null : readOffers(world, overridden, true));
            if (phase == 0) original = villager;
            if (phase == 2) overridden = villager;
            phases.add(row);
            System.out.println(PREFIX + " PHASE " + row);
        }
    }

    private static JsonObject readOffers(World world, EntityVillager villager, boolean existing) {
        Entity entity = villager;
        require(world.getEntityByID(entity.getEntityId()) == entity && !entity.isDead, "Beekeeper missing from real world index");
        NBTTagCompound before = new NBTTagCompound();
        villager.writeEntityToNBT(before);
        require(before.hasKey("Offers", NBT.TAG_COMPOUND) == existing, "Unexpected ledger before getRecipes");
        MerchantRecipeList offers = villager.getRecipes(null);
        require(offers != null, "Native getRecipes returned null");
        NBTTagCompound data = new NBTTagCompound();
        villager.writeEntityToNBT(data);
        NBTTagList persisted = data.getCompoundTag("Offers").getTagList("Recipes", NBT.TAG_COMPOUND);
        require(data.hasKey("Offers", NBT.TAG_COMPOUND) && persisted.tagCount() == offers.size(),
                "Native villager ledger differs from Forge's returned offers");
        require(!existing || before.getCompoundTag("Offers").equals(data.getCompoundTag("Offers")),
                "Reading the existing ledger regenerated or mutated it");
        JsonObject result = new JsonObject();
        result.addProperty("uuid", entity.getUniqueID().toString());
        result.addProperty("entity_id", entity.getEntityId());
        result.addProperty("profession", data.getString("ProfessionName"));
        result.addProperty("rank", data.getInteger("CareerLevel"));
        JsonArray rows = new JsonArray();
        result.add("offers", rows);
        for (int i = 0; i < offers.size(); i++) {
            MerchantRecipe offer = offers.get(i);
            NBTTagCompound nbt = offer.writeToTags();
            require(nbt.equals(persisted.getCompoundTagAt(i)), "Returned offer differs from native villager ledger");
            JsonObject row = new JsonObject();
            row.add("buy", stack(offer.getItemToBuy()));
            row.add("buy_b", stack(offer.getSecondItemToBuy()));
            row.add("sell", stack(offer.getItemToSell()));
            row.addProperty("uses", offer.getToolUses());
            row.addProperty("max_uses", offer.getMaxTradeUses());
            row.addProperty("reward_exp", offer.getRewardsExp());
            row.addProperty("experience", nbt.hasKey(FFD_OFFER, NBT.TAG_COMPOUND)
                    ? nbt.getCompoundTag(FFD_OFFER).getInteger("experience") : null);
            row.addProperty("nbt", nbt.toString());
            rows.add(row);
        }
        return result;
    }

    private static JsonObject stack(ItemStack item) {
        if (item.isEmpty()) return null;
        JsonObject row = new JsonObject();
        row.addProperty("id", String.valueOf(item.getItem().getRegistryName()));
        row.addProperty("count", item.getCount());
        row.addProperty("meta", item.getMetadata());
        return row;
    }

    private static JsonObject dispatch(ProbeServer observer) {
        MinecraftServer admin = observer;
        int before = observer.reloadCompleted;
        observer.rejection = null;
        int result = admin.getCommandManager().executeCommand(admin, "/reload");
        JsonObject command = new JsonObject();
        command.addProperty("input", "/reload");
        command.addProperty("result", result);
        command.addProperty("vanilla_completed", observer.reloadCompleted - before);
        command.addProperty("rejection", observer.rejection);
        return command;
    }

    private static final class ProbeServer extends DedicatedServer {
        int reloadCompleted;
        String rejection;

        ProbeServer(File here, YggdrasilAuthenticationService auth) {
            super(here, DataFixesManager.createFixer(), auth, auth.createMinecraftSessionService(), auth.createProfileRepository(),
                    new PlayerProfileCache(auth.createProfileRepository(), new File(here, "beekeeper-trade-usercache.json")));
        }

        @Override public boolean init() { throw new AssertionError("Never start the normal dedicated server"); }

        @Override public void reload() {
            super.reload();
            reloadCompleted++;
        }

        @Override public void sendMessage(ITextComponent component) {
            super.sendMessage(component);
            String message = component.getUnformattedText();
            if (message.startsWith(REJECTION)) rejection = message;
        }
    }

    private static void removePack(Path pack, Path meta, Path set, Path trade) throws IOException {
        // Only the three created files and their exact now-empty directories; no recursive delete.
        Path data = pack.resolve("data");
        for (Path file : new Path[]{set, trade}) {
            Files.delete(file);
            for (Path dir = file.getParent(); !dir.equals(data); dir = dir.getParent()) Files.delete(dir);
        }
        Files.delete(data);
        Files.delete(meta);
        Files.delete(pack);
    }

    private static void writeNew(Path path, String content) throws IOException {
        Files.write(path, content.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    private static String fileSha(Path path) throws IOException, NoSuchAlgorithmException {
        if (Files.notExists(path)) return null;
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
        StringBuilder text = new StringBuilder(64);
        for (byte b : digest) text.append(String.format("%02x", b & 0xff));
        return text.toString();
    }

    private static void checkSource(String id, String name, String version) throws IOException {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && (version == null || version.equals(mod.getVersion()))
                && mod.getSource().getCanonicalFile().equals(new File("mods", name).getCanonicalFile()), "Wrong loaded " + id);
    }

    private static boolean noDedicatedFiles() {
        return Files.notExists(Paths.get("eula.txt")) && Files.notExists(Paths.get("server.properties"));
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
