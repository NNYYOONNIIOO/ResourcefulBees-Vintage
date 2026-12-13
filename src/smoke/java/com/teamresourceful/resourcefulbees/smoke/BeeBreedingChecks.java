package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.entity.living.BabyEntitySpawnEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.List;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

public final class BeeBreedingChecks {
    private final EntityResourcefulBee coal;
    private final EntityResourcefulBee skeleton;
    private final AxisAlignedBB area;
    private int events;
    private int handledEvents;
    private int ticks;
    private boolean complete;

    BeeBreedingChecks(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        for (BlockPos point : BlockPos.getAllInBox(pos, pos.add(3, 3, 3))) {
            if (point.getX() == pos.getX() || point.getX() == pos.getX() + 3
                    || point.getY() == pos.getY() || point.getY() == pos.getY() + 3
                    || point.getZ() == pos.getZ() || point.getZ() == pos.getZ() + 3) {
                world.setBlockState(point, Blocks.GLASS.getDefaultState());
            }
        }
        area = new AxisAlignedBB(pos, pos.add(4, 4, 4));
        coal = spawn(world, pos.add(1, 1, 1), "coal_bee");
        skeleton = spawn(world, pos.add(2, 1, 2), "skeleton_bee");
        coal.setInLove(FakePlayerFactory.getMinecraft(world));
        require(!coal.isInLove(), "Fake player bypassed Resourceful Bees breeding restriction");
        feed(player, coal);
        feed(player, skeleton);
        require(coal.canMateWith(skeleton) && skeleton.canMateWith(coal), "Declared cross-species family did not match");
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void onBaby(BabyEntitySpawnEvent event) {
        if (!((event.getParentA() == coal && event.getParentB() == skeleton)
                || (event.getParentA() == skeleton && event.getParentB() == coal))) return;
        require(event.getChild() != null && PortContent.id("wither_bee").equals(EntityList.getKey(event.getChild())),
                "Wrong proposed offspring for Coal + Skeleton");
        require(event.getCausedByPlayer() != null, "Forge breeding event lost the player");
        if (++events == 1) event.setCanceled(true);
    }

    void tick(WorldServer world, EntityPlayerMP player) {
        if (complete) return;
        require(++ticks < 250, "Breeding goal did not complete both attempts; event count=" + events);
        if (events == handledEvents) return;
        handledEvents = events;
        List<EntityResourcefulBee> children = world.getEntitiesWithinAABB(EntityResourcefulBee.class, area,
                bee -> bee != coal && bee != skeleton);
        int coalDelay = coal.definition().breedDelay(), skeletonDelay = skeleton.definition().breedDelay();
        require(!coal.isInLove() && !skeleton.isInLove() && coal.getGrowingAge() >= coalDelay - 1
                && skeleton.getGrowingAge() >= skeletonDelay - 1, "Parent breeding cooldown was not applied");
        require(feedCount(coal) == 0 && feedCount(skeleton) == 0, "Feed counters were not reset");
        if (events == 1) {
            require(children.isEmpty(), "Cancelled Forge event still hatched a bee");
            coal.setGrowingAge(0);
            skeleton.setGrowingAge(0);
            feed(player, coal);
            feed(player, skeleton);
            return;
        }
        require(events == 2 && children.size() == 1, "Expected exactly one successful Wither Bee birth");
        EntityResourcefulBee child = children.get(0);
        NBTTagCompound saved = child.writeToNBT(new NBTTagCompound());
        require(child.definition().id().equals(PortContent.id("wither_bee")) && child.isChild()
                && child.getGrowingAge() <= child.definition().childGrowthDelay() + 1 && saved.getBoolean("PersistenceRequired"),
                "Cross-species child has the wrong ID/age/persistence");
        int previousAge = child.getGrowingAge();
        ItemStack old = player.getHeldItemMainhand();
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.ROTTEN_FLESH));
            require(child.processInteract(player, EnumHand.MAIN_HAND) && child.getGrowingAge() > previousAge,
                    "Feeding a juvenile Wither Bee did not advance growth");
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, old);
        }
        child.setDead();
        coal.setDead();
        skeleton.setDead();
        complete = true;
        MinecraftForge.EVENT_BUS.unregister(this);
        FMLLog.log.info("[coal smoke] Verified real Coal + Skeleton cross-breeding, cancelled Forge event, cooldown, Wither child and growth");
    }

    boolean isComplete() { return complete; }

    private static void feed(EntityPlayerMP player, EntityResourcefulBee bee) {
        ItemStack old = player.getHeldItemMainhand();
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Blocks.RED_FLOWER, 1, 0));
            for (int i = 1; i <= bee.definition().feedAmount(); i++) {
                require(bee.processInteract(player, EnumHand.MAIN_HAND), "Could not feed " + bee.definition().id());
                require(bee.isInLove() == (i == bee.definition().feedAmount()), "Wrong feed threshold for " + bee.definition().id());
                require(feedCount(bee) == i, "Feed count did not follow player interactions");
            }
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, old);
        }
    }

    private static int feedCount(EntityResourcefulBee bee) { return bee.writeToNBT(new NBTTagCompound()).getInteger("FeedCount"); }

    private static EntityResourcefulBee spawn(WorldServer world, BlockPos pos, String species) {
        Entity entity = EntityList.createEntityByIDFromName(PortContent.id(species), world);
        require(entity instanceof EntityResourcefulBee, "Missing breeding parent " + species);
        entity.setPosition(pos.getX() + 0.5D, pos.getY() + 0.2D, pos.getZ() + 0.5D);
        require(world.spawnEntity(entity), "Could not spawn breeding parent " + species);
        return (EntityResourcefulBee) entity;
    }
}
