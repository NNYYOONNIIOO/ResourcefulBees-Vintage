package com.teamresourceful.resourcefulbees.smoke.beekeepersave;

import com.google.gson.JsonObject;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.SoundEvents;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.world.IWorldEventListener;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationLifecycle;

import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.position;
import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.registerLoadWitness;
import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.require;
import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.step;

/** Same empty workstation across a normal Anvil checkpoint. Both work sounds come from scheduled villager AI. */
final class WorkCooldownWitness {
    private static final BlockPos SITE = LegacyStationWitness.FLOOR.up().east(2);
    private static final ResourceLocation NEST = new ResourceLocation("resourcefulbees", "nest/oak/1");
    private static final String BEEKEEPER = "resourcefulbees:beekeeper";
    private static final String TRADES = "farmers_future_delight:modern_trades";
    private static final String WORK_CHECK = "lastWorkCheck";
    private static final String WORKED = FFDVillagerRestocking.LAST_WORKED_TAG;
    private static final int WORK_INTERVAL = 300;
    private static final double WORK_RADIUS_SQ = 1.73D * 1.73D;

    private WorkCooldownWitness() {}

    static NBTTagCompound write(WorldServer world, JsonObject proof) {
        LegacyStationWitness.buildRoom(world);
        Block hive = ForgeRegistries.BLOCKS.getValue(NEST);
        require(hive != null && NEST.equals(hive.getRegistryName()) && world.setBlockState(SITE, hive.getDefaultState()),
                "Cannot place the cooldown workstation");
        EntityVillager villager = new EntityVillager(world);
        villager.setLocationAndAngles(SITE.getX() - 0.5, SITE.getY(), SITE.getZ() + 0.5, 0, 0);
        villager.enablePersistence();
        FFDProfessionWorkstations.markProfessionUnassigned(villager);
        require(world.spawnEntity(villager), "Cannot spawn cooldown witness villager");
        for (int i = 0; i < 1200 && !SITE.equals(FFDWorkstationLifecycle.getWorkstation(villager)); i++) step(world, villager);
        checkSite(world, villager);
        trade(villager);
        JsonObject record = awaitWork(world, villager, world.getTotalWorldTime() + 1200);
        long tick = lastWorked(villager);
        require(trades(villager).getLong("lastRestock") == tick && trades(villager).getInteger("restocksToday") == 1,
                "Writer did not capture a real restock in the work tick");
        trade(villager); // One used offer at the checkpoint. The next work must respect the restock interval.
        NBTTagCompound saved = snapshot(villager);
        require(saved.getCompoundTag(TRADES).equals(forgeTrades(saved)) && forgeTrades(saved).getLong(WORK_CHECK) == tick,
                "Writer did not serialize the FFD work check into both copies");
        proof.add("work_cooldown", finishRecord(record, saved));
        return saved;
    }

    static void checkDiskTicket(WorldServer world, NBTTagCompound saved) throws Exception {
        LegacyStationWitness.checkDiskTicket(world, saved, SITE);
    }

    static void reopen(WorldServer world, NBTTagCompound saved, JsonObject proof) throws Exception {
        UUID id = saved.getUniqueId("UUID");
        checkDiskTicket(world, saved);
        LegacyStationWitness.AnvilEntity witness = new LegacyStationWitness.AnvilEntity(world, id);
        registerLoadWitness(witness);
        try {
            LegacyStationWitness.loadRoom(world, false);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(witness);
        }
        require(witness.raw != null, "Missing cooldown villager in the cold Anvil payload");
        NBTTagCompound raw = witness.raw;
        require(raw.getCompoundTag(TRADES).equals(saved.getCompoundTag(TRADES))
                && forgeTrades(raw).equals(forgeTrades(saved))
                && raw.getCompoundTag("Offers").equals(saved.getCompoundTag("Offers")), "Anvil changed the saved work or trade state");
        Entity entity = world.getEntityFromUuid(id);
        require(entity instanceof EntityVillager && entity.ticksExisted == 0, "No unticked villager with writer UUID");
        EntityVillager villager = (EntityVillager) entity;
        checkSite(world, villager);
        long tick = world.getTotalWorldTime();
        require(lastWorked(villager) == tick && forgeTrades(raw).getLong(WORK_CHECK) == tick,
                "Cold load did not preserve the last work timestamp");
        boolean workCheckCleared = !trades(villager).hasKey(WORK_CHECK);
        checkTradeState(saved, snapshot(villager));
        JsonObject record = awaitWork(world, villager, tick + WORK_INTERVAL - 1);
        require(workCheckCleared, "The cold runtime kept the saved work check");
        NBTTagCompound after = snapshot(villager);
        checkTradeState(saved, after);
        record.addProperty("cold_entity_ticks", 0);
        record.addProperty("raw_work_check", forgeTrades(raw).getLong(WORK_CHECK));
        record.addProperty("cold_last_worked", tick);
        record.addProperty("cold_check_cleared", workCheckCleared);
        proof.add("work_cooldown", finishRecord(record, after));
    }

    private static void checkSite(WorldServer world, EntityVillager villager) {
        require(BEEKEEPER.equals(villager.getProfessionForge().getRegistryName().toString())
                && NEST.equals(world.getBlockState(SITE).getBlock().getRegistryName()), "Missing beekeeper or oak workstation");
        LegacyStationWitness.site(world, villager, SITE, false, false);
    }

    private static void trade(EntityVillager villager) {
        MerchantRecipe offer = villager.getRecipes(null).get(0);
        int uses = offer.getToolUses();
        villager.useRecipe(offer);
        require(offer.getToolUses() == uses + 1, "FFD did not record the offer use");
    }

    private static JsonObject awaitWork(WorldServer world, EntityVillager villager, long deadline) {
        long previous = lastWorked(villager);
        WorkSound sound = new WorkSound(world, villager);
        world.addEventListener(sound);
        try {
            while (world.getTotalWorldTime() < deadline && lastWorked(villager) == previous) step(world, villager);
        } finally {
            world.removeEventListener(sound);
        }
        long tick = lastWorked(villager);
        require(tick > previous && tick == world.getTotalWorldTime() && sound.tick == tick && sound.count == 1,
                "No single native work sound before deadline=" + deadline + ", previous=" + previous + ", work=" + tick
                        + ", check=" + trades(villager).getLong(WORK_CHECK) + ", sound=" + sound.tick + ", count=" + sound.count);
        checkSite(world, villager);
        double distance = villager.getDistanceSqToCenter(SITE);
        require(distance < WORK_RADIUS_SQ && trades(villager).getLong(WORK_CHECK) == tick,
                "Native work did not occur in the workstation radius");
        JsonObject record = new JsonObject();
        record.addProperty("uuid", villager.getUniqueID().toString());
        record.add("site", position(SITE));
        record.addProperty("worked", tick);
        record.addProperty("sound_tick", sound.tick);
        record.addProperty("sound_count", sound.count);
        record.addProperty("distance_sq", distance);
        return record;
    }

    private static long lastWorked(EntityVillager villager) { return villager.getEntityData().getLong(WORKED); }
    private static NBTTagCompound trades(EntityVillager villager) { return villager.getEntityData().getCompoundTag(TRADES); }
    private static NBTTagCompound forgeTrades(NBTTagCompound nbt) { return nbt.getCompoundTag("ForgeData").getCompoundTag(TRADES); }
    private static NBTTagCompound snapshot(Entity entity) { return entity.writeToNBT(new NBTTagCompound()); }

    private static void checkTradeState(NBTTagCompound saved, NBTTagCompound current) {
        NBTTagCompound expected = forgeTrades(saved).copy();
        NBTTagCompound actual = forgeTrades(current).copy();
        expected.removeTag(WORK_CHECK);
        actual.removeTag(WORK_CHECK);
        require(expected.equals(actual) && saved.getCompoundTag("Offers").equals(current.getCompoundTag("Offers")),
                "Cold load or early work changed the restock budget or offers");
    }

    private static JsonObject finishRecord(JsonObject record, NBTTagCompound saved) {
        record.addProperty("last_restock", forgeTrades(saved).getLong("lastRestock"));
        record.addProperty("restocks_today", forgeTrades(saved).getInteger("restocksToday"));
        record.addProperty("offer_uses", saved.getCompoundTag("Offers").getTagList("Recipes", 10)
                .getCompoundTagAt(0).getInteger("uses"));
        return record;
    }

    private static final class WorkSound implements IWorldEventListener {
        private final WorldServer world;
        private final EntityVillager villager;
        private long tick;
        private int count;

        WorkSound(WorldServer world, EntityVillager villager) { this.world = world; this.villager = villager; }

        @Override public void playSoundToAllNearExcept(EntityPlayer except, SoundEvent sound, SoundCategory category,
                                                       double x, double y, double z, float volume, float pitch) {
            if (sound == SoundEvents.ITEM_BOTTLE_FILL && x == villager.posX && y == villager.posY && z == villager.posZ) {
                tick = world.getTotalWorldTime();
                count++;
            }
        }

        @Override public void notifyBlockUpdate(World w, BlockPos p, IBlockState old, IBlockState state, int flags) {}
        @Override public void notifyLightSet(BlockPos p) {}
        @Override public void markBlockRangeForRenderUpdate(int x0, int y0, int z0, int x1, int y1, int z1) {}
        @Override public void playRecord(SoundEvent sound, BlockPos p) {}
        @Override public void spawnParticle(int id, boolean ignore, double x, double y, double z, double dx, double dy, double dz, int... p) {}
        @Override public void spawnParticle(int id, boolean ignore, boolean minimum, double x, double y, double z, double dx, double dy, double dz, int... p) {}
        @Override public void onEntityAdded(Entity entity) {}
        @Override public void onEntityRemoved(Entity entity) {}
        @Override public void broadcastSound(int id, BlockPos pos, int data) {}
        @Override public void playEvent(EntityPlayer player, int type, BlockPos pos, int data) {}
        @Override public void sendBlockBreakProgress(int breaker, BlockPos pos, int progress) {}
    }
}
