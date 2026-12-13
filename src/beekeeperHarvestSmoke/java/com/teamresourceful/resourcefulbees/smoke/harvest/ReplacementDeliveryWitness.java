package com.teamresourceful.resourcefulbees.smoke.harvest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;
import xy177.farmersfuturedelight.common.registry.FFDSounds;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationData;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationLifecycle;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.harvest.BeekeeperHarvestProbe.block;
import static com.teamresourceful.resourcefulbees.smoke.harvest.BeekeeperHarvestProbe.require;

/** The ordinary FFD lifecycle and installed AI, with no fabricated claim or stored hive output. */
final class ReplacementDeliveryWitness {
    private static final ResourceLocation BEEKEEPER = new ResourceLocation("resourcefulbees:beekeeper");
    private static final ResourceLocation APIARY = new ResourceLocation("resourcefulbees:apiary/1");
    private static final ResourceLocation NEST = new ResourceLocation("resourcefulbees:nest/oak/1");
    private static final String[] SPECIES = {"coal", "iron", "gold", "diamond"};
    private static final int WAVE_SIZE = 2;
    private static final int IDLE_TICKS = 35;
    private static final int QUIET_TICKS = 120;

    private enum Phase { INITIAL_CLAIM, INITIAL_WORK, LOST, REPLACEMENT_CLAIM, DELIVERY, IDLE_FULL, SCRAPE, EMPTY }

    private final WorldServer world;
    private final BlockPos original;
    private final BlockPos nestPos;
    private final EntityVillager villager;
    private final JsonObject evidence = new JsonObject();
    private final JsonArray scrapes = new JsonArray();
    private final Map<UUID, Delivery> introduced = new HashMap<>();
    private final List<Delivery> delivered = new ArrayList<>();
    private Phase phase;
    private long since;
    private long pending;
    private long dropTick;
    private long soundTick;
    private double dropDistance;
    private int dropCount;
    private int soundCount;
    private ItemStack drop = ItemStack.EMPTY;

    ReplacementDeliveryWitness(WorldServer world, EntityPlayerMP player) {
        this.world = world;
        require(!BeeConfig.manualMode, "Replacement delivery requires the default autonomous hive locator");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
        world.setWorldTime(1000L);
        BlockPos floor = new BlockPos(player.posX, 72, player.posZ);
        BeekeeperHarvestProbe.buildFloor(world, floor);
        original = floor.up().east(6);
        nestPos = floor.up().west(2);
        player.setPositionAndUpdate(floor.getX() + 0.5D, floor.getY() + 1.0D, floor.getZ() + 2.5D);
        Block apiary = block(APIARY);
        IBlockState state = apiary.getDefaultState();
        require(world.setBlockState(original, state), "Could not place the starting apiary");
        apiary.onBlockPlacedBy(world, original, state, player, new ItemStack(apiary));
        require(world.getTileEntity(original) != null, "Starting apiary did not create its tile");
        villager = new EntityVillager(world);
        BeekeeperHarvestProbe.place(villager, floor);
        FFDProfessionWorkstations.markProfessionUnassigned(villager);
        require(world.spawnEntity(villager), "Could not spawn the unassigned villager");
        evidence.addProperty("scenario", "replacement-delivery");
        evidence.addProperty("villager", villager.getUniqueID().toString());
        evidence.addProperty("initial_block", APIARY.toString());
        evidence.addProperty("replacement_block", NEST.toString());
        enter(Phase.INITIAL_CLAIM);
    }

    JsonObject tick() {
        long now = world.getTotalWorldTime();
        long limit = phase == Phase.DELIVERY ? 1600 : 650;
        require(villager.isEntityAlive() && now - since <= limit, "Replacement journey stalled in " + phase
                + " (" + delivered.size() + " deliveries, " + dropCount + " drops)");
        if (phase.ordinal() >= Phase.REPLACEMENT_CLAIM.ordinal()) {
            require(world.getBlockState(original).getBlock() == Blocks.STONE && !claims().isClaimed(original),
                    "The invalid station acquired another ticket");
        }
        if (phase.ordinal() >= Phase.DELIVERY.ordinal()) {
            require(owns(nestPos) && BEEKEEPER.equals(villager.getProfessionForge().getRegistryName()),
                    "The replacement nest lost its owner or profession in " + phase);
        }
        switch (phase) {
            case INITIAL_CLAIM:
                if (!owns(original)) break;
                require(BEEKEEPER.equals(villager.getProfessionForge().getRegistryName()), "Wrong apiary profession");
                evidence.addProperty("initial_claim_tick", now);
                world.setWorldTime(4000L);
                enter(Phase.INITIAL_WORK);
                break;
            case INITIAL_WORK:
                require(owns(original), "Lost the apiary before its work tick");
                long worked = villager.getEntityData().getLong(FFDVillagerRestocking.LAST_WORKED_TAG);
                if (worked <= since) break;
                evidence.addProperty("initial_work_tick", worked);
                require(world.setBlockState(original, Blocks.STONE.getDefaultState()), "Could not invalidate the old station");
                evidence.addProperty("invalidated_tick", now);
                world.setWorldTime(1000L);
                enter(Phase.LOST);
                break;
            case LOST:
                if (claims().isClaimed(original) || FFDWorkstationLifecycle.getWorkstation(villager) != null) break;
                require(FFDWorkstationLifecycle.getPotentialWorkstation(villager) == null, "Unexpected substitute before placing the nest");
                evidence.addProperty("released_tick", now);
                require(world.setBlockState(nestPos, block(NEST).getDefaultState()) && snapshot().honey == 0,
                        "The distant replacement did not start empty");
                enter(Phase.REPLACEMENT_CLAIM);
                break;
            case REPLACEMENT_CLAIM:
                double distance = villager.getDistanceSqToCenter(nestPos);
                if (pending == 0 && nestPos.equals(FFDWorkstationLifecycle.getPotentialWorkstation(villager))) {
                    require(distance >= 4.0D && !owns(nestPos) && claims().isClaimed(nestPos)
                                    && !claims().isClaimedByOther(nestPos, villager.getUniqueID()),
                            "The distant replacement was not pending-only for the original villager");
                    pending = now;
                    evidence.addProperty("pending_tick", pending);
                    evidence.addProperty("pending_distance_sq", distance);
                }
                if (!owns(nestPos)) break;
                Snapshot empty = snapshot();
                require(pending > 0 && pending < now && distance < 4.0D && empty.honey == 0 && empty.queue.tagCount() == 0
                                && empty.occupants.tagCount() == 0,
                        "Replacement was not naturally confirmed, empty, only after arrival");
                evidence.addProperty("confirmed_tick", now);
                evidence.addProperty("confirmed_distance_sq", distance);
                evidence.addProperty("empty_queue_at_confirmation", empty.queue.tagCount());
                enter(Phase.DELIVERY);
                launchWave(0);
                break;
            case DELIVERY:
                Snapshot filling = snapshot();
                observeOccupants(filling, now);
                checkQueue(filling, 0);
                require(delivered.size() == SPECIES.length || filling.honey < 5, "The hive reached full early");
                if (delivered.size() == WAVE_SIZE && introduced.size() == WAVE_SIZE) {
                    require(filling.occupants.tagCount() == 0, "The first wave did not leave the hive");
                    launchWave(WAVE_SIZE);
                } else if (delivered.size() == SPECIES.length) {
                    require(filling.honey == 5 && filling.occupants.tagCount() == 0, "Four real deliveries did not naturally reach full");
                    JsonArray deliveries = new JsonArray();
                    for (Delivery delivery : delivered) deliveries.add(delivery.json());
                    evidence.add("deliveries", deliveries);
                    evidence.addProperty("full_tick", now);
                    evidence.addProperty("full_honey", filling.honey);
                    enter(Phase.IDLE_FULL);
                }
                break;
            case IDLE_FULL:
                Snapshot full = snapshot();
                checkQueue(full, 0);
                require(full.honey == 5 && full.occupants.tagCount() == 0 && dropCount == 0 && soundCount == 0,
                        "Unexpected changes before WORK");
                if (now - since < IDLE_TICKS) break;
                evidence.addProperty("work_armed_tick", now);
                world.setWorldTime(4000L);
                enter(Phase.SCRAPE);
                break;
            case SCRAPE:
                if (scrapes.size() == dropCount) {
                    require(soundCount == dropCount, "Scrape sound without a drop");
                    break;
                }
                recordScrape();
                if (scrapes.size() == SPECIES.length) enter(Phase.EMPTY);
                break;
            case EMPTY:
                Snapshot spent = snapshot();
                checkQueue(spent, SPECIES.length);
                require(spent.honey == 0 && spent.occupants.tagCount() == 0 && dropCount == SPECIES.length
                                && soundCount == SPECIES.length, "Spent hive changed again");
                if (now - since >= QUIET_TICKS) {
                    evidence.add("scrapes", scrapes);
                    evidence.addProperty("quiet_until_tick", now);
                    evidence.addProperty("status", "PASS");
                    return evidence;
                }
                break;
        }
        return null;
    }

    private void launchWave(int start) {
        for (int i = start; i < start + WAVE_SIZE; i++) {
            Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation("resourcefulbees", SPECIES[i] + "_bee"), world);
            require(entity instanceof EntityBee, "Missing registered delivery bee " + SPECIES[i]);
            // Start at the open north entrance carrying nectar. No address or occupancy is assigned.
            entity.setPosition(nestPos.getX() + 0.36D + 0.28D * (i - start), nestPos.getY() + 0.3D, nestPos.getZ() - 0.5D);
            ((EntityBee) entity).setHasNectar(true);
            UUID id = entity.getUniqueID();
            introduced.put(id, new Delivery(id, SPECIES[i], world.getTotalWorldTime()));
            require(world.spawnEntity(entity), "Could not spawn live nectar bearer " + SPECIES[i]);
        }
    }

    private void observeOccupants(Snapshot snapshot, long now) {
        for (int i = 0; i < snapshot.occupants.tagCount(); i++) {
            NBTTagCompound bee = snapshot.occupants.getCompoundTagAt(i).getCompoundTag("EntityData");
            Delivery delivery = introduced.get(bee.getUniqueId("UUID"));
            require(delivery != null && delivery.exited == 0 && bee.getBoolean("HasNectar"), "Wrong live bee entered the replacement");
            if (delivery.entered == 0) delivery.entered = now;
        }
    }

    private void checkQueue(Snapshot snapshot, int alreadyScraped) {
        int remaining = delivered.size() - alreadyScraped;
        require(snapshot.queue.tagCount() == remaining, "Tile queue does not equal the observed deliveries minus scrapes");
        for (int i = 0; i < remaining; i++) {
            ItemStack stack = new ItemStack(snapshot.queue.getCompoundTagAt(i));
            require(delivered.get(alreadyScraped + i).matches(stack), "Wrong item/count or order in the real tile queue");
        }
    }

    private void recordScrape() {
        int index = scrapes.size();
        require(index < delivered.size() && dropCount == index + 1 && soundCount == dropCount && soundTick == dropTick
                        && dropDistance < 4.0D && delivered.get(index).matches(drop), "Wrong real drop, reach or sound on scrape " + index);
        require(index == 0 || dropTick - scrapes.get(index - 1).getAsJsonObject().get("tick").getAsLong() >= 40,
                "A replacement scrape skipped the minimum cooldown");
        Snapshot after = snapshot();
        checkQueue(after, index + 1);
        require(after.honey == (index + 1 == SPECIES.length ? 0 : 5) && after.occupants.tagCount() == 0,
                "Wrong honey level or occupants after scrape");
        JsonObject row = new JsonObject();
        row.addProperty("tick", dropTick);
        row.addProperty("sound", FFDSounds.BEEHIVE_SHEAR.getRegistryName().toString());
        row.addProperty("sound_tick", soundTick);
        row.addProperty("distance_sq", dropDistance);
        row.addProperty("stack", drop.getItem().getRegistryName().toString());
        row.addProperty("count", drop.getCount());
        row.addProperty("remaining", after.queue.tagCount());
        row.addProperty("honey", after.honey);
        scrapes.add(row);
    }

    void onEntityAdded(Entity entity) {
        if (entity instanceof EntityBee && phase == Phase.DELIVERY) {
            Delivery delivery = introduced.get(entity.getUniqueID());
            if (delivery == null || delivery.entered == 0) return; // Initial spawning is not a delivery.
            require(delivery.exited == 0 && !((EntityBee) entity).hasNectar()
                            && entity.getDistanceSqToCenter(nestPos) < 4.0D, "A stored bee did not exit the replacement normally");
            delivery.exited = world.getTotalWorldTime();
            delivered.add(delivery);
        } else if (entity instanceof EntityItem) {
            BlockPos pos = new BlockPos(entity.posX, entity.posY, entity.posZ);
            require(!pos.equals(original), "The original apiary produced an unexpected item entity");
            if (!pos.equals(nestPos)) return;
            require(phase == Phase.SCRAPE && owns(nestPos), "A replacement drop preceded confirmed WORK");
            dropCount++;
            drop = ((EntityItem) entity).getItem().copy();
            dropTick = world.getTotalWorldTime();
            dropDistance = villager.getDistanceSqToCenter(nestPos);
        }
    }

    void onSound(EntityPlayer except, SoundEvent sound, SoundCategory category, double x, double y, double z,
                 float volume, float pitch) {
        if (sound != FFDSounds.BEEHIVE_SHEAR) return;
        BlockPos pos = new BlockPos(x, y, z);
        require(!pos.equals(original), "Non-tiered original station made a scrape sound");
        if (!pos.equals(nestPos)) return;
        require(phase == Phase.SCRAPE && except == null && category == SoundCategory.BLOCKS && volume == 1.0F && pitch == 1.0F,
                "Unexpected replacement scrape sound");
        soundCount++;
        soundTick = world.getTotalWorldTime();
    }

    private FFDWorkstationData claims() { return FFDWorkstationData.get(world); }

    private boolean owns(BlockPos pos) {
        return pos.equals(FFDWorkstationLifecycle.getWorkstation(villager)) && claims().isClaimed(pos)
                && !claims().isClaimedByOther(pos, villager.getUniqueID());
    }

    private Snapshot snapshot() {
        TileEntity tile = world.getTileEntity(nestPos);
        require(tile instanceof TileResourcefulNest, "Missing replacement nest tile");
        // TileEntity is the owner of the mapped writeToNBT method; never write state back to the tile.
        return new Snapshot(((TileResourcefulNest) tile).honeyLevel(), tile.writeToNBT(new NBTTagCompound()));
    }

    private void enter(Phase next) {
        phase = next;
        since = world.getTotalWorldTime();
        FMLLog.log.info("[beekeeper replacement delivery] {} at {}", next, since);
    }

    private static final class Snapshot {
        final int honey;
        final NBTTagList queue;
        final NBTTagList occupants;

        Snapshot(int honey, NBTTagCompound data) {
            this.honey = honey;
            queue = data.getTagList("Honeycombs", Constants.NBT.TAG_COMPOUND);
            occupants = data.getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        }
    }

    private static final class Delivery {
        final UUID id;
        final ResourceLocation comb;
        final long spawned;
        long entered;
        long exited;

        Delivery(UUID id, String species, long spawned) {
            this.id = id;
            this.comb = new ResourceLocation("resourcefulbees", species + "_honeycomb");
            this.spawned = spawned;
        }

        boolean matches(ItemStack stack) { return stack.getCount() == 1 && comb.equals(stack.getItem().getRegistryName()); }

        JsonObject json() {
            JsonObject row = new JsonObject();
            row.addProperty("uuid", id.toString());
            row.addProperty("stack", comb.toString());
            row.addProperty("spawn_tick", spawned);
            row.addProperty("entered_tick", entered);
            row.addProperty("exited_tick", exited);
            return row;
        }
    }
}
