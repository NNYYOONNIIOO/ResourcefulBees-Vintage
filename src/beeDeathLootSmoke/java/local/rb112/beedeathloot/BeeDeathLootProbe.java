package local.rb112.beedeathloot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.command.CommandReload;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Only vanilla input and observable Forge events; no production loot evaluator is called by the probe. */
@Mod(modid = BeeDeathLootProbe.ID, name = "Bee death loot witness", version = "1", clientSideOnly = true,
        acceptedMinecraftVersions = "[1.12.2]", dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = BeeDeathLootProbe.ID, value = Side.CLIENT)
public final class BeeDeathLootProbe {
    public static final String ID = "rb_bee_death_loot_probe";
    private static final boolean ENABLED = Boolean.getBoolean("rb.beeDeathLoot.probe");
    private static final String RUN = System.getProperty("rb.beeDeathLoot.run", "");
    private static final String RELEASE = System.getProperty("rb.beeDeathLoot.release", "");
    private static final boolean TYPED = "r57".equals(RELEASE);
    private static final String SCHEMA = "rb-bee-death-loot-v1", WORLD = "rb112-bee-death-loot";
    private static final String TYPED_SCHEMA = "rb-bee-death-loot-typed-v1";
    private static final String TABLE = "data/resourcefulbees/loot_table/entities/coal_bee.json";
    private static final String EXPORT = "resourcefulbees/resources/" + TABLE;
    private static final String PARKED = "bee-death-loot-withdrawn-coal_bee.json", CMD = "resourcefulbees";
    private static final String PACK_FILE = "z_rb_death_loot_typed.zip", PACK_ARCHIVE = "bee-death-loot-typed-packs";
    private static final String PACK_META = "{\"pack\":{\"pack_format\":1,\"description\":\"RB typed death loot probe\"}}\n";
    private static final String REJECT = "Resourceful Bees kept the previous server resources: Unsupported bee death loot in ";
    private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final ResourceLocation POLLEN = new ResourceLocation("resourcefulbees", "pollen");
    private static final AxisAlignedBB ARENA = new AxisAlignedBB(9, 64, 6, 14, 69, 11);
    private static final Pattern GENERATED = Pattern.compile("Generated ([1-9][0-9]{0,5}) Resourceful Bees loot tables\\.");

    private enum Step {
        DEFAULT, GENERATE, BEFORE_RELOAD, ENABLE, DRY, WET, WITHDRAW, RESTORED,
        INSTALL_ENTITY_EMPTY, ENTITY_EMPTY, REMOVE_ENTITY_EMPTY, LOWER_RESTORED, INSTALL_ALIAS_EMPTY, ALIAS_EMPTY,
        INSTALL_BAD_TYPE, REJECT_RETAINED, INSTALL_TYPED_ACTIVE, TYPED_ACTIVE;
        boolean command() {
            switch (this) {
                case GENERATE: case ENABLE: case WITHDRAW: case INSTALL_ENTITY_EMPTY: case REMOVE_ENTITY_EMPTY:
                case INSTALL_ALIAS_EMPTY: case INSTALL_BAD_TYPE: case INSTALL_TYPED_ACTIVE: return true;
                default: return false;
            }
        }
        String key() { return name().toLowerCase(java.util.Locale.ROOT); }
    }
    private static final Step[] STEPS = TYPED ? new Step[]{Step.DEFAULT, Step.GENERATE, Step.BEFORE_RELOAD,
            Step.ENABLE, Step.DRY, Step.WET, Step.INSTALL_ENTITY_EMPTY, Step.ENTITY_EMPTY, Step.REMOVE_ENTITY_EMPTY,
            Step.LOWER_RESTORED, Step.INSTALL_ALIAS_EMPTY, Step.ALIAS_EMPTY, Step.INSTALL_TYPED_ACTIVE, Step.TYPED_ACTIVE,
            Step.INSTALL_BAD_TYPE, Step.REJECT_RETAINED} : Arrays.copyOf(Step.values(), Step.RESTORED.ordinal() + 1);

    private enum Pack {
        ENTITY_EMPTY("entity-empty", "minecraft:entity"), ALIAS_EMPTY("alias-empty", "entity"),
        BAD_TYPE("bad-type", "minecraft:block"), TYPED_ACTIVE("typed-active", "minecraft:entity");
        final String label, type;
        Pack(String label, String type) { this.label = label; this.type = type; }
    }

    private static final StringBuilder TRACE = new StringBuilder();
    private static volatile Death death;
    private static volatile Command command;
    private static volatile IntegratedServer closing;
    private static volatile boolean stopArmed;
    private static volatile int saves;
    private static Future<?> stopRequest;
    private static WorldServer world;
    private static UUID host;
    private static Path profile;
    private static Path export;
    private static Path worldPack, packArchive;
    private static Pack installed;
    private static String installedHash;
    private static String generated;
    private static Throwable error;
    private static int phase, index;
    private static long since, started;
    private static boolean owned, finished;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (closing != null) {
            try { awaitStop(mc); }
            catch (Exception failure) {
                FMLLog.log.error("[bee death loot] safe close failed", failure);
                error = failure;
                if (closing.isServerStopped()) finish(mc, false);
                else finished = true; // Do not disconnect a still-running server; the launcher bounds this case.
            }
            return;
        }
        try {
            if (!owned) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                checkLease(mc);
                owned = true;
                started = since = System.nanoTime();
                ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
                require(ffd != null && "1.7.1".equals(ffd.getVersion()), "wrong loaded FFD version");
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 3;
                mc.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT).enableCommands());
                return;
            }
            Step step = STEPS[index];
            long now = System.nanoTime();
            require(now - started < TimeUnit.SECONDS.toNanos(300) && now - since < TimeUnit.SECONDS.toNanos(phase == 0 ? 110 : 26),
                    "timeout " + step + " phase " + phase);
            if (mc.player == null || mc.world == null || mc.currentScreen != null || mc.player.ticksExisted < 25) return;
            if (phase == 0) {
                require(mc.getIntegratedServer() != null && mc.getConnection() != null && mc.getConnection().getNetworkManager().isLocalChannel(),
                        "no native integrated connection");
                host = mc.player.getUniqueID();
                server(mc, () -> { prepare(hostPlayer(mc)); return null; });
                row(TYPED ? TYPED_SCHEMA : SCHEMA, RUN, RELEASE, WORLD, host);
                advance(1);
            } else if (phase == 1) {
                if (step.command()) {
                    server(mc, () -> { prepareCommand(step); return null; });
                    command = new Command(step);
                    mc.player.sendChatMessage(step == Step.GENERATE ? "/resourcefulbees generate loot" : "/reload");
                    advance(4);
                } else {
                    death = server(mc, () -> spawn(step));
                    advance(2);
                }
            } else if (phase == 2) {
                Entity replica = mc.world.getEntityByID(death.bee.getEntityId());
                if (replica == null || mc.player.getHeldItemMainhand().getItem() != Items.IRON_SWORD) return;
                // Only the tracked replica, not a locally spawned bee or a server-side damage helper.
                require(replica instanceof EntityLiving && replica.getUniqueID().equals(death.bee.getUniqueID()) && replica.isEntityAlive(), "wrong tracked bee");
                if (mc.player.getDistanceSq(replica) > 12.25 || !mc.player.canEntityBeSeen(replica)) return;
                death.sent = true;
                mc.playerController.attackEntity(mc.player, replica);
                advance(3);
            } else if (phase == 3) {
                String[] witness = server(mc, BeeDeathLootProbe::observeDeath);
                if (witness == null) return;
                row((Object[]) witness);
                death = null;
                next(mc);
            } else if (phase == 4 && command.acks != 0) {
                Command pending = command;
                String[] witness = server(mc, () -> observeCommand(pending));
                if (witness == null) return;
                row((Object[]) witness);
                if (pending.step == Step.GENERATE) generated = witness[7];
                command = null;
                next(mc);
            }
        } catch (Throwable failure) {
            if (owned) beginStop(mc, failure);
            else { FMLLog.log.error("[bee death loot] invalid slot lease", failure); finished = true; }
        }
    }

    private static void prepare(EntityPlayerMP player) throws IOException {
        world = player.getServerWorld();
        require(player.dimension == 0 && !player.isSpectator() && !player.isCreative() && player.canUseCommand(2, CMD)
                && player.canUseCommand(2, "reload"), "expected local survival operator");
        Path save = world.getSaveHandler().getWorldDirectory().toPath().toRealPath();
        require(save.equals(profile.resolve("saves").resolve(WORLD)), "wrong save root");
        Path config = Loader.instance().getConfigDir().toPath().toRealPath();
        require(config.equals(profile.resolve("config")), "unexpected Forge config root");
        export = config.resolve(EXPORT);
        require(!Files.exists(export) && !Files.exists(profile.resolve(PARKED)), "coal export already present before default control");
        if (TYPED) {
            Path datapacks = Files.createDirectories(save.resolve("datapacks"));
            require(datapacks.toRealPath().equals(datapacks), "unexpected datapacks root");
            worldPack = datapacks.resolve(PACK_FILE);
            packArchive = Files.createDirectory(profile.resolve(PACK_ARCHIVE));
            require(!Files.exists(worldPack), "typed override already present before default control");
        }
        world.getGameRules().setOrCreateGameRule("doMobLoot", "true");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.setWorldTime(6000);
        for (int x = 7; x < 14; x++) for (int z = 7; z < 10; z++)
            world.setBlockState(new BlockPos(x, 64, z), Blocks.STONE.getDefaultState(), 3);
        player.connection.setPlayerLocation(8.5, 65, 8.5, -90F, 12F);
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        player.inventoryContainer.detectAndSendChanges();
    }

    private static Death spawn(Step step) {
        require(pollenItems().isEmpty(), "previous pollen contaminated " + step);
        Entity entity = EntityList.createEntityByIDFromName(COAL, world);
        require(entity instanceof EntityLiving && COAL.equals(EntityList.getKey(entity)), "missing registered coal bee");
        EntityLiving bee = (EntityLiving) entity;
        // Set only the starting FFD nectar flag through its normal NBT reader. The bee is never killed by NBT.
        NBTTagCompound tag = bee.writeToNBT(new NBTTagCompound());
        require(!tag.hasKey("DeathLootTable"), "unexpected explicit 1.12 table on the bee");
        boolean wet = step != Step.DRY;
        tag.setBoolean("HasNectar", wet);
        bee.readFromNBT(tag);
        bee.setNoAI(true);
        bee.setNoGravity(true);
        bee.setHealth(1F); // A plain survival attack is lethal even at partial cooldown.
        bee.setLocationAndAngles(11, 65, 8.5, 90F, 0F);
        require(bee.isEntityAlive() && !bee.isChild() && nectar(bee) == wet && world.spawnEntity(bee), "invalid bee fixture");
        return new Death(step, bee, wet, world.getTotalWorldTime());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void died(LivingDeathEvent event) {
        Death target = death;
        if (!ENABLED || target == null || target.bee != event.getEntityLiving()) return;
        target.deaths++;
        target.tick = world.getTotalWorldTime();
        target.deathWet = nectar(target.bee);
        target.source = event.getSource();
        target.mobLoot = world.getGameRules().getBoolean("doMobLoot");
        target.invalid |= !target.sent || event.isCanceled() || target.deaths != 1 || !playerDamage(target.source) || !target.mobLoot;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void captured(LivingDropsEvent event) {
        Death target = death;
        if (!ENABLED || target == null || target.bee != event.getEntityLiving()) return;
        target.drops++;
        target.invalid |= event.isCanceled() || target.deaths != 1 || target.drops != 1 || event.getSource() != target.source
                || !event.isRecentlyHit() || event.getLootingLevel() != 0;
        target.captured = event.getDrops().stream().mapToInt(BeeDeathLootProbe::pollen).sum();
    }

    private static String[] observeDeath() throws Exception {
        Death d = death;
        require(!d.invalid, "wrong native death / Forge drop witness at " + d.step);
        long now = world.getTotalWorldTime();
        if (d.deaths == 0 || now < d.tick + 3) return null;
        require(d.drops == 1 && !d.bee.isEntityAlive() && d.deathWet == d.spawnWet, "death did not finish with expected nectar");
        List<EntityItem> items = pollenItems();
        int inWorld = items.stream().mapToInt(BeeDeathLootProbe::pollen).sum();
        require(inWorld == d.captured, "Forge captured pollen " + d.captured + " versus spawned " + inWorld);
        String[] observed = fields("death", d.step.key(), d.bee.getUniqueID(), COAL, flag(d.spawnWet), flag(d.deathWet), d.spawnTick,
                d.tick, now, d.deaths, d.drops, d.source.getDamageType(), flag(d.mobLoot), flag(Files.exists(export)), d.captured, inWorld);
        if (TYPED) observed = append(observed, packHash());
        // Only after counting the actual world items; keep them out of the next death in the same arena.
        for (EntityItem item : items) item.setDead();
        return observed;
    }

    private static void prepareCommand(Step step) throws Exception {
        if (step == Step.GENERATE) { require(!Files.exists(export), "export would overwrite a pre-existing table"); return; }
        boolean parked = step == Step.INSTALL_BAD_TYPE;
        require(generated != null && (!parked || !Files.exists(export)) &&
                generated.equals(fileHash(parked ? profile.resolve(PARKED) : export)), "export changed before reload");
        switch (step) {
            case WITHDRAW: withdrawExport(); break;
            case INSTALL_ENTITY_EMPTY: changePack(null, Pack.ENTITY_EMPTY); break;
            case REMOVE_ENTITY_EMPTY: changePack(Pack.ENTITY_EMPTY, null); break;
            case INSTALL_ALIAS_EMPTY: changePack(null, Pack.ALIAS_EMPTY); break;
            case INSTALL_TYPED_ACTIVE:
                changePack(Pack.ALIAS_EMPTY, Pack.TYPED_ACTIVE);
                withdrawExport(); // Prove the typed table alone supplies pollen; the exact original is kept.
                break;
            case INSTALL_BAD_TYPE: changePack(Pack.TYPED_ACTIVE, Pack.BAD_TYPE); break;
            default: break;
        }
    }

    private static void withdrawExport() throws Exception {
        Files.move(export, profile.resolve(PARKED)); // No REPLACE_EXISTING, never remove other exports.
        require(!Files.exists(export) && generated.equals(fileHash(profile.resolve(PARKED))), "coal export was not withdrawn");
    }

    private static String packHash() throws Exception {
        if (installed == null) {
            require(!Files.exists(worldPack), "unexpected world coal override");
            return "-";
        }
        require(installedHash.equals(fileHash(worldPack)), "world coal override changed outside the fixture");
        return installedHash;
    }

    private static void changePack(Pack expected, Pack next) throws Exception {
        require(TYPED && installed == expected, "incorrect typed override transition");
        packHash();
        if (installed != null) Files.move(worldPack, packArchive.resolve(installed.label + ".zip"));
        installed = next;
        installedHash = null;
        if (next == null) return;
        String marker = "\"type\":\"" + next.type + "\",";
        String payload = "{" + marker + "\"pools\":[]}\n";
        if (next == Pack.TYPED_ACTIVE) {
            String original = new String(Files.readAllBytes(export), StandardCharsets.UTF_8);
            int brace = original.indexOf('{');
            require(brace >= 0 && original.substring(0, brace).trim().isEmpty(), "cannot annotate exporter JSON");
            payload = original.substring(0, brace + 1) + marker + original.substring(brace + 1);
        }
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(worldPack, StandardOpenOption.CREATE_NEW))) {
            zipEntry(zip, "pack.mcmeta", PACK_META);
            zipEntry(zip, TABLE, payload);
        }
        installedHash = fileHash(worldPack);
    }

    private static void zipEntry(ZipOutputStream zip, String name, String value) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setTime(0);
        zip.putNextEntry(entry);
        zip.write(value.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onCommand(CommandEvent event) {
        Command c = command;
        if (!ENABLED || c == null || !(event.getSender() instanceof EntityPlayerMP)) return;
        EntityPlayerMP sender = (EntityPlayerMP) event.getSender();
        if (!sender.getUniqueID().equals(host)) return;
        boolean isGenerate = CMD.equals(event.getCommand().getName()) && Arrays.equals(event.getParameters(), new String[]{"generate", "loot"});
        boolean isReload = event.getCommand() instanceof CommandReload && event.getParameters().length == 0;
        c.events++;
        c.tick = world.getTotalWorldTime();
        c.event = event;
        c.invalid |= c.events != 1 || (!TYPED && event.isCanceled()) || sender.getServerWorld() != world
                || !sender.canUseCommand(2, event.getCommand().getName()) || !(c.step == Step.GENERATE ? isGenerate : isReload);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void chat(ClientChatReceivedEvent event) {
        Command c = command;
        if (!ENABLED || c == null || event.isCanceled()) return;
        if (c.step == Step.GENERATE) {
            Matcher match = GENERATED.matcher(event.getMessage().getUnformattedText());
            if (match.matches()) { c.count = Integer.parseInt(match.group(1)); c.ack("generated"); }
        } else if (event.getMessage() instanceof TextComponentTranslation
                && "commands.reload.success".equals(((TextComponentTranslation) event.getMessage()).getKey())) c.ack("success");
        else if (TYPED && event.getMessage().getUnformattedText().startsWith(REJECT + worldPack + ":" + TABLE + ";"))
            c.ack("rejected");
    }

    private static String[] observeCommand(Command c) throws Exception {
        require(!c.invalid && c.events == 1 && c.acks == 1, "no matching operator command and feedback at " + c.step);
        long now = world.getTotalWorldTime();
        if (now < c.tick + (c.step == Step.GENERATE ? 2 : 8)) return null;
        // Both this subscriber and the mod reload handler are LOWEST. Read the event on the server after dispatch.
        boolean canceled = TYPED && c.event.isCanceled();
        boolean expectedReject = c.step == Step.INSTALL_BAD_TYPE;
        if (TYPED) require(canceled == expectedReject && (c.step == Step.GENERATE ? "generated" :
                expectedReject ? "rejected" : "success").equals(c.feedback), "wrong final cancel/feedback at " + c.step);
        boolean active = Files.exists(export);
        require(active == (c.step != Step.WITHDRAW && c.step != Step.INSTALL_TYPED_ACTIVE && c.step != Step.INSTALL_BAD_TYPE),
                "wrong coal export state after " + c.step);
        String hash = fileHash(active ? export : profile.resolve(PARKED));
        require(c.step == Step.GENERATE || hash.equals(generated), "reloaded input changed");
        String[] ordinary = fields("cmd", c.step.key(), c.tick, now, c.events, c.acks, flag(active), hash, c.count);
        return TYPED ? append(ordinary, Integer.toString(flag(canceled)), c.feedback, packHash()) : ordinary;
    }

    private static List<EntityItem> pollenItems() {
        return world.getEntitiesWithinAABB(EntityItem.class, ARENA, item -> item != null && !item.isDead && pollen(item) > 0);
    }

    private static int pollen(EntityItem item) {
        ItemStack stack = item.getItem();
        return POLLEN.equals(stack.getItem().getRegistryName()) ? stack.getCount() : 0;
    }

    private static boolean nectar(EntityLiving bee) { return bee.writeToNBT(new NBTTagCompound()).getBoolean("HasNectar"); }
    private static boolean playerDamage(DamageSource cause) {
        Entity source = cause.getTrueSource();
        return "player".equals(cause.getDamageType()) && source instanceof EntityPlayerMP && source.getUniqueID().equals(host) && source.world == world;
    }

    private static String fileHash(Path file) throws Exception {
        require(file.toRealPath().equals(file) && Files.isRegularFile(file) && Files.size(file) > 0 && Files.size(file) <= 8192, "invalid exported table: " + file);
        byte[] sha = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
        StringBuilder text = new StringBuilder();
        for (byte b : sha) text.append(Character.forDigit((b & 255) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
        return text.toString();
    }

    @SubscribeEvent public static void saved(WorldEvent.Save event) {
        if (ENABLED && stopArmed && closing != null && event.getWorld() == closing.getWorld(0)) saves++;
    }

    private static void next(Minecraft mc) {
        if (++index == STEPS.length || "r55".equals(RELEASE)) beginStop(mc, null);
        else advance(1);
    }

    private static void beginStop(Minecraft mc, Throwable failure) {
        error = failure;
        death = null;
        command = null;
        if (failure != null) FMLLog.log.error("[bee death loot] index=" + index + " phase=" + phase, failure);
        closing = mc.getIntegratedServer();
        if (closing == null) { finish(mc, false); return; }
        mc.displayGuiScreen(null);
        stopRequest = closing.addScheduledTask(() -> { stopArmed = true; closing.initiateShutdown(); });
    }

    private static void awaitStop(Minecraft mc) throws Exception {
        if (stopRequest == null || !stopRequest.isDone() || !closing.isServerStopped()) return;
        stopRequest.get();
        if (mc.world != null || mc.getIntegratedServer() != null) mc.loadWorld(null);
        if (!(mc.currentScreen instanceof GuiMainMenu)) mc.displayGuiScreen(new GuiMainMenu());
        require(mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning(), "client did not detach");
        row("close", saves, 1, 1);
        finish(mc, saves > 0);
    }

    private static void finish(Minecraft mc, boolean saved) {
        finished = true;
        String result = error == null && saved ? "COMPLETE\t" + RUN : "FAIL\t" + RUN + "\t" + (error == null ? "no stop save" : error);
        try {
            Files.write(profile.resolve("bee-death-loot-actions.tsv"), TRACE.toString().getBytes(StandardCharsets.US_ASCII), StandardOpenOption.CREATE_NEW);
            Files.write(profile.resolve("bee-death-loot-result.txt"), (result + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (IOException failure) { FMLLog.log.error("[bee death loot] cannot write evidence", failure); }
        mc.shutdown();
    }

    private static void checkLease(Minecraft mc) throws IOException {
        profile = mc.mcDataDir.toPath().toRealPath();
        String expected = System.getProperty("rb.beeDeathLoot.game", "");
        require(RUN.matches("[0-9a-f]{32}") && ("r55".equals(RELEASE) || "r56".equals(RELEASE) || TYPED) && !expected.isEmpty()
                && profile.equals(Paths.get(expected).toRealPath()) && "client".equals(profile.getFileName().toString())
                && "rb-active-instance".equals(profile.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(profile.resolve(".rb-bee-death-loot-fixture")), StandardCharsets.US_ASCII))
                && !Files.exists(profile.resolve("saves").resolve(WORLD)), "not a fresh leased profile");
    }

    private static EntityPlayerMP hostPlayer(Minecraft mc) {
        EntityPlayerMP player = mc.getIntegratedServer().getPlayerList().getPlayerByUUID(host);
        require(player != null && (world == null || player.getServerWorld() == world), "fixture host left the integrated world");
        return player;
    }

    private static <T> T server(Minecraft mc, Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(() -> { hostPlayer(mc); return action.call(); });
        mc.getIntegratedServer().addScheduledTask(task);
        return task.get(8, TimeUnit.SECONDS);
    }

    private static void advance(int next) { phase = next; since = System.nanoTime(); }
    private static void require(boolean okay, String reason) { if (!okay) throw new IllegalStateException(reason); }
    private static int flag(boolean bit) { return bit ? 1 : 0; }
    private static String[] fields(Object... values) { return Arrays.stream(values).map(String::valueOf).toArray(String[]::new); }
    private static String[] append(String[] result, String... tail) {
        String[] extended = Arrays.copyOf(result, result.length + tail.length);
        System.arraycopy(tail, 0, extended, result.length, tail.length);
        return extended;
    }
    private static void row(Object... values) { TRACE.append(String.join("\t", fields(values))).append('\n'); }

    private static final class Death {
        final Step step;
        final EntityLiving bee;
        final boolean spawnWet;
        final long spawnTick;
        volatile boolean sent;
        int deaths, drops, captured;
        long tick;
        boolean invalid, deathWet, mobLoot;
        DamageSource source;
        Death(Step step, EntityLiving bee, boolean spawnWet, long spawnTick) {
            this.step = step; this.bee = bee; this.spawnWet = spawnWet; this.spawnTick = spawnTick;
        }
    }

    private static final class Command {
        final Step step;
        int events, acks, count;
        boolean invalid;
        long tick;
        CommandEvent event;
        String feedback;
        Command(Step step) { this.step = step; }
        void ack(String message) { feedback = message; acks++; }
    }
}
