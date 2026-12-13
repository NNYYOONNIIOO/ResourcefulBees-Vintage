package com.teamresourceful.resourcefulbees.smoke;

import com.google.gson.JsonObject;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IWorldEventListener;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;
import xy177.farmersfuturedelight.common.registry.FFDVillagerProfessionRetention;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationData;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationLifecycle;

/** Observes the integrated server's ordinary entity ticks and dispatched world sounds. */
final class BeekeeperWorkChecks implements IWorldEventListener {
    private static final ResourceLocation BEEKEEPER = new ResourceLocation("resourcefulbees:beekeeper");
    private static final ResourceLocation LIBRARIAN = new ResourceLocation("minecraft:librarian");
    private static final ResourceLocation BOTTLE_FILL = new ResourceLocation("minecraft:item.bottle.fill");
    private static final ResourceLocation LIBRARIAN_WORK = new ResourceLocation("farmers_future_delight:entity.villager.work_librarian");
    private static final double WORK_RANGE_SQ = 1.73D * 1.73D;
    private static final String BINDING = "farmers_future_delight:workstation_binding";
    private enum Phase { KEEP, LOSS, REACQUIRE, WORK_AGAIN, NATIVE_CLAIM, NATIVE_WORK }

    private final WorldServer world;
    private final EntityVillager beekeeper;
    private final BlockPos floor;
    private final BlockPos first;
    private final BlockPos unreachable;
    private final double blockedDistance;
    private final double initialDistance;
    private final SoundTrace beeAudio = new SoundTrace();
    private final SoundTrace nativeAudio = new SoundTrace();
    private EntityVillager librarian;
    private BlockPos replacement;
    private BlockPos lectern;
    private Phase phase;
    private long enteredAt;
    private long firstWork;
    private int firstWorkCount;
    private boolean sawPending;
    private NBTTagCompound firstBinding;

    BeekeeperWorkChecks(WorldServer world, EntityVillager beekeeper, BlockPos floor, BlockPos first) {
        this.world = world;
        this.beekeeper = beekeeper;
        this.floor = floor;
        this.first = first;
        // Closer by straight-line distance, but four blocks above the level floor with no access.
        this.unreachable = floor.up(5).north(2);
        this.blockedDistance = beekeeper.getDistanceSqToCenter(unreachable);
        this.initialDistance = beekeeper.getDistanceSqToCenter(first);
        require(blockedDistance < initialDistance, "Unreachable control is not the nearer candidate");
        set(unreachable, world.getBlockState(first));
        world.addEventListener(this);
    }

    void checkUnreachableFree() {
        require(!claims().isClaimed(unreachable), "Claimed the closer but unreachable beehive");
    }

    void initialClaim() {
        checkUnreachableFree();
        JsonObject proof = record("reachable_first_claim", beekeeper, first);
        proof.addProperty("unreachable_distance_sq", blockedDistance);
        proof.addProperty("reachable_distance_sq", initialDistance);
        publish(proof);
        set(unreachable, Blocks.AIR.getDefaultState());
    }

    void beforeWork() {
        require(lastWorked(beekeeper) == 0L && beeAudio.count == 0, "Beekeeper already worked/sounded outside work hours");
        publish(record("no_idle_work_sound", beekeeper, first));
    }

    void firstWork() {
        firstWork = lastWorked(beekeeper);
        firstWorkCount = beeAudio.count;
        require(firstWorkCount == 1, "Expected one bottle-fill sound at first work");
        workSound("beekeeper_work", beekeeper, first, beeAudio, BOTTLE_FILL);
    }

    void startReplacement() {
        firstBinding = beekeeper.getEntityData().getCompoundTag(BINDING).copy();
        set(first, block("resourcefulbees:nest/oak/2").getDefaultState());
        enter(Phase.KEEP);
    }

    boolean tick() {
        long elapsed = world.getTotalWorldTime() - enteredAt;
        require(elapsed <= 1200, "Timed out in " + phase + " (current=" + FFDWorkstationLifecycle.getWorkstation(beekeeper)
                + ", pending=" + FFDWorkstationLifecycle.getPotentialWorkstation(beekeeper) + ")");
        require(BEEKEEPER.equals(beekeeper.getProfessionForge().getRegistryName())
                && !FFDProfessionWorkstations.isProfessionUnassigned(beekeeper)
                && FFDVillagerRestocking.getExperience(beekeeper) == 12, "Traded beekeeper lost profession or XP");
        switch (phase) {
            case KEEP:
                require(owns(beekeeper, first) && firstBinding.equals(beekeeper.getEntityData().getCompoundTag(BINDING)),
                        "Equivalent same-position POI replacement lost its assignment or UUID claim");
                if (elapsed < 25) break;
                JsonObject kept = record("kept_same_poi", beekeeper, first);
                kept.addProperty("block", world.getBlockState(first).getBlock().getRegistryName().toString());
                publish(kept);
                set(first, Blocks.CHEST.getDefaultState());
                world.setWorldTime(4000L);
                enter(Phase.LOSS);
                break;
            case LOSS:
                require(FFDWorkstationLifecycle.getWorkstation(beekeeper) == null && !claims().isClaimed(first)
                        && !beekeeper.getEntityData().hasKey(BINDING), "Ineligible chest still has a binding or claim");
                require(beeAudio.count == firstWorkCount && lastWorked(beekeeper) == firstWork,
                        "Beekeeper worked/sounded without a valid station");
                // Stay without a station for longer than a work-check cooldown, not just one tick.
                if (elapsed < 340) break;
                JsonObject lost = record("released_invalid_poi_no_work", beekeeper, first);
                lost.addProperty("no_site_ticks", elapsed);
                publish(lost);
                BlockPos west = floor.up().west(2);
                BlockPos east = floor.up().east(9);
                replacement = beekeeper.getDistanceSqToCenter(west) > beekeeper.getDistanceSqToCenter(east) ? west : east;
                require(beekeeper.getDistanceSqToCenter(replacement) >= 4.0D, "Replacement fixture is already in arrival range");
                set(replacement, block("resourcefulbees:nest/oak/1").getDefaultState());
                enter(Phase.REACQUIRE);
                break;
            case REACQUIRE:
                if (!sawPending && replacement.equals(FFDWorkstationLifecycle.getPotentialWorkstation(beekeeper))) {
                    require(ownsTicket(beekeeper, replacement) && FFDWorkstationLifecycle.getWorkstation(beekeeper) == null,
                            "Pending replacement is not reserved exclusively for the beekeeper");
                    require(beekeeper.getDistanceSqToCenter(replacement) >= 4.0D, "No distant pending replacement witnessed");
                    sawPending = true;
                    publish(record("reserved_distant_replacement", beekeeper, replacement));
                }
                require(lastWorked(beekeeper) == firstWork && beeAudio.count == firstWorkCount,
                        "Beekeeper worked before confirming the pending site");
                if (!owns(beekeeper, replacement)) break;
                require(sawPending && beekeeper.getDistanceSqToCenter(replacement) < 4.0D,
                        "Replacement became a confirmed job without approaching");
                publish(record("confirmed_replacement_on_arrival", beekeeper, replacement));
                enter(Phase.WORK_AGAIN);
                break;
            case WORK_AGAIN:
                if (lastWorked(beekeeper) == firstWork) break;
                require(beeAudio.count == firstWorkCount + 1, "Expected exactly one sound at first replacement work");
                workSound("replacement_work", beekeeper, replacement, beeAudio, BOTTLE_FILL);
                startLibrarian();
                enter(Phase.NATIVE_CLAIM);
                break;
            case NATIVE_CLAIM:
                require(FFDWorkstationLifecycle.getPotentialWorkstation(librarian) == null,
                        "Beekeeper approach override leaked to native FFD librarian");
                if (!owns(librarian, lectern)) break;
                require(librarian.getDistanceSqToCenter(lectern) >= 4.0D, "No stock distant native binding witnessed");
                publish(record("native_distant_binding", librarian, lectern));
                enter(Phase.NATIVE_WORK);
                break;
            case NATIVE_WORK:
                if (lastWorked(librarian) == 0L) break;
                require(nativeAudio.count == 1 && nativeAudio.pitch == 1.0F, "Native FFD work sound/pitch changed");
                workSound("native_work", librarian, lectern, nativeAudio, LIBRARIAN_WORK);
                world.removeEventListener(this);
                return true;
        }
        return false;
    }

    private void startLibrarian() {
        BlockPos nativeFloor = floor.south(12);
        for (int x = -3; x <= 10; x++) for (int z = -3; z <= 3; z++) {
            BlockPos ground = nativeFloor.add(x, 0, z);
            set(ground, Blocks.STONE.getDefaultState());
        }
        lectern = nativeFloor.up().east(6);
        set(lectern, block("farmers_future_delight:lectern").getDefaultState());
        librarian = new EntityVillager(world);
        librarian.setPosition(nativeFloor.getX() + 0.5D, nativeFloor.getY() + 1, nativeFloor.getZ() + 0.5D);
        librarian.setProfession(ForgeRegistries.VILLAGER_PROFESSIONS.getValue(LIBRARIAN));
        int career = FFDProfessionWorkstations.getMappings(LIBRARIAN, "librarian").get(0).getCareerId();
        ObfuscationReflectionHelper.setPrivateValue(EntityVillager.class, librarian, career + 1, "field_175563_bv");
        // Model a native villager that already traded at its previous job. No claim or binding is seeded.
        FFDVillagerProfessionRetention.release(librarian);
        librarian.getEntityData().setBoolean("farmers_future_delight:has_traded", true);
        require(world.spawnEntity(librarian) && "librarian".equals(FFDProfessionWorkstations.getCareerName(librarian))
                && !FFDProfessionWorkstations.isProfessionUnassigned(librarian), "Could not spawn native librarian control");
    }

    private void enter(Phase next) {
        phase = next;
        enteredAt = world.getTotalWorldTime();
    }

    private FFDWorkstationData claims() { return FFDWorkstationData.get(world); }

    private boolean owns(EntityVillager villager, BlockPos position) {
        return position.equals(FFDWorkstationLifecycle.getWorkstation(villager)) && ownsTicket(villager, position);
    }

    private boolean ownsTicket(EntityVillager villager, BlockPos position) {
        return claims().isClaimed(position) && !claims().isClaimedByOther(position, villager.getUniqueID());
    }

    private static long lastWorked(EntityVillager villager) {
        return villager.getEntityData().getLong(FFDVillagerRestocking.LAST_WORKED_TAG);
    }

    private void workSound(String check, EntityVillager villager, BlockPos station, SoundTrace audio, ResourceLocation sound) {
        require(owns(villager, station) && lastWorked(villager) == world.getTotalWorldTime()
                && audio.tick == lastWorked(villager) && sound.equals(audio.sound)
                && audio.category == SoundCategory.NEUTRAL && audio.volume == 1.0F && audio.distanceSq < WORK_RANGE_SQ
                && audio.pitch >= 0.8F && audio.pitch <= 1.2F, "Wrong work sound, owner, or work tick for " + check);
        JsonObject proof = record(check, villager, station);
        proof.addProperty("sound", audio.sound.toString());
        proof.addProperty("sound_tick", audio.tick);
        proof.addProperty("sound_distance_sq", audio.distanceSq);
        proof.addProperty("sound_count", audio.count);
        proof.addProperty("pitch", audio.pitch);
        proof.addProperty("volume", audio.volume);
        proof.addProperty("category", audio.category.getName());
        publish(proof);
    }

    private JsonObject record(String check, EntityVillager villager, BlockPos station) {
        JsonObject proof = new JsonObject();
        proof.addProperty("check", check);
        proof.addProperty("tick", world.getTotalWorldTime());
        proof.addProperty("villager", villager.getUniqueID().toString());
        proof.addProperty("profession", villager.getProfessionForge().getRegistryName().toString());
        proof.addProperty("site", station.getX() + "," + station.getY() + "," + station.getZ());
        proof.addProperty("xp", FFDVillagerRestocking.getExperience(villager));
        proof.addProperty("last_worked", lastWorked(villager));
        proof.addProperty("distance_sq", villager.getDistanceSqToCenter(station));
        proof.addProperty("claim", ownsTicket(villager, station));
        proof.addProperty("bound", station.equals(FFDWorkstationLifecycle.getWorkstation(villager)));
        proof.addProperty("pending", station.equals(FFDWorkstationLifecycle.getPotentialWorkstation(villager)));
        return proof;
    }

    private static void publish(JsonObject proof) { FMLLog.log.info("[beekeeper work smoke] {}", proof); }

    private void set(BlockPos pos, IBlockState state) {
        world.setBlockState(pos, state);
        require(world.getBlockState(pos).getBlock() == state.getBlock(), "Failed to place fixture block at " + pos);
    }

    private static Block block(String id) {
        ResourceLocation key = new ResourceLocation(id);
        Block block = ForgeRegistries.BLOCKS.getValue(key);
        require(block != null && key.equals(block.getRegistryName()), "Missing fixture block " + key);
        return block;
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new IllegalStateException(detail);
    }

    @Override public void playSoundToAllNearExcept(EntityPlayer except, SoundEvent sound, SoundCategory category,
                                                    double x, double y, double z, float volume, float pitch) {
        ResourceLocation id = sound.getRegistryName();
        if (!BOTTLE_FILL.equals(id) && !LIBRARIAN_WORK.equals(id)) return;
        EntityVillager source = at(beekeeper, x, y, z) ? beekeeper : at(librarian, x, y, z) ? librarian : null;
        if (source == null) return;
        SoundTrace trace = source == beekeeper ? beeAudio : nativeAudio;
        BlockPos site = FFDWorkstationLifecycle.getWorkstation(source);
        trace.count++;
        trace.sound = id;
        trace.category = category;
        trace.tick = world.getTotalWorldTime();
        trace.distanceSq = site == null ? Double.POSITIVE_INFINITY : source.getDistanceSqToCenter(site);
        trace.pitch = pitch;
        trace.volume = volume;
    }

    private static boolean at(EntityVillager source, double x, double y, double z) {
        return source != null && source.posX == x && source.posY == y && source.posZ == z;
    }

    private static final class SoundTrace {
        int count;
        long tick;
        ResourceLocation sound;
        SoundCategory category;
        float pitch;
        float volume;
        double distanceSq;
    }

    @Override public void notifyBlockUpdate(World world, BlockPos pos, IBlockState before, IBlockState after, int flags) {}
    @Override public void notifyLightSet(BlockPos pos) {}
    @Override public void markBlockRangeForRenderUpdate(int x0, int y0, int z0, int x1, int y1, int z1) {}
    @Override public void playRecord(SoundEvent sound, BlockPos pos) {}
    @Override public void spawnParticle(int id, boolean ignoreRange, double x, double y, double z,
                                        double dx, double dy, double dz, int... parameters) {}
    @Override public void spawnParticle(int id, boolean ignoreRange, boolean minimiseLevel, double x, double y, double z,
                                        double dx, double dy, double dz, int... parameters) {}
    @Override public void onEntityAdded(Entity entity) {}
    @Override public void onEntityRemoved(Entity entity) {}
    @Override public void broadcastSound(int id, BlockPos pos, int data) {}
    @Override public void playEvent(EntityPlayer player, int type, BlockPos pos, int data) {}
    @Override public void sendBlockBreakProgress(int breaker, BlockPos pos, int progress) {}
}
