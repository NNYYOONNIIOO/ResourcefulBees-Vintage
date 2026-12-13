package com.teamresourceful.resourcefulbees.honey;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.block.BlockColored;
import net.minecraft.block.BlockConcretePowder;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IWorldEventListener;
import net.minecraft.world.World;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.Constants.BlockFlags;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** The stationary consumers of canHydrate; leaves vanilla falling-entity physics alone. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class HoneyConcreteHardening {
    private static final Map<World, Edits> WORLDS = new IdentityHashMap<>();
    private static boolean enabled;

    private HoneyConcreteHardening() {}

    static void enable() { enabled = true; }

    @SubscribeEvent public static void load(WorldEvent.Load event) {
        World world = event.getWorld();
        if (enabled && !world.isRemote && !WORLDS.containsKey(world)) {
            Edits edits = new Edits();
            WORLDS.put(world, edits);
            world.addEventListener(edits);
        }
    }

    @SubscribeEvent public static void unload(WorldEvent.Unload event) {
        World world = event.getWorld();
        if (world.isRemote) return;
        Edits edits = WORLDS.remove(world);
        if (edits != null) world.removeEventListener(edits);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void place(BlockEvent.PlaceEvent event) {
        World world = event.getWorld();
        if (world.isRemote || world.captureBlockSnapshots || world.restoringBlockSnapshots
                || event instanceof BlockEvent.MultiPlaceEvent
                || event.getPlacedBlock().getBlock() != Blocks.CONCRETE_POWDER
                || event.getPlayer().getHeldItem(event.getHand()).getItem() != Item.getItemFromBlock(Blocks.CONCRETE_POWDER)) return;
        Edits edits = WORLDS.get(world);
        if (edits == null || !world.isBlockLoaded(event.getPos(), false)
                || (!hydrating(event.getBlockSnapshot().getReplacedBlock())
                    && !touchesHoney(world, event.getPos()))) return;
        // This is only evidence of an attempted placement. Forge can still cancel and restore it.
        edits.placements.put(event.getPos().toImmutable(), event);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void notifyHoney(BlockEvent.NeighborNotifyEvent event) {
        World world = event.getWorld();
        if (world.isRemote || world.captureBlockSnapshots || world.restoringBlockSnapshots || !hydrating(event.getState())) return;
        Edits edits = WORLDS.get(world);
        if (edits == null) return;
        BlockPos honey = event.getPos().toImmutable();
        EnumSet<EnumFacing> targets = null;
        for (EnumFacing toPowder : event.getNotifiedSides()) {
            // UP from honey is DOWN from powder, the excluded face.
            if (toPowder == EnumFacing.UP || !powderAt(world, honey.offset(toPowder))) continue;
            if (targets == null) targets = EnumSet.noneOf(EnumFacing.class);
            targets.add(toPowder);
        }
        if (targets != null) edits.contacts.add(new Contact(event, honey, targets));
    }

    @SubscribeEvent public static void endTick(TickEvent.WorldTickEvent event) {
        World world = event.world;
        if (world.isRemote || event.phase != TickEvent.Phase.END) return;
        Edits edits = WORLDS.get(world);
        if (edits == null) return;
        edits.placements.clear(); // A snapshot without a matching commit is not reusable.
        if (edits.contacts.isEmpty()) return;
        List<Contact> contacts = edits.contacts;
        edits.contacts = new ArrayList<>();
        if (world.captureBlockSnapshots || world.restoringBlockSnapshots) return;
        for (Contact contact : contacts) contact.apply(world);
    }

    private static boolean hydrating(IBlockState state) {
        return state.getBlock() instanceof BlockHoneyLiquid && ((BlockHoneyLiquid) state.getBlock()).hydratesFarmland;
    }

    private static boolean powderAt(World world, BlockPos pos) {
        return world.isBlockLoaded(pos, false) && world.getBlockState(pos).getBlock() == Blocks.CONCRETE_POWDER;
    }

    private static boolean touchesHoney(World world, BlockPos powder) {
        for (EnumFacing fromPowder : EnumFacing.values()) {
            if (fromPowder == EnumFacing.DOWN) continue;
            BlockPos honey = powder.offset(fromPowder);
            if (world.isBlockLoaded(honey, false) && hydrating(world.getBlockState(honey))) return true;
        }
        return false;
    }

    private static void harden(World world, BlockPos pos, IBlockState powder, int flags) {
        world.setBlockState(pos, Blocks.CONCRETE.getDefaultState()
                .withProperty(BlockColored.COLOR, powder.getValue(BlockConcretePowder.COLOR)), flags);
    }

    private static final class Contact {
        final BlockEvent.NeighborNotifyEvent event;
        final BlockPos honey;
        final EnumSet<EnumFacing> targets;

        Contact(BlockEvent.NeighborNotifyEvent event, BlockPos honey, EnumSet<EnumFacing> targets) {
            this.event = event;
            this.honey = honey;
            this.targets = targets;
        }

        void apply(World world) {
            // EventBus may still have run a veto after our LOWEST subscriber. Recheck the input
            // and honor the final direction set before reading or writing each recipient.
            if (event.isCanceled() || !world.isBlockLoaded(honey, false)
                    || world.getBlockState(honey).getBlock() != event.getState().getBlock()) return;
            for (EnumFacing toPowder : targets) {
                if (!event.getNotifiedSides().contains(toPowder)) continue;
                BlockPos pos = honey.offset(toPowder);
                if (powderAt(world, pos)) harden(world, pos, world.getBlockState(pos), BlockFlags.DEFAULT);
            }
        }
    }

    private static final class Edits implements IWorldEventListener {
        final Map<BlockPos, BlockEvent.PlaceEvent> placements = new HashMap<>();
        List<Contact> contacts = new ArrayList<>();

        @Override public void notifyBlockUpdate(World world, BlockPos pos, IBlockState oldState, IBlockState newState, int flags) {
            // ForgeHooks replays markAndNotifyBlock with this old/new pair only on acceptance.
            // A restoration or any intervening update invalidates the one-shot evidence.
            BlockEvent.PlaceEvent event = placements.remove(pos);
            if (event == null || event.isCanceled() || world.captureBlockSnapshots || world.restoringBlockSnapshots) return;
            BlockSnapshot snapshot = event.getBlockSnapshot();
            if (flags != snapshot.getFlag() || oldState != snapshot.getReplacedBlock() || newState != event.getPlacedBlock()
                    || world.getBlockState(pos) != newState || (!hydrating(oldState) && !touchesHoney(world, pos))) return;
            // The enclosing accepted write marks the position for a packet (which reads the live
            // state) and will notify neighbors. Avoid a second notification inside that callback.
            harden(world, pos, newState, BlockFlags.NO_OBSERVERS);
        }

        @Override public void notifyLightSet(BlockPos pos) {}
        @Override public void markBlockRangeForRenderUpdate(int x1, int y1, int z1, int x2, int y2, int z2) {}
        @Override public void playSoundToAllNearExcept(EntityPlayer player, SoundEvent sound, SoundCategory category,
                                                       double x, double y, double z, float volume, float pitch) {}
        @Override public void playRecord(SoundEvent sound, BlockPos pos) {}
        @Override public void spawnParticle(int id, boolean ignoreRange, double x, double y, double z,
                                            double dx, double dy, double dz, int... args) {}
        @Override public void spawnParticle(int id, boolean ignoreRange, boolean minimal, double x, double y, double z,
                                            double dx, double dy, double dz, int... args) {}
        @Override public void onEntityAdded(Entity entity) {}
        @Override public void onEntityRemoved(Entity entity) {}
        @Override public void broadcastSound(int id, BlockPos pos, int data) {}
        @Override public void playEvent(EntityPlayer player, int type, BlockPos pos, int data) {}
        @Override public void sendBlockBreakProgress(int id, BlockPos pos, int progress) {}
    }
}
