package com.teamresourceful.resourcefulbees.hive;

import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.BlockSign;
import net.minecraft.block.BlockStandingSign;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.properties.PropertyDirection;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketBlockChange;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.Mirror;
import net.minecraft.util.Rotation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import xy177.farmersfuturedelight.common.FFDSignText;
import xy177.farmersfuturedelight.common.block.BlockHangingSign;
import xy177.farmersfuturedelight.common.registry.FFDSounds;
import xy177.farmersfuturedelight.core.FFDGameplayHooks;

import javax.annotation.Nullable;
import java.util.Random;

/** The IDs belong to this mod; FFD's concrete sign classes cannot be registered in our namespace. */
public abstract class BlockWaxedHangingSign extends BlockSign {
    public static final int TEXT_WIDTH = 60;
    public static final int LINE_HEIGHT = 9;
    private static final AxisAlignedBB BOARD = new AxisAlignedBB(1 / 16.0, 0, 7 / 16.0, 15 / 16.0, 10 / 16.0, 9 / 16.0);
    private static final AxisAlignedBB BEAM = new AxisAlignedBB(0, 14 / 16.0, 6 / 16.0, 1, 1, 10 / 16.0);
    private static final AxisAlignedBB DIAGONAL = new AxisAlignedBB(3 / 16.0, 0, 3 / 16.0, 13 / 16.0, 1, 13 / 16.0);

    private BlockWaxedHangingSign() { setSoundType(FFDSounds.HANGING_SIGN); }

    public abstract int rotationSegment(IBlockState state);
    public abstract boolean allowsChaining(IBlockState state, EnumFacing face);

    protected Block itemBlock() { return this; }

    @Override public Tile createNewTileEntity(World world, int meta) { return new Tile(); }
    @Override public EnumBlockRenderType getRenderType(IBlockState state) { return EnumBlockRenderType.MODEL; }
    @Override public BlockRenderLayer getBlockLayer() { return BlockRenderLayer.CUTOUT; }
    @Override public boolean hasCustomBreakingProgress(IBlockState state) { return false; }
    @Override public Item getItemDropped(IBlockState state, Random random, int fortune) { return Item.getItemFromBlock(itemBlock()); }
    @Override public ItemStack getItem(World world, BlockPos pos, IBlockState state) { return new ItemStack(itemBlock()); }

    @Override
    public BlockFaceShape getBlockFaceShape(IBlockAccess world, IBlockState state, BlockPos pos, EnumFacing face) {
        // A board supports a centered chain below, not a full face at either end of the wall beam.
        return face == EnumFacing.DOWN ? BlockFaceShape.CENTER : BlockFaceShape.UNDEFINED;
    }

    public boolean isBackSide(IBlockState state, BlockPos pos, double playerX, double playerZ) {
        double angle = Math.toDegrees(MathHelper.atan2(playerZ - pos.getZ() - 0.5, playerX - pos.getX() - 0.5)) - 90;
        return Math.abs(MathHelper.wrapDegrees(angle - rotationSegment(state) * 22.5)) > 90;
    }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand,
                                    EnumFacing face, float x, float y, float z) {
        // Chaining and fluid buckets must reach item use rather than opening the text editor.
        if (WaxHangingSignInteraction.shouldPass(player.getHeldItem(hand), allowsChaining(state, face))) return false;
        if (!world.isRemote) {
            TileEntity tile = world.getTileEntity(pos);
            if (tile instanceof Tile) openEditor(player, (Tile) tile);
        }
        return true;
    }

    public static void openEditor(EntityPlayer player, Tile sign) {
        if (!(player instanceof EntityPlayerMP) || ((EntityPlayerMP) player).connection == null
                || !player.capabilities.allowEdit) return;
        if (FFDSignText.isWaxed(sign)) {
            player.world.playSound(null, sign.getPos(), FFDSounds.SIGN_WAXED_INTERACT_FAIL, SoundCategory.BLOCKS, 1F, 1F);
            return;
        }
        EntityPlayer editor = sign.getPlayer();
        if (editor != null && editor != player) return;
        BlockPos pos = sign.getPos();
        // Queue state and text before the ordinary open-editor packet (also on first placement).
        ((EntityPlayerMP) player).connection.sendPacket(new SPacketBlockChange(player.world, pos));
        ((EntityPlayerMP) player).connection.sendPacket(sign.getUpdatePacket());
        player.openEditSign(sign);
    }

    private static AxisAlignedBB align(AxisAlignedBB box, EnumFacing.Axis axis) {
        return axis == EnumFacing.Axis.Z ? box : new AxisAlignedBB(box.minZ, box.minY, box.minX, box.maxZ, box.maxY, box.maxX);
    }

    public static final class Ceiling extends BlockWaxedHangingSign {
        public static final PropertyBool ATTACHED = PropertyBool.create("attached");

        public Ceiling() { setDefaultState(getDefaultState().withProperty(BlockStandingSign.ROTATION, 8).withProperty(ATTACHED, false)); }

        @Override protected BlockStateContainer createBlockState() {
            return new BlockStateContainer(this, BlockStandingSign.ROTATION, ATTACHED);
        }
        @Override public IBlockState getStateFromMeta(int meta) { return getDefaultState().withProperty(BlockStandingSign.ROTATION, meta & 15); }
        @Override public int getMetaFromState(IBlockState state) { return rotationSegment(state); }
        @Override public int rotationSegment(IBlockState state) { return state.getValue(BlockStandingSign.ROTATION); }
        @Override public boolean allowsChaining(IBlockState state, EnumFacing face) { return face == EnumFacing.DOWN; }

        @Override public IBlockState getActualState(IBlockState state, IBlockAccess world, BlockPos pos) {
            TileEntity tile = world.getTileEntity(pos);
            return state.withProperty(ATTACHED, tile instanceof Tile && ((Tile) tile).isAttached());
        }
        @Override public IBlockState withRotation(IBlockState state, Rotation rotation) {
            return state.withProperty(BlockStandingSign.ROTATION, rotation.rotate(rotationSegment(state), 16));
        }
        @Override public IBlockState withMirror(IBlockState state, Mirror mirror) {
            return state.withProperty(BlockStandingSign.ROTATION, mirror.mirrorRotation(rotationSegment(state), 16));
        }

        public boolean hasSupport(IBlockAccess world, BlockPos pos) {
            BlockPos above = pos.up();
            IBlockState state = world.getBlockState(above);
            if (state.getBlock() instanceof BlockHangingSign) return true;
            BlockFaceShape face = state.getBlockFaceShape(world, above, EnumFacing.DOWN);
            if (face == BlockFaceShape.SOLID || face == BlockFaceShape.CENTER || face == BlockFaceShape.CENTER_BIG) return true;
            AxisAlignedBB box = state.getCollisionBoundingBox(world, above);
            return box != null && box.minY == 0 && box.minX <= 7 / 16.0 && box.maxX >= 9 / 16.0
                    && box.minZ <= 7 / 16.0 && box.maxZ >= 9 / 16.0;
        }

        public boolean useCenterChain(IBlockAccess world, BlockPos pos, EnumFacing forward, boolean sneaking) {
            if (sneaking) return true;
            BlockPos above = pos.up();
            IBlockState support = world.getBlockState(above);
            Block block = support.getBlock();
            int rotation;
            if (block instanceof BlockWaxedHangingSign) rotation = ((BlockWaxedHangingSign) block).rotationSegment(support);
            else if (block instanceof BlockHangingSign) rotation = ((BlockHangingSign) block).rotationSegment(support);
            else return support.getBlockFaceShape(world, above, EnumFacing.DOWN) != BlockFaceShape.SOLID;
            return (rotation & 3) != 0 || EnumFacing.getHorizontal(rotation / 4).getAxis() != forward.getAxis();
        }

        @Override public boolean canPlaceBlockAt(World world, BlockPos pos) {
            return hasSupport(world, pos) && super.canPlaceBlockAt(world, pos);
        }
        @Override public void neighborChanged(IBlockState state, World world, BlockPos pos, Block block, BlockPos neighbor) {
            if (!world.isRemote && pos.up().equals(neighbor) && !hasSupport(world, pos)) {
                dropBlockAsItem(world, pos, state, 0);
                FFDGameplayHooks.setBlockToAirRestoringFluid(world, pos);
            } else {
                super.neighborChanged(state, world, pos, block, neighbor);
            }
        }
        @Override public AxisAlignedBB getBoundingBox(IBlockState state, IBlockAccess world, BlockPos pos) {
            int rotation = rotationSegment(state);
            return (rotation & 3) == 0 ? align(BOARD, EnumFacing.getHorizontal(rotation / 4).getAxis()) : DIAGONAL;
        }
    }

    public static final class Wall extends BlockWaxedHangingSign {
        public static final PropertyDirection FACING = BlockHorizontal.FACING;
        private final Ceiling ceiling;

        public Wall(Ceiling ceiling) {
            this.ceiling = ceiling;
            setDefaultState(getDefaultState().withProperty(FACING, EnumFacing.NORTH));
        }

        @Override protected Block itemBlock() { return ceiling; }
        @Override public boolean isPassable(IBlockAccess world, BlockPos pos) { return false; }
        @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, FACING); }
        @Override public IBlockState getStateFromMeta(int meta) { return getDefaultState().withProperty(FACING, EnumFacing.getHorizontal(meta & 3)); }
        @Override public int getMetaFromState(IBlockState state) { return state.getValue(FACING).getHorizontalIndex(); }
        @Override public int rotationSegment(IBlockState state) { return getMetaFromState(state) * 4; }
        @Override public boolean allowsChaining(IBlockState state, EnumFacing face) { return face.getAxis() != state.getValue(FACING).getAxis(); }
        @Override public IBlockState withRotation(IBlockState state, Rotation rotation) { return state.withProperty(FACING, rotation.rotate(state.getValue(FACING))); }
        @Override public IBlockState withMirror(IBlockState state, Mirror mirror) { return state.withProperty(FACING, mirror.mirror(state.getValue(FACING))); }

        // In 26.3 this is a placement rule only: WallHangingSignBlock inherits canSurvive == true.
        public boolean hasLateralSupport(IBlockAccess world, BlockPos pos, EnumFacing facing) {
            EnumFacing edge = facing.rotateY();
            return canAttach(world, pos.offset(edge), edge.getOpposite(), facing.getAxis())
                    || canAttach(world, pos.offset(edge.getOpposite()), edge, facing.getAxis());
        }

        private static boolean canAttach(IBlockAccess world, BlockPos anchor, EnumFacing face, EnumFacing.Axis axis) {
            IBlockState state = world.getBlockState(anchor);
            if (state.getBlock() instanceof Wall) return state.getValue(FACING).getAxis() == axis;
            if (state.getBlock() instanceof BlockHangingSign) {
                BlockHangingSign sign = (BlockHangingSign) state.getBlock();
                return sign.isWall() && sign.facing(state).getAxis() == axis;
            }
            return state.getBlockFaceShape(world, anchor, face) == BlockFaceShape.SOLID;
        }

        @Override public AxisAlignedBB getBoundingBox(IBlockState state, IBlockAccess world, BlockPos pos) {
            EnumFacing.Axis axis = state.getValue(FACING).getAxis();
            return align(BOARD, axis).union(align(BEAM, axis));
        }
        @Override public AxisAlignedBB getCollisionBoundingBox(IBlockState state, IBlockAccess world, BlockPos pos) {
            return align(BEAM, state.getValue(FACING).getAxis());
        }
        @Override @Nullable
        public RayTraceResult collisionRayTrace(IBlockState state, World world, BlockPos pos, Vec3d start, Vec3d end) {
            EnumFacing.Axis axis = state.getValue(FACING).getAxis();
            RayTraceResult beam = rayTrace(pos, start, end, align(BEAM, axis));
            RayTraceResult board = rayTrace(pos, start, end, align(BOARD, axis));
            return beam == null || (board != null && board.hitVec.squareDistanceTo(start) < beam.hitVec.squareDistanceTo(start))
                    ? board : beam;
        }
    }

    public static final class Tile extends TileEntitySign {
        // 16 rotations use the four metadata bits. Attached travels in the tile, like FFD's sign.
        private volatile boolean attached;

        public boolean isAttached() { return attached; }
        public void setAttached(boolean attached) {
            this.attached = attached;
            markDirty();
            if (world != null) {
                IBlockState state = world.getBlockState(pos);
                world.notifyBlockUpdate(pos, state, state, 2);
            }
        }

        // Accept FFD's two-sided packet bound to getPlayer(), not vanilla's front-only input packet.
        @Override public boolean getIsEditable() { return false; }
        @Override public EntityPlayer getPlayer() {
            EntityPlayer editor = super.getPlayer();
            if (editor != null && (editor.world != world || !editor.capabilities.allowEdit || !editor.isEntityAlive()
                    || editor.getDistanceSqToCenter(pos) > 64D
                    || (editor instanceof EntityPlayerMP && ((EntityPlayerMP) editor).hasDisconnected()))) {
                setPlayer(null);
                return null;
            }
            return editor;
        }
        @Override public boolean shouldRefresh(World world, BlockPos pos, IBlockState previous, IBlockState next) {
            // Adding/removing water changes state, not the contents of either face or the attachment.
            return previous.getBlock() != next.getBlock();
        }

        @Override public void readFromNBT(NBTTagCompound tag) {
            super.readFromNBT(tag);
            attached = tag.getBoolean("Attached");
        }
        @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
            NBTTagCompound result = super.writeToNBT(tag);
            result.setBoolean("Attached", attached);
            return result;
        }
        @Override public SPacketUpdateTileEntity getUpdatePacket() {
            // Type 9 bypasses onDataPacket in 1.12, so the changed attachment model would stay cached.
            return new SPacketUpdateTileEntity(pos, 0, getUpdateTag());
        }
        @Override public void onDataPacket(NetworkManager network, SPacketUpdateTileEntity packet) {
            handleUpdateTag(packet.getNbtCompound());
            world.markBlockRangeForRenderUpdate(pos, pos);
        }
    }
}
