package com.teamresourceful.resourcefulbees.smoke.hivecycle;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.beehouse.BeeHousePart;
import com.teamresourceful.resourcefulbees.beehouse.BlockBeeHouse;
import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.block.BlockBeehive;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

import javax.annotation.Nullable;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Mod(modid = BeeHiveCycleProbe.ID, name = "Bee Hive Cycle Probe", version = "1.0", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = BeeHiveCycleProbe.ID, value = Side.CLIENT)
public final class BeeHiveCycleProbe {
    static final String ID = "rb_bee_hive_cycle_probe";
    private static final String PROPERTY = "resourcefulbees.smoke.hiveCycle";
    private static final String WORLD = "rb-bee-hive-cycle-qa";
    private static final String SEARCH = "TicksWithoutNectar";
    private static final String COOLDOWN = "ResourcefulHiveCooldown";
    private static final int EXPIRED_SEARCH = 3620;
    private static final EnumFacing EXIT = EnumFacing.EAST;
    private static final ResourceLocation COAL_BEE = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final long START = System.nanoTime();
    private static final List<Lane> lanes = new ArrayList<>();
    private static boolean launched, finished;
    private static volatile String result;
    private static long zero;
    private static String environment;

    private static boolean enabled() { return Boolean.getBoolean(PROPERTY); }
    private static boolean reference() { return Boolean.getBoolean(PROPERTY + ".reference"); }
    private static boolean flowers() { return Boolean.getBoolean(PROPERTY + ".flowers"); }

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (!enabled() || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (!launched && mc.currentScreen instanceof GuiMainMenu) {
                check(!new File(mc.mcDataDir, "saves/" + WORLD).exists(), "not an isolated world");
                launched = true;
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 6;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9963505L, GameType.CREATIVE,
                        false, false, WorldType.FLAT).enableCommands());
            }
            String snapshot = result;
            if (snapshot != null) finish(mc, snapshot);
            else if (System.nanoTime() - START > TimeUnit.SECONDS.toNanos(200)) finish(mc, "FAIL wall-clock timeout\n");
        } catch (Exception failed) {
            throw new IllegalStateException("hive cycle client failed", failed);
        }
    }

    private static void finish(Minecraft mc, String report) throws Exception {
        finished = true;
        Files.write(new File(mc.mcDataDir, "bee-hive-cycle-result.txt").toPath(), report.getBytes(StandardCharsets.UTF_8));
        mc.shutdown();
    }

    @SubscribeEvent public static void worldTick(TickEvent.WorldTickEvent event) {
        if (!enabled() || result != null || event.phase != TickEvent.Phase.END || !(event.world instanceof WorldServer)
                || event.world.provider.getDimension() != 0 || event.world.playerEntities.isEmpty()) return;
        WorldServer world = (WorldServer) event.world;
        if (!WORLD.equals(world.getWorldInfo().getWorldName())) return;
        int elapsed = (int) (world.getTotalWorldTime() - zero);
        try {
            if (lanes.isEmpty()) {
                setup(world);
                return;
            }
            check(world.isDaytime() && !world.isRaining() && !world.isThundering(), "not a clear daylight tick");
            for (Lane lane : lanes) if (!lane.complete) lane.observe(world, elapsed);
            if (lanes.stream().allMatch(lane -> lane.complete)) result = report(reference() ? "REPRODUCED" : "PASS");
            else check(elapsed <= 2400, "tick budget elapsed");
        } catch (Throwable failure) {
            FMLLog.log.error("[bee hive cycle] server probe failed", failure);
            result = report("FAIL tick=" + elapsed + " " + failure);
        }
    }

    private static void setup(WorldServer world) {
        environment = "minecraft=" + Loader.instance().getMCVersionString() + " ffd="
                + Loader.instance().getIndexedModList().get("farmers_future_delight").getVersion() + " manual=" + BeeConfig.manualMode;
        check(!BeeConfig.manualMode, "requires default automatic mode");
        for (String rule : new String[]{"doMobSpawning", "doDaylightCycle", "doWeatherCycle"})
            world.getGameRules().setOrCreateGameRule(rule, "false");
        world.setWorldTime(6000);
        world.getWorldInfo().setRaining(false);
        world.getWorldInfo().setThundering(false);
        world.setRainStrength(0F);
        world.setThunderStrength(0F);
        zero = world.getTotalWorldTime();
        BlockPos center = world.playerEntities.get(0).getPosition().up(3);
        BlockResourcefulNest oak = PortContent.nest(NestMaterial.OAK, HiveTier.ONE);
        if (flowers()) {
            check(!reference(), "flower matrix and old-cycle reproduction are separate modes");
            setupFlowers(center, oak.getDefaultState().withProperty(BlockResourcefulNest.FACING, EXIT));
            for (Lane lane : lanes) lane.place(world);
            return;
        }
        BlockBeeHouse apiary = ApiaryContent.apiary(ApiaryTier.TWO);
        BlockBeeHouse flow = FlowHiveContent.FLOW_HIVE;
        lanes.add(new Lane("nest", center.add(-24, 0, -19), oak.getDefaultState().withProperty(BlockResourcefulNest.FACING, EXIT), false, true));
        lanes.add(new Lane("nest-existing", center.add(20, 0, -19), oak.getDefaultState().withProperty(BlockResourcefulNest.FACING, EXIT), true, true));
        lanes.add(new Lane("apiary", center.add(-24, 0, 19), apiary.getDefaultState().withProperty(BeeHousePart.FACING, EXIT), false, true));
        lanes.add(new Lane("flow-hive-existing", center.add(20, 0, 19), flow.getDefaultState().withProperty(BeeHousePart.FACING, EXIT), true, true));
        lanes.add(new Lane("ffd-hive", center.add(-24, 0, 0), FFDBlocks.BEEHIVE.getDefaultState().withProperty(BlockBeehive.FACING, EXIT), false, false));
        for (Lane lane : lanes) lane.place(world);
    }

    private static void setupFlowers(BlockPos center, IBlockState nest) {
        String[] substrates = {"mycelium", "podzol", "crimson_nylium", "warped_nylium"};
        IBlockState[] states = {Blocks.MYCELIUM.getDefaultState(), Blocks.DIRT.getStateFromMeta(2),
                ffdFlower("crimson_nylium"), ffdFlower("warped_nylium")};
        for (String species : new String[]{"red_mushroom", "crimson_fungus", "warped_fungus"}) {
            for (int i = 0; i < substrates.length; i++) {
                flowerLane(center, nest, species + "-" + substrates[i], PortContent.id(species + "_bee"),
                        states[i], Blocks.DIRT.getDefaultState());
            }
        }
        flowerLane(center, nest, "nether_quartz-quartz_block", PortContent.id("nether_quartz_bee"),
                Blocks.QUARTZ_BLOCK.getDefaultState(), Blocks.QUARTZ_ORE.getDefaultState());
        flowerLane(center, nest, "coal-coal_block", COAL_BEE, Blocks.COAL_BLOCK.getDefaultState(),
                Blocks.COAL_ORE.getDefaultState());
    }

    private static IBlockState ffdFlower(String path) {
        ResourceLocation id = new ResourceLocation("farmers_future_delight", path);
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        check(block != null && block != Blocks.AIR && id.equals(block.getRegistryName()), "Missing FFD substrate " + id);
        return block.getDefaultState();
    }

    private static void flowerLane(BlockPos center, IBlockState nest, String name, ResourceLocation bee,
                                   IBlockState flower, IBlockState decoy) {
        int i = lanes.size();
        BlockPos home = center.add(-42 + 28 * (i % 4), 0, -42 + 28 * (i / 4));
        lanes.add(new Lane(name, home, nest, false, true, bee, flower, decoy));
    }

    private static NBTTagList occupants(TileEntity tile) {
        return tile.writeToNBT(new NBTTagCompound()).getTagList("Bees", NBT.TAG_COMPOUND);
    }

    private static NBTTagCompound entityData(NBTTagCompound occupant) { return occupant.getCompoundTag("EntityData"); }
    private static NBTTagCompound data(Entity bee) { return bee.writeToNBT(new NBTTagCompound()); }
    private static Vec3d location(Entity bee) { return new Vec3d(bee.posX, bee.posY, bee.posZ); }

    private static void check(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    private static String report(String outcome) {
        StringBuilder report = new StringBuilder(outcome).append('\n').append(environment).append('\n');
        for (Lane lane : lanes) report.append(lane.summary()).append('\n');
        return report.toString();
    }

    private static final class Lane {
        final String name;
        final BlockPos home, flower, decoy;
        final IBlockState state, flowerState;
        @Nullable final IBlockState decoyState;
        final ResourceLocation beeType;
        final boolean previousSave, preserveUuid;
        TileEntity tile;
        EntityResourcefulBee original;
        UUID releasedId;
        int entered = -1, storedTicks = -1, release = -1, search = -1, ffdSearch = -1, cooldown = -1,
                pollination = -1, nectar = -1, returned = -1, wetRelease = -1, combPayments = -1;
        boolean complete;
        Vec3d exit;
        double distance;

        Lane(String name, BlockPos home, IBlockState state, boolean previousSave, boolean preserveUuid) {
            this(name, home, state, previousSave, preserveUuid, COAL_BEE, Blocks.COAL_BLOCK.getDefaultState(), null);
        }

        Lane(String name, BlockPos home, IBlockState state, boolean previousSave, boolean preserveUuid,
             ResourceLocation beeType, IBlockState flowerState, @Nullable IBlockState decoyState) {
            this.name = name;
            this.home = home;
            this.flower = home.offset(EXIT, 4);
            this.decoy = home.offset(EXIT, 2).north();
            this.state = state;
            this.previousSave = previousSave;
            this.preserveUuid = preserveUuid;
            this.beeType = beeType;
            this.flowerState = flowerState;
            this.decoyState = decoyState;
        }

        void place(WorldServer world) {
            for (BlockPos p : new BlockPos[]{home, home.up(), home.offset(EXIT), flower}) {
                world.getChunkProvider().provideChunk(p.getX() >> 4, p.getZ() >> 4);
                check(world.isAirBlock(p), name + " fixture must start in unobstructed air at " + p);
            }
            world.setBlockState(home.down(), Blocks.STONE.getDefaultState());
            check(world.setBlockState(home, state), name + " could not place hive");
            Block block = state.getBlock();
            if (block instanceof BlockBeeHouse) block.onBlockPlacedBy(world, home, state, null, new ItemStack(block));
            tile = world.getTileEntity(home);
            check(tile != null && occupants(tile).tagCount() == 0, name + " missing fresh tile");
            check(world.setBlockState(flower, flowerState), name + " could not place source " + flowerState);
            if (decoyState != null) {
                check(world.isAirBlock(decoy) && world.setBlockState(decoy, decoyState), name + " could not place decoy");
            }
            EntityResourcefulBee seed = (EntityResourcefulBee) EntityList.createEntityByIDFromName(beeType, world);
            check(seed != null && !seed.isAIDisabled(), name + " missing live AI for " + beeType);
            check(seed.isFlower(flower), name + " expected source " + flowerState + " in the real flower selector");
            check(decoyState == null || !seed.isFlower(decoy), name + " decoy matches the flower selector: " + decoyState);
            seed.setCustomNameTag("cycle-" + name);
            seed.setHivePos(home);
            seed.setLocationAndAngles(home.getX() + 1.75D, home.getY() + .25D, home.getZ() + .5D, 0F, 0F);
            NBTTagCompound nbt = new NBTTagCompound();
            check(seed.writeToNBTAtomically(nbt), name + " could not save live fixture");
            // Skip the uneventful first three minutes outside, not the entry, occupation or subsequent AI ticks.
            nbt.setInteger(SEARCH, EXPIRED_SEARCH);
            original = (EntityResourcefulBee) EntityList.createEntityFromNBT(nbt, world);
            check(original != null && data(original).getInteger(SEARCH) == EXPIRED_SEARCH, name + " live entity state failed to round-trip");
            check(world.spawnEntity(original), name + " could not spawn fixture");
        }

        void observe(WorldServer world, int tick) {
            check(world.isAirBlock(home.offset(EXIT)) && world.getBlockState(flower).equals(flowerState),
                    name + " exit or valid flower changed");
            NBTTagList stored = occupants(tile);
            if (entered < 0) {
                if (stored.tagCount() == 0) {
                    check(tick < 20, name + " timed-out bee never entered the hive via its AI");
                    return;
                }
                entered = tick;
                check(stored.tagCount() == 1 && original.isDead && !entityData(stored.getCompoundTagAt(0)).getBoolean("HasNectar"),
                        name + " expected a single nectarless occupant from AI entry");
                NBTTagCompound captured = entityData(stored.getCompoundTagAt(0));
                storedTicks = captured.getInteger(SEARCH);
                if (!reference() && preserveUuid) check(!captured.hasKey(SEARCH), name + " wrote a transient search timer");
                if (previousSave) {
                    NBTTagCompound old = tile.writeToNBT(new NBTTagCompound());
                    NBTTagCompound legacy = entityData(old.getTagList("Bees", NBT.TAG_COMPOUND).getCompoundTagAt(0));
                    legacy.setInteger(SEARCH, EXPIRED_SEARCH);
                    tile.readFromNBT(old);
                    check(entityData(occupants(tile).getCompoundTagAt(0)).getInteger(SEARCH) == EXPIRED_SEARCH,
                            name + " failed to stage old save data");
                }
                return;
            }
            List<EntityResourcefulBee> live = world.getEntitiesWithinAABB(EntityResourcefulBee.class,
                    new AxisAlignedBB(home).grow(19D), bee -> bee.isEntityAlive() && ("cycle-" + name).equals(bee.getCustomNameTag()));
            check(live.size() <= 1 && stored.tagCount() <= 1, name + " duplicate bee");
            if (release < 0) {
                if (live.isEmpty()) return;
                EntityResourcefulBee bee = live.get(0);
                release = tick;
                releasedId = bee.getUniqueID();
                exit = location(bee);
                NBTTagCompound nbt = data(bee);
                search = nbt.getInteger(SEARCH);
                ffdSearch = nbt.getInteger("TicksSincePollination");
                cooldown = nbt.getInteger(COOLDOWN);
                check(stored.tagCount() == 0 && !bee.hasNectar() && home.equals(bee.getHivePos()) && bee.isFlower(flower),
                        name + " release was not a nectarless bee with a valid nearby flower and the expected home");
                if (flowers()) check(bee.getFlowerPos() == null, name + " did not start with an undiscovered flower");
                check(!preserveUuid || original.getUniqueID().equals(releasedId), name + " changed UUID across the port hive");
                if (!reference()) check(search <= 2 && cooldown <= 2, name + " release retained the timed-out search or used a cooldown");
                return;
            }
            if (returned >= 0) {
                if (live.isEmpty()) return;
                EntityResourcefulBee bee = live.get(0);
                wetRelease = tick;
                combPayments = tile.writeToNBT(new NBTTagCompound()).getTagList("Honeycombs", NBT.TAG_COMPOUND).tagCount();
                check(stored.tagCount() == 0 && !bee.hasNectar() && releasedId.equals(bee.getUniqueID())
                                && data(bee).getInteger(COOLDOWN) <= 2 && combPayments == 1,
                        name + " expected the real nectar delivery to pay a comb and release the same bee");
                complete = true;
                return;
            }
            if (stored.tagCount() != 0) {
                returned = tick;
                check(live.isEmpty(), name + " stored and live at the same time");
                boolean storedNectar = entityData(stored.getCompoundTagAt(0)).getBoolean("HasNectar");
                if (reference()) {
                    check(returned - release <= 6 && search > 3600 && pollination < 0 && nectar < 0 && !storedNectar,
                            name + " reference did not show immediate nectarless reentry");
                } else {
                    check(entered < release && release < pollination && pollination < nectar && nectar < returned
                                    && distance > 2.0D && storedNectar,
                            name + " expected real travel, pollination and legitimate nectar-carrying return");
                }
                // Keep one nest ticking through actual nectar delivery and the next, nectar-cleared exit.
                complete = reference() || !"nest".equals(name);
                return;
            }
            if (!live.isEmpty()) {
                EntityResourcefulBee bee = live.get(0);
                check(releasedId.equals(bee.getUniqueID()), name + " observed a different bee after release");
                distance = Math.max(distance, location(bee).distanceTo(exit));
                if (pollination < 0 && bee.isPollinating()) {
                    check(flower.equals(bee.getFlowerPos()), name + " pollinated an unexpected position");
                    pollination = tick;
                }
                if (nectar < 0 && bee.hasNectar()) nectar = tick;
            }
        }

        String summary() {
            Block source = flowerState.getBlock();
            return String.format(Locale.ROOT, "%s previousSave=%s id=%s releasedId=%s entry=%d storedSearch=%d release=%d search=%d ffdSearch=%d cooldown=%d pollination=%d nectar=%d return=%d travel=%.2f wetRelease=%d paidCombs=%d complete=%s bee=%s flower=%s@%d",
                    name, previousSave, original == null ? null : original.getUniqueID(), releasedId, entered, storedTicks, release, search,
                    ffdSearch, cooldown, pollination, nectar, returned, distance, wetRelease, combPayments, complete,
                    beeType, source.getRegistryName(), source.getMetaFromState(flowerState));
        }
    }
}
