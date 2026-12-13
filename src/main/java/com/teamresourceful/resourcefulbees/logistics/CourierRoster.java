package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.entity.BeeInContainer;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.logistics.CourierPorts.Cargo;
import com.teamresourceful.resourcefulbees.logistics.CourierSnapshot.Location;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.NBT;
import xy177.farmersfuturedelight.common.registry.FFDSounds;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Server-side colony membership and the controller's physical bee occupants. */
public final class CourierRoster {
    static final int DEFAULT_RECRUITMENT_INTERVAL = 100;
    private static final int RETURN_GRACE = 100, WAKE_COOLDOWN = 40;
    private final TileColonyController tile;
    private final Set<UUID> members = new LinkedHashSet<>();
    private final List<Occupant> stored = new ArrayList<>();
    private final Map<UUID, UUID> assignments = new LinkedHashMap<>();
    private final Set<UUID> readyForEdit = new LinkedHashSet<>(), manual = new LinkedHashSet<>(), reassign = new LinkedHashSet<>();
    private final Map<UUID, UUID> preferred = new LinkedHashMap<>();
    private long nextWake;
    private int recruitmentInterval = DEFAULT_RECRUITMENT_INTERVAL;
    private int recruitmentTicks, hiveFlagTicks;

    CourierRoster(TileColonyController tile) { this.tile = tile; }
    public boolean contains(UUID bee) { return members.contains(bee); }
    public int memberCount() { return members.size(); }
    public int storedCount() { return stored.size(); }

    public boolean recruitOrTransfer(EntityResourcefulBee bee) {
        if (!(tile.getWorld() instanceof WorldServer) || bee.world != tile.getWorld() || !bee.isEntityAlive()
                || !bee.hasCourierAbility() || !tile.withinRange(bee.getPosition())) return false;
        UUID id = bee.getUniqueID();
        CourierData data = bee.courier();
        if (data.belongsTo(tile)) return contains(id);
        if (contains(id) || members.size() >= tile.maxBees()) return false;
        if (data.isMember()) {
            WorldServer world = (WorldServer) tile.getWorld();
            BlockPos previousPos = data.controllerPos();
            if (previousPos == null || data.dimension() != world.provider.getDimension() || !world.isBlockLoaded(previousPos)) return false;
            if (!previousPos.equals(tile.getPos())) {
                TileColonyController previous = data.loadedController(world);
                if (previous == null || !previous.couriers().contains(id)) return false;
                UUID route = previous.couriers().assignment(id);
                if (route != null && previous.isPending(route)) return false;
                previous.couriers().removeMember(id);
            }
        }
        data.bind(tile);
        members.add(id);
        tile.markDirty();
        return true;
    }

    void removeMember(UUID bee) {
        boolean changed = members.remove(bee);
        if (stored.removeIf(occupant -> occupant.id().equals(bee))) changed = true;
        if (forgetAssignment(bee)) changed = true;
        if (manual.remove(bee)) changed = true;
        if (preferred.remove(bee) != null) changed = true;
        if (changed) tile.markDirty();
    }

    @Nullable public UUID assignment(UUID bee) { return assignments.get(bee); }
    public boolean isActive(UUID route) { return assignments.containsValue(route); }
    boolean readyForEdit(UUID route) {
        return assignments.entrySet().stream().noneMatch(entry -> entry.getValue().equals(route) && !readyForEdit.contains(entry.getKey()));
    }

    public void acknowledgeEdit(UUID route, UUID bee) {
        if (tile.isPending(route) && route.equals(assignment(bee)) && readyForEdit.add(bee)) tile.markDirty();
    }

    void finishEdit(UUID route) { readyForEdit.removeIf(bee -> route.equals(assignment(bee))); }

    boolean forgetAssignment(UUID bee) {
        boolean removed = assignments.remove(bee) != null;
        if (readyForEdit.remove(bee)) removed = true;
        if (reassign.remove(bee)) removed = true;
        if (removed) tile.markDirty();
        return removed;
    }

    public boolean releaseAssignment(EntityResourcefulBee bee, UUID route) {
        if (bee.world != tile.getWorld() || !bee.courier().belongsTo(tile) || !route.equals(assignment(bee.getUniqueID()))
                || tile.isPending(route) || bee.courier().trip().hasCargo()) return false;
        forgetAssignment(bee.getUniqueID());
        bee.courier().trip().clearAssignment();
        return true;
    }

    public boolean isManual(UUID bee) { return manual.contains(bee); }
    @Nullable public UUID preferredRoute(UUID bee) { return preferred.get(bee); }

    public boolean setScheduling(UUID bee, boolean manualMode, @Nullable UUID route) {
        if (!(tile.getWorld() instanceof WorldServer) || !contains(bee) || (manualMode && route != null && !tile.routes().containsKey(route))) return false;
        UUID selected = manualMode ? route : null;
        if (isManual(bee) == manualMode && Objects.equals(preferred.get(bee), selected)) return true;
        if (manualMode) manual.add(bee);
        else manual.remove(bee);
        if (selected == null) preferred.remove(bee);
        else preferred.put(bee, selected);
        if (assignments.containsKey(bee)) reassign.add(bee);
        tile.markDirty();
        return true;
    }

    public List<CourierSnapshot> snapshots(WorldServer world) {
        List<UUID> ordered = new ArrayList<>(members);
        ordered.sort(UUID::compareTo);
        List<CourierSnapshot> snapshots = new ArrayList<>(ordered.size());
        AxisAlignedBB visibleArea = new AxisAlignedBB(tile.getPos()).grow(tile.radius());
        for (UUID id : ordered) {
            Entity entity = world.getEntityFromUuid(id);
            if (entity instanceof EntityResourcefulBee && entity.isEntityAlive() && visibleArea.intersects(entity.getEntityBoundingBox())) {
                EntityResourcefulBee bee = (EntityResourcefulBee) entity;
                if (bee.courier().belongsTo(tile)) {
                    CourierTrip trip = bee.courier().trip();
                    Cargo cargo = trip.cargo();
                    snapshots.add(new CourierSnapshot(id, bee.getDisplayName().getUnformattedText(), Location.ACTIVE,
                            assignment(id), trip.state(), cargoName(cargo), cargo.amount(), isManual(id), preferredRoute(id)));
                    continue;
                }
            }
            Occupant inmate = stored.stream().filter(occupant -> id.equals(occupant.id())).findFirst().orElse(null);
            snapshots.add(inmate != null ? new CourierSnapshot(id, inmate.name, Location.STORED, assignment(id), CourierTrip.State.IDLE,
                    "Empty", 0, isManual(id), preferredRoute(id)) : new CourierSnapshot(id, "Unknown Courier", Location.UNLOADED,
                    assignment(id), null, "Unknown", -1, isManual(id), preferredRoute(id)));
        }
        return snapshots;
    }

    private static String cargoName(Cargo cargo) {
        if (cargo.isEmpty()) return "Empty";
        switch (cargo.resource()) {
            case ITEM: return cargo.items().getDisplayName();
            case FLUID: return CourierTransfer.fluidId(cargo.fluid().getFluid()).toString();
            case ENERGY: return "Energy";
            default: throw new AssertionError(cargo.resource());
        }
    }

    public boolean shouldReassign(UUID bee, UUID route) {
        return !tile.isPending(route) && (reassign.contains(bee) || (isManual(bee) && !route.equals(preferred.get(bee))));
    }

    @Nullable EntityResourcefulBee findCourier(WorldServer world, CourierRoute route) {
        if (!route.enabled || route.execution != CourierRoute.Execution.COURIER || tile.isPending(route.id)) return null;
        List<EntityResourcefulBee> candidates = world.getEntitiesWithinAABB(EntityResourcefulBee.class,
                new AxisAlignedBB(tile.getPos()).grow(tile.radius()), bee -> {
                    UUID id = bee.getUniqueID();
                    return contains(id) && bee.hasCourierAbility() && bee.isEntityAlive() && bee.courier().belongsTo(tile)
                            && bee.courier().trip().routeId() == null && assignment(id) == null && tile.withinRange(bee.getPosition())
                            && (!isManual(id) || route.id.equals(preferred.get(id))) && bee.courier().trip().cargoFits(route);
                });
        candidates.sort(Comparator.comparing(Entity::getUniqueID));
        boolean probed = false, available = false;
        for (EntityResourcefulBee bee : candidates) {
            if (bee.courier().trip().hasCargo()) return bee;
            if (!probed) { probed = true; available = CourierPorts.hasPendingWork(world, route); }
            if (available) return bee;
        }
        return null;
    }

    void assign(WorldServer world, CourierRoute route) {
        EntityResourcefulBee bee = findCourier(world, route);
        if (bee == null || !bee.courier().trip().assign(route.id)) return;
        assignments.put(bee.getUniqueID(), route.id);
        tile.markDirty();
    }

    void wakeForWork(WorldServer world, Collection<CourierRoute> routes) {
        long now = world.getTotalWorldTime();
        if (stored.isEmpty() || now < nextWake) return;
        for (CourierRoute route : routes) {
            if (!tile.isPending(route.id) && tile.withinRange(route) && CourierPorts.hasPendingWork(world, route) && findCourier(world, route) == null) {
                Occupant first = stored.get(0);
                if (release(world, first)) {
                    stored.remove(0);
                    nextWake = now + WAKE_COOLDOWN;
                    tile.markDirty();
                }
                return;
            }
        }
    }

    void processDepartures(WorldServer world) {
        CourierDepartures.get(world).process(world.provider.getDimension(), tile.colonyId(), tile.getPos(), this::removeMember);
    }

    public boolean canStore(EntityResourcefulBee bee) {
        return tile.getWorld() instanceof WorldServer && bee.world == tile.getWorld() && bee.isEntityAlive() && bee.hasCourierAbility()
                && contains(bee.getUniqueID()) && bee.courier().belongsTo(tile) && tile.withinRange(bee.getPosition())
                && bee.courier().trip().routeId() == null && assignment(bee.getUniqueID()) == null && !bee.courier().trip().hasCargo()
                && stored.size() < tile.maxBees() && stored.stream().noneMatch(occupant -> occupant.id().equals(bee.getUniqueID()));
    }

    public boolean store(EntityResourcefulBee bee) {
        if (!canStore(bee)) return false;
        bee.removePassengers();
        NBTTagCompound data = BeeInContainer.capture(bee);
        if (data == null || !data.hasUniqueId("UUID")) return false;
        stored.add(new Occupant(data, bee.getDisplayName().getUnformattedText(), (bee.hasNectar() ? 600 : bee.definition().hiveTime()) / 4, 0));
        tile.getWorld().playSound(null, tile.getPos(), FFDSounds.BEE_ENTER_HIVE, SoundCategory.BLOCKS, 1, 1);
        bee.setDead(); // Storage is a discard, not a courier death.
        tile.markDirty();
        return true;
    }

    @Nullable public BlockPos entrance(WorldServer world) {
        BlockPos pos = tile.getPos();
        if (!world.isBlockLoaded(pos)) return null;
        IBlockState state = world.getBlockState(pos);
        if (state.getBlock() != ColonyContent.CONTROLLER) return null;
        BlockPos entrance = pos.offset(state.getValue(BlockColonyController.FACING));
        return world.isBlockLoaded(entrance) && world.getBlockState(entrance).getCollisionBoundingBox(world, entrance) == Block.NULL_AABB
                ? entrance : null;
    }

    private void recruit(WorldServer world) {
        BlockPos origin = tile.getPos();
        List<EntityResourcefulBee> nearby = world.getEntitiesWithinAABB(EntityResourcefulBee.class, new AxisAlignedBB(origin).grow(tile.radius()),
                bee -> bee.isEntityAlive() && bee.hasCourierAbility() && (!bee.courier().isMember() || origin.equals(bee.courier().controllerPos()))
                        && tile.withinRange(bee.getPosition()));
        nearby.sort(Comparator.comparingDouble((EntityResourcefulBee bee) -> origin.distanceSq(bee.getPosition())).thenComparing(Entity::getUniqueID));
        for (EntityResourcefulBee bee : nearby) recruitOrTransfer(bee);
    }

    void tick(WorldServer world) {
        processDepartures(world);
        if (!stored.isEmpty()) {
            boolean accelerated = BeekeeperContent.accelerates(world, tile.getPos());
            for (Iterator<Occupant> it = stored.iterator(); it.hasNext();) {
                Occupant occupant = it.next();
                occupant.ticks = Math.min(occupant.ticks, Integer.MAX_VALUE - 2) + (accelerated ? 2 : 1);
                if (occupant.ticks >= occupant.minimum && release(world, occupant)) it.remove();
            }
            world.markChunkDirty(tile.getPos(), tile);
            if (!stored.isEmpty() && world.rand.nextDouble() < .005D) {
                world.playSound(null, tile.getPos(), FFDSounds.BEEHIVE_WORK, SoundCategory.BLOCKS, 1, 1);
            }
        }
        if (hiveFlagTicks++ == 80) {
            EntityResourcefulBee.flagNearHive(world, tile.getPos());
            hiveFlagTicks = 0;
        }
    }

    void tickRecruitment(WorldServer world) {
        if (++recruitmentTicks >= recruitmentInterval) {
            recruitmentTicks = 0;
            recruit(world);
        }
    }

    private boolean release(WorldServer world, Occupant occupant) {
        BlockPos entrance = entrance(world);
        if (entrance == null) return false;
        Entity existing = world.getEntityFromUuid(occupant.id());
        if (existing != null && !existing.isDead) return false;
        EntityBee bee = BeeInContainer.release(new ResourceLocation(occupant.data.getString("id")), occupant.data,
                world.getTotalWorldTime() - occupant.ticks, world);
        if (!(bee instanceof EntityResourcefulBee)) return false;
        EntityResourcefulBee courier = (EntityResourcefulBee) bee;
        if (!courier.courier().belongsTo(tile) || !contains(courier.getUniqueID())) return false;
        BlockPos pos = tile.getPos();
        EnumFacing face = world.getBlockState(pos).getValue(BlockColonyController.FACING);
        BeeInContainer.position(courier, pos, face);
        courier.setHivePos(pos);
        courier.courier().delayReturn(Math.max(RETURN_GRACE, tile.courierInterval() + 20));
        courier.onHoneyDelivered(); // The controller does not produce combs.
        if (!world.spawnEntity(courier)) return false;
        world.playSound(null, pos, FFDSounds.BEE_EXIT_HIVE, SoundCategory.BLOCKS, 1, 1);
        return true;
    }

    NBTTagCompound write() {
        NBTTagCompound data = new NBTTagCompound();
        NBTTagList registered = new NBTTagList(), occupants = new NBTTagList();
        for (UUID bee : members) {
            NBTTagCompound member = new NBTTagCompound();
            member.setUniqueId("Bee", bee);
            UUID route = assignment(bee), preference = preferred.get(bee);
            if (route != null) member.setUniqueId("Assignment", route);
            if (preference != null) member.setUniqueId("PreferredRoute", preference);
            if (isManual(bee)) member.setBoolean("Manual", true);
            if (reassign.contains(bee)) member.setBoolean("Reassign", true);
            if (readyForEdit.contains(bee)) member.setBoolean("ReadyForEdit", true);
            registered.appendTag(member);
        }
        stored.forEach(bee -> occupants.appendTag(bee.write()));
        data.setTag("Members", registered);
        data.setTag("Occupants", occupants);
        data.setInteger("RecruitmentInterval", recruitmentInterval);
        return data;
    }

    void read(NBTTagCompound data) {
        members.clear();
        stored.clear();
        assignments.clear();
        readyForEdit.clear();
        manual.clear();
        preferred.clear();
        reassign.clear();
        nextWake = 0;
        recruitmentTicks = 0;
        recruitmentInterval = data.getInteger("RecruitmentInterval");
        if (recruitmentInterval <= 0) recruitmentInterval = DEFAULT_RECRUITMENT_INTERVAL;
        NBTTagList registered = data.getTagList("Members", NBT.TAG_COMPOUND), occupants = data.getTagList("Occupants", NBT.TAG_COMPOUND);
        for (int i = 0; i < registered.tagCount() && members.size() < 16; ++i) {
            NBTTagCompound member = registered.getCompoundTagAt(i);
            if (!member.hasUniqueId("Bee")) continue;
            UUID id = member.getUniqueId("Bee");
            if (!members.add(id)) continue;
            if (member.getBoolean("Manual")) {
                manual.add(id);
                if (member.hasUniqueId("PreferredRoute")) preferred.put(id, member.getUniqueId("PreferredRoute"));
            }
            if (member.hasUniqueId("Assignment")) {
                UUID route = member.getUniqueId("Assignment");
                if (!tile.routes().containsKey(route)) continue;
                assignments.put(id, route);
                if (member.getBoolean("Reassign")) reassign.add(id);
                if (tile.isPending(route) && member.getBoolean("ReadyForEdit")) readyForEdit.add(id);
            }
        }
        for (int i = 0; i < occupants.tagCount() && stored.size() < 16; ++i) {
            NBTTagCompound entry = occupants.getCompoundTagAt(i);
            NBTTagCompound bee = entry.getCompoundTag("EntityData");
            if (!bee.hasUniqueId("UUID") || !bee.hasKey("id", NBT.TAG_STRING)) continue;
            Occupant occupant = new Occupant(bee, entry.getString("Name"), entry.getInteger("Threshold"), entry.getInteger("Ticks"));
            if (members.contains(occupant.id()) && !assignments.containsKey(occupant.id()) && stored.stream().noneMatch(other -> other.id().equals(occupant.id()))) stored.add(occupant);
        }
    }

    private static final class Occupant {
        final NBTTagCompound data;
        final String name;
        final int minimum;
        int ticks;
        Occupant(NBTTagCompound data, String name, int minimum, int ticks) {
            this.data = data.copy();
            this.name = name;
            this.minimum = Math.max(0, minimum);
            this.ticks = Math.max(0, ticks);
        }
        UUID id() { return data.getUniqueId("UUID"); }
        NBTTagCompound write() {
            NBTTagCompound out = new NBTTagCompound();
            out.setTag("EntityData", data.copy());
            out.setString("Name", name);
            out.setInteger("Threshold", minimum);
            out.setInteger("Ticks", ticks);
            return out;
        }
    }
}
