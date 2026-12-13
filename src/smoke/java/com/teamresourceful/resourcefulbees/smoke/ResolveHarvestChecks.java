package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import com.teamresourceful.resourcefulbees.registry.HiveTools;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.potion.PotionEffect;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.util.Comparator;
import java.util.List;
import java.util.Random;

/** The same real harvest checks run in coal smoke and the standalone SRG probe. */
final class ResolveHarvestChecks {
    private ResolveHarvestChecks() {}

    static void verify(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        long win = 6L, miss = 2L; // After three doubles: 0.11499..., 0.98587.... Both invert with Forge's three floats.
        PotionEffect previous = player.getActivePotionEffect(BeekeeperContent.RESOLVE);
        String tileDrops = world.getGameRules().getString("doTileDrops");
        ItemStack first = new ItemStack(PortContent.coalComb(), 3);
        first.setTagInfo("ResolveSmokeMarker", new NBTTagString("preserve this on the bonus"));
        ItemStack bonus = first.copy();
        bonus.setCount(1);
        ItemStack gold = new ItemStack(ForgeRegistries.ITEMS.getValue(PortContent.id("gold_honeycomb")));
        ItemStack coal = new ItemStack(PortContent.coalComb());
        ItemStack scraper = new ItemStack(HiveTools.scraper());
        boolean allowShears = PortConfig.allowShears;
        ItemStack previousTool = player.getHeldItemMainhand();
        try {
            PortConfig.allowShears = true;
            world.getGameRules().setOrCreateGameRule("doTileDrops", "true");
            player.removePotionEffect(BeekeeperContent.RESOLVE);
            player.addPotionEffect(new PotionEffect(BeekeeperContent.RESOLVE, 40));
            require(player.isPotionActive(BeekeeperContent.RESOLVE), "Smoke player did not receive the registered Resolve effect");

            TileResourcefulNest nest = fill(world, pos, first, gold, coal, gold);
            require(nest.honeyLevel() == 5, "Resolve fixture did not start full");
            world.rand.setSeed(win);
            require(use(world, player, pos, new ItemStack(Items.SHEARS)) && combs(nest) == 0 && nest.honeyLevel() == 0,
                    "Bulk Resolve harvest did not empty the four-entry hive");
            checkResolveDrops(world, pos, win, true, 5, first, bonus, gold, coal, gold);

            nest = fill(world, pos, first, gold, coal, gold);
            world.rand.setSeed(miss);
            require(use(world, player, pos, new ItemStack(Items.SHEARS)) && combs(nest) == 0,
                    "Bulk Resolve miss did not empty the hive");
            checkResolveDrops(world, pos, miss, true, 4, first, gold, coal, gold);

            nest = fill(world, pos, first, gold, coal, gold);
            world.rand.setSeed(win);
            require(!use(world, player, pos, scraper) && combs(nest) == 3 && nest.honeyLevel() == 5,
                    "Resolve scraper changed the number of stored base combs or cleared the latch");
            checkResolveDrops(world, pos, win, true, 2, first, bonus);
            nest = restore(world, pos, save(nest));
            IBlockState state = world.getBlockState(pos);
            require(combs(nest) == 3 && state.getComparatorInputOverride(world, pos) == 5,
                    "Resolve bonus altered the saved scrape latch or queue");

            world.rand.setSeed(win);
            require(((BlockResourcefulNest) state.getBlock()).dispenseHarvest(world, pos, state, true) && combs(nest) == 2,
                    "Null-player automation did not remove exactly one base comb");
            checkResolveDrops(world, pos, win, false, 1, gold);

            player.removePotionEffect(BeekeeperContent.RESOLVE);
            world.rand.setSeed(win);
            require(!use(world, player, pos, scraper) && combs(nest) == 1, "Unqualified scraper did not remove one base comb");
            checkResolveDrops(world, pos, win, false, 1, coal);

            player.addPotionEffect(new PotionEffect(BeekeeperContent.RESOLVE, 40));
            world.getGameRules().setOrCreateGameRule("doTileDrops", "false");
            world.rand.setSeed(win);
            require(use(world, player, pos, scraper) && combs(nest) == 0 && nest.honeyLevel() == 0,
                    "Suppressed drops prevented consumption of the final base comb");
            checkResolveDrops(world, pos, win, true, 2); // The donor still attempts the base and bonus drops.
        } finally {
            player.removePotionEffect(BeekeeperContent.RESOLVE);
            if (previous != null) player.addPotionEffect(previous);
            PortConfig.allowShears = allowShears;
            player.setHeldItem(EnumHand.MAIN_HAND, previousTool);
            world.getGameRules().setOrCreateGameRule("doTileDrops", tileDrops);
            world.setBlockToAir(pos);
        }
    }

    private static void checkResolveDrops(WorldServer world, BlockPos pos, long seed, boolean roll, int attempts, ItemStack... expected) {
        List<EntityItem> drops = world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(pos).grow(0.75D), e -> !e.isDead);
        drops.sort(Comparator.comparingInt(Entity::getEntityId));
        require(drops.size() == expected.length, "Wrong number of Resolve drop entities (seed " + seed + ")");
        Random donor = new Random(seed);
        for (int i = 0; i < attempts; i++) {
            double x = pos.getX() + 0.5D + (donor.nextDouble() * 0.5D - 0.25D);
            double y = pos.getY() + 0.5D + (donor.nextDouble() * 0.5D - 0.25D) - 0.125D;
            double z = pos.getZ() + 0.5D + (donor.nextDouble() * 0.5D - 0.25D);
            if (i < drops.size()) {
                EntityItem drop = drops.get(i);
                require(ItemStack.areItemStacksEqual(drop.getItem(), expected[i]), "Wrong ordered Resolve drop stack at index " + i);
                require(drop.posX == x && drop.posY == y && drop.posZ == z, "Resolve drop used the wrong RNG position at index " + i);
                drop.setDead();
            }
            if (i == 0 && roll) donor.nextDouble();
        }
        require(world.rand.nextLong() == donor.nextLong(), "Resolve harvest consumed the wrong world RNG draws (seed " + seed + ")");
    }

    static boolean use(WorldServer world, EntityPlayerMP player, BlockPos pos, ItemStack tool) {
        player.setHeldItem(EnumHand.MAIN_HAND, tool);
        IBlockState state = world.getBlockState(pos);
        return state.getBlock().onBlockActivated(world, pos, state, player, EnumHand.MAIN_HAND, EnumFacing.NORTH, 0.5F, 0.5F, 0.5F);
    }

    static TileResourcefulNest fill(WorldServer world, BlockPos pos, ItemStack... output) {
        BlockResourcefulNest block = PortContent.nest(NestMaterial.OAK, HiveTier.ONE);
        world.setBlockState(pos, block.getDefaultState());
        TileResourcefulNest nest = (TileResourcefulNest) world.getTileEntity(pos);
        NBTTagCompound data = save(nest);
        NBTTagList queue = new NBTTagList();
        for (ItemStack stack : output) queue.appendTag(stack.writeToNBT(new NBTTagCompound()));
        data.setTag("Honeycombs", queue);
        data.removeTag("ScrapeInProgress");
        nest.readFromNBT(data);
        return nest;
    }

    static TileResourcefulNest restore(WorldServer world, BlockPos pos, NBTTagCompound data) {
        TileEntity restored = TileEntity.create(world, data);
        require(restored instanceof TileResourcefulNest, "Could not reconstruct harvested nest");
        world.removeTileEntity(pos);
        world.setTileEntity(pos, restored);
        return (TileResourcefulNest) restored;
    }

    static NBTTagCompound save(TileResourcefulNest nest) { return nest.writeToNBT(new NBTTagCompound()); }
    static int combs(TileResourcefulNest nest) { return save(nest).getTagList("Honeycombs", Constants.NBT.TAG_COMPOUND).tagCount(); }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
