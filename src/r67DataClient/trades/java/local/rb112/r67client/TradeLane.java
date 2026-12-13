package local.rb112.r67client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.minecraft.command.CommandReload;
import net.minecraft.command.ICommand;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.loot.LootTable;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.entity.living.LivingEvent.LivingUpdateEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;

/** Integrated-server lane; the caller owns the single client, save and receipt. */
public final class TradeLane {
    private static final String FORGE = "14.23.5.2859";
    private static final String R67_SHA = "0a6d83beb1a78c547393496e3b904182c28fceee8934e9317a16e2e6632bb1af";
    private static final String FFD_SHA = "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76";
    private static final String STEM = "rb_r67_uniform_trade_probe";
    private static final ResourceLocation COMB = new ResourceLocation("resourcefulbees", STEM + "_honeycomb");
    private static final ResourceLocation PROFESSION = new ResourceLocation("resourcefulbees", "beekeeper");
    private static final ResourceLocation VANILLA_LOOT = new ResourceLocation("minecraft", "chests/simple_dungeon");
    private static final String TRADE_ID = "resourcefulbees:beekeeper/3/" + COMB.getResourcePath();
    private static final String DATA = "data/resourcefulbees/";
    private static final String BEEKEEPER_DEFINITIONS = DATA + "villager_trade/beekeeper";
    private static final String BEEKEEPER_TAGS = DATA + "tags/villager_trade/beekeeper";
    private static final String DEFINITION = BEEKEEPER_DEFINITIONS + "/3/" + COMB.getResourcePath() + ".json";
    private static final String DRAW = DATA + "trade_set/beekeeper/level_3.json";
    private static final String PACK = "datapacks/rb-r67-uniform-trades";
    private static final String AUTHOR = "config/resourcefulbees/honeycombs/" + STEM + ".json";
    private static final String FFD_STATE = "farmers_future_delight:modern_trades";
    private static final String FFD_OFFER = "farmers_future_delight:offer";
    private static final String GENERATE = "/resourcefulbees generate trade beekeeper";
    private static final String RELOAD = "/reload";
    private static final float MIN = 0.125F, MAX = 0.625F, COVERED = 0.875F;
    private static final int DRAW_LIMIT = 64;
    private static final long SEED = 1719983436L;
    private static TradeLane active; // Integrated-server thread only.

    private enum Step { BEFORE, GENERATE, WRITTEN, RELOAD_CONFIG, RELOADED, RELOAD_COVER, SHADOWED }
    private enum Target { ABSENT, RANGE, EXACT }

    private final WorldServer world;
    private final World view;
    private final EntityPlayerMP player;
    private final MinecraftServer server;
    private final Path pack, resources, exported, tag3, cover;
    private final VillagerProfession profession;
    private final BlockPos anchor;
    private final List<Witness> retained = new ArrayList<>();
    private final JsonObject result = new JsonObject();
    private final JsonArray phases = new JsonArray();
    private final Set<Integer> rangeBits = new HashSet<>();
    private Step step = Step.BEFORE;
    private long nextTick;
    private LootTable vanillaLoot;
    private JsonObject command;
    private int vanillaReloads;
    private byte[] exportedBytes, tagBytes, coverBytes;
    private NBTTagList lowerRanks;
    private Map<String, NBTTagCompound> stockL3;

    public static void start(WorldServer world, EntityPlayerMP player, Path gameDir) throws Exception {
        requireSession(world, player);
        require(active == null, "lane is already active");
        active = new TradeLane(world, player, gameDir.toRealPath());
    }

    public static JsonObject tick(WorldServer world, EntityPlayerMP player) throws Exception {
        TradeLane lane = active;
        if (lane == null) return null;
        requireSession(world, player);
        require(world == lane.world && player == lane.player, "world or player changed during the lane");
        if (lane.view.getTotalWorldTime() < lane.nextTick) return null;
        try {
            JsonObject proof = lane.runStep();
            if (proof != null) active = null;
            return proof;
        } catch (Exception | AssertionError failure) {
            active = null;
            throw new AssertionError("R67 uniform trade / " + lane.step + ": " + failure.getMessage(), failure);
        }
    }

    private TradeLane(WorldServer world, EntityPlayerMP player, Path game) throws Exception {
        this.world = world;
        this.view = world;
        this.player = player;
        this.server = world.getMinecraftServer();
        require(FORGE.equals(ForgeVersion.getVersion()), "expected Forge " + FORGE);
        verifyMod("resourcefulbees", null, R67_SHA);
        verifyMod("farmers_future_delight", "1.7.1", FFD_SHA);
        Path config = game.resolve("config");
        require(config.equals(Loader.instance().getConfigDir().toPath().toRealPath()), "wrong active game config directory");
        Path save = view.getSaveHandler().getWorldDirectory().toPath().toRealPath();
        require(save.startsWith(game.resolve("saves")) && !save.equals(game.resolve("saves")),
                "expected a save inside the active game directory");
        pack = save.resolve(PACK);
        resources = config.resolve("resourcefulbees/resources");
        exported = resources.resolve(DEFINITION);
        tag3 = resources.resolve(BEEKEEPER_TAGS + "/level_3.json");
        cover = pack.resolve(DEFINITION);
        requireUnwritten();
        requireMissing(pack.resolve(DATA + "villager_trade"));
        byte[] author = readFile(game.resolve(AUTHOR));
        JsonObject honeycomb = json(author).getAsJsonObject("honeycomb");
        require(new JsonPrimitive(false).equals(honeycomb.get("block"))
                && uniform(MIN, MAX).equals(honeycomb.getAsJsonObject("tradeData").get("reputationDiscount")),
                "wrong startup comb authoring fixture");
        byte[] draw = readFile(pack.resolve(DRAW));
        JsonObject drawSet = json(draw);
        require(drawSet.entrySet().size() == 4 && new JsonPrimitive(DRAW_LIMIT).equals(drawSet.get("amount"))
                && new JsonPrimitive(false).equals(drawSet.get("allow_duplicates"))
                && new JsonPrimitive("#resourcefulbees:beekeeper/level_3").equals(drawSet.get("trades"))
                && new JsonPrimitive("resourcefulbees:beekeeper/level_3").equals(drawSet.get("random_sequence")),
                "the private pack must change only the size of the stock L3 draw");
        Item item = ForgeRegistries.ITEMS.getValue(COMB);
        ResourceLocation block = new ResourceLocation("resourcefulbees", COMB.getResourcePath() + "_block");
        require(item != null && COMB.equals(item.getRegistryName()) && !ForgeRegistries.BLOCKS.containsKey(block)
                && !ForgeRegistries.ITEMS.containsKey(block), "private comb was not registered as a blockless item at startup");
        profession = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(PROFESSION);
        require(profession != null && PROFESSION.equals(profession.getRegistryName()), "missing RB beekeeper profession");
        BlockPos position = ((Entity) player).getPosition();
        anchor = new BlockPos((position.getX() >> 4) << 4, view.getActualHeight() - 8, (position.getZ() >> 4) << 4);
        vanillaLoot = loot();
        nextTick = view.getTotalWorldTime() + 1;
        result.addProperty("schema", 1);
        result.addProperty("forge", FORGE);
        result.addProperty("port_sha256", R67_SHA);
        result.addProperty("ffd", "1.7.1:9983436");
        result.addProperty("ffd_sha256", FFD_SHA);
        result.addProperty("trade_id", TRADE_ID);
        result.addProperty("registered_item", COMB.toString());
        result.addProperty("save", save.getFileName().toString());
        result.add("author", file(AUTHOR, author));
        result.add("draw_set", file(PACK + "/" + DRAW, draw));
        result.add("pack_meta", file(PACK + "/pack.mcmeta", readFile(pack.resolve("pack.mcmeta"))));
        result.add("phases", phases);
    }

    private JsonObject runStep() throws Exception {
        nextTick = view.getTotalWorldTime() + 1;
        require(loot() == vanillaLoot, "unexpected vanilla reload outside of this lane's command");
        switch (step) {
            case BEFORE:
                requireUnwritten();
                observe("before", Target.ABSENT, SEED);
                break;
            case GENERATE:
                requireUnwritten();
                command = dispatch(GENERATE, "resourcefulbees", "generate", "trade", "beekeeper");
                exportedBytes = readFile(exported);
                tagBytes = readFile(tag3);
                verifyExport();
                result.add("generated_definition", file("config/resourcefulbees/resources/" + DEFINITION, exportedBytes));
                result.add("generated_level3_tag", file("config/resourcefulbees/resources/" + BEEKEEPER_TAGS + "/level_3.json", tagBytes));
                nextTick += 4; // Give the write-only case five real world ticks, without a reload.
                break;
            case WRITTEN:
                verifyUnchangedFiles();
                observe("written", Target.ABSENT, SEED);
                break;
            case RELOAD_CONFIG:
                verifyUnchangedFiles();
                command = dispatch(RELOAD, "reload");
                break;
            case RELOADED:
                verifyUnchangedFiles();
                observe("reloaded", Target.RANGE, SEED, 93317827L, 34857623L);
                require(rangeBits.size() >= 2, "new uniform offers did not produce distinct native float values");
                break;
            case RELOAD_COVER:
                verifyUnchangedFiles();
                writeCover();
                command = dispatch(RELOAD, "reload");
                break;
            case SHADOWED:
                verifyUnchangedFiles();
                observe("shadowed", Target.EXACT, SEED);
                require(vanillaReloads == 2, "expected two completed vanilla reloads");
                JsonObject assertions = new JsonObject();
                assertions.addProperty("generated_uniform_on_disk", true);
                assertions.addProperty("write_alone_left_new_offers_unchanged", true);
                assertions.addProperty("vanilla_reloads", vanillaReloads);
                assertions.addProperty("new_l3_multipliers_in_range", true);
                assertions.addProperty("distinct_range_samples", rangeBits.size());
                assertions.addProperty("same_id_equal_bounds_exact", true);
                assertions.addProperty("retained_offers_nbt_unchanged", true);
                assertions.addProperty("stock_l1_l2_nbt_and_l3_pool_unchanged", true);
                assertions.addProperty("config_bytes_unchanged_after_reloads", true);
                result.add("assertions", assertions);
                result.addProperty("status", "PASS");
                return result;
            default: throw new AssertionError(step);
        }
        step = Step.values()[step.ordinal() + 1];
        return null;
    }

    private void requireUnwritten() throws IOException {
        // The real generator exports all its beekeeper files, not just the probe ID. Never overwrite
        // an earlier run or another lane's beekeeper exports. Other config resources are allowed.
        requireMissing(resources.resolve(BEEKEEPER_DEFINITIONS));
        requireMissing(resources.resolve(BEEKEEPER_TAGS));
        requireMissing(cover);
    }

    private void verifyExport() {
        JsonObject trade = json(exportedBytes);
        require(uniform(MIN, MAX).equals(trade.get("reputation_discount"))
                && new JsonPrimitive(COMB.toString()).equals(trade.getAsJsonObject("gives").get("id")),
                "generate did not write the typed uniform discount and the private comb");
        JsonObject tag = json(tagBytes);
        int references = 0;
        for (JsonElement value : tag.getAsJsonArray("values")) {
            if (new JsonPrimitive(TRADE_ID).equals(value)) references++;
        }
        require(new JsonPrimitive(false).equals(tag.get("replace")) && references == 1,
                "generate did not append exactly one private ID to its L3 tag");
    }

    private void verifyUnchangedFiles() throws IOException {
        require(Arrays.equals(exportedBytes, readFile(exported)) && Arrays.equals(tagBytes, readFile(tag3)),
                "generated config bytes changed after the command");
        if (coverBytes == null) requireMissing(cover);
        else require(Arrays.equals(coverBytes, readFile(cover)), "the private world definition changed");
    }

    private void writeCover() throws Exception {
        requireMissing(pack.resolve(DATA + "villager_trade"));
        JsonObject definition = json(exportedBytes);
        definition.add("reputation_discount", uniform(COVERED, COVERED));
        Files.createDirectories(cover.getParent());
        require(cover.getParent().toRealPath().equals(cover.getParent()), "linked private cover directory");
        Files.write(cover, (definition + "\n").getBytes(StandardCharsets.UTF_8), CREATE_NEW);
        coverBytes = readFile(cover);
        require(definition.equals(json(coverBytes)), "same-ID world definition did not round-trip");
        result.add("world_cover", file(PACK + "/" + DEFINITION, coverBytes));
    }

    private LootTable loot() {
        LootTable table = world.getLootTableManager().getLootTableFromLocation(VANILLA_LOOT);
        require(table != LootTable.EMPTY_LOOT_TABLE, "missing vanilla loot-cache control " + VANILLA_LOOT);
        return table;
    }

    private JsonObject dispatch(String input, String name, String... args) {
        boolean reload = RELOAD.equals(input);
        ICommand registered = server.getCommandManager().getCommands().get(name);
        require(registered != null && (!reload || registered instanceof CommandReload)
                && server.canUseCommand(reload ? 3 : 2, name), "missing real administrative command " + name);
        CommandWitness sender = new CommandWitness(server);
        int code;
        MinecraftForge.EVENT_BUS.register(sender);
        try {
            code = server.getCommandManager().executeCommand(sender, input);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(sender);
        }
        require(code == 1 && sender.events == 1 && sender.event.getCommand() == registered
                && !sender.event.isCanceled() && sender.event.getException() == null
                && Arrays.equals(args, sender.event.getParameters()), "command did not execute normally: " + input + " " + sender.feedback);
        LootTable after = loot();
        require((after != vanillaLoot) == reload, "vanilla loot cache did not agree with command: " + input);
        if (reload) {
            vanillaLoot = after;
            vanillaReloads++;
        } else {
            require(sender.generated, "missing standard generate acknowledgement: " + sender.feedback);
        }
        JsonObject proof = new JsonObject();
        proof.addProperty("input", input);
        proof.addProperty("world_tick", view.getTotalWorldTime());
        proof.addProperty("result", code);
        proof.addProperty("forge_events", sender.events);
        proof.addProperty("canceled", sender.event.isCanceled());
        proof.addProperty("vanilla_loot_cache_refreshed", reload);
        proof.addProperty("vanilla_reload_success_message", sender.reloadSuccess);
        proof.add("feedback", sender.feedback);
        return proof;
    }

    private void observe(String phase, Target target, long... seeds) throws Exception {
        JsonObject row = new JsonObject();
        row.addProperty("phase", phase);
        row.addProperty("world_tick", view.getTotalWorldTime());
        row.addProperty("vanilla_reloads", vanillaReloads);
        row.add("command", command);
        command = null;
        JsonArray unchanged = new JsonArray();
        for (Witness old : retained) {
            NBTTagCompound actual = nativeOffers(old.entity);
            require(old.offers.equals(actual), "live Offers NBT changed for " + old.entity.getUniqueID());
            JsonObject oldRow = identity(old.entity, actual);
            oldRow.addProperty("offers_nbt_equal", true);
            unchanged.add(oldRow);
        }
        row.add("retained", unchanged);
        JsonArray fresh = new JsonArray();
        for (long seed : seeds) fresh.add(sample(target, seed));
        row.add("fresh", fresh);
        phases.add(row);
    }

    private JsonObject sample(Target target, long seed) throws Exception {
        int index = retained.size();
        BlockPos spot = anchor.add(2 + 3 * (index % 4), 0, 2 + 3 * (index / 4));
        require(view.isBlockLoaded(spot) && view.isAirBlock(spot) && view.isAirBlock(spot.up()), "probe villager spot is not free and loaded");
        EntityVillager villager = new EntityVillager(view);
        Entity entity = villager;
        EntityLiving living = villager;
        living.setNoAI(true);
        living.enablePersistence();
        entity.setNoGravity(true);
        entity.setEntityInvulnerable(true);
        entity.setLocationAndAngles(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, 0, 0);
        villager.setProfession(profession);
        require(view.spawnEntity(entity) && !save(villager).hasKey("Offers", NBT.TAG_COMPOUND), "fresh beekeeper already has offers or failed to spawn");
        ((EntityLivingBase) villager).getRNG().setSeed(SEED);
        MerchantRecipeList first = villager.getRecipes(null);
        require(first != null && !first.isEmpty() && save(villager).getInteger("CareerLevel") == 1
                && first.get(0).writeToTags().hasKey(FFD_OFFER, NBT.TAG_COMPOUND), "L1 did not generate in modern FFD mode");
        NBTTagList two = promote(villager, 10, 2, recipes(nativeOffers(villager)));
        if (lowerRanks == null) lowerRanks = two;
        require(lowerRanks.equals(two), "fresh L1/L2 native offers changed");
        ((EntityLivingBase) villager).getRNG().setSeed(seed);
        promote(villager, 70, 3, two);
        NBTTagCompound offers = nativeOffers(villager);
        NBTTagList ledger = recipes(offers);
        MerchantRecipeList live = villager.getRecipes(null);
        require(live != null && live.size() == ledger.tagCount() && offers.equals(nativeOffers(villager))
                && ledger.tagCount() - two.tagCount() < DRAW_LIMIT, "merchant read changed Offers or hit the L3 draw limit");

        Map<String, NBTTagCompound> stock = new TreeMap<>();
        JsonObject found = null;
        for (int i = 0; i < ledger.tagCount(); i++) {
            NBTTagCompound entry = ledger.getCompoundTagAt(i);
            require(entry.equals(live.get(i).writeToTags()), "actual merchant offer differs from its native Offers NBT");
            String item = entry.getCompoundTag("sell").getString("id");
            if (COMB.toString().equals(item)) {
                require(i >= two.tagCount() && found == null && target != Target.ABSENT, "private offer is early, repeated, or in the wrong rank");
                found = targetOffer(i, entry, target);
            } else if (i >= two.tagCount()) {
                // Selection order and random buy counts can change when the new offer joins the pool.
                NBTTagCompound stable = entry.copy();
                stable.getCompoundTag("buy").removeTag("Count");
                stable.getCompoundTag("buyB").removeTag("Count");
                require(stock.put(item, stable) == null, "duplicate stock L3 result " + item);
            }
        }
        require((found == null) == (target == Target.ABSENT), "private L3 offer missing after an explicit reload");
        if (stockL3 == null) {
            require(stock.size() == 21 && stock.containsKey("farmers_future_delight:honeycomb"), "incomplete stock L3 draw; check pre-staged pack");
            stockL3 = stock;
            JsonArray ids = new JsonArray();
            for (String id : stock.keySet()) ids.add(new JsonPrimitive(id));
            result.add("stock_l3_items", ids);
        }
        require(stockL3.equals(stock), "unrelated stock L3 offers changed");
        if (target == Target.ABSENT && index > 0) {
            require(retained.get(0).offers.equals(offers), "same-seed L3 baseline changed when only writing config");
        }
        retained.add(new Witness(villager, offers));
        JsonObject row = identity(entity, offers);
        row.addProperty("l3_seed", seed);
        row.addProperty("rank", 3);
        row.addProperty("rank2_offer_count", two.tagCount());
        row.addProperty("stock_l3_offer_count", stock.size());
        row.add("target", found);
        return row;
    }

    private JsonObject targetOffer(int index, NBTTagCompound offer, Target target) {
        NBTTagCompound ffd = offer.getCompoundTag(FFD_OFFER);
        require(offer.hasKey(FFD_OFFER, NBT.TAG_COMPOUND) && ffd.hasKey("priceMultiplier", NBT.TAG_FLOAT)
                && ffd.getInteger("experience") == 5 && offer.getInteger("maxUses") == 7
                && offer.getCompoundTag("sell").getByte("Count") == 2, "wrong native FFD offer for the generated comb");
        float price = ffd.getFloat("priceMultiplier");
        int bits = Float.floatToIntBits(price);
        if (target == Target.RANGE) {
            require(Float.isFinite(price) && price >= MIN && price <= MAX, "native float outside the generated range: " + price);
            rangeBits.add(bits);
        } else require(bits == Float.floatToIntBits(COVERED), "native float not exactly 0.875 after same-ID cover: " + price);
        JsonObject row = new JsonObject();
        row.addProperty("recipe_index", index);
        row.addProperty("price_multiplier", price);
        row.addProperty("price_multiplier_bits", bits);
        row.addProperty("native_recipe_snbt", offer.toString());
        return row;
    }

    private static NBTTagList promote(EntityVillager villager, int experience, int rank, NBTTagList previous) {
        NBTTagCompound data = villager.getEntityData();
        NBTTagCompound state = data.getCompoundTag(FFD_STATE);
        state.setInteger("experience", experience); // Seed XP, never the rank or the recipe list.
        data.setTag(FFD_STATE, state);
        require(!MinecraftForge.EVENT_BUS.post(new LivingUpdateEvent(villager)), "living update canceled");
        NBTTagCompound saved = save(villager);
        require(saved.getInteger("CareerLevel") == rank && data.getCompoundTag(FFD_STATE).getInteger("level") == rank,
                "normal Forge/FFD progression did not reach rank " + rank);
        NBTTagList next = recipes(saved.getCompoundTag("Offers")).copy();
        require(next.tagCount() > previous.tagCount(), "promotion added no native offers at rank " + rank);
        for (int i = 0; i < previous.tagCount(); i++) {
            require(previous.getCompoundTagAt(i).equals(next.getCompoundTagAt(i)), "promotion changed earlier native offers");
        }
        return next;
    }

    private NBTTagCompound nativeOffers(EntityVillager villager) {
        Entity entity = villager;
        require(!entity.isDead && world.getEntityFromUuid(entity.getUniqueID()) == entity, "witness villager left the live world index");
        NBTTagCompound saved = save(villager);
        require(PROFESSION.toString().equals(saved.getString("ProfessionName")) && saved.hasKey("Offers", NBT.TAG_COMPOUND),
                "no native beekeeper Offers tag for " + entity.getUniqueID());
        // ItemStack's writer may attach its live nested stack tag. Compare detached snapshots.
        return saved.getCompoundTag("Offers").copy();
    }

    private static NBTTagCompound save(EntityVillager villager) {
        NBTTagCompound tag = new NBTTagCompound();
        villager.writeEntityToNBT(tag);
        return tag;
    }

    private static NBTTagList recipes(NBTTagCompound offers) {
        return offers.getTagList("Recipes", NBT.TAG_COMPOUND);
    }

    private static JsonObject identity(Entity entity, NBTTagCompound offers) throws Exception {
        JsonObject row = new JsonObject();
        row.addProperty("uuid", entity.getUniqueID().toString());
        row.addProperty("entity_id", entity.getEntityId());
        row.addProperty("offer_count", recipes(offers).tagCount());
        row.addProperty("offers_snbt_sha256", sha256(offers.toString().getBytes(StandardCharsets.UTF_8)));
        return row;
    }

    private static final class Witness {
        final EntityVillager entity;
        final NBTTagCompound offers;

        Witness(EntityVillager entity, NBTTagCompound offers) {
            this.entity = entity;
            this.offers = offers;
        }
    }

    /** Observe the actual Forge command event and feedback, delegating permission and context to the real server. */
    public static final class CommandWitness implements ICommandSender {
        private final MinecraftServer server;
        final JsonArray feedback = new JsonArray();
        CommandEvent event;
        int events;
        boolean generated, reloadSuccess;

        CommandWitness(MinecraftServer server) { this.server = server; }

        @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
        public void onCommand(CommandEvent observed) {
            if (observed.getSender() == this) {
                event = observed;
                events++;
            }
        }

        @Override public String getName() { return server.getName(); }
        @Override public boolean canUseCommand(int level, String name) { return server.canUseCommand(level, name); }
        @Override public World getEntityWorld() { return server.getEntityWorld(); }
        @Override public MinecraftServer getServer() { return server; }
        @Override public boolean sendCommandFeedback() { return true; } // Feedback for this sender only; no gamerule change.

        @Override public void sendMessage(ITextComponent message) {
            String text = message.getUnformattedText();
            feedback.add(new JsonPrimitive(text));
            generated |= "Generated Resourceful Bees beekeeper trades.".equals(text);
            reloadSuccess |= message instanceof TextComponentTranslation
                    && "commands.reload.success".equals(((TextComponentTranslation) message).getKey());
        }
    }

    private static void requireSession(WorldServer world, EntityPlayerMP player) {
        MinecraftServer server = world.getMinecraftServer();
        require(server != null && !server.isDedicatedServer() && server.isCallingFromMinecraftThread()
                && server.getWorld(0) == world && player.getServerWorld() == world && player.connection != null
                && server.getPlayerList().getPlayerByUUID(((Entity) player).getUniqueID()) == player,
                "call on the integrated server thread with its logged-in overworld player");
    }

    private static void requireMissing(Path path) throws IOException {
        for (Path parent = path.getParent(); parent != null; parent = parent.getParent()) {
            if (Files.notExists(parent, NOFOLLOW_LINKS)) continue;
            require(Files.isDirectory(parent, NOFOLLOW_LINKS) && parent.toRealPath().equals(parent), "linked or non-directory parent " + parent);
            break;
        }
        require(Files.notExists(path, NOFOLLOW_LINKS), "expected an unused probe path: " + path);
    }

    private static byte[] readFile(Path path) throws IOException {
        require(Files.isRegularFile(path, NOFOLLOW_LINKS) && path.toRealPath().equals(path), "missing or linked probe file " + path);
        return Files.readAllBytes(path);
    }

    private static JsonObject file(String path, byte[] bytes) throws Exception {
        JsonObject file = new JsonObject();
        file.addProperty("path", path);
        file.addProperty("sha256", sha256(bytes));
        file.addProperty("text", new String(bytes, StandardCharsets.UTF_8));
        return file;
    }

    private static JsonObject json(byte[] bytes) {
        return new JsonParser().parse(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static JsonObject uniform(float min, float max) {
        JsonObject object = new JsonObject();
        object.addProperty("type", "minecraft:uniform");
        object.addProperty("min", min);
        object.addProperty("max", max);
        return object;
    }

    private static void verifyMod(String id, String version, String expectedSha) throws Exception {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && (version == null || version.equals(mod.getVersion())), "wrong loaded mod " + id);
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(mod.getSource().toPath())) {
            byte[] buffer = new byte[65536];
            for (int size; (size = in.read(buffer)) != -1;) hash.update(buffer, 0, size);
        }
        require(expectedSha.equals(hex(hash.digest())), "wrong loaded jar bytes for " + id);
    }

    private static String sha256(byte[] bytes) throws Exception {
        return hex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(64);
        for (byte b : bytes) text.append(Character.forDigit((b & 0xff) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
        return text.toString();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
