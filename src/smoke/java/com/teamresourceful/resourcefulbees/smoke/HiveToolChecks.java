package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.HiveTools;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.BlockDispenser;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntityDispenser;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDItems;
import xy177.farmersfuturedelight.common.tile.TileEntityBeehive;

import java.util.List;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;
import static com.teamresourceful.resourcefulbees.smoke.NestProgressionChecks.craft;
import static com.teamresourceful.resourcefulbees.smoke.ResolveHarvestChecks.combs;
import static com.teamresourceful.resourcefulbees.smoke.ResolveHarvestChecks.restore;
import static com.teamresourceful.resourcefulbees.smoke.ResolveHarvestChecks.save;
import static com.teamresourceful.resourcefulbees.smoke.ResolveHarvestChecks.use;

final class HiveToolChecks {
    private HiveToolChecks() {}

    static void verify(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        GameType previous = player.interactionManager.getGameType();
        ItemStack old = player.getHeldItemMainhand();
        boolean allow = PortConfig.allowShears;
        player.setGameType(GameType.SURVIVAL);
        try {
            ItemStack iron = new ItemStack(Items.IRON_INGOT), stick = new ItemStack(Items.STICK), empty = ItemStack.EMPTY;
            craft(world, "scraper", new ItemStack(HiveTools.scraper()), empty, iron, iron, empty, stick, iron, stick, empty, empty);
            craft(world, "smoker", new ItemStack(HiveTools.smoker()), iron, iron, empty, iron, iron, new ItemStack(Items.LEATHER),
                    iron, FFDItems.effectiveStack(FFDItems.CAMPFIRE), iron);
            checkScraper(world, player, pos);
            checkDispensers(world, pos.add(4, 0, 0));
            checkSmoker(world, player, pos.add(8, 0, 0));
            ResolveHarvestChecks.verify(world, player, pos.add(12, 0, 0));
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, old);
            player.setGameType(previous);
            PortConfig.allowShears = allow;
        }
        FMLLog.log.info("[coal smoke] Verified hive tools, Resolve harvest/RNG, scrape latch/NBT, smoke and both resource/FFD dispensers");
    }

    private static void checkScraper(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        TileResourcefulNest nest = fill(world, pos);
        Item coal = PortContent.coalComb();
        Item gold = ForgeRegistries.ITEMS.getValue(PortContent.id("gold_honeycomb"));
        ItemStack scraper = new ItemStack(HiveTools.scraper());
        boolean allow = PortConfig.allowShears;
        PortConfig.allowShears = false;
        try {
            require(!use(world, player, pos, new ItemStack(Items.SHEARS)) && combs(nest) == 4, "Disabled shears harvested a resource nest");
            require(!use(world, player, pos, scraper) && combs(nest) == 3 && nest.honeyLevel() == 5,
                    "First scrape did not leave the nest full with three combs");
        } finally { PortConfig.allowShears = allow; }
        checkDrops(world, pos, coal, 1);
        nest = restore(world, pos, save(nest));
        IBlockState state = world.getBlockState(pos);
        require(state.getComparatorInputOverride(world, pos) == 5 && combs(nest) == 3, "Scraped nest lost its full state during NBT restore");

        EntityBee delivery = create(world, PortContent.id("gold_bee").toString());
        delivery.setHasNectar(true);
        require(nest.tryEnter(delivery), "Delivery fixture did not enter the nest");
        NBTTagCompound ready = save(nest);
        NBTTagCompound occupant = ready.getTagList("Bees", Constants.NBT.TAG_COMPOUND).getCompoundTagAt(0);
        occupant.setInteger("TicksInHive", occupant.getInteger("MinOccupationTicks") + 1);
        nest.readFromNBT(ready);
        nest.update();
        Entity gone = world.getEntityFromUuid(delivery.getUniqueID());
        require(gone != null && combs(nest) == 3, "Delivery while a scraper is in progress replenished the full hive");
        gone.setDead();
        require(!use(world, player, pos, scraper) && combs(nest) == 2, "Second scrape failed");
        checkDrops(world, pos, gold, 1);
        require(!use(world, player, pos, scraper) && combs(nest) == 1, "Third scrape failed");
        checkDrops(world, pos, coal, 1);
        require(use(world, player, pos, scraper) && nest.honeyLevel() == 0 && combs(nest) == 0 && !scraper.isItemStackDamageable(),
                "Last scrape did not reset honey, or scraper was damaged");
        checkDrops(world, pos, gold, 1);
    }

    private static void checkDispensers(WorldServer world, BlockPos pos) {
        TileResourcefulNest nest = fill(world, pos);
        EntityBee stored = create(world, PortContent.id("coal_bee").toString());
        require(nest.tryEnter(stored), "Could not set up dispenser occupant");
        BlockPos dispenser = pos.south();
        world.setBlockState(dispenser, Blocks.DISPENSER.getDefaultState());
        // Dispenser placement flips a direction facing a solid neighbor. Set the authored facing after onBlockAdded.
        world.setBlockState(dispenser, world.getBlockState(dispenser).withProperty(BlockDispenser.FACING, EnumFacing.NORTH));
        ItemStack scraper = new ItemStack(HiveTools.scraper());
        require(dispense(world, dispenser, scraper).getItem() == scraper.getItem() && combs(nest) == 3 && nest.honeyLevel() == 5,
                "Scraper dispenser failed to extract one comb and keep the tool");
        checkDrops(world, pos, PortContent.coalComb(), 1);
        ItemStack shears = dispense(world, dispenser, new ItemStack(Items.SHEARS));
        require(shears.getItemDamage() == 1 && nest.honeyLevel() == 0 && combs(nest) == 0 && bees(nest) == 1,
                "Shears dispenser failed to harvest or disturbed the occupant");
        checkDrops(world, pos, null, 3);

        world.setBlockState(pos, FFDItems.effectiveBlock(FFDBlocks.BEEHIVE).getDefaultState());
        TileEntityBeehive ffd = (TileEntityBeehive) world.getTileEntity(pos);
        ffd.setHoneyLevel(5);
        ItemStack ffdShears = dispense(world, dispenser, new ItemStack(Items.SHEARS));
        require(ffd.getHoneyLevel() == 0 && ffdShears.getItemDamage() == 1, "Dispenser wrapper replaced rather than delegated to FFD");
        checkDrops(world, pos, FFDItems.effectiveStack(FFDItems.HONEYCOMB).getItem(), 3);
    }

    private static void checkSmoker(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        TileResourcefulNest nest = fill(world, pos);
        ItemStack smoker = new ItemStack(HiveTools.smoker());
        require(smoker.getMaxDamage() == PortConfig.smokerDurability && !nest.isSedated(), "Wrong smoker durability or smoke fixture");
        smokeBlock(world, player, pos, smoker);
        require(nest.isSedated() && smoker.getItemDamage() == 0, "Block smoker use should sedate without consuming a separate use");
        for (int i = 0; i < 300; i++) nest.update();
        smokeBlock(world, player, pos, smoker);
        for (int i = 0; i < 301; i++) nest.update();
        require(nest.isSedated(), "Smoke expired before the inclusive upstream threshold");
        nest.update();
        require(!nest.isSedated(), "Resmoking extended the timer, or smoke was not ticked in an empty nest");
        smokeBlock(world, player, pos, smoker);
        EntityBee resident = create(world, PortContent.id("coal_bee").toString());
        require(nest.tryEnter(resident), "Could not set up smoked nest occupant");
        require(use(world, player, pos, new ItemStack(Items.SHEARS)) && bees(nest) == 1,
                "Smoking did not prevent emergency release during player harvest");
        checkDrops(world, pos, null, 4);
        nest = restore(world, pos, save(nest));
        require(nest.isSedated(), "Saved smoke flag was not loaded");
        nest.update();
        require(!nest.isSedated(), "The transient smoke timer should expire on the first tick after reload");

        Vec3d center = player.getPositionVector().add(player.getLookVec());
        EntityBee resource = angry(world, player, center, PortContent.id("gold_bee").toString());
        EntityBee nativeBee = angry(world, player, center.addVector(0.5D, 0, 0), "farmers_future_delight:bee");
        EntityBee distant = angry(world, player, center.addVector(5.0D, 0, 0), "farmers_future_delight:bee");
        player.setHeldItem(EnumHand.MAIN_HAND, smoker);
        smoker.getItem().onItemRightClick(world, player, EnumHand.MAIN_HAND);
        require(smoker.getItemDamage() == 1 && resource.getAnger() == 0 && nativeBee.getAngerTarget() == null
                && nativeBee.getAttackTarget() == null && nativeBee.getAnger() == 0 && distant.getAnger() > 0,
                "Smoker did not calm only the nearby Resourceful/FFD bees and consume one use");
        resource.setDead();
        nativeBee.setDead();
        distant.setDead();
    }

    private static void smokeBlock(WorldServer world, EntityPlayerMP player, BlockPos pos, ItemStack smoker) {
        player.setHeldItem(EnumHand.MAIN_HAND, smoker);
        require(smoker.getItem().onItemUse(player, world, pos, EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 1F, 0.5F) == EnumActionResult.PASS,
                "Smoker use on hive should pass to the normal in-air use");
    }

    private static ItemStack dispense(WorldServer world, BlockPos pos, ItemStack tool) {
        TileEntityDispenser dispenser = (TileEntityDispenser) world.getTileEntity(pos);
        dispenser.setInventorySlotContents(0, tool);
        Blocks.DISPENSER.updateTick(world, pos, world.getBlockState(pos), world.rand);
        return dispenser.getStackInSlot(0);
    }

    private static TileResourcefulNest fill(WorldServer world, BlockPos pos) {
        ItemStack coal = new ItemStack(PortContent.coalComb());
        ItemStack gold = new ItemStack(ForgeRegistries.ITEMS.getValue(PortContent.id("gold_honeycomb")));
        return ResolveHarvestChecks.fill(world, pos, coal, gold, coal, gold);
    }

    private static void checkDrops(WorldServer world, BlockPos pos, Item item, int count) {
        List<EntityItem> drops = world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(pos).grow(0.75D), e -> !e.isDead);
        require(drops.stream().mapToInt(drop -> drop.getItem().getCount()).sum() == count
                && (item == null || drops.stream().allMatch(drop -> drop.getItem().getItem() == item)), "Wrong hive tool drops at " + pos);
        drops.forEach(Entity::setDead);
    }

    private static EntityBee angry(WorldServer world, EntityPlayerMP player, Vec3d pos, String id) {
        EntityBee bee = create(world, id);
        bee.setPosition(pos.x, pos.y, pos.z);
        require(world.spawnEntity(bee) && bee.setBeeAttacker(player, 200), "Could not spawn an angry bee for smoker test");
        return bee;
    }

    private static EntityBee create(WorldServer world, String id) {
        Entity result = EntityList.createEntityByIDFromName(new net.minecraft.util.ResourceLocation(id), world);
        require(result instanceof EntityBee, "Missing bee fixture type " + id);
        return (EntityBee) result;
    }

    private static int bees(TileResourcefulNest nest) { return save(nest).getTagList("Bees", Constants.NBT.TAG_COMPOUND).tagCount(); }
}
