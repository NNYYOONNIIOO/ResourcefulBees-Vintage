package com.teamresourceful.resourcefulbees.mutation;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.entity.BeeInContainer;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionType;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionView;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityMooshroom;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityLockableLoot;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.entity.FFDMooshroomData;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;

/** Binds the supported subset of 26.3 mutation actions without broadening predicates. */
final class MutationAction {
    final double chance;
    final double weight;
    private final ActionType type;
    private final ResourceLocation id;
    @Nullable private final IBlockState state;
    @Nullable private final ContainerLoot loot;
    @Nullable private final Item item;
    @Nullable private final NBTTagCompound entityData;
    private final boolean brownMooshroom;
    private final boolean exactState;
    private final int itemPredicateCount;

    private MutationAction(ActionType type, ResourceLocation id, double chance, double weight, @Nullable IBlockState state, boolean exactState,
                           @Nullable ContainerLoot loot, @Nullable Item item, int itemPredicateCount,
                           @Nullable NBTTagCompound entityData, boolean brownMooshroom) {
        this.type = type; this.id = id; this.chance = chance; this.weight = weight; this.state = state;
        this.exactState = exactState; this.loot = loot; this.item = item; this.itemPredicateCount = itemPredicateCount;
        this.entityData = entityData; this.brownMooshroom = brownMooshroom;
    }

    ActionView view() {
        return new ActionView(type, id, chance, weight, state, exactState, loot == null ? null : loot.table,
                item, itemPredicateCount, entityData, brownMooshroom);
    }

    static MutationAction read(JsonObject json) {
        String kind = json.get("type").getAsString();
        double chance = json.has("chance") ? json.get("chance").getAsDouble() : 1D;
        double weight = json.has("weight") ? json.get("weight").getAsDouble() : 10D;
        if (!(chance >= 0D && chance <= 1D && weight >= 0D && Double.isFinite(weight))) throw new IllegalArgumentException("Invalid mutation chance/weight");
        JsonObject data = kind.equals("fluid") ? null : json.getAsJsonObject(kind);
        ResourceLocation id = new ResourceLocation(kind.equals("fluid") ? json.get("fluid").getAsString()
                : data.get(kind.equals("entity") ? "type" : "id").getAsString());
        switch (kind) {
            case "block":
                fields(data, "id", "components");
                Block block = block(id);
                if (block == null || block == Blocks.AIR) throw new MissingContent(id);
                ContainerLoot loot = null;
                if (data.has("components")) {
                    JsonObject components = data.getAsJsonObject("components");
                    fields(components, "minecraft:container_loot");
                    JsonObject container = components.getAsJsonObject("minecraft:container_loot");
                    fields(container, "loot_table", "seed");
                    loot = new ContainerLoot(new ResourceLocation(container.get("loot_table").getAsString()),
                            container.has("seed") ? container.get("seed").getAsLong() : 0L);
                }
                return new MutationAction(ActionType.BLOCK, id, chance, weight, block.getDefaultState(), block == Blocks.STONE, loot, null, -1, null, false);
            case "fluid":
                Block liquid = "minecraft:water".equals(id.toString()) ? Blocks.WATER : "minecraft:lava".equals(id.toString()) ? Blocks.LAVA : null;
                IBlockState fluidState;
                if (liquid != null) {
                    fluidState = liquid.getDefaultState();
                } else {
                    Fluid honey = HoneyContent.fromUpstream(id);
                    if (honey == null || !(honey.getBlock() instanceof BlockHoneyLiquid)) throw new MissingContent(id);
                    // 26.3 registers source and flowing separately. Forge shares the placed block,
                    // with 0 for a source and 1 for the donor's default flowing amount (7 of 8).
                    fluidState = honey.getBlock().getDefaultState().withProperty(BlockFluidBase.LEVEL,
                            id.getResourcePath().endsWith("_fluid_flowing") ? 1 : 0);
                }
                return new MutationAction(ActionType.FLUID, id, chance, weight, fluidState, false, null, null, -1, null, false);
            case "entity":
                fields(data, "type", "nbt");
                ResourceLocation mapped = entity(id);
                if (mapped == null) throw new MissingContent(id);
                NBTTagCompound tag = new NBTTagCompound();
                boolean brown = false;
                if (data.has("nbt")) {
                    JsonObject nbt = data.getAsJsonObject("nbt");
                    for (Map.Entry<String, JsonElement> property : nbt.entrySet()) {
                        String key = property.getKey();
                        JsonElement value = property.getValue();
                        if ("Type".equals(key) && "minecraft:mooshroom".equals(id.toString()) && "brown".equals(value.getAsString())) brown = true;
                        else if ("IsImmuneToZombification".equals(key) && "minecraft:hoglin".equals(id.toString())) tag.setBoolean(key, value.getAsBoolean());
                        else throw new IllegalArgumentException("Unsupported entity tag " + key + " for " + id);
                    }
                }
                return new MutationAction(ActionType.ENTITY, mapped, chance, weight, null, false, null, null, -1, tag, brown);
            case "item":
                fields(data, "id", "count");
                Item item = ForgeRegistries.ITEMS.getValue(id);
                if (item == null || item == Items.AIR) throw new MissingContent(id);
                return new MutationAction(ActionType.ITEM, id, chance, weight, null, false, null,
                        item, data.has("count") ? data.get("count").getAsInt() : -1, null, false);
            default: throw new IllegalArgumentException("Unsupported mutation action " + kind);
        }
    }

    @Nullable BlockPos consume(WorldServer world, BlockPos origin) {
        if (type == ActionType.BLOCK || type == ActionType.FLUID) {
            for (int y = 1; y <= 2; y++) {
                BlockPos pos = origin.down(y);
                if (!world.isBlockLoaded(pos)) continue;
                IBlockState candidate = world.getBlockState(pos);
                if (type == ActionType.BLOCK ? blockMatches(world, pos, candidate) : fluidMatches(world, pos, candidate)) {
                    world.setBlockToAir(pos);
                    return pos;
                }
            }
            return null;
        }
        // 26.3 can match a zero-health mob until it is removed. In 1.12, skip entries
        // marked for removal even if they are still in the chunk awaiting cleanup.
        List<Entity> candidates = world.getEntitiesWithinAABB(Entity.class, new AxisAlignedBB(origin).expand(0D, -2D, 0D),
                candidate -> type == ActionType.ENTITY ? !candidate.isDead && entityMatches(candidate)
                        : candidate.isEntityAlive() && candidate instanceof EntityItem && itemMatches(((EntityItem) candidate).getItem()));
        if (candidates.isEmpty()) return null;
        Entity candidate = candidates.get(0);
        BlockPos pos = candidate.getPosition();
        candidate.setDead();
        return pos;
    }

    boolean activate(WorldServer world, BlockPos pos) {
        switch (type) {
            case FLUID:
                if (!world.getBlockState(pos).getBlock().isReplaceable(world, pos)) return false;
                boolean changed = world.setBlockState(pos, state, 3);
                // Donor FluidMutation reports success for a replaceable target even if no block write was needed.
                return changed || state.getBlock() instanceof BlockHoneyLiquid;
            case BLOCK:
                if (!world.getBlockState(pos).getBlock().isReplaceable(world, pos) || !world.setBlockState(pos, state, 3)) return false;
                if (loot != null) {
                    TileEntity tile = world.getTileEntity(pos);
                    if (tile instanceof TileEntityLockableLoot) ((TileEntityLockableLoot) tile).setLootTable(loot.table, loot.seed);
                }
                return true;
            case ENTITY:
                NBTTagCompound tag = entityData.copy();
                tag.setString("id", id.toString());
                Entity entity = EntityList.createEntityFromNBT(tag, world);
                if (entity != null) {
                    if (brownMooshroom && entity instanceof EntityMooshroom) FFDMooshroomData.setBrown((EntityMooshroom) entity, true);
                    BeeInContainer.position(entity, pos, EnumFacing.NORTH);
                    world.spawnEntity(entity);
                    world.playEvent(2005, pos.down(), 0);
                }
                return true;
            case ITEM:
                // In the source codec count is an input predicate; activation always makes one item.
                world.spawnEntity(new EntityItem(world, pos.getX(), pos.getY(), pos.getZ(), new ItemStack(item)));
                return true;
            default: return false;
        }
    }

    private boolean blockMatches(WorldServer world, BlockPos pos, IBlockState candidate) {
        // The modern stone ID excludes the other materials sharing its 1.12 block.
        Block block = candidate.getBlock();
        if (block != state.getBlock() || (exactState && block.getMetaFromState(candidate) != 0)) return false;
        if (loot == null) return true;
        TileEntity tile = world.getTileEntity(pos);
        if (!(tile instanceof TileEntityChest)) return false;
        TileEntityChest chest = (TileEntityChest) tile;
        // Stock chest NBT writes pending loot without filling the inventory and omits a zero seed.
        return loot.table.equals(chest.getLootTable())
                && loot.seed == chest.writeToNBT(new NBTTagCompound()).getLong("LootTableSeed");
    }

    private boolean fluidMatches(WorldServer world, BlockPos pos, IBlockState candidate) {
        Block block = candidate.getBlock();
        if (state.getBlock() instanceof BlockHoneyLiquid) {
            return block == state.getBlock()
                    && (candidate.getValue(BlockFluidBase.LEVEL) == 0) == (state.getValue(BlockFluidBase.LEVEL) == 0);
        }
        boolean water = state.getBlock() == Blocks.WATER;
        if (water && WaterloggedBlockApi.isWaterlogged(world, pos)) {
            // FFD also marks stored flowing water and non-water fluids as waterlogged.
            candidate = WaterloggedBlockApi.getFluidState(world, pos);
            block = candidate.getBlock();
        }
        return (water ? block == Blocks.WATER || block == Blocks.FLOWING_WATER : block == Blocks.LAVA || block == Blocks.FLOWING_LAVA)
                && candidate.getValue(BlockLiquid.LEVEL) == 0;
    }

    private boolean itemMatches(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() == item && (itemPredicateCount < 0 || stack.getCount() == itemPredicateCount);
    }

    private boolean entityMatches(Entity entity) {
        if (!id.equals(EntityList.getKey(entity))) return false;
        if (brownMooshroom && (!(entity instanceof EntityMooshroom) || !FFDMooshroomData.isBrown((EntityMooshroom) entity))) return false;
        return entityData.hasNoTags() || net.minecraft.nbt.NBTUtil.areNBTEquals(entityData, entity.writeToNBT(new NBTTagCompound()), true);
    }

    @Nullable private static ResourceLocation entity(ResourceLocation id) {
        if (ForgeRegistries.ENTITIES.containsKey(id)) return id;
        if ("minecraft".equals(id.getResourceDomain())) {
            ResourceLocation ffd = new ResourceLocation(ResourcefulBees.FFD_MOD_ID, id.getResourcePath());
            if (ForgeRegistries.ENTITIES.containsKey(ffd)) return ffd;
        }
        return null;
    }

    @Nullable private static Block block(ResourceLocation id) {
        if ("minecraft".equals(id.getResourceDomain())) {
            switch (id.getResourcePath()) {
                case "grass_block": return Blocks.GRASS;
                case "snow_block": return Blocks.SNOW;
                case "snow": return Blocks.SNOW_LAYER;
                case "nether_quartz_ore": return Blocks.QUARTZ_ORE;
                case "slime_block": return Blocks.SLIME_BLOCK;
                case "honey_block": return FFDItems.effectiveBlock(FFDBlocks.HONEY_BLOCK);
                case "blackstone": return FFDItems.effectiveBlock(FFDBlocks.BLACKSTONE);
                case "gilded_blackstone": return FFDItems.effectiveBlock(FFDBlocks.GILDED_BLACKSTONE);
                case "crimson_fungus": return FFDItems.effectiveBlock(FFDBlocks.CRIMSON_FUNGUS);
                case "warped_fungus": return FFDItems.effectiveBlock(FFDBlocks.WARPED_FUNGUS);
                default: break;
            }
        }
        return ForgeRegistries.BLOCKS.getValue(id);
    }

    private static void fields(JsonObject json, String... accepted) {
        for (Map.Entry<String, JsonElement> property : json.entrySet()) {
            String key = property.getKey();
            boolean found = false;
            for (String candidate : accepted) if (key.equals(candidate)) { found = true; break; }
            if (!found) throw new IllegalArgumentException("Unsupported mutation predicate field " + key);
        }
    }

    private static final class ContainerLoot {
        final ResourceLocation table;
        final long seed;

        private ContainerLoot(ResourceLocation table, long seed) {
            this.table = table;
            this.seed = seed;
        }
    }

    static final class MissingContent extends RuntimeException {
        private MissingContent(ResourceLocation id) { super("no registered equivalent for " + id); }
    }
}
