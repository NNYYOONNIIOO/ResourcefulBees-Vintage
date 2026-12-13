package com.teamresourceful.resourcefulbees.smoke.concrete;

import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import net.minecraft.block.BlockColored;
import net.minecraft.block.BlockConcretePowder;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityFallingBlock;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Blocks;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants.BlockFlags;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.List;
import java.util.function.BiConsumer;

/** Scheduled BlockFalling updates spawn every entity. Only the fast fixtures inject movement. */
final class HoneyFallingConcreteCases {
    private static final IBlockState AIR = Blocks.AIR.getDefaultState();
    private static final IBlockState STONE = Blocks.STONE.getDefaultState();
    private static final IBlockState POWDER = Blocks.CONCRETE_POWDER.getDefaultState().withProperty(BlockConcretePowder.COLOR, EnumDyeColor.ORANGE);
    private static final IBlockState CONCRETE = Blocks.CONCRETE.getDefaultState().withProperty(BlockColored.COLOR, EnumDyeColor.ORANGE);
    private static final double FAST = 4.25D;
    private final WorldServer world;
    private final Runnable tick;
    private final BiConsumer<String, String> record;
    private int rooms;

    private enum Travel { GRAVITY, CROSS, END_IN_LIQUID }

    HoneyFallingConcreteCases(WorldServer world, Runnable tick, BiConsumer<String, String> record) {
        this.world = world;
        this.tick = tick;
        this.record = record;
    }

    void exercise(BlockHoneyLiquid wet, BlockHoneyLiquid dry) {
        IBlockState wetSource = wet.getDefaultState(), drySource = dry.getDefaultState();
        IBlockState wetFlow = wetSource.withProperty(BlockFluidBase.LEVEL, 4), dryFlow = drySource.withProperty(BlockFluidBase.LEVEL, 4);
        for (int level : new int[]{0, 4}) {
            String form = level == 0 ? "/source" : "/flowing";
            IBlockState yes = wetSource.withProperty(BlockFluidBase.LEVEL, level), no = drySource.withProperty(BlockFluidBase.LEVEL, level);
            column("slow/true" + form, POWDER, yes, Travel.GRAVITY, false, null, true);
            column("slow/omitted" + form, POWDER, no, Travel.GRAVITY, false, null, false);
            column("fast/true" + form, POWDER, yes, Travel.CROSS, false, null, level == 0);
            column("fast/omitted" + form, POWDER, no, Travel.CROSS, false, null, false);
            column("supported/omitted" + form, POWDER, no, Travel.GRAVITY, true, null, false);
            IBlockState water = Blocks.WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, level);
            column("water/slow" + form, POWDER, water, Travel.GRAVITY, false, null, true);
            column("water/fast" + form, POWDER, water, Travel.CROSS, false, null, level == 0);
        }
        column("fast_end_in_flow/true", POWDER, wetFlow, Travel.END_IN_LIQUID, false, null, true);
        column("fast_end_in_flow/omitted", POWDER, dryFlow, Travel.END_IN_LIQUID, false, null, false);
        column("fast_front/dry_source", POWDER, wetSource, Travel.CROSS, false, drySource, false);
        column("fast_front/dry_flow", POWDER, wetSource, Travel.CROSS, false, dryFlow, true);
        column("fast_front/solid", POWDER, wetSource, Travel.CROSS, false, STONE, false);
        column("sand/fast", Blocks.SAND.getDefaultState(), wetSource, Travel.CROSS, false, null, false);
        skim("skim/uncovered", wetSource, null, null, false);
        skim("skim/covered", wetSource, wetFlow, null, true);
        skim("skim/shallow_front", wetSource, wetFlow, drySource, true);
        veto(wetSource);
    }

    private void column(String name, IBlockState payload, IBlockState fluid, Travel travel, boolean supported,
                        IBlockState front, boolean hardens) {
        BlockPos liquidPos = room();
        BlockPos floor = liquidPos.down(supported ? 1 : 5), origin = liquidPos.up(front == null ? 2 : 3);
        boolean solid = front == STONE;
        BlockPos land = hardens || supported ? liquidPos : solid ? liquidPos.up(2) : floor.up();
        put(floor, STONE);
        put(liquidPos, fluid);
        if (front != null) put(liquidPos.up(), front);
        EntityFallingBlock entity = spawn(origin, payload);
        double before = entity.posY;
        if (travel == Travel.CROSS) entity.motionY = -FAST;
        if (travel == Travel.END_IN_LIQUID) entity.motionY = liquidPos.getY() + 0.58D - before + 0.04D;
        tick.run();
        double firstY = entity.posY;
        if (travel == Travel.CROSS && !solid) {
            require(before >= liquidPos.getY() + 1D && firstY < liquidPos.getY(), "Did not cross whole fluid cell: " + name);
            require(entity.isDead == hardens, "Wrong first-tick interception: " + name);
        } else if (travel == Travel.END_IN_LIQUID) {
            require(new BlockPos(entity).equals(liquidPos) && before - firstY > 1D, "Did not finish fast tick in flow: " + name);
            require(entity.isDead == hardens, "Wrong fast endpoint decision: " + name);
        }
        int flight = finish(entity);
        if (hardens && travel == Travel.GRAVITY) {
            require(new BlockPos(entity).equals(liquidPos) && flight > 1, "Not a natural endpoint contact: " + name);
        }
        IBlockState result = hardens ? CONCRETE : payload;
        settled(liquidPos, land, result, 0);
        expect(origin, AIR);
        if (!land.equals(liquidPos)) expect(liquidPos, fluid);
        if (front != null) expect(liquidPos.up(), front);
        record.accept(name, "y=" + before + "->" + firstY + " end_y=" + entity.posY + " landing=" + land
                + " flight_ticks=" + flight + " first_tick_capture=" + (flight == 1 && hardens) + " block=" + result + " drops=0");
    }

    private void skim(String name, IBlockState source, IBlockState cover, IBlockState front, boolean captured) {
        BlockPos pos = room(), origin = pos.west(2).up(2), floor = pos.east(2).down(5);
        put(floor, STONE);
        put(pos, source);
        if (cover != null) put(pos.up(), cover);
        if (front != null) put(pos.west(), front);
        EntityFallingBlock entity = spawn(origin, POWDER);
        entity.setPosition(origin.getX() + 0.5D, pos.getY() + 0.95D, pos.getZ() + 0.5D);
        entity.setNoGravity(true);
        entity.motionX = FAST;
        entity.motionY = 0D;
        Vec3d start = entity.getPositionVector();
        RayTraceResult legacy = world.rayTraceBlocks(start, start.addVector(FAST, 0D, 0D), true);
        BlockPos first = front == null ? pos : pos.west();
        require(legacy != null && first.equals(legacy.getBlockPos()), "Expected Forge full-cell first hit at " + first);
        tick.run();
        require(entity.isDead == captured && new BlockPos(entity).equals(pos.east(2)), "Wrong horizontal skim at " + pos);
        entity.setNoGravity(false);
        entity.motionX = 0D;
        int flight = finish(entity);
        settled(pos, captured ? pos : floor.up(), captured ? CONCRETE : POWDER, 0);
        if (!captured) expect(pos, source);
        if (front != null) expect(pos.west(), front);
        record.accept(name, "ray_y=" + start.y + " native_first=" + first + " target=" + pos
                + " covered=" + (cover != null) + " captured=" + captured + " flight_ticks=" + flight + " drops=0");
    }

    private void veto(IBlockState source) {
        BlockPos pos = room();
        put(pos, source);
        EntityFallingBlock entity = spawn(pos.up(2), POWDER);
        LandingVeto veto = new LandingVeto(entity, pos, source);
        HoneyConcreteProbe.registerVeto(veto);
        try {
            entity.motionY = -FAST;
            tick.run();
            require(veto.calls == 1 && entity.isDead, "Native Forge landing veto was not used");
            settled(pos, pos, source, 1);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(veto);
        }
        ItemStack drop = drops(pos).get(0).getItem();
        require(drop.getItem() == Item.getItemFromBlock(Blocks.CONCRETE_POWDER)
                && drop.getMetadata() == EnumDyeColor.ORANGE.getMetadata() && drop.getCount() == 1, "Wrong cancelled landing drop: " + drop);
        record.accept("fast/veto", "fluid_preserved=true placement_attempts=" + veto.calls + " one_orange_powder_drop=true");
    }

    public static final class LandingVeto {
        private final EntityFallingBlock entity;
        private final BlockPos pos;
        private final IBlockState source;
        private int calls;

        LandingVeto(EntityFallingBlock entity, BlockPos pos, IBlockState source) {
            this.entity = entity;
            this.pos = pos;
            this.source = source;
        }

        @SubscribeEvent
        public void veto(BlockEvent.EntityPlaceEvent event) {
            if (event.getEntity() != entity) return;
            // 2859 mayPlace constructs this event before writing, with the proposed state's snapshot.
            require(event.getPos().equals(pos) && event.getWorld().getBlockState(pos) == source,
                    "Landing veto received the wrong target: " + event.getPos());
            calls++;
            event.setCanceled(true);
        }
    }

    private EntityFallingBlock spawn(BlockPos origin, IBlockState state) {
        require(world.isAreaLoaded(origin.add(-32, -32, -32), origin.add(32, 32, 32)), "Area would use instant fall at " + origin);
        put(origin, state);
        for (int i = 0; i < 6; i++) {
            tick.run();
            List<EntityFallingBlock> entities = falls(origin);
            if (entities.isEmpty()) continue;
            require(entities.size() == 1, "Duplicate falling entities at " + origin);
            EntityFallingBlock entity = entities.get(0);
            require(entity.getBlock() == state && !entity.isDead && entity.fallTime > 0, "Expected scheduled live falling entity at " + origin);
            expect(origin, AIR);
            return entity;
        }
        throw new AssertionError("Scheduled powder did not spawn a falling entity at " + origin);
    }

    private int finish(EntityFallingBlock entity) {
        int ticks = 1; // Caller already walked the decisive first tick.
        while (!entity.isDead && ticks < 26) {
            tick.run();
            ticks++;
        }
        require(entity.isDead, "Falling entity failed to settle at " + entity.getPosition());
        return ticks;
    }

    private void settled(BlockPos room, BlockPos land, IBlockState state, int count) {
        expect(land, state);
        tick.run(); // Exercise removal on the next world update, not just the entity's isDead flag.
        require(falls(room).isEmpty() && drops(room).size() == count, "Unexpected falling entity or item drop at " + room);
        expect(land, state);
    }

    private List<EntityFallingBlock> falls(BlockPos pos) {
        return world.getEntitiesWithinAABB(EntityFallingBlock.class, bounds(pos));
    }

    private List<EntityItem> drops(BlockPos pos) {
        return world.getEntitiesWithinAABB(EntityItem.class, bounds(pos));
    }

    private static AxisAlignedBB bounds(BlockPos pos) {
        return new AxisAlignedBB(pos).grow(3D, 9D, 3D);
    }

    private BlockPos room() {
        int i = rooms++;
        BlockPos pos = new BlockPos(19 + (i % 4) * 8, 96, 18 + (i / 4) * 8);
        expect(pos, AIR);
        return pos;
    }

    private void put(BlockPos pos, IBlockState state) {
        require(world.isBlockLoaded(pos, false) && world.setBlockState(pos, state, BlockFlags.NO_OBSERVERS), "Fixture write failed at " + pos);
        expect(pos, state);
    }

    private void expect(BlockPos pos, IBlockState state) {
        IBlockState actual = world.getBlockState(pos);
        require(actual == state, "At " + pos + " expected " + state + ", got " + actual);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
