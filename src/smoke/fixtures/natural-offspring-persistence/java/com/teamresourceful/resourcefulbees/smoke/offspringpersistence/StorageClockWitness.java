package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.beebox.TileBeeBox;
import com.teamresourceful.resourcefulbees.beehouse.BeeHousePart;
import com.teamresourceful.resourcefulbees.beehouse.TileBeeHouse;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeeBoxContent;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.entity.FFDAgeLock;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.COAL;
import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Captures the real stored bees and observes their actual join event before any further living tick. */
final class StorageClockWitness {
    private static final int EARLY_RELEASE = 12, START_AGE = -6, LOVE = 600;
    private static final String FFD = "farmers_future_delight:bee";
    private final long start;
    private final BlockPos box, nest;
    private final ItemBeeJar jar = BeeContainers.jar();
    private final List<ItemStack> jars = new ArrayList<>();
    private final Map<UUID, Observation> tracked = new LinkedHashMap<>();
    private final Observed report;

    StorageClockWitness(WorldServer world, EntityPlayerMP player, BlockPos base, Observed report) {
        this.report = report;
        start = world.getTotalWorldTime();
        nest = base.west(10);
        box = base;
        BlockPos apiary = base.east(10), flow = base.east(20);
        IBlockState nestState = PortContent.nest(NestMaterial.OAK, HiveTier.TWO).getDefaultState()
                .withProperty(BlockResourcefulNest.FACING, EnumFacing.NORTH);
        IBlockState apiaryState = ApiaryContent.apiary(ApiaryTier.FOUR).getDefaultState()
                .withProperty(BeeHousePart.FACING, EnumFacing.NORTH);
        IBlockState flowState = FlowHiveContent.FLOW_HIVE.getDefaultState().withProperty(BeeHousePart.FACING, EnumFacing.NORTH);
        place(world, player, nest, nestState);
        place(world, player, box, BeeBoxContent.REUSABLE.getDefaultState());
        place(world, player, apiary, apiaryState);
        place(world, player, flow, flowState);
        for (Phase phase : Phase.values()) {
            require(((TileResourcefulNest) world.getTileEntity(nest)).tryEnter(witness(world, player, "nest", COAL, phase)),
                    "Nest refused a clock witness");
            require(((TileBeeBox) world.getTileEntity(box)).storeBee(witness(world, player, "box", COAL, phase)),
                    "Bee box refused a clock witness");
            require(((TileBeeHouse) world.getTileEntity(apiary)).tryEnter(witness(world, player, "apiary", COAL, phase)),
                    "Apiary refused a clock witness");
            require(((TileBeeHouse) world.getTileEntity(flow)).tryEnter(witness(world, player, "flow", COAL, phase)),
                    "Flow hive refused a clock witness");
            captureJar(player, witness(world, player, "jar", COAL, phase));
        }
        require(((TileResourcefulNest) world.getTileEntity(nest)).tryEnter(witness(world, player, "ffd_nest", FFD, Phase.COURTING)),
                "Tiered nest refused the native FFD control");
        captureJar(player, witness(world, player, "ffd_jar", FFD, Phase.LOCKED));
        captureJar(player, witness(world, player, "ffd_jar", FFD, Phase.COURTING));
    }

    private static void place(WorldServer world, EntityPlayerMP player, BlockPos pos, IBlockState state) {
        require(world.setBlockState(pos, state, 3), "Failed to place storage witness block");
        state.getBlock().onBlockPlacedBy(world, pos, state, player, new ItemStack(state.getBlock()));
    }

    private EntityBee witness(WorldServer world, EntityPlayerMP player, String route, String species, Phase phase) {
        Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(species), world);
        require(entity instanceof EntityBee, "Missing storage witness species: " + species);
        EntityBee bee = (EntityBee) entity;
        bee.setGrowingAge(phase == Phase.COURTING ? 0 : START_AGE);
        bee.setPosition(box.getX() + 0.5D, box.getY() + 2.0D, box.getZ() + 0.5D);
        if (phase == Phase.COURTING) bee.setInLove(player);
        if (phase == Phase.LOCKED) FFDAgeLock.applyState(bee, true, 0);
        Observation row = new Observation(bee, route, phase);
        require(row.before.love == (phase == Phase.COURTING ? LOVE : 0)
                        && Objects.equals(row.before.loveCause, phase == Phase.COURTING ? player.getUniqueID() : null)
                        && row.before.locked == (phase == Phase.LOCKED),
                "Could not initialize the storage witness clock");
        tracked.put(bee.getUniqueID(), row);
        report.cases.put(route + "_" + phase.name().toLowerCase(Locale.ROOT), row);
        return bee;
    }

    private void captureJar(EntityPlayerMP player, EntityBee bee) {
        ItemStack held = player.getHeldItemMainhand();
        ItemStack stack = new ItemStack(jar);
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, stack);
            EnumActionResult result = player.interactOn(bee, EnumHand.MAIN_HAND);
            // EntityPlayer passes a copy into the item interaction in creative mode.
            ItemStack filled = player.getHeldItemMainhand();
            require(result == EnumActionResult.SUCCESS && ItemBeeJar.isFilled(filled) && bee.isDead,
                    "Jar refused a clock witness: " + result);
            jars.add(filled);
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, held);
        }
    }

    void joined(EntityJoinWorldEvent event) {
        Observation row = tracked.get(event.getEntity().getUniqueID());
        if (row == null) return;
        require(event.getEntity() instanceof EntityBee && !event.isCanceled() && row.after == null,
                "Storage witness was replaced, rejected, or spawned twice: " + row.route);
        EntityBee bee = (EntityBee) event.getEntity();
        row.after = new State(bee);
        row.worldTicks = (int) (event.getWorld().getTotalWorldTime() - start);
        boolean tiered = "nest".equals(row.route) || "ffd_nest".equals(row.route);
        row.storageTicks = tiered ? 2 * row.worldTicks : row.worldTicks;
        row.expectedLove = tiered && row.before.resourceful ? row.before.love : Math.max(0, row.before.love - row.storageTicks);
        row.expectedAge = row.before.locked ? row.before.age : Math.min(0, row.before.age + row.storageTicks);
    }

    boolean observe(WorldServer world, EntityPlayerMP player) {
        long elapsed = world.getTotalWorldTime() - start;
        if (elapsed == EARLY_RELEASE) {
            require(world.setBlockToAir(nest), "Could not break the nest for the early emergency release");
            harvestBox(world, player);
            ItemStack held = player.getHeldItemMainhand();
            try {
                for (int i = 0; i < jars.size(); i++) {
                    player.setHeldItem(EnumHand.MAIN_HAND, jars.get(i));
                    require(jar.onItemUse(player, world, box.add(i - 2, 0, -5), EnumHand.MAIN_HAND, EnumFacing.UP,
                                    0.5F, 0.5F, 0.5F) == EnumActionResult.SUCCESS,
                            "Jar could not release a clock witness");
                }
            } finally {
                player.setHeldItem(EnumHand.MAIN_HAND, held);
            }
        }
        for (Map.Entry<UUID, Observation> entry : tracked.entrySet()) {
            Observation row = entry.getValue();
            if (row.after == null || row.confirmedLive) continue;
            Entity bee = world.getEntityFromUuid(entry.getKey());
            require(bee != null && !bee.isDead, "Storage join did not actually spawn a live bee: " + row.route);
            row.confirmedLive = true;
            bee.setDead(); // These are isolated controls, not extra saved brood members.
        }
        report.worldTicks = (int) elapsed;
        require(elapsed <= 620, "A storage clock witness never came out");
        if (tracked.values().stream().anyMatch(row -> !row.confirmedLive)) return false;
        List<String> differences = new ArrayList<>();
        report.cases.forEach((key, row) -> {
            boolean house = "apiary".equals(row.route) || "flow".equals(row.route);
            require(row.worldTicks == (house ? 300 : EARLY_RELEASE), "Wrong real release tick for " + key + ": " + row.worldTicks);
            if (row.after.age != row.expectedAge || row.after.child != (row.expectedAge < 0)
                    || row.after.love != row.expectedLove || row.after.locked != row.before.locked
                    || row.after.resourceful != row.before.resourceful || row.after.feedCount != row.before.feedCount
                    || !Objects.equals(row.after.loveCause, row.before.loveCause)) differences.add(key);
        });
        require(differences.isEmpty(), "Age or love clock advanced incorrectly in storage: " + differences);
        return true;
    }

    private void harvestBox(WorldServer world, EntityPlayerMP player) {
        GameType oldMode = player.interactionManager.getGameType();
        boolean flying = player.capabilities.isFlying;
        ItemStack held = player.getHeldItemMainhand();
        try {
            player.setGameType(GameType.SURVIVAL);
            player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
            require(player.interactionManager.tryHarvestBlock(box) && world.isAirBlock(box), "Could not harvest the bee box");
        } finally {
            player.setGameType(oldMode);
            player.setHeldItem(EnumHand.MAIN_HAND, held);
            player.capabilities.isFlying = flying;
            player.sendPlayerAbilities();
        }
    }

    private enum Phase { LOCKED, UNLOCKED, COURTING }

    static final class Observed {
        final Map<String, Observation> cases = new LinkedHashMap<>();
        int worldTicks;
    }

    private static final class Observation {
        final State before;
        final String route;
        final Phase phase;
        State after;
        int worldTicks, storageTicks, expectedAge, expectedLove;
        boolean confirmedLive;

        Observation(EntityBee bee, String route, Phase phase) {
            this.before = new State(bee);
            this.route = route;
            this.phase = phase;
        }
    }

    private static final class State {
        final int age, love, feedCount;
        final UUID loveCause;
        final boolean child, locked, resourceful;

        State(EntityBee bee) {
            NBTTagCompound tag = new NBTTagCompound();
            bee.writeEntityToNBT(tag);
            age = bee.getGrowingAge();
            love = tag.getInteger("InLove");
            feedCount = tag.getInteger("FeedCount");
            loveCause = tag.hasUniqueId("LoveCause") ? tag.getUniqueId("LoveCause") : null;
            child = bee.isChild();
            locked = FFDAgeLock.isLocked(bee);
            resourceful = bee instanceof EntityResourcefulBee;
        }
    }
}
