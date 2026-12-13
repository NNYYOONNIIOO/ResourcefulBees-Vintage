package com.teamresourceful.resourcefulbees.registry;

import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Multimap;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.ai.attributes.AttributeModifier;
import net.minecraft.init.Blocks;
import net.minecraft.init.SoundEvents;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.EnumAction;
import net.minecraft.item.Item;
import net.minecraft.item.ItemAxe;
import net.minecraft.item.ItemHoe;
import net.minecraft.item.ItemPickaxe;
import net.minecraft.item.ItemSpade;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.EnumHelper;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.entity.player.UseHoeEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.IForgeRegistry;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** The five registered 26.3 waxed implements and their shared anvil repair tag. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class WaxedToolContent {
    private static final ResourceLocation REPAIR = PortContent.id("waxed_tool_materials");
    private static final String FFD = "farmers_future_delight";
    private static final Item.ToolMaterial MATERIAL = EnumHelper.addToolMaterial("RESOURCEFULBEES_WAXED", 2, 128, 6F, 0F, 32);
    private static final String[] PATHS = {"waxed_pickaxe", "waxed_axe", "waxed_hoe", "waxed_shovel", "waxed_sword"};
    private static final Set<String> FFD_HOE = ImmutableSet.of("warped_wart_block", "dried_kelp_block", "target", "shroomlight",
            "sculk_sensor", "calibrated_sculk_sensor", "sculk", "sculk_catalyst", "sculk_vein", "sculk_shrieker",
            "moss_block", "moss_carpet", "pale_moss_block", "pale_moss_carpet", "straw_bed");
    private static final Set<String> FFD_SCULK_VEINS = ImmutableSet.of("sculk_vein", "sculk_vein_1", "sculk_vein_2", "sculk_vein_3");
    private static final Set<String> FFD_SWORD = ImmutableSet.of("glow_lichen", "big_dripleaf", "big_dripleaf_stem");

    private WaxedToolContent() {}

    public static boolean repairMaterial(ItemStack stack) { return RecipeItemTags.matchesActive(REPAIR, stack); }

    @SubscribeEvent public static void register(RegistryEvent.Register<Item> event) {
        Item[] items = {
                new ItemPickaxe(MATERIAL) {
                    @Override public String getUnlocalizedNameInefficiently(ItemStack stack) { return getUnlocalizedName(stack); }
                    @Override public boolean getIsRepairable(ItemStack tool, ItemStack material) { return repairMaterial(material); }
                },
                new ItemAxe(MATERIAL, 6F, -3.1F) {
                    @Override public String getUnlocalizedNameInefficiently(ItemStack stack) { return getUnlocalizedName(stack); }
                    @Override public boolean getIsRepairable(ItemStack tool, ItemStack material) { return repairMaterial(material); }
                    @Override public float getDestroySpeed(ItemStack stack, IBlockState state) {
                        Block block = state.getBlock();
                        ResourceLocation id = block.getRegistryName();
                        // 26.3 makes sculk vein hoe-effective; the legacy axe just sees FFD's VINE material.
                        if (isFfd(id) && FFD_SCULK_VEINS.contains(id.getResourcePath())
                                && getToolClasses(stack).stream().noneMatch(tool -> block.isToolEffective(tool, state))) {
                            return 1F;
                        }
                        return super.getDestroySpeed(stack, state);
                    }
                },
                new WaxedHoe(),
                new WaxedShovel(),
                new WaxedSword()
        };
        IForgeRegistry<Item> registry = event.getRegistry();
        for (int i = 0; i < items.length; i++) {
            ResourceLocation id = PortContent.id(PATHS[i]);
            registry.register(items[i].setRegistryName(id).setUnlocalizedName(PortContent.translationPath(id)));
        }
    }

    public static void forEachTool(Consumer<Item> consumer) {
        for (String path : PATHS) {
            ResourceLocation id = PortContent.id(path);
            Item item = ForgeRegistries.ITEMS.getValue(id);
            if (item != null && id.equals(item.getRegistryName())) consumer.accept(item);
        }
    }

    private static boolean isFfd(ResourceLocation name) { return name != null && FFD.equals(name.getResourceDomain()); }

    private static final class WaxedShovel extends ItemSpade {
        private static final ResourceLocation ROOTED_DIRT = new ResourceLocation(FFD, "rooted_dirt");

        WaxedShovel() { super(MATERIAL); }
        @Override public String getUnlocalizedNameInefficiently(ItemStack stack) { return getUnlocalizedName(stack); }
        @Override public boolean getIsRepairable(ItemStack tool, ItemStack material) { return repairMaterial(material); }

        @Override public EnumActionResult onItemUse(EntityPlayer player, World world, BlockPos pos, EnumHand hand,
                                                    EnumFacing face, float hitX, float hitY, float hitZ) {
            if (!ROOTED_DIRT.equals(world.getBlockState(pos).getBlock().getRegistryName())) {
                return super.onItemUse(player, world, pos, hand, face, hitX, hitY, hitZ);
            }
            // Modern shovels include rooted dirt in #turns_into_dirt_path, unlike FFD's earlier shovel event.
            if (face == EnumFacing.DOWN || world.getBlockState(pos.up()).getMaterial() != Material.AIR) return EnumActionResult.PASS;
            if (hand == EnumHand.MAIN_HAND && !player.isSneaking()
                    && player.getHeldItemOffhand().getItemUseAction() == EnumAction.BLOCK) return EnumActionResult.PASS;
            ItemStack stack = player.getHeldItem(hand);
            if (!player.canPlayerEdit(pos.offset(face), face, stack)) return EnumActionResult.FAIL;
            // On the server ItemStack.onItemUse owns the Forge snapshots and placement veto.
            if (!world.isRemote) {
                if (!world.setBlockState(pos, Blocks.GRASS_PATH.getDefaultState(), 11)) return EnumActionResult.PASS;
                stack.damageItem(1, player);
            }
            world.playSound(player, pos, SoundEvents.ITEM_SHOVEL_FLATTEN, SoundCategory.BLOCKS, 1F, 1F);
            return EnumActionResult.SUCCESS;
        }
    }

    private static final class WaxedHoe extends ItemHoe {
        WaxedHoe() { super(MATERIAL); setHarvestLevel("hoe", MATERIAL.getHarvestLevel()); }
        @Override public String getUnlocalizedNameInefficiently(ItemStack stack) { return getUnlocalizedName(stack); }
        @Override public boolean getIsRepairable(ItemStack tool, ItemStack material) { return repairMaterial(material); }
        @Override public int getItemEnchantability() { return MATERIAL.getEnchantability(); }

        // FFD's RightClickBlock already owns uncovered, non-bottom clicks with every hoe.
        private static boolean missingRootedTill(World world, BlockPos pos, EnumFacing face) {
            return face != null && world.getBlockState(pos).getBlock() == FFDBlocks.ROOTED_DIRT
                    && (face == EnumFacing.DOWN || !world.isAirBlock(pos.up()));
        }

        private static boolean yieldsToShield(EntityPlayer player, EnumHand hand) {
            return hand == EnumHand.MAIN_HAND && !player.isSneaking()
                    && player.getHeldItemOffhand().getItemUseAction() == EnumAction.BLOCK;
        }

        @Override public EnumActionResult onItemUseFirst(EntityPlayer player, World world, BlockPos pos, EnumFacing face,
                                                         float hitX, float hitY, float hitZ, EnumHand hand) {
            if (world.isRemote || !missingRootedTill(world, pos, face) || yieldsToShield(player, hand)
                    || world.captureBlockSnapshots || world.restoringBlockSnapshots
                    || player.isSpectator() || player.getCooldownTracker().hasCooldown(this)) return EnumActionResult.PASS;
            ItemStack stack = player.getHeldItem(hand);
            if (stack.isEmpty() || stack.getItem() != this) return EnumActionResult.PASS;
            if (!world.isBlockModifiable(player, pos) || !player.canPlayerEdit(pos.offset(face), face, stack)) {
                return EnumActionResult.FAIL;
            }

            // The dispatcher has already respected RightClickBlock. Own this one extra till transaction
            // here so its drops cannot escape a PlaceEvent rollback, and let ItemStack award the use stat.
            UseHoeEvent hoe = new UseHoeEvent(player, stack, world, pos);
            int start = world.capturedBlockSnapshots.size();
            boolean handled = false, tilled = false;
            List<BlockSnapshot> changes;
            world.captureBlockSnapshots = true;
            try {
                MinecraftForge.EVENT_BUS.post(hoe);
                if (!hoe.isCanceled()) {
                    handled = hoe.getResult() == Event.Result.ALLOW;
                    // Match Forge's hoe hook: ALLOW owns the action; a cancel denies it.
                    if (!handled && player.getHeldItem(hand) == stack && !stack.isEmpty()
                            && missingRootedTill(world, pos, face)) {
                        tilled = world.setBlockState(pos, Blocks.DIRT.getDefaultState(), 11);
                    }
                }
            } finally {
                world.captureBlockSnapshots = false;
                List<BlockSnapshot> tail = world.capturedBlockSnapshots.subList(start, world.capturedBlockSnapshots.size());
                changes = new ArrayList<>(tail);
                tail.clear();
            }
            boolean denied = !handled && !tilled;
            if (!denied && !changes.isEmpty()) {
                BlockEvent.PlaceEvent place = changes.size() == 1
                        ? ForgeEventFactory.onPlayerBlockPlace(player, changes.get(0), face, hand)
                        : ForgeEventFactory.onPlayerMultiBlockPlace(player, changes, face, hand);
                denied = place.isCanceled();
            }
            if (denied) {
                world.restoringBlockSnapshots = true;
                try {
                    for (int i = changes.size() - 1; i >= 0; i--) changes.get(i).restore(true, false);
                } finally {
                    world.restoringBlockSnapshots = false;
                }
                return EnumActionResult.FAIL;
            }
            for (BlockSnapshot change : changes) {
                BlockPos changedPos = change.getPos();
                IBlockState newState = world.getBlockState(changedPos);
                if (!newState.getBlock().hasTileEntity(newState)) {
                    newState.getBlock().onBlockAdded(world, changedPos, newState);
                }
                world.markAndNotifyBlock(changedPos, null, change.getReplacedBlock(), newState, change.getFlag());
            }
            ItemStack before = stack.copy();
            stack.damageItem(1, player);
            if (stack.isEmpty()) ForgeEventFactory.onPlayerDestroyItem(player, before, hand);
            if (tilled) {
                Block.spawnAsEntity(world, pos.offset(face), FFDItems.effectiveStack(FFDItems.HANGING_ROOTS));
                world.playSound(null, pos, SoundEvents.ITEM_HOE_TILL, SoundCategory.BLOCKS, 1F, 1F);
            }
            return EnumActionResult.SUCCESS;
        }

        @Override public EnumActionResult onItemUse(EntityPlayer player, World world, BlockPos pos, EnumHand hand,
                                                    EnumFacing face, float hitX, float hitY, float hitZ) {
            EnumActionResult result = super.onItemUse(player, world, pos, hand, face, hitX, hitY, hitZ);
            return result == EnumActionResult.PASS && world.isRemote && missingRootedTill(world, pos, face)
                    && !yieldsToShield(player, hand) ? EnumActionResult.SUCCESS : result;
        }

        @Override public Multimap<String, AttributeModifier> getItemAttributeModifiers(EntityEquipmentSlot slot) {
            Multimap<String, AttributeModifier> modifiers = super.getItemAttributeModifiers(slot);
            if (slot == EntityEquipmentSlot.MAINHAND) {
                String damage = SharedMonsterAttributes.ATTACK_DAMAGE.getName(), speed = SharedMonsterAttributes.ATTACK_SPEED.getName();
                modifiers.put(damage, new AttributeModifier(ATTACK_DAMAGE_MODIFIER, "Tool modifier", 0, 0));
                modifiers.replaceValues(speed, Collections.singleton(new AttributeModifier(ATTACK_SPEED_MODIFIER, "Tool modifier", -1.0, 0)));
            }
            return modifiers;
        }

        @Override public float getDestroySpeed(ItemStack stack, IBlockState state) {
            Block block = state.getBlock();
            ResourceLocation id = block.getRegistryName();
            if (state.getMaterial() == Material.LEAVES || block == Blocks.NETHER_WART_BLOCK || block == Blocks.HAY_BLOCK || block == Blocks.SPONGE
                    || isFfd(id) && (FFD_HOE.contains(id.getResourcePath()) || id.getResourcePath().startsWith("sculk_vein_"))) {
                return MATERIAL.getEfficiency();
            }
            return 1F;
        }

        @Override public boolean hitEntity(ItemStack stack, EntityLivingBase target, EntityLivingBase attacker) {
            stack.damageItem(2, attacker);
            return true;
        }

        @Override public boolean onBlockDestroyed(ItemStack stack, World world, IBlockState state, BlockPos pos, EntityLivingBase actor) {
            if (!world.isRemote && state.getBlockHardness(world, pos) != 0F) stack.damageItem(1, actor);
            return true;
        }
    }

    private static final class WaxedSword extends ItemSword {
        WaxedSword() { super(MATERIAL); }
        @Override public String getUnlocalizedNameInefficiently(ItemStack stack) { return getUnlocalizedName(stack); }
        @Override public boolean getIsRepairable(ItemStack tool, ItemStack material) { return repairMaterial(material); }
        @Override public boolean onBlockDestroyed(ItemStack stack, World world, IBlockState state, BlockPos pos, EntityLivingBase actor) {
            // Like 26.3, spend mining durability only after the server accepts the break.
            // The client predicts block removal before Forge can veto it on the server.
            return world.isRemote || super.onBlockDestroyed(stack, world, state, pos, actor);
        }
        @Override public float getDestroySpeed(ItemStack stack, IBlockState state) {
            Block block = state.getBlock();
            ResourceLocation id = block.getRegistryName();
            if (block == Blocks.WEB) return 15F;
            if (isFfd(id) && ("bamboo".equals(id.getResourcePath()) || "bamboo_sapling".equals(id.getResourcePath()))) return Float.MAX_VALUE;
            if (state.getMaterial() == Material.LEAVES || block == Blocks.VINE || block == Blocks.PUMPKIN || block == Blocks.LIT_PUMPKIN
                    || block == Blocks.MELON_BLOCK || block == Blocks.COCOA || block == Blocks.CHORUS_PLANT || block == Blocks.CHORUS_FLOWER
                    || isFfd(id) && FFD_SWORD.contains(id.getResourcePath())) return 1.5F;
            return 1F;
        }
    }
}
