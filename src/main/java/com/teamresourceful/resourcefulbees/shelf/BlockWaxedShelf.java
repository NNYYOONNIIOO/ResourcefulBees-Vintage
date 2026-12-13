package com.teamresourceful.resourcefulbees.shelf;

import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.properties.PropertyDirection;
import net.minecraft.block.properties.PropertyEnum;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.SoundEvents;
import net.minecraft.inventory.InventoryHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.Mirror;
import net.minecraft.util.Rotation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.property.ExtendedBlockState;
import xy177.farmersfuturedelight.api.IWaterloggableBlock;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.IntFunction;

public final class BlockWaxedShelf extends Block implements IWaterloggableBlock {
    public static final PropertyDirection FACING = BlockHorizontal.FACING;
    public static final PropertyBool POWERED = PropertyBool.create("powered");
    public static final PropertyBool WATERLOGGED = PropertyBool.create("waterlogged");
    static final PropertyEnum<ShelfChain.Part> SIDE_CHAIN_PART = PropertyEnum.create("side_chain", ShelfChain.Part.class);
    private static final AxisAlignedBB[][] SHAPES = new AxisAlignedBB[4][3];
    private static final AxisAlignedBB[] BOUNDS = new AxisAlignedBB[4];

    static {
        // From 26.3 ShelfBlock: a thick backing with separate top and bottom lips.
        for (EnumFacing facing : EnumFacing.Plane.HORIZONTAL) {
            int i = facing.getHorizontalIndex();
            SHAPES[i][0] = shape(facing, 0, 16, 13, 16);
            SHAPES[i][1] = shape(facing, 0, 4, 11, 13);
            SHAPES[i][2] = shape(facing, 12, 16, 11, 13);
            BOUNDS[i] = shape(facing, 0, 16, 11, 16);
        }
    }

    public BlockWaxedShelf() {
        super(Material.WOOD, MapColor.WOOD);
        setHardness(2F);
        setResistance(5F); // The 1.12 setter multiplies by 3 and the explosion getter divides by 5.
        setSoundType(SoundType.WOOD);
        setHarvestLevel("axe", 0);
        setDefaultState(blockState.getBaseState().withProperty(FACING, EnumFacing.NORTH).withProperty(POWERED, false)
                .withProperty(WATERLOGGED, false).withProperty(SIDE_CHAIN_PART, ShelfChain.Part.UNCONNECTED));
    }

    @Override protected BlockStateContainer createBlockState() {
        return new ExtendedBlockState(this, new IProperty<?>[] {FACING, POWERED, WATERLOGGED, SIDE_CHAIN_PART},
                WaterloggedBlockApi.extendedProperties());
    }

    @Override public IBlockState getStateFromMeta(int meta) {
        return getDefaultState().withProperty(FACING, EnumFacing.getHorizontal(meta & 3))
                .withProperty(POWERED, (meta & 4) != 0).withProperty(WATERLOGGED, (meta & 8) != 0);
    }

    @Override public int getMetaFromState(IBlockState state) {
        return state.getValue(FACING).getHorizontalIndex() | (state.getValue(POWERED) ? 4 : 0)
                | (state.getValue(WATERLOGGED) ? 8 : 0);
    }

    @Override public IBlockState getActualState(IBlockState state, IBlockAccess world, BlockPos pos) {
        TileWaxedShelf tile = state.getValue(POWERED) ? shelf(world, pos) : null;
        ShelfChain.Part part = tile == null ? null : tile.part();
        return state.withProperty(SIDE_CHAIN_PART, part == null ? ShelfChain.Part.UNCONNECTED : part);
    }

    @Override public IBlockState getExtendedState(IBlockState state, IBlockAccess world, BlockPos pos) {
        return WaterloggedBlockApi.getExtendedState(state, world, pos);
    }

    @Override public IBlockState getStateForPlacement(World world, BlockPos pos, EnumFacing face, float x, float y, float z,
                                                       int meta, EntityLivingBase placer) {
        // FFD's ItemBlock placement hook applies the contained source fluid to this state.
        return getDefaultState().withProperty(FACING, placer.getHorizontalFacing().getOpposite())
                .withProperty(POWERED, world.isBlockPowered(pos));
    }

    @Override public IBlockState withRotation(IBlockState state, Rotation rotation) {
        return state.withProperty(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override public IBlockState withMirror(IBlockState state, Mirror mirror) {
        return withRotation(state, mirror.toRotation(state.getValue(FACING)));
    }

    @Override public boolean isWaterloggedState(IBlockState state) { return state.getValue(WATERLOGGED); }
    @Override public IBlockState setWaterloggedState(IBlockState state, boolean wet) { return state.withProperty(WATERLOGGED, wet); }
    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new TileWaxedShelf(); }
    @Override public boolean isOpaqueCube(IBlockState state) { return false; }
    @Override public boolean isFullCube(IBlockState state) { return false; }

    @Override public AxisAlignedBB getBoundingBox(IBlockState state, IBlockAccess world, BlockPos pos) {
        return BOUNDS[state.getValue(FACING).getHorizontalIndex()];
    }

    @Override public BlockFaceShape getBlockFaceShape(IBlockAccess world, IBlockState state, BlockPos pos, EnumFacing face) {
        return face == state.getValue(FACING).getOpposite() ? BlockFaceShape.SOLID : BlockFaceShape.UNDEFINED;
    }

    @Override public void addCollisionBoxToList(IBlockState state, World world, BlockPos pos, AxisAlignedBB entityBox,
                                                List<AxisAlignedBB> boxes, @Nullable Entity entity, boolean actual) {
        for (AxisAlignedBB box : SHAPES[state.getValue(FACING).getHorizontalIndex()]) addCollisionBoxToList(pos, entityBox, boxes, box);
    }

    @Nullable @Override public RayTraceResult collisionRayTrace(IBlockState state, World world, BlockPos pos, Vec3d start, Vec3d end) {
        RayTraceResult nearest = null;
        for (AxisAlignedBB box : SHAPES[state.getValue(FACING).getHorizontalIndex()]) {
            RayTraceResult hit = rayTrace(pos, start, end, box);
            if (hit != null && (nearest == null || hit.hitVec.squareDistanceTo(start) < nearest.hitVec.squareDistanceTo(start))) nearest = hit;
        }
        return nearest;
    }

    private static AxisAlignedBB shape(EnumFacing facing, double minY, double maxY, double minZ, double maxZ) {
        double y0 = minY / 16, y1 = maxY / 16, z0 = minZ / 16, z1 = maxZ / 16;
        switch (facing) {
            case EAST: return new AxisAlignedBB(1 - z1, y0, 0, 1 - z0, y1, 1);
            case SOUTH: return new AxisAlignedBB(0, y0, 1 - z1, 1, y1, 1 - z0);
            case WEST: return new AxisAlignedBB(z0, y0, 0, z1, y1, 1);
            default: return new AxisAlignedBB(0, y0, z0, 1, y1, z1);
        }
    }

    @Override public void onBlockAdded(World world, BlockPos pos, IBlockState state) {
        // Chunk installs the tile after this callback, and Forge may still cancel item placement.
        if (!world.isRemote) world.scheduleUpdate(pos, this, 1);
    }

    @Override public void neighborChanged(IBlockState state, World world, BlockPos pos, Block neighbor, BlockPos from) {
        if (world.isRemote || world.captureBlockSnapshots || world.restoringBlockSnapshots) return;
        // Forge notifies from the new shelf after placement is accepted and its tile exists.
        // Finish its chain before processing the receiving shelf's signal, not on the next tick.
        EnumFacing facing = state.getValue(FACING);
        EnumFacing right = facing.rotateYCCW();
        int side = from.equals(pos.offset(right)) ? 1 : from.equals(pos.offset(right, -1)) ? -1 : 0;
        if (side != 0) {
            TileWaxedShelf placed = chain(world, pos, facing).apply(side);
            if (placed != null && placed.part() == null) connect(chain(world, from, facing), placed);
        }
        refreshPower(world, pos);
        IBlockState current = world.getBlockState(pos);
        if (current.getBlock() == this && isWaterloggedState(current)) WaterloggedBlockApi.onNeighborChanged(world, pos, this);
    }

    @Override public void updateTick(World world, BlockPos pos, IBlockState state, Random random) {
        if (world.isRemote) return;
        refreshPower(world, pos);
        IBlockState current = world.getBlockState(pos);
        if (current.getBlock() == this && isWaterloggedState(current)) WaterloggedBlockApi.updateTick(world, pos, current);
    }

    private void refreshPower(World world, BlockPos pos) {
        IBlockState state = world.getBlockState(pos);
        if (state.getBlock() != this) return;
        TileWaxedShelf tile = shelf(world, pos);
        if (tile == null) return;
        boolean powered = world.isBlockPowered(pos);
        boolean changed = powered != state.getValue(POWERED);
        if (!changed && tile.part() != null) return;
        if (changed && !world.setBlockState(pos, state.withProperty(POWERED, powered), 2)) return;
        EnumFacing facing = state.getValue(FACING);
        IntFunction<TileWaxedShelf> parts = chain(world, pos, facing);
        if (powered) connect(parts, tile);
        else {
            tile.setPart(ShelfChain.Part.UNCONNECTED);
            if (changed) disconnect(parts);
        }
        if (changed) sound(world, pos, powered ? SoundEvents.BLOCK_WOOD_BUTTON_CLICK_ON : SoundEvents.BLOCK_WOOD_BUTTON_CLICK_OFF);
    }

    @Override public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand,
                                              EnumFacing face, float x, float y, float z) {
        if (hand != EnumHand.MAIN_HAND) return false;
        int slot = hitSlot(state.getValue(FACING), face, x, z);
        if (slot < 0) return false;
        TileWaxedShelf tile = shelf(world, pos);
        if (tile == null) return false;
        if (!world.isRemote && tile.part() == null) {
            refreshPower(world, pos);
            state = world.getBlockState(pos);
        }
        if (state.getValue(POWERED)) {
            if (!world.isRemote && swapHotbar(world, pos, state.getValue(FACING), player)) {
                sound(world, pos, SoundEvents.ENTITY_ITEMFRAME_ROTATE_ITEM);
            }
            return true;
        }
        ItemStack held = player.getHeldItem(hand);
        if (held.isEmpty() && tile.stackAt(slot).isEmpty()) return false;
        if (!world.isRemote) {
            ItemStack retrieved = tile.swap(slot, held);
            player.setHeldItem(hand, player.capabilities.isCreativeMode && retrieved.isEmpty() ? held.copy() : retrieved);
            player.inventory.markDirty();
            tile.contentsChanged();
            sound(world, pos, retrieved.isEmpty() ? SoundEvents.ENTITY_ITEMFRAME_ADD_ITEM
                    : held.isEmpty() ? SoundEvents.ENTITY_ITEMFRAME_REMOVE_ITEM : SoundEvents.ENTITY_ITEMFRAME_ROTATE_ITEM);
        }
        return true;
    }

    private boolean swapHotbar(World world, BlockPos pos, EnumFacing facing, EntityPlayer player) {
        IntFunction<TileWaxedShelf> parts = chain(world, pos, facing);
        List<Integer> group = ShelfChain.members(offset -> role(parts.apply(offset)));
        int index = 9 - group.size() * TileWaxedShelf.SLOTS;
        List<TileWaxedShelf> changedTiles = new ArrayList<>(group.size());
        for (int offset : group) {
            TileWaxedShelf tile = parts.apply(offset);
            boolean changed = false;
            for (int slot = 0; slot < TileWaxedShelf.SLOTS; slot++, index++) {
                ItemStack held = player.inventory.getStackInSlot(index);
                if (held.isEmpty() && tile.stackAt(slot).isEmpty()) continue;
                player.inventory.setInventorySlotContents(index, tile.swap(slot, held));
                changed = true;
            }
            if (changed) changedTiles.add(tile);
        }
        if (changedTiles.isEmpty()) return false;
        player.inventory.markDirty();
        // Complete every exchange before notifying any comparator or client.
        changedTiles.forEach(TileWaxedShelf::contentsChanged);
        return true;
    }

    static int hitSlot(EnumFacing facing, EnumFacing face, float x, float z) {
        if (facing != face) return -1;
        float coord;
        switch (face) {
            case NORTH: coord = 1 - x; break;
            case SOUTH: coord = x; break;
            case WEST: coord = z; break;
            case EAST: coord = 1 - z; break;
            default: return -1;
        }
        return MathHelper.clamp(MathHelper.floor(coord * 3F), 0, TileWaxedShelf.SLOTS - 1);
    }

    @Override public boolean hasComparatorInputOverride(IBlockState state) { return true; }

    @Override public int getComparatorInputOverride(IBlockState state, World world, BlockPos pos) {
        // 1.12's comparator query does not provide a direction.
        TileWaxedShelf tile = world.isRemote ? null : shelf(world, pos);
        return tile == null ? 0 : tile.occupancy();
    }

    @Override public void breakBlock(World world, BlockPos pos, IBlockState state) {
        if (!world.isRemote && !world.restoringBlockSnapshots) {
            TileWaxedShelf tile = shelf(world, pos);
            if (tile != null) {
                for (int slot = 0; slot < TileWaxedShelf.SLOTS; slot++) {
                    ItemStack stack = tile.swap(slot, ItemStack.EMPTY);
                    if (!stack.isEmpty()) InventoryHelper.spawnItemStack(world, pos.getX(), pos.getY(), pos.getZ(), stack);
                }
                if (state.getValue(POWERED) && tile.part() != null) disconnect(chain(world, pos, state.getValue(FACING)));
            }
        }
        super.breakBlock(world, pos, state);
        if (!world.isRemote && !world.restoringBlockSnapshots) world.updateComparatorOutputLevel(pos, this);
    }

    private static void connect(IntFunction<TileWaxedShelf> parts, TileWaxedShelf tile) {
        ShelfChain.connect(offset -> role(parts.apply(offset)),
                (offset, part) -> (offset == 0 ? tile : parts.apply(offset)).setPart(part));
    }

    private static void disconnect(IntFunction<TileWaxedShelf> parts) {
        ShelfChain.disconnect(offset -> role(parts.apply(offset)), (offset, part) -> parts.apply(offset).setPart(part));
    }

    private IntFunction<TileWaxedShelf> chain(World world, BlockPos origin, EnumFacing facing) {
        // Looking at the front, clockwise from FACING is the viewer's left.
        EnumFacing right = facing.rotateYCCW();
        return offset -> {
            BlockPos pos = origin.offset(right, offset);
            if (!world.isBlockLoaded(pos)) return null;
            IBlockState state = world.getBlockState(pos);
            return state.getBlock() == this && state.getValue(FACING) == facing && state.getValue(POWERED) ? shelf(world, pos) : null;
        };
    }

    @Nullable private static TileWaxedShelf shelf(IBlockAccess world, BlockPos pos) {
        TileEntity tile = world instanceof ChunkCache ? ((ChunkCache) world).getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK) : world.getTileEntity(pos);
        return tile instanceof TileWaxedShelf ? (TileWaxedShelf) tile : null;
    }

    @Nullable private static ShelfChain.Part role(@Nullable TileWaxedShelf tile) { return tile == null ? null : tile.part(); }
    private static void sound(World world, BlockPos pos, SoundEvent sound) { world.playSound(null, pos, sound, SoundCategory.BLOCKS, 1F, 1F); }
}
