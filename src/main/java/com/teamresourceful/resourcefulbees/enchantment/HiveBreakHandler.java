package com.teamresourceful.resourcefulbees.enchantment;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.state.IBlockState;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class HiveBreakHandler {
    // A tool callback can harvest a neighbor before the outer harvest reaches its drop event.
    private static final Map<HarvestKey, PendingBreak> PENDING = new HashMap<>();

    private HiveBreakHandler() {}

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void captureTool(BlockEvent.BreakEvent event) {
        World world = event.getWorld();
        if (world.isRemote) return;
        EntityPlayer player = event.getPlayer();
        HarvestKey key = new HarvestKey(world, player, event.getPos());
        PENDING.remove(key);
        if (event.isCanceled() || player.isCreative() || player.isSpectator()) return;
        Enchantment enchantment = ForgeRegistries.ENCHANTMENTS.getValue(HiveBreakEnchantment.ID);
        if (!(enchantment instanceof HiveBreakEnchantment)) return;
        // Forge's drop event has the harvester but not the tool; by then the last use can have destroyed it.
        ItemStack tool = player.getHeldItemMainhand();
        int level = EnchantmentHelper.getEnchantmentLevel(enchantment, tool);
        IBlockState state = event.getState();
        if (level <= 0 || !HiveBreakConversions.hasRequiredHarvestTool(state, player, tool)) return;
        PENDING.put(key, new PendingBreak(state, level));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void replaceAfterHarvest(BlockEvent.HarvestDropsEvent event) {
        World world = event.getWorld();
        EntityPlayer player = event.getHarvester();
        if (world.isRemote || player == null) return;
        HarvestKey key = new HarvestKey(world, player, event.getPos());
        PendingBreak pending = PENDING.get(key);
        if (pending == null || !pending.state.equals(event.getState()) || !world.isAirBlock(key.pos)) return;
        PENDING.remove(key);
        if (world.rand.nextInt(100) >= pending.level) return;
        NestMaterial target = HiveBreakConversions.target(pending.state);
        if (target == null) return;
        IBlockState nest = PortContent.nest(target, HiveTier.ONE).getDefaultState();
        world.setBlockState(key.pos, nest.withProperty(BlockHorizontal.FACING, EnumFacing.Plane.HORIZONTAL.random(world.rand)), 3);
        // Do not alter the original loot list, chance, tool damage or XP.
    }

    @SubscribeEvent
    public static void endTick(TickEvent.WorldTickEvent event) {
        if (!event.world.isRemote && event.phase == TickEvent.Phase.END && !PENDING.isEmpty()) {
            PENDING.keySet().removeIf(key -> key.world == event.world);
        }
    }

    private static final class HarvestKey {
        final World world;
        final EntityPlayer player;
        final BlockPos pos;

        HarvestKey(World world, EntityPlayer player, BlockPos pos) {
            this.world = world;
            this.player = player;
            this.pos = pos.toImmutable();
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof HarvestKey)) return false;
            HarvestKey key = (HarvestKey) other;
            return world == key.world && player == key.player && pos.equals(key.pos);
        }

        @Override public int hashCode() {
            int hash = 31 * System.identityHashCode(world) + System.identityHashCode(player);
            return 31 * hash + pos.hashCode();
        }
    }

    private static final class PendingBreak {
        final IBlockState state;
        final int level;

        PendingBreak(IBlockState state, int level) {
            this.state = state;
            this.level = level;
        }
    }
}
