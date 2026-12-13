package com.teamresourceful.resourcefulbees.smoke.hivebreak;

import java.util.List;
import java.util.function.Consumer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.ICommand;
import net.minecraft.command.ICommandManager;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.init.Blocks;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/** Run the shipped commands, not manually constructed harvest events. */
public final class HiveBreakNonPlayerChecks {
    private final WorldServer world;
    private final BlockPos pos;
    private final AxisAlignedBB box;
    private final Consumer<String> record;
    private int breaks;
    private int drops;
    private IBlockState stateAtDrops;
    private BlockEvent.HarvestDropsEvent dropEvent;

    HiveBreakNonPlayerChecks(WorldServer world, BlockPos pos, Consumer<String> record) {
        this.world = world;
        this.pos = pos;
        this.box = new AxisAlignedBB(pos).grow(2);
        this.record = record;
    }

    void run(ItemStack hiveBreakPick) {
        MinecraftServer server = world.getMinecraftServer();
        ICommandManager commands = server.getCommandManager();
        ICommand loot = commands.getCommands().get("loot");
        require(server.getCommandSenderEntity() == null && loot != null
                        && loot.getClass().getName().equals("xy177.farmersfuturedelight.common.command.CommandLoot"),
                "expected entityless server source and registered official FFD /loot");
        EntityZombie mob = new EntityZombie(world);
        mob.setPosition(pos.getX() + 0.5, pos.getY() + 3, pos.getZ() + 0.5);
        require(world.spawnEntity(mob), "could not spawn /execute source");
        String asMob = "execute " + mob.getUniqueID() + " ~ ~ ~ ";
        String mine = asMob + "loot spawn " + coordinates(pos.up()) + " mine " + coordinates(pos) + " mainhand";
        IBlockState netherrack = Blocks.NETHERRACK.getDefaultState();
        Item netherrackItem = Item.getItemFromBlock(Blocks.NETHERRACK);
        MinecraftForge.EVENT_BUS.register(this);
        try {
            mob.setHeldItem(EnumHand.MAIN_HAND, hiveBreakPick.copy());
            query(server, commands, mine, netherrack, netherrackItem, 1);
            record.accept("FFD /execute <zombie> ... loot spawn ... mine ... mainhand (Hive Break X): netherrack x1, source intact, 0 BreakEvents/HarvestDropsEvents");

            IBlockState ore = Blocks.DIAMOND_ORE.getDefaultState();
            ItemStack pick = new ItemStack(Items.DIAMOND_PICKAXE);
            mob.setHeldItem(EnumHand.MAIN_HAND, pick.copy());
            query(server, commands, mine, ore, Items.DIAMOND, 1);
            pick.addEnchantment(Enchantments.FORTUNE, 3);
            mob.setHeldItem(EnumHand.MAIN_HAND, pick);
            query(server, commands, mine, ore, Items.DIAMOND, 4);
            record.accept("FFD /loot mainhand tool control: same zombie and seed, plain pick yields 1 diamond, Fortune III yields 4");

            reset(netherrack);
            mob.setHeldItem(EnumHand.MAIN_HAND, hiveBreakPick.copy());
            require(commands.executeCommand(server, asMob + "setblock " + coordinates(pos) + " minecraft:air 0 destroy") == 1,
                    "vanilla /setblock destroy failed");
            require(breaks == 0 && drops == 1 && stateAtDrops == netherrack && dropEvent.getState() == netherrack
                            && dropEvent.getHarvester() == null && dropEvent.getFortuneLevel() == 0 && !dropEvent.isSilkTouching()
                            && world.isAirBlock(pos) && spawned(netherrackItem) == 1,
                    "playerless /setblock should dispatch one null-harvester drop before removal");
            record.accept("/execute <zombie with Hive Break X> ... setblock ... air destroy: netherrack x1, air, 0 BreakEvents, 1 HarvestDropsEvent before removal, harvester=null fortune=0 silk=false");
            record.accept("PASS RB112 HIVE BREAK NON-PLAYER BOUNDARY");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(this);
            mob.setDead();
        }
    }

    private void query(MinecraftServer server, ICommandManager commands, String command, IBlockState state, Item item, int count) {
        reset(state);
        // Seed 3 starts with nextInt(5) == 4, the vanilla Fortune III ore draw.
        world.rand.setSeed(3);
        require(commands.executeCommand(server, command) == 1 && world.getBlockState(pos) == state
                        && breaks == 0 && drops == 0 && spawned(item) == count, "unexpected FFD /loot result: " + state + " count=" + count);
    }

    private void reset(IBlockState state) {
        liveDrops().forEach(EntityItem::setDead);
        world.setBlockState(pos, state, 3);
        require(world.getBlockState(pos) == state, "could not prepare fixture block");
        breaks = drops = 0;
        stateAtDrops = null;
        dropEvent = null;
    }

    private List<EntityItem> liveDrops() {
        return world.getEntitiesWithinAABB(EntityItem.class, box, entity -> !entity.isDead);
    }

    private int spawned(Item item) {
        int count = 0;
        for (EntityItem entity : liveDrops()) {
            ItemStack stack = entity.getItem();
            require(stack.getItem() == item, "unexpected item: " + stack);
            count += stack.getCount();
        }
        return count;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public void atBreak(BlockEvent.BreakEvent event) {
        if (event.getWorld() == world && event.getPos().equals(pos)) breaks++;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void atDrops(BlockEvent.HarvestDropsEvent event) {
        if (event.getWorld() != world || !event.getPos().equals(pos)) return;
        drops++;
        stateAtDrops = world.getBlockState(pos);
        dropEvent = event;
    }

    private static String coordinates(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
