package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import net.minecraft.entity.EntityAgeable;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.passive.EntityAnimal;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import xy177.farmersfuturedelight.common.entity.FFDAgeLock;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.COAL;
import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.SKELETON;
import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Exercises the actual Forge event and transformed age tick, including unchanged FFD controls. */
final class AgeLockWitness {
    private final Map<String, EntityAnimal> bees = new LinkedHashMap<>();
    private final Item golden = FFDItems.effectiveItem(FFDItems.GOLDEN_DANDELION);
    private final Observed report;
    private final long start;

    AgeLockWitness(WorldServer world, EntityPlayerMP player, BlockPos pos, Observed report) {
        this.report = report;
        spawn(world, pos.add(-12, 0, 0), "locked_diamond", "resourcefulbees:diamond_bee", true);
        spawn(world, pos.add(-6, 0, 0), "skeleton", SKELETON, false);
        spawn(world, pos, "locked_skeleton", SKELETON, true);
        spawn(world, pos.add(6, 0, 0), "coal", COAL, false);
        spawn(world, pos.add(12, 0, 0), "ffd", "farmers_future_delight:bee", false);
        start = world.getTotalWorldTime();
        ItemStack poppy = new ItemStack(Blocks.RED_FLOWER, 1, 0);
        ItemStack flower = new ItemStack(golden);
        require(bees.get("skeleton").isBreedingItem(flower) && !bees.get("coal").isBreedingItem(flower)
                        && bees.get("ffd").isBreedingItem(poppy), "Unexpected configured food for age lock witnesses");
        Attempt diamond = interact(player, "locked_diamond_food", "locked_diamond", new ItemStack(Items.LAVA_BUCKET), EnumHand.MAIN_HAND);
        Attempt skeleton = interact(player, "skeleton_golden_food", "skeleton", flower, EnumHand.MAIN_HAND);
        Attempt lockedSkeleton = interact(player, "locked_skeleton_golden_food", "locked_skeleton", flower, EnumHand.OFF_HAND);
        Attempt coal = interact(player, "coal_golden_lock", "coal", flower, EnumHand.MAIN_HAND);
        Attempt ffd = interact(player, "ffd_golden_lock", "ffd", flower, EnumHand.MAIN_HAND);
        Attempt nativeFood = interact(player, "ffd_locked_food", "ffd", poppy, EnumHand.MAIN_HAND);
        List<String> failed = new ArrayList<>();
        if (!diamond.matches(EnumActionResult.SUCCESS, 1, 1, -181, 20, true, 0)) failed.add("locked Diamond growth food");
        if (!skeleton.matches(EnumActionResult.SUCCESS, 1, 0, -181, 20, false, 0)) failed.add("unlocked Skeleton golden food");
        if (!lockedSkeleton.matches(EnumActionResult.SUCCESS, 1, 0, -181, 20, true, 0)) failed.add("locked Skeleton golden food (off hand)");
        if (!coal.matches(EnumActionResult.SUCCESS, 1, 0, -24000, 0, true, 40) || !coal.after.persistent) failed.add("Coal non-food age lock");
        if (!ffd.matches(EnumActionResult.SUCCESS, 1, 0, -24000, 0, true, 40) || !ffd.after.persistent) failed.add("FFD native age lock");
        if (!nativeFood.matches(EnumActionResult.PASS, 0, 0, -24000, 0, true, 40)) failed.add("FFD native locked food rejection");
        require(failed.isEmpty(), "Golden Dandelion/food priority or age lock mismatch: " + failed);
    }

    boolean observe(WorldServer world, EntityPlayerMP player) {
        int elapsed = (int) (world.getTotalWorldTime() - start);
        require(elapsed == report.entityTicks + 1 && bees.values().stream().allMatch(bee -> bee.ticksExisted == elapsed),
                "Age lock samples did not use actual loaded entity ticks");
        report.entityTicks = elapsed;
        if (elapsed == 1) {
            sample(report.afterFirstTick);
            expect("locked_diamond", -181, true);
            expect("skeleton", -180, false);
            expect("locked_skeleton", -181, true);
            expect("coal", -24000, true);
            expect("ffd", -24000, true);
        } else if (elapsed == 40) {
            expect("coal", -24000, true);
            expect("ffd", -24000, true);
            for (String role : new String[]{"coal", "ffd"}) {
                require(FFDAgeLock.feedbackTicks(bees.get(role)) == 0, "FFD feedback did not expire naturally for " + role);
                Attempt unlock = interact(player, role + "_golden_unlock", role, new ItemStack(golden), EnumHand.MAIN_HAND);
                require(unlock.matches(EnumActionResult.SUCCESS, 1, 0, -24000, 0, false, 40)
                                && unlock.after.persistent, "Golden Dandelion did not unlock " + role + " normally");
            }
        } else if (elapsed == 41) {
            sample(report.afterUnlockTick);
            expect("coal", -23999, false);
            expect("ffd", -23999, false);
            bees.values().forEach(EntityAgeable::setDead);
            return true;
        }
        return false;
    }

    private void spawn(WorldServer world, BlockPos pos, String role, String id, boolean lock) {
        EntityAnimal bee = (EntityAnimal) EntityList.createEntityByIDFromName(new ResourceLocation(id), world);
        require(bee != null, "Missing " + id + " for age lock probe");
        NaturalOffspringPersistenceProbe.controlCell(world, pos);
        bee.setNoAI(true);
        bee.setNoGravity(true);
        bee.setGrowingAge(-201);
        bee.setPosition(pos.getX() + 0.5D, pos.getY() + 1.2D, pos.getZ() + 0.5D);
        require(world.spawnEntity(bee), "Could not spawn age lock witness: " + role);
        FFDAgeLock.applyState(bee, lock, 0);
        bees.put(role, bee);
    }

    private Attempt interact(EntityPlayerMP player, String name, String role, ItemStack item, EnumHand hand) {
        EntityAnimal bee = bees.get(role);
        List<ItemStack> inventory = player.inventory.mainInventory;
        ItemStack[] saved = inventory.stream().map(ItemStack::copy).toArray(ItemStack[]::new);
        ItemStack offhand = player.getHeldItemOffhand();
        GameType mode = player.interactionManager.getGameType();
        boolean flying = player.capabilities.isFlying;
        Attempt attempt = new Attempt(bee);
        try {
            player.setGameType(GameType.SURVIVAL);
            ItemStack offered = item.copy();
            player.setHeldItem(hand, offered);
            int buckets = count(inventory, Items.BUCKET);
            attempt.result = player.interactOn(bee, hand).name();
            attempt.consumed = item.getCount() - offered.getCount();
            attempt.bucketDelta = count(inventory, Items.BUCKET) - buckets;
            attempt.after = new State(bee);
            report.interactions.put(name, attempt);
            return attempt;
        } finally {
            player.setGameType(mode);
            for (int i = 0; i < saved.length; i++) inventory.set(i, saved[i]);
            player.setHeldItem(EnumHand.OFF_HAND, offhand);
            player.capabilities.isFlying = flying;
            player.sendPlayerAbilities();
        }
    }

    private static int count(List<ItemStack> inventory, Item item) {
        return inventory.stream().filter(stack -> !stack.isEmpty() && stack.getItem() == item).mapToInt(ItemStack::getCount).sum();
    }

    private void sample(Map<String, State> states) {
        bees.forEach((role, bee) -> states.put(role, new State(bee)));
    }

    private void expect(String role, int age, boolean locked) {
        EntityAnimal bee = bees.get(role);
        require(bee.getGrowingAge() == age && FFDAgeLock.isLocked(bee) == locked, "Unexpected tick/lock for " + role);
    }

    static final class Observed {
        final Map<String, Attempt> interactions = new LinkedHashMap<>();
        final Map<String, State> afterFirstTick = new LinkedHashMap<>(), afterUnlockTick = new LinkedHashMap<>();
        int entityTicks;
    }

    private static final class Attempt {
        final State before;
        State after;
        String result;
        int consumed, bucketDelta;

        Attempt(EntityAnimal bee) { before = new State(bee); }

        boolean matches(EnumActionResult result, int consumed, int buckets, int age, int forced, boolean locked, int feedback) {
            return result.name().equals(this.result) && this.consumed == consumed && bucketDelta == buckets
                    && after.age == age && after.forcedAge == forced && after.locked == locked && after.feedback == feedback
                    && after.feedCount == 0 && after.inLove == 0;
        }
    }

    private static final class State {
        final int age, forcedAge, feedback, feedCount, inLove;
        final boolean locked, persistent;

        State(EntityAnimal bee) {
            NBTTagCompound tag = new NBTTagCompound();
            bee.writeEntityToNBT(tag);
            age = bee.getGrowingAge();
            forcedAge = tag.getInteger("ForcedAge");
            feedback = FFDAgeLock.feedbackTicks(bee);
            feedCount = tag.getInteger("FeedCount");
            inLove = tag.getInteger("InLove");
            locked = FFDAgeLock.isLocked(bee);
            persistent = bee.isNoDespawnRequired();
        }
    }
}
