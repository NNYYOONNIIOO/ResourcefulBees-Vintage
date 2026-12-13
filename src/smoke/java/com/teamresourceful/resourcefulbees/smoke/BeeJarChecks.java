package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.List;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;
import static com.teamresourceful.resourcefulbees.smoke.NestProgressionChecks.craft;

final class BeeJarChecks {
    private final ItemBeeJar jar = BeeContainers.jar();
    private final ResourceLocation coal = PortContent.id("coal_bee");
    private final ResourceLocation vanilla = new ResourceLocation("farmers_future_delight", "bee");
    private final BlockPos base;
    private final BlockPos flower;
    private final UUID coalId;
    private final long inserted;
    private final NBTTagCompound snapshot;
    private boolean complete;

    BeeJarChecks(WorldServer world, EntityPlayerMP player, BlockPos base) {
        this.base = base;
        flower = base.east(3);
        ItemStack glass = new ItemStack(Blocks.GLASS_PANE), empty = ItemStack.EMPTY;
        craft(world, "bee_jar", new ItemStack(jar), empty, glass, empty, glass, empty, glass, glass, glass, glass);
        world.setBlockState(base, Blocks.GLASS.getDefaultState());
        world.setBlockState(flower, Blocks.COAL_BLOCK.getDefaultState());
        require(jar.getItemStackLimit() == 16, "Wrong empty jar stack size");
        EntityBee bee = spawn(world, coal, base.up());
        coalId = bee.getUniqueID();
        bee.setGrowingAge(-2400);
        bee.setCustomNameTag("Test occupant");
        bee.setHasNectar(true);
        bee.setHivePos(base.south(2));
        bee.setFlowerPos(flower);
        bee.setCannotEnterHiveTicks(800);
        GameType previous = player.interactionManager.getGameType();
        ItemStack old = player.getHeldItemMainhand();
        player.setGameType(GameType.SURVIVAL);
        try {
            ItemStack emptyJars = new ItemStack(jar, 3);
            player.setHeldItem(EnumHand.MAIN_HAND, emptyJars);
            require(player.interactOn(bee, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS && bee.isDead
                    && emptyJars.getCount() == 2 && !ItemBeeJar.isFilled(emptyJars), "Multi-stack capture did not split a jar");
            ItemStack filled = findJar(player, coal);
            require(ItemBeeJar.isFilled(filled) && filled.getCount() == 1 && ItemBeeJar.tint(filled) == 0x303030
                    && filled.getDisplayName().contains("Test occupant"), "Filled jar identity, RGB or custom name was lost");
            snapshot = filled.writeToNBT(new NBTTagCompound());
            player.inventory.clearMatchingItems(jar, -1, 1, filled.getTagCompound());
            checkNative(world, player, base.east(5));
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, old);
            player.setGameType(previous);
        }
        inserted = world.getTotalWorldTime();
    }

    void tick(WorldServer world, EntityPlayerMP player) {
        long elapsed = world.getTotalWorldTime() - inserted;
        if (complete || elapsed < 40) return;
        ItemStack old = player.getHeldItemMainhand();
        GameType previous = player.interactionManager.getGameType();
        player.setGameType(GameType.SURVIVAL);
        try {
            ItemStack stored = new ItemStack(snapshot);
            player.setHeldItem(EnumHand.MAIN_HAND, stored);
            require(ItemBeeJar.isFilled(stored) && coal.equals(ItemBeeJar.species(stored)), "Stored jar changed type after NBT round-trip");
            require(release(world, player, base) == EnumActionResult.SUCCESS && stored.isEmpty(), "Stored jar would not release in survival");
            Entity e = world.getEntityFromUuid(coalId);
            require(e instanceof EntityBee && coal.equals(EntityList.getKey(e)), "Jar release lost the original UUID or species");
            EntityBee bee = (EntityBee) e;
            NBTTagCompound state = bee.writeToNBT(new NBTTagCompound());
            require(bee.getGrowingAge() == -2400 + (int) elapsed && bee.hasNectar() && bee.getHivePos() == null
                    && flower.equals(bee.getFlowerPos()) && state.getInteger("ResourcefulHiveCooldown") == 0
                    && state.getBoolean("PersistenceRequired"), "Jar failed to age, preserve nectar/flower or clear transient hive data");
            require(bee.getCustomNameTag().equals("Test occupant") && player.inventory.hasItemStack(new ItemStack(jar)),
                    "Custom name and reusable jar did not survive release");
            bee.setDead();
            player.setGameType(GameType.CREATIVE);
            EntityBee picked = spawn(world, vanilla, base.east(5));
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(jar));
            require(player.interactOn(picked, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS && picked.isDead
                    && vanilla.equals(ItemBeeJar.species(player.getHeldItemMainhand())), "Creative capture discarded the filled jar copy");
            ResourceLocation icy = PortContent.id("icy_bee");
            ItemStack display = jar.displayJar(icy, BeeContent.definition(icy).jarColor());
            player.setHeldItem(EnumHand.MAIN_HAND, display);
            require(release(world, player, base) == EnumActionResult.SUCCESS && ItemBeeJar.isFilled(display),
                    "Type-only jar should be usable without consumption in creative");
            List<EntityBee> spawned = world.getEntitiesWithinAABB(EntityBee.class, new AxisAlignedBB(base).grow(3),
                    candidate -> icy.equals(EntityList.getKey(candidate)));
            require(spawned.size() == 1, "Type-only jar did not create the displayed species");
            spawned.get(0).setDead();
        } finally {
            player.inventory.clearMatchingItems(jar, -1, -1, null);
            player.setHeldItem(EnumHand.MAIN_HAND, old);
            player.setGameType(previous);
        }
        complete = true;
        FMLLog.log.info("[coal smoke] Verified reusable bee jar recipe, multi-stack and FFD capture, NBT, elapsed age and type-only release");
    }

    boolean isComplete() { return complete; }

    private void checkNative(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        EntityBee bee = spawn(world, vanilla, pos);
        // A single jar is modified in place, whereas a stack must be split.
        ItemStack single = new ItemStack(jar);
        player.setHeldItem(EnumHand.MAIN_HAND, single);
        require(player.interactOn(bee, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS && single.getCount() == 1
                && ItemBeeJar.isFilled(single) && vanilla.equals(ItemBeeJar.species(single)) && ItemBeeJar.tint(single) == 15582019,
                "Single jar could not capture a native FFD bee");
    }

    private EnumActionResult release(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        return jar.onItemUse(player, world, pos, EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 1F, 0.5F);
    }

    private static ItemStack findJar(EntityPlayerMP player, ResourceLocation id) {
        for (ItemStack stack : player.inventory.mainInventory) {
            if (id.equals(ItemBeeJar.species(stack))) return stack;
        }
        return ItemStack.EMPTY;
    }

    private static EntityBee spawn(WorldServer world, ResourceLocation id, BlockPos pos) {
        Entity entity = EntityList.createEntityByIDFromName(id, world);
        require(entity instanceof EntityBee, "Missing loaded bee " + id);
        entity.setPosition(pos.getX() + 0.5D, pos.getY() + 0.3D, pos.getZ() + 0.5D);
        require(world.spawnEntity(entity), "Could not spawn jar fixture bee " + id);
        return (EntityBee) entity;
    }
}
