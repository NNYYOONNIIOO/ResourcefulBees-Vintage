package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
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
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.COAL;
import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** The tests start near known age boundaries, then leave the normal server to tick the entities. */
final class AgeWitness {
    private static final String DIAMOND = "resourcefulbees:diamond_bee";
    private final EntityResourcefulBee juvenile, coolingParent, fedJuvenile;
    private final long start;
    private final BlockPos maturationBlock;
    private final float juvenileWidth;
    final Observed report = new Observed();

    AgeWitness(WorldServer world, EntityPlayerMP player, BlockPos base) {
        juvenile = spawn(world, base.add(-11, 0, -18), COAL, -1, 20);
        coolingParent = spawn(world, base.add(1, 0, -18), COAL, 1, 0);
        fedJuvenile = spawn(world, base.add(13, 0, -18), DIAMOND, -201, 0);
        start = world.getTotalWorldTime();
        maturationBlock = new BlockPos(juvenile.posX, juvenile.posY, juvenile.posZ);
        juvenileWidth = juvenile.width;
        report.maturationStart = position(juvenile);
        report.maturationExpected = new double[]{maturationBlock.getX(), maturationBlock.getY(), maturationBlock.getZ()};

        sample("just_before_maturation", juvenile, -1, 20, 0);
        sample("last_cooldown_tick", coolingParent, 1, 0, 0);
        ItemStack original = player.getHeldItemMainhand();
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Blocks.RED_FLOWER, 1, 0));
            require(player.interactOn(coolingParent, EnumHand.MAIN_HAND) == EnumActionResult.PASS
                            && coolingParent.getFeedCount() == 0 && !coolingParent.isInLove(),
                    "Cooldown allowed feeding");
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, original);
        }
        sample("before_growth_food", fedJuvenile, -201, 0, 0);
        giveGrowthFood(player, fedJuvenile);
        sample("survival_growth_food", fedJuvenile, -181, 20, 0);
        giveGrowthFood(player, fedJuvenile);
        sample("survival_rounding_to_zero", fedJuvenile, -181, 20, 0);
    }

    boolean observe(WorldServer world, EntityPlayerMP player) {
        if (world.getTotalWorldTime() == start) return false;
        require(world.getTotalWorldTime() == start + 1L
                        && juvenile.ticksExisted == 1 && coolingParent.ticksExisted == 1 && fedJuvenile.ticksExisted == 1,
                "Age witnesses did not complete one real loaded entity tick");
        sample("naturally_matured", juvenile, 0, 20, 0);
        report.maturationEnd = position(juvenile);
        require(Arrays.equals(report.maturationEnd, report.maturationExpected),
                "Maturation did not snap to the containing block: " + Arrays.toString(report.maturationEnd));
        require(Math.abs(juvenile.width - 2F * juvenileWidth) < 1.0E-5F
                        && Math.abs(juvenile.getEntityBoundingBox().getCenter().x - juvenile.posX) < 1.0E-5D
                        && Math.abs(juvenile.getEntityBoundingBox().getCenter().z - juvenile.posZ) < 1.0E-5D,
                "Maturation did not expand and center the adult bounding box");
        sample("cooldown_expired", coolingParent, 0, 0, 0);
        report.cooledParentPosition = position(coolingParent);
        require(coolingParent.posX != Math.floor(coolingParent.posX) && coolingParent.posZ != Math.floor(coolingParent.posZ),
                "An already adult bee should not be snapped at the end of its cooldown");
        sample("fed_juvenile_ticked", fedJuvenile, -180, 20, 0);
        ItemStack original = player.getHeldItemMainhand();
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Blocks.RED_FLOWER, 1, 0));
            for (EntityResourcefulBee bee : Arrays.asList(juvenile, coolingParent)) {
                require(player.interactOn(bee, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS
                                && !bee.isInLove() && bee.getFeedCount() == 1,
                        "Adult became available but could not make breeding progress");
            }
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, original);
        }
        sample("newly_matured_can_breed", juvenile, 0, 20, 1);
        sample("cooled_parent_can_breed", coolingParent, 0, 0, 1);
        for (EntityResourcefulBee bee : Arrays.asList(juvenile, coolingParent, fedJuvenile)) bee.setDead();
        report.entityTicks = 1;
        return true;
    }

    private static EntityResourcefulBee spawn(WorldServer world, BlockPos center, String id, int age, int forced) {
        NaturalOffspringPersistenceProbe.controlCell(world, center);
        Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(id), world);
        require(entity instanceof EntityResourcefulBee, "Missing age witness species " + id);
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        bee.setPosition(center.getX() + 0.5D, center.getY() + 1.1D, center.getZ() + 0.5D);
        bee.enablePersistence();
        NBTTagCompound tag = new NBTTagCompound();
        bee.writeEntityToNBT(tag);
        tag.setInteger("Age", age);
        tag.setInteger("ForcedAge", forced);
        bee.readEntityFromNBT(tag);
        require(world.spawnEntity(bee), "Could not add age witness " + id);
        return bee;
    }

    private void giveGrowthFood(EntityPlayerMP player, EntityResourcefulBee bee) {
        List<ItemStack> inventory = player.inventory.mainInventory;
        ItemStack[] saved = inventory.stream().map(ItemStack::copy).toArray(ItemStack[]::new);
        GameType mode = player.interactionManager.getGameType();
        boolean flying = player.capabilities.isFlying;
        int buckets = count(inventory, Items.BUCKET);
        try {
            player.setGameType(GameType.SURVIVAL);
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.LAVA_BUCKET));
            require(!player.capabilities.isCreativeMode && count(inventory, Items.LAVA_BUCKET) == 1,
                    "Expected a single lava bucket in real survival");
            require(player.interactOn(bee, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS,
                    "Survival player could not feed the baby Diamond bee");
            require(count(inventory, Items.LAVA_BUCKET) == 0 && count(inventory, Items.BUCKET) == buckets + 1,
                    "Juvenile growth food did not consume lava and return the empty bucket exactly once");
            report.survivalServings++;
        } finally {
            player.setGameType(mode);
            for (int i = 0; i < saved.length; i++) inventory.set(i, saved[i]);
            player.capabilities.isFlying = flying;
            player.sendPlayerAbilities();
        }
    }

    private static int count(List<ItemStack> inventory, Item item) {
        return inventory.stream().filter(stack -> !stack.isEmpty() && stack.getItem() == item)
                .mapToInt(ItemStack::getCount).sum();
    }

    private void sample(String key, EntityResourcefulBee bee, int age, int forced, int feeds) {
        BroodSnapshot.Bee state = BroodSnapshot.Bee.live(bee);
        NBTTagCompound tag = new NBTTagCompound();
        bee.writeEntityToNBT(tag);
        report.samples.put(key, new int[]{state.age, tag.getInteger("ForcedAge"), state.feedCount});
        require(state.age == age && tag.getInteger("ForcedAge") == forced && state.feedCount == feeds
                        && state.inLove == 0 && state.loveCause == null,
                key + ": expected [" + age + ", " + forced + ", " + feeds + "] but got "
                        + Arrays.toString(report.samples.get(key)));
    }

    private static double[] position(Entity bee) {
        Vec3d pos = bee.getPositionVector();
        return new double[]{pos.x, pos.y, pos.z};
    }

    static final class Observed {
        // Tuple: [Age, ForcedAge, FeedCount].
        final Map<String, int[]> samples = new LinkedHashMap<>();
        int entityTicks, survivalServings;
        double[] maturationStart, maturationEnd, maturationExpected, cooledParentPosition;
    }
}
