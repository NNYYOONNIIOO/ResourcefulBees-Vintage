package com.teamresourceful.resourcefulbees.smoke.growth;

import net.minecraft.block.Block;
import net.minecraft.block.BlockSandStone;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.DamageSource;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.block.BlockSculkCatalyst;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.tile.TileEntitySculkCatalyst;

/** Actual FFD listener, tile ticks and vanilla death/XP; no direct call to bloom or the spreader. */
final class SculkCatalystSmoke {
    private static final int ZOMBIE_XP = 5;
    private static final IBlockState CHISELED = Blocks.SANDSTONE.getDefaultState()
            .withProperty(BlockSandStone.TYPE, BlockSandStone.EnumType.CHISELED);

    private SculkCatalystSmoke() {}

    static void verify(WorldServer world, BlockPos start) {
        // Keep the nearest case in one chunk. The exact edge case crosses a chunk boundary.
        require((start.getX() & 15) == 8, "Fixture must straddle a chunk boundary at eight blocks");
        verifyDeath(world, "nearest", start, start.east(3), start.west(4), true);
        BlockPos edge = start.south(32);
        verifyDeath(world, "inclusive-eight", edge, edge.east(8), null, true);
        BlockPos outside = start.south(64);
        verifyDeath(world, "outside-nine", outside, outside.east(9), null, false);
    }

    static TileEntitySculkCatalyst place(WorldServer world, BlockPos pos) {
        world.getChunkFromBlockCoords(pos);
        require(world.isAirBlock(pos), "Dirty catalyst fixture at " + pos);
        IBlockState nativeState = FFDBlocks.SCULK_CATALYST.getDefaultState();
        require(world.setBlockState(pos, nativeState, 3), "Cannot place native catalyst at " + pos);
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileEntitySculkCatalyst, "Missing native catalyst tile at " + pos + ": " + tile);
        TileEntitySculkCatalyst catalyst = (TileEntitySculkCatalyst) tile;
        requireIdle(world, pos, catalyst);
        return catalyst;
    }

    static void requireIdle(WorldServer world, BlockPos pos, TileEntitySculkCatalyst catalyst) {
        require(!blooming(world, pos, catalyst) && cursors(catalyst).tagCount() == 0,
                "Native catalyst used without a nearby death at " + pos);
    }

    private static void verifyDeath(WorldServer world, String label, BlockPos source, BlockPos candidate,
                                    BlockPos other, boolean captured) {
        for (int dx = -16; dx <= 16; dx += 16) {
            for (int dz = -16; dz <= 16; dz += 16) world.getChunkFromBlockCoords(source.add(dx, 0, dz));
        }
        TileEntitySculkCatalyst expected = place(world, candidate);
        TileEntitySculkCatalyst untouched = other == null ? null : place(world, other);
        // FFD floors (posX, posY + .5, posZ), so the source of charge is one block above this zombie's feet.
        BlockPos cursorPos = source.up();
        BlockPos target = cursorPos.east();
        BlockPos obstacle = cursorPos.west();
        require(world.isAirBlock(cursorPos) && world.isAirBlock(target) && world.isAirBlock(obstacle)
                        && world.setBlockState(source.down(), Blocks.OBSIDIAN.getDefaultState(), 3)
                        && world.setBlockState(obstacle, Blocks.OBSIDIAN.getDefaultState(), 3)
                        && world.setBlockState(target, CHISELED, 3), label + ": could not set native substrate pad");
        AxisAlignedBB area = new AxisAlignedBB(source).grow(12);
        require(world.getEntitiesWithinAABB(EntityXPOrb.class, area).isEmpty(), label + ": preexisting XP orbs");

        EntityZombie zombie = new EntityZombie(world); // Adult, no spawn-initialization equipment bonus.
        zombie.setNoAI(true);
        zombie.setNoGravity(true);
        zombie.setPosition(source.getX() + 0.5, source.getY() + 0.5, source.getZ() + 0.5);
        require(world.spawnEntity(zombie), label + ": zombie did not spawn");
        require(zombie.attackEntityFrom(DamageSource.causePlayerDamage(FakePlayerFactory.getMinecraft(world)), 100.0F)
                && zombie.getHealth() <= 0, label + ": expected normal lethal damage");
        require(blooming(world, candidate, expected) == captured, label + ": wrong synchronous bloom state");
        NBTTagList saved = cursors(expected);
        require(saved.tagCount() == (captured ? 1 : 0), label + ": wrong native queue after death: " + saved);
        if (captured) {
            NBTTagCompound cursor = saved.getCompoundTagAt(0);
            for (String field : new String[]{"Charge", "Faces", "Delay", "Life"}) {
                require(cursor.hasKey(field, NBT.TAG_INT), label + ": missing cursor field " + field + ": " + cursor);
            }
            require(cursor.hasKey("Pos", NBT.TAG_LONG) && cursor.getLong("Pos") == cursorPos.toLong()
                            && cursor.getInteger("Charge") == ZOMBIE_XP && cursor.getInteger("Faces") == -1
                            && cursor.getInteger("Delay") == 0 && cursor.getInteger("Life") == 1,
                    label + ": wrong source/charge in native cursor " + cursor);
        }
        if (untouched != null) requireIdle(world, other, untouched);

        for (int i = 0; i < 24; i++) {
            world.tick();
            world.rand.setSeed(2L);
            world.updateEntities(); // Advances registered catalyst tiles and the real vanilla death timer.
            if (untouched != null) requireIdle(world, other, untouched);
        }
        require(zombie.isDead && !blooming(world, candidate, expected), label + ": death/bloom did not finish");
        if (captured) {
            require(world.getBlockState(target).getBlock() == FFDBlocks.SCULK,
                    label + ": native death cursor did not convert chiseled sandstone: " + world.getBlockState(target));
            require(world.getBlockState(obstacle).getBlock() == Blocks.OBSIDIAN, label + ": replaced an ineligible support");
        } else {
            requireIdle(world, candidate, expected);
            require(world.getBlockState(target).equals(CHISELED) && world.isAirBlock(cursorPos),
                    label + ": out-of-range death changed the soil");
        }
        int xp = world.getEntitiesWithinAABB(EntityXPOrb.class, area).stream().mapToInt(EntityXPOrb::getXpValue).sum();
        require(xp == (captured ? 0 : ZOMBIE_XP), label + ": wrong post-death vanilla orb XP: " + xp);
        SculkGrowthEvidence.note("catalyst", "%s: bloom=%s, charge=%s, converted=%s, orbXP=%s", label,
                captured, captured ? ZOMBIE_XP : 0, captured, xp);
    }

    private static boolean blooming(WorldServer world, BlockPos pos, TileEntitySculkCatalyst tile) {
        ResourceLocation id = new ResourceLocation("farmers_future_delight", "sculk_catalyst");
        IBlockState state = world.getBlockState(pos);
        Block block = state.getBlock();
        require(block == FFDBlocks.SCULK_CATALYST && ForgeRegistries.BLOCKS.getValue(id) == block
                        && world.getTileEntity(pos) == tile && !tile.isInvalid(),
                "Not the original registered FFD catalyst and tile at " + pos);
        return state.getValue(BlockSculkCatalyst.BLOOM);
    }

    private static NBTTagList cursors(TileEntitySculkCatalyst tile) {
        return tile.writeToNBT(new NBTTagCompound()).getTagList("Cursors", NBT.TAG_COMPOUND);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
