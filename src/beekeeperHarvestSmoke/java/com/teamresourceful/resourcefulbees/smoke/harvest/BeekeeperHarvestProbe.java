package com.teamresourceful.resourcefulbees.smoke.harvest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.trade.BeekeeperHarvestGoal;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.IWorldEventListener;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.entity.ai.EntityAIVillagerRoutine;
import xy177.farmersfuturedelight.common.registry.FFDEntities;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;
import xy177.farmersfuturedelight.common.registry.FFDSounds;
import xy177.farmersfuturedelight.common.registry.FFDVillagerProfessionRetention;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationData;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationLifecycle;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;

/** Observes the installed goal on the integrated server's normal entity and world ticks. */
@Mod(modid = "rb112_beekeeper_harvest_probe", name = "Beekeeper Harvest Release Probe", version = "1.0",
        clientSideOnly = true, acceptableRemoteVersions = "*", dependencies = "required-after:resourcefulbees")
public final class BeekeeperHarvestProbe implements IWorldEventListener {
    private static final String MODE = "resourcefulbees.smoke.beekeeperHarvest";
    private static final String REPLACEMENT = MODE + ".replacementDelivery";
    private static final String WORLD = "RBBeekeeperHarvest";
    private static final String PLAYER = "RBHarvestProbe";
    private static final ResourceLocation BEEKEEPER = new ResourceLocation("resourcefulbees:beekeeper");
    private static final ResourceLocation LIBRARIAN = new ResourceLocation("minecraft:librarian");
    private static final String[] COMBS = {"coal", "iron", "gold", "diamond"};
    private static final long NEGATIVE_TICKS = 120;

    private enum Phase { CLAIM, IDLE, SCRAPES, UNOWNED, DISABLED, RESUMED }

    private final JsonObject evidence = new JsonObject();
    private final JsonArray scrapes = new JsonArray();
    private volatile boolean launched;
    private volatile JsonObject completed;
    private boolean reported;
    private ReplacementDeliveryWitness replacement;
    private WorldServer world;
    private Phase phase;
    private long since;
    private BlockPos floor;
    private BlockPos station;
    private BlockPos decoy;
    private BlockPos lectern;
    private EntityVillager beekeeper;
    private EntityVillager librarian;
    private boolean sawPending;
    private long lastScrape;
    private long lastSound;
    private int sounds;
    private int drops;
    private ItemStack drop = ItemStack.EMPTY;
    private long dropTick;
    private double dropDistanceSq;

    @Mod.EventHandler public void init(FMLInitializationEvent ignored) {
        if (Boolean.getBoolean(MODE)) MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void clientTick(TickEvent.ClientTickEvent event) throws IOException {
        if (event.phase != TickEvent.Phase.END || reported) return;
        Minecraft client = Minecraft.getMinecraft();
        if (!launched && client.currentScreen instanceof GuiMainMenu) {
            ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
            require(ffd != null && "1.7.1".equals(ffd.getVersion()) && FFDConfig.modernVillagerSystem,
                    "Expected FFD 1.7.1 with modern villagers enabled");
            client.gameSettings.pauseOnLostFocus = false;
            launched = true;
            client.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT));
        }
        JsonObject result = completed;
        if (result != null) {
            Files.write(client.mcDataDir.toPath().resolve("beekeeper-harvest.json"),
                    result.toString().getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            reported = true;
            client.shutdown();
        }
    }

    @SubscribeEvent public void worldTick(TickEvent.WorldTickEvent event) {
        if (!launched || completed != null || event.phase != TickEvent.Phase.END
                || !(event.world instanceof WorldServer) || event.world.provider.getDimension() != 0) return;
        WorldServer server = (WorldServer) event.world;
        EntityPlayerMP player = server.getMinecraftServer().getPlayerList().getPlayerByUsername(PLAYER);
        if (player == null || player.world != server) return;
        if (Boolean.getBoolean(REPLACEMENT)) {
            if (replacement == null) {
                replacement = new ReplacementDeliveryWitness(server, player);
                server.addEventListener(this);
            }
            JsonObject result = replacement.tick();
            if (result != null) {
                server.removeEventListener(this);
                completed = result;
            }
            return;
        }
        if (phase == null) setUp(server, player);
        long now = world.getTotalWorldTime();
        require(beekeeper.isEntityAlive() && now - since <= 900,
                "Lost the beekeeper or timed out in " + phase + " (item drops " + drops + ", sounds " + sounds + ")");
        switch (phase) {
            case CLAIM:
                sawPending |= station.equals(FFDWorkstationLifecycle.getPotentialWorkstation(beekeeper));
                requireQuietFull(0);
                if (!owns(beekeeper, station)) return;
                require(sawPending && BEEKEEPER.equals(beekeeper.getProfessionForge().getRegistryName()),
                        "Expected natural pending claim and beekeeper confirmation");
                evidence.addProperty("claim_tick", now);
                evidence.addProperty("saw_pending", sawPending);
                enter(Phase.IDLE);
                return;
            case IDLE:
                requireQuietFull(0);
                require(owns(beekeeper, station), "Lost idle claim");
                if (now - since < 35) return;
                evidence.addProperty("idle_ticks", now - since);
                beginWork(now);
                return;
            case SCRAPES:
                requireControls();
                if (observeScrape(scrapes.size() % COMBS.length) && scrapes.size() == COMBS.length) {
                    enter(Phase.UNOWNED);
                }
                return;
            case UNOWNED:
                requireControls();
                require(drops == COMBS.length && sounds == drops && nest(station).honeyLevel() == 0,
                        "Spent nest or unclaimed hive produced another harvest");
                if (now - since < NEGATIVE_TICKS || !owns(librarian, lectern) || lastWork(librarian) == 0L) return;
                evidence.addProperty("negative_ticks", now - since);
                evidence.addProperty("decoy_honey", nest(decoy).honeyLevel());
                require(LIBRARIAN.equals(librarian.getProfessionForge().getRegistryName()), "Native profession changed");
                evidence.addProperty("librarian_work_tick", lastWork(librarian));
                fill(station);
                FFDConfig.modernVillagerSystem = false;
                enter(Phase.DISABLED);
                return;
            case DISABLED:
                require(!FFDConfig.modernVillagerSystem && owns(beekeeper, station), "Switch witness lost the original site");
                requireQuietFull(COMBS.length);
                if (now - since < NEGATIVE_TICKS) return;
                evidence.addProperty("disabled_ticks", now - since);
                evidence.addProperty("disabled_honey", nest(station).honeyLevel());
                FFDConfig.modernVillagerSystem = true;
                evidence.addProperty("resumed_armed_tick", now);
                enter(Phase.RESUMED);
                return;
            case RESUMED:
                requireControls();
                if (!observeScrape(0)) return;
                evidence.add("scrapes", scrapes);
                evidence.addProperty("status", "PASS");
                world.removeEventListener(this);
                completed = evidence;
        }
    }

    private void setUp(WorldServer server, EntityPlayerMP player) {
        world = server;
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.setWorldTime(1000L);
        floor = new BlockPos(player.posX, 72, player.posZ);
        buildFloor(world, floor);
        station = floor.up().east(6);
        nestAt(station);
        player.setPositionAndUpdate(floor.getX() + 0.5D, floor.getY() + 1.0D, floor.getZ() + 2.5D);
        player.inventory.clear();
        world.addEventListener(this);
        beekeeper = new EntityVillager(world);
        place(beekeeper, floor);
        FFDProfessionWorkstations.markProfessionUnassigned(beekeeper);
        require(world.spawnEntity(beekeeper), "Could not spawn an unassigned villager");
        checkInstalled(beekeeper);
        evidence.addProperty("goal_priority", 4);
        enter(Phase.CLAIM);
    }

    private void beginWork(long now) {
        decoy = station.north(2);
        nestAt(decoy);
        BlockPos nativeFloor = floor.south(12);
        buildFloor(world, nativeFloor);
        lectern = nativeFloor.up().east(6);
        world.setBlockState(lectern, block(new ResourceLocation("farmers_future_delight:lectern")).getDefaultState());
        librarian = new EntityVillager(world);
        place(librarian, nativeFloor);
        librarian.setProfession(ForgeRegistries.VILLAGER_PROFESSIONS.getValue(LIBRARIAN));
        int career = FFDProfessionWorkstations.getMappings(LIBRARIAN, "librarian").get(0).getCareerId();
        ObfuscationReflectionHelper.setPrivateValue(EntityVillager.class, librarian, career + 1, "field_175563_bv");
        FFDVillagerProfessionRetention.release(librarian);
        librarian.getEntityData().setBoolean("farmers_future_delight:has_traded", true);
        require(world.spawnEntity(librarian) && LIBRARIAN.equals(librarian.getProfessionForge().getRegistryName()),
                "Failed to spawn native librarian control");
        checkInstalled(librarian);
        place(beekeeper, floor);
        beekeeper.getNavigator().clearPath();
        require(owns(beekeeper, station) && beekeeper.getDistanceSqToCenter(station) >= 4.0D,
                "Expected a confirmed station and the beekeeper outside the scrape radius");
        // Keep FFD's independent 300-tick work cooldown active during the first approach.
        beekeeper.getEntityData().setLong(FFDVillagerRestocking.LAST_WORKED_TAG, now);
        evidence.addProperty("work_armed_tick", now);
        evidence.addProperty("approach_start_distance_sq", beekeeper.getDistanceSqToCenter(station));
        world.setWorldTime(4000L);
        enter(Phase.SCRAPES);
    }

    private boolean observeScrape(int expectedIndex) {
        require(sounds == drops, "Block sound and item drop counts differ");
        if (drops == scrapes.size()) return false;
        require(drops == scrapes.size() + 1 && lastSound == dropTick && dropDistanceSq < 4.0D,
                "Expected one item and one sound inside the radius on the same tick");
        ResourceLocation expected = combId(expectedIndex);
        int honey = expectedIndex == COMBS.length - 1 ? 0 : 5;
        int remaining = COMBS.length - expectedIndex - 1;
        require(expected.equals(drop.getItem().getRegistryName()) && drop.getCount() == expectedIndex + 1
                && nest(station).honeyLevel() == honey && contents(station, "Honeycombs") == remaining
                && contents(station, "Bees") == 2, "Wrong FIFO output or hive state");
        if (phase == Phase.SCRAPES && lastScrape != 0L) {
            require(dropTick - lastScrape >= 40 && dropTick - lastScrape <= 102, "Wrong scrape cadence at a reachable site");
        } else if (phase == Phase.SCRAPES) {
            require(lastWork(beekeeper) == since, "Scrape did not run during FFD's work cooldown");
        }
        JsonObject sample = new JsonObject();
        sample.addProperty("tick", dropTick);
        sample.addProperty("distance_sq", dropDistanceSq);
        sample.addProperty("stack", expected.toString());
        sample.addProperty("count", drop.getCount());
        sample.addProperty("honey", honey);
        sample.addProperty("queue_remaining", remaining);
        sample.addProperty("occupants", contents(station, "Bees"));
        sample.addProperty("sound", FFDSounds.BEEHIVE_SHEAR.getRegistryName().toString());
        sample.addProperty("sound_tick", lastSound);
        scrapes.add(sample);
        lastScrape = dropTick;
        FMLLog.log.info("[beekeeper harvest smoke] {}", sample);
        return true;
    }

    private void requireQuietFull(int count) {
        require(drops == count && sounds == count && stillFull(station), "Full nest changed during " + phase);
    }

    private void requireControls() {
        require(owns(beekeeper, station), "Lost the confirmed station during " + phase);
        require(!FFDWorkstationData.get(world).isClaimed(decoy) && stillFull(decoy), "An unowned full hive changed or was claimed");
    }

    private static void checkInstalled(EntityVillager villager) {
        int count = 0;
        boolean routine = false;
        for (EntityAITasks.EntityAITaskEntry entry : villager.tasks.taskEntries) {
            if (entry.action instanceof BeekeeperHarvestGoal) {
                require(!routine && entry.priority == 4 && entry.action.getMutexBits() == 3, "Harvest goal does not precede FFD WORK navigation");
                count++;
            }
            if (entry.action instanceof EntityAIVillagerRoutine) routine = entry.priority == 5;
        }
        require(count == 1 && routine, "Expected one registered harvest goal and the normal FFD routine");
    }

    private boolean owns(EntityVillager villager, BlockPos pos) {
        FFDWorkstationData data = FFDWorkstationData.get(world);
        return pos.equals(FFDWorkstationLifecycle.getWorkstation(villager)) && data.isClaimed(pos)
                && !data.isClaimedByOther(pos, villager.getUniqueID());
    }

    private static long lastWork(EntityVillager villager) {
        return villager.getEntityData().getLong(FFDVillagerRestocking.LAST_WORKED_TAG);
    }

    private void enter(Phase next) {
        phase = next;
        since = world.getTotalWorldTime();
        FMLLog.log.info("[beekeeper harvest smoke] {} at {}", next, since);
    }

    static void buildFloor(WorldServer world, BlockPos origin) {
        for (int x = -3; x <= 10; x++) for (int z = -4; z <= 4; z++) {
            BlockPos ground = origin.add(x, 0, z);
            world.setBlockState(ground, Blocks.STONE.getDefaultState());
            if (x == -3 || x == 10 || z == -4 || z == 4) {
                world.setBlockState(ground.up(), Blocks.STONE.getDefaultState());
                world.setBlockState(ground.up(2), Blocks.STONE.getDefaultState());
            }
        }
    }

    static void place(EntityVillager villager, BlockPos ground) {
        villager.setPosition(ground.getX() + 0.5D, ground.getY() + 1.0D, ground.getZ() + 0.5D);
    }

    private void nestAt(BlockPos pos) {
        world.setBlockState(pos, block(new ResourceLocation("resourcefulbees:nest/oak/1")).getDefaultState());
        fill(pos);
    }

    private TileResourcefulNest nest(BlockPos pos) {
        require(world.getTileEntity(pos) instanceof TileResourcefulNest, "Missing tiered nest at " + pos);
        return (TileResourcefulNest) world.getTileEntity(pos);
    }

    private boolean stillFull(BlockPos pos) {
        return nest(pos).honeyLevel() == 5 && contents(pos, "Honeycombs") == COMBS.length && contents(pos, "Bees") == 2;
    }

    private int contents(BlockPos pos, String key) {
        TileEntity tile = nest(pos); // Keep inherited MC calls owned by TileEntity for probe reobf.
        return tile.writeToNBT(new NBTTagCompound()).getTagList(key, Constants.NBT.TAG_COMPOUND).tagCount();
    }

    private void fill(BlockPos pos) {
        TileResourcefulNest nest = nest(pos);
        TileEntity tile = nest;
        NBTTagCompound tag = tile.writeToNBT(new NBTTagCompound());
        NBTTagList queue = new NBTTagList();
        for (int i = 0; i < COMBS.length; i++) {
            ResourceLocation id = combId(i);
            Item item = ForgeRegistries.ITEMS.getValue(id);
            require(item != null && item != Items.AIR && id.equals(item.getRegistryName()), "Missing comb " + id);
            queue.appendTag(new ItemStack(item, i + 1).writeToNBT(new NBTTagCompound()));
        }
        NBTTagList occupants = new NBTTagList();
        for (int i = 0; i < 2; i++) {
            NBTTagCompound bee = new NBTTagCompound();
            bee.setString("id", FFDEntities.BEE_ID.toString());
            NBTTagCompound occupant = new NBTTagCompound();
            occupant.setTag("EntityData", bee);
            occupant.setInteger("MinOccupationTicks", 10000);
            occupants.appendTag(occupant);
        }
        tag.setTag("Honeycombs", queue);
        tag.setTag("Bees", occupants);
        tag.removeTag("ScrapeInProgress");
        tile.readFromNBT(tag);
        tile.markDirty();
        require(nest.honeyLevel() == 5, "Fixture did not fill a tier-one nest");
    }

    private static ResourceLocation combId(int index) {
        return new ResourceLocation("resourcefulbees", COMBS[index] + "_honeycomb");
    }

    static Block block(ResourceLocation id) {
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        require(block != null && id.equals(block.getRegistryName()), "Missing block " + id);
        return block;
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    @Override public void onEntityAdded(Entity entity) {
        if (replacement != null) {
            replacement.onEntityAdded(entity);
            return;
        }
        if (!(entity instanceof EntityItem)) return;
        BlockPos pos = new BlockPos(entity.posX, entity.posY, entity.posZ);
        require(!pos.equals(decoy), "Item produced by the unowned hive");
        if (!pos.equals(station)) return;
        drops++;
        drop = ((EntityItem) entity).getItem().copy();
        dropTick = world.getTotalWorldTime();
        dropDistanceSq = beekeeper.getDistanceSqToCenter(station);
    }

    @Override public void playSoundToAllNearExcept(EntityPlayer except, SoundEvent sound, SoundCategory category,
                                                   double x, double y, double z, float volume, float pitch) {
        if (replacement != null) {
            replacement.onSound(except, sound, category, x, y, z, volume, pitch);
            return;
        }
        if (sound != FFDSounds.BEEHIVE_SHEAR) return;
        BlockPos pos = new BlockPos(x, y, z);
        require(!pos.equals(decoy), "Unowned hive made a scrape sound");
        if (!pos.equals(station)) return;
        require(except == null && category == SoundCategory.BLOCKS && volume == 1.0F && pitch == 1.0F,
                "Wrong hive scrape sound parameters");
        sounds++;
        lastSound = world.getTotalWorldTime();
    }

    @Override public void notifyBlockUpdate(World w, BlockPos p, IBlockState old, IBlockState state, int flags) {}
    @Override public void notifyLightSet(BlockPos p) {}
    @Override public void markBlockRangeForRenderUpdate(int x0, int y0, int z0, int x1, int y1, int z1) {}
    @Override public void playRecord(SoundEvent sound, BlockPos p) {}
    @Override public void spawnParticle(int id, boolean ignore, double x, double y, double z, double dx, double dy, double dz, int... parameters) {}
    @Override public void spawnParticle(int id, boolean ignore, boolean minimum, double x, double y, double z, double dx, double dy, double dz, int... parameters) {}
    @Override public void onEntityRemoved(Entity entity) {}
    @Override public void broadcastSound(int id, BlockPos pos, int data) {}
    @Override public void playEvent(EntityPlayer player, int type, BlockPos pos, int data) {}
    @Override public void sendBlockBreakProgress(int breaker, BlockPos pos, int progress) {}
}
