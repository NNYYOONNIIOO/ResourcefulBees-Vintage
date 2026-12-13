package com.teamresourceful.resourcefulbees.smoke.cane;

import net.minecraft.block.BlockLiquid;
import net.minecraft.block.BlockReed;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.Constants.BlockFlags;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.fluid.FFDStoredFluidStates;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static com.teamresourceful.resourcefulbees.smoke.cane.HoneyCaneProbe.QUIET;
import static com.teamresourceful.resourcefulbees.smoke.cane.HoneyCaneProbe.require;

/** Exercises the installed timing hooks, with native controls and the pinned FFD read-only matrix. */
public final class HoneyCaneTimingProbe {
    private final IBlockState AIR = Blocks.AIR.getDefaultState(), DIRT = Blocks.DIRT.getDefaultState();
    private final IBlockState REED = Blocks.REEDS.getDefaultState(), AGE_14 = REED.withProperty(BlockReed.AGE, 14);
    private final IBlockState AGE_15 = REED.withProperty(BlockReed.AGE, 15);
    private final IBlockState STONE = Blocks.STONE.getDefaultState(), WATER = Blocks.WATER.getDefaultState();
    private static final boolean ALL_FLUIDS = Boolean.getBoolean("resourcefulbees.honeyCaneSmoke.allFluids");
    private static final BlockPos SAVED_QUEUED = new BlockPos(6, 96, 6), SAVED_WAITING = new BlockPos(14, 96, 6);
    private static final BlockPos SAVED_RESCUED = new BlockPos(22, 96, 6), SAVED_NATIVE = new BlockPos(30, 96, 6);
    private static final long SAVED_TIME = 14437L;
    private final HoneyCaneProbe probe;
    private final IBlockState source, flow, disabled;

    private HoneyCaneTimingProbe(HoneyCaneProbe probe) {
        this.probe = probe;
        source = HoneyCaneProbe.honey("enabled_cane_probe_honey", true).getDefaultState();
        flow = source.withProperty(BlockFluidBase.LEVEL, 4);
        disabled = HoneyCaneProbe.honey("disabled_cane_probe_honey", false).getDefaultState();
    }

    public static void main(String[] args) {
        String phase = System.getProperty("resourcefulbees.honeyCaneSmoke.persistence", "");
        if (!phase.isEmpty()) {
            HoneyCaneProbe.runHeadless("honey-cane-persistence-" + phase + ".txt", p -> {
                HoneyCaneTimingProbe audit = new HoneyCaneTimingProbe(p);
                if ("write".equals(phase)) audit.persistenceWrite();
                else if ("read".equals(phase)) audit.persistenceRead();
                else throw new IllegalArgumentException("Unknown persistence phase: " + phase);
                return "PASS RB112 HONEY CANE PERSISTENCE " + phase;
            });
            return;
        }
        HoneyCaneProbe.runHeadless("honey-cane-timing-result.txt", p -> {
            HoneyCaneTimingProbe audit = new HoneyCaneTimingProbe(p);
            audit.timing();
            audit.snapshotAndIncarnation();
            audit.crossChunk();
            audit.growthBoundaries();
            audit.fluidLookup();
            return "PASS RB112 HONEY CANE TIMING: scoped deferred survival, native controls; FFD "
                    + (ALL_FLUIDS ? "ALL_FLUIDS" : "default WATER");
        });
    }

    private void timing() {
        BlockPos sourceLost = plant(source, AGE_14), waterLost = plant(WATER, AGE_14);
        BlockPos frostLost = plant(Blocks.FROSTED_ICE.getDefaultState(), AGE_14);
        BlockPos flowEarly = plant(flow, AGE_14), flowLate = plant(flow, AGE_14);
        BlockPos random14 = plant(flow, AGE_14), random15 = plant(source, AGE_15);
        for (BlockPos root : new BlockPos[]{sourceLost, waterLost, frostLost}) probe.useReeds(root.up(), true);
        BlockPos mixed = plant(source, AGE_14);
        probe.put(mixed.down().north(), WATER, QUIET);
        unplug(mixed);
        require(valid(mixed), "Native water still supports the mixed plot");
        probe.put(mixed.west(), STONE, BlockFlags.DEFAULT);
        probe.expect(mixed, AGE_14);
        probe.put(mixed.down().north(), AIR, BlockFlags.DEFAULT);
        probe.expect(mixed, AGE_14);

        BlockPos quietLoss = plant(source, AGE_14);
        probe.put(contact(quietLoss), AIR, QUIET);
        probe.expect(quietLoss, AGE_14);
        BlockPos newCane = plant(source, AGE_14);
        unplug(newCane);
        probe.put(newCane, AIR, QUIET);
        probe.put(contact(newCane), WATER, QUIET);
        probe.useReeds(newCane, true);
        probe.put(newCane, AGE_14, QUIET);
        unplug(newCane);

        BlockPos[] roots = {sourceLost, waterLost, frostLost, flowEarly, flowLate, random14, random15};
        for (BlockPos root : roots) unplug(root);
        long removed = probe.world.getTotalWorldTime();
        for (int tick = 0; tick < 8; tick++) {
            probe.step();
            for (BlockPos root : roots) require(probe.world.getBlockState(root).getBlock() == Blocks.REEDS
                    && !valid(root) && !pending(root), "Unexpected unsignalled removal or queue: " + root);
        }
        require(probe.world.getTotalWorldTime() == removed + 8, "Wrong no-notice interval");
        probe.record("diagonal_loss", "roots=7 8_ticks_without_notice_or_schedule=true randomTickSpeed=0");

        String observable = signature(sourceLost);
        require(observable.equals(signature(waterLost)) && observable.equals(signature(frostLost)),
                "The three matched neighborhoods must be indistinguishable");
        require(signature(quietLoss).equals(signature(newCane)) && signature(quietLoss).equals(signature(flowLate)),
                "Quiet removal or replacement leaked support provenance into local state");
        probe.record("same_inputs", "honey_water_frost_crosscheck=" + observable
                + "; quiet-write and water-grown replacement match former flow: " + signature(quietLoss));

        for (BlockPos root : new BlockPos[]{waterLost, frostLost, mixed, newCane}) {
            require(!valid(root), "Expected an unsupported native control: " + root);
            signal(root);
            probe.expect(root, AIR);
            probe.expect(root.up(), AIR);
            require(!pending(root) && !pending(root.up()), "Unexpected native survival queue");
        }

        probe.world.getGameRules().setOrCreateGameRule("doTileDrops", "true");
        long notifiedAt = probe.world.getTotalWorldTime();
        for (BlockPos root : new BlockPos[]{sourceLost, flowLate, quietLoss}) {
            signal(root);
            probe.expect(root, AGE_14);
            require(!pending(root), "Honey survival must not enter the native growth queue");
        }
        signal(sourceLost); // Duplicate direct notification at T must not add another drop or extend the delay.
        probe.expect(sourceLost.up(), REED);
        require(caneDrops(sourceLost) == 0, "Dropped cane before the due tick");
        probe.put(contact(flowEarly), flow, QUIET);
        signal(flowEarly);
        probe.expect(flowEarly, AGE_14);
        probe.put(contact(flowLate), flow, QUIET);
        probe.step();
        require(probe.world.getTotalWorldTime() == notifiedAt + 1, "Wrong survival tick");
        probe.expect(sourceLost, AIR);
        probe.expect(sourceLost.up(), REED);
        require(caneDrops(sourceLost) == 1, "Expected one due root drop");
        probe.expect(quietLoss, AIR);
        probe.expect(flowEarly, AGE_14);
        probe.expect(flowLate, AGE_14);
        probe.step();
        probe.expect(sourceLost.up(), AIR);
        require(caneDrops(sourceLost) == 2, "Expected one more drop from the upper stem");
        probe.put(contact(sourceLost), WATER, QUIET);
        probe.expect(sourceLost, AIR);
        probe.world.getGameRules().setOrCreateGameRule("doTileDrops", "false");
        probe.record("direct_loss", "unsupported_honey_present_T, root_drop_T+1, stem_drop_T+2, exactly_two_drops"
                + " flowing_refill_before_due_preserved_age=true native_and_replanted_immediate=true");

        for (BlockPos root : new BlockPos[]{random14, random15}) {
            IBlockState old = probe.world.getBlockState(root);
            // Direct witness through the genuine random callback; not a claim about selection rates.
            Blocks.REEDS.randomTick(probe.world, root, old, probe.world.rand);
        }
        probe.expect(random14, AGE_15);
        probe.expect(random14.up(), AIR);
        probe.expect(random15, REED);
        probe.expect(random15.up(), REED);
        probe.step();
        probe.expect(random14, AGE_15); // Age 14 -> 15 alone must not queue a check.
        probe.expect(random15, AIR);
        probe.expect(random15.up(), REED);
        probe.step();
        probe.expect(random15.up(), AIR);
        probe.record("random_ticks", "unsupported_14_advances_without_survival_check=true"
                + " unsupported_15_grows_then_root_and_top_remove_on_separate_ticks=true");

        BlockPos savedWithWater = plant(source, AGE_15);
        unplug(savedWithWater);
        signal(savedWithWater);
        probe.put(contact(savedWithWater), WATER, QUIET);
        probe.step();
        probe.expect(savedWithWater, AGE_15);
        probe.expect(savedWithWater.up(), AIR);
        unplug(savedWithWater);
        signal(savedWithWater);
        probe.expect(savedWithWater, AIR);
        probe.record("rescue", "water_before_due_no_age_or_growth=true later_water_loss_is_immediate=true");

        BlockPos due = plant(source, AGE_15);
        unplug(due);
        // This is deliberately a *manual* same-block schedule to disprove using it as a survival-only tick.
        probe.world.scheduleUpdate(due, Blocks.REEDS, 1);
        require(pending(due), "No scheduled counterexample");
        probe.put(contact(due), WATER, QUIET);
        probe.step();
        probe.expect(due, REED);
        probe.expect(due.up(), REED);
        require(!pending(due), "Manual scheduled tick not consumed at T+1");
        probe.record("naive_schedule", "delay=1 rescue=water randomTickSpeed=0 initial_age=15 result=grew_top_reset_age_0");
    }

    private void snapshotAndIncarnation() {
        BlockPos root = plant(source, AGE_14);
        BlockPos donor = contact(root);
        // Exercise Forge's normal World capture/restore path, including the restore flag read by the hook.
        probe.world.captureBlockSnapshots = true;
        probe.put(donor, WATER, QUIET);
        probe.put(root, AIR, QUIET);
        probe.world.captureBlockSnapshots = false;
        List<BlockSnapshot> snapshots = new ArrayList<>(probe.world.capturedBlockSnapshots);
        probe.world.capturedBlockSnapshots.clear();
        require(snapshots.size() == 2, "Expected native snapshots for donor and cane");
        probe.world.restoringBlockSnapshots = true;
        try {
            for (int i = snapshots.size() - 1; i >= 0; i--) require(snapshots.get(i).restore(true, false), "Snapshot restore failed");
        } finally {
            probe.world.restoringBlockSnapshots = false;
        }
        probe.expect(root, AGE_14);
        probe.expect(donor, source);
        unplug(root);
        signal(root);
        probe.expect(root, AGE_14);
        probe.step();
        probe.expect(root, AIR);

        BlockPos replaced = plant(source, AGE_15);
        unplug(replaced);
        signal(replaced);
        probe.put(replaced, AIR, QUIET);
        probe.put(contact(replaced), WATER, QUIET);
        probe.useReeds(replaced, true);
        unplug(replaced);
        probe.step();
        probe.expect(replaced, REED); // The previous cane's queued check cannot run on this one.
        signal(replaced);
        probe.expect(replaced, AIR);
        probe.record("snapshot_and_incarnation", "canceled_replacement_preserved_honey_origin=true pending_did_not_cross_replant=true");

        BlockPos donors = plant(source, AGE_14);
        probe.put(donors.down().north(), flow, QUIET);
        unplug(donors);
        signal(donors);
        probe.step();
        probe.expect(donors, AGE_14);
        probe.put(donors.down().north(), AIR, QUIET);
        signal(donors);
        probe.expect(donors, AGE_14);
        probe.step();
        probe.expect(donors, AIR);
        BlockPos soilLoss = plant(source, AGE_14);
        probe.put(soilLoss.down(), STONE, BlockFlags.DEFAULT);
        probe.expect(soilLoss, AGE_14);
        probe.step();
        probe.expect(soilLoss, AIR);
        probe.record("other_support_writes", "last_of_two_donors_arms_delay=true losing_soil_notifies_and_defers=true");
    }

    private void crossChunk() {
        ChunkProviderServer chunks = probe.world.getChunkProvider();
        BlockPos root = new BlockPos(319, 96, 312);
        int cx = root.getX() >> 4, cz = root.getZ() >> 4;
        Chunk body = chunks.provideChunk(cx, cz);
        Chunk wet = chunks.provideChunk(cx + 1, cz);
        BlockPos donor = contact(root);
        probe.put(root.down(), DIRT, QUIET);
        probe.put(donor, source, QUIET);
        probe.useReeds(root, true);
        probe.put(root, AGE_14, QUIET);
        chunks.queueUnload(body);
        chunks.tick();
        require(chunks.getLoadedChunk(cx, cz) == null, "Cross-chunk root did not unload");
        probe.put(donor, AIR, QUIET);
        require(chunks.getLoadedChunk(cx, cz) == null, "Support loss force-loaded the root's chunk");
        // Forge writes unloaded chunks asynchronously. Require the saved chunk, not a regenerated one.
        probe.world.flush();
        require(chunks.loadChunk(cx, cz) != null, "Cross-chunk root was not saved");
        probe.expect(root, AGE_14);
        signal(root);
        probe.expect(root, AGE_14);
        chunks.queueUnload(wet);
        chunks.tick();
        require(chunks.getLoadedChunk(cx + 1, cz) == null, "Cross-chunk contact did not unload");
        probe.step();
        require(chunks.getLoadedChunk(cx + 1, cz) == null, "Due check force-loaded the donor's chunk");
        probe.expect(root, AGE_14);
        probe.world.flush();
        require(chunks.loadChunk(cx + 1, cz) != null, "Cross-chunk donor was not saved");
        probe.step();
        probe.expect(root, AIR);
        probe.record("cross_chunk", "unloaded_root_kept_origin=true due_waited_for_donor_without_loading_it=true");
    }

    private void growthBoundaries() {
        BlockPos three = plant(source, AGE_15);
        probe.useReeds(three.up(), true);
        probe.useReeds(three.up(2), true);
        probe.put(three.up(2), AGE_15, QUIET);
        unplug(three);
        Blocks.REEDS.randomTick(probe.world, three.up(2), AGE_15, probe.world.rand);
        probe.expect(three.up(2), AGE_15);
        probe.expect(three.up(3), AIR);
        signal(three);
        for (int y = 0; y < 3; y++) {
            probe.step();
            probe.expect(three.up(y), AIR);
            if (y < 2) require(probe.world.getBlockState(three.up(y + 1)).getBlock() == Blocks.REEDS,
                    "Cane chain dropped more than one stalk per tick");
        }
        BlockPos blocked = plant(flow, AGE_15);
        probe.put(blocked.up(), STONE, QUIET);
        unplug(blocked);
        Blocks.REEDS.randomTick(probe.world, blocked, AGE_15, probe.world.rand);
        probe.expect(blocked, AGE_15);
        probe.expect(blocked.up(), STONE);
        probe.step();
        probe.expect(blocked, AGE_15);
        probe.record("growth_boundaries", "height_three_and_blocked_top=true three_tier_survival_cascade=true");
    }

    private void persistenceWrite() {
        probe.world.getWorldInfo().setWorldTotalTime(SAVED_TIME);
        require(plant(source, AGE_14).equals(SAVED_QUEUED) && plant(flow, AGE_14).equals(SAVED_WAITING)
                && plant(source, AGE_15).equals(SAVED_RESCUED) && plant(WATER, AGE_14).equals(SAVED_NATIVE), "Unexpected test coordinates");
        probe.useReeds(SAVED_QUEUED.up(), true);
        for (BlockPos root : new BlockPos[]{SAVED_QUEUED, SAVED_WAITING, SAVED_RESCUED, SAVED_NATIVE}) unplug(root);
        signal(SAVED_QUEUED);
        signal(SAVED_RESCUED);
        probe.put(contact(SAVED_RESCUED), WATER, QUIET);
        probe.expect(SAVED_QUEUED, AGE_14);
        probe.expect(SAVED_RESCUED, AGE_15);
        probe.save();
        probe.record("write", "persisted_unsupported_notified, unsupported_unnotified, rescued_notified, native_unnotified");
    }

    private void persistenceRead() {
        require(probe.world.getTotalWorldTime() == SAVED_TIME, "Wrong disk clock at reopen");
        probe.expect(SAVED_QUEUED, AGE_14);
        probe.expect(SAVED_QUEUED.up(), REED);
        probe.expect(SAVED_WAITING, AGE_14);
        probe.expect(SAVED_RESCUED, AGE_15);
        probe.expect(SAVED_NATIVE, AGE_14);
        probe.step();
        require(probe.world.getTotalWorldTime() == SAVED_TIME + 1, "Wrong first tick after reopen");
        probe.expect(SAVED_QUEUED, AIR);
        probe.expect(SAVED_QUEUED.up(), REED);
        probe.expect(SAVED_WAITING, AGE_14);
        probe.expect(SAVED_RESCUED, AGE_15);
        probe.expect(SAVED_RESCUED.up(), AIR);
        signal(SAVED_NATIVE);
        probe.expect(SAVED_NATIVE, AIR);
        signal(SAVED_WAITING);
        probe.expect(SAVED_WAITING, AGE_14);
        probe.step();
        probe.expect(SAVED_QUEUED.up(), AIR);
        probe.expect(SAVED_WAITING, AIR);
        probe.record("read", "original_due_tick_and_chain=true unnotified_honey_provenance=true rescued_age=true native_unchanged=true");
    }

    private void signal(BlockPos root) {
        BlockPos neighbor = root.west();
        probe.put(neighbor, probe.world.isAirBlock(neighbor) ? STONE : AIR, BlockFlags.DEFAULT);
    }

    private int caneDrops(BlockPos root) {
        return probe.world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(root).grow(2, 4, 2)).stream()
                .filter(item -> item.getItem().getItem() == Items.REEDS)
                .mapToInt(item -> item.getItem().getCount()).sum();
    }

    private void fluidLookup() {
        BlockPos root = probe.room(DIRT), pos = contact(root);
        IBlockState slab = Blocks.WOODEN_SLAB.getDefaultState();
        probe.put(pos, slab, QUIET);
        require(!valid(root), "Dry slab cannot support reed");
        fluid("dry_slab", pos, null, false, AIR, false);
        require(WaterloggedBlockApi.setContainedFluid(probe.world, pos, slab, FluidRegistry.WATER, QUIET),
                "Pinned FFD refused waterlogging a wooden slab");
        IBlockState host = probe.world.getBlockState(pos);
        require(host.getMaterial() != Material.WATER && WaterloggedBlockApi.isWaterlogged(host) && !valid(root),
                "Unexpected effect of FFD waterlogging on the existing cane rule");
        fluid("waterlogged_wooden_slab", pos, FluidRegistry.WATER, true, WATER, true);

        BlockPos honeyRoot = probe.room(DIRT), honeyPos = contact(honeyRoot);
        probe.put(honeyPos, slab, QUIET);
        Fluid honey = WaterloggedBlockApi.getFluidForBlock(source.getBlock());
        require(honey != null && honey.getBlock() == source.getBlock(), "Wrong registered honey fluid");
        boolean filled = WaterloggedBlockApi.setContainedFluid(probe.world, honeyPos, slab, honey, QUIET);
        require(filled == ALL_FLUIDS && !valid(honeyRoot), "Wrong pinned FFD fluid scope or cane support");
        fluid(ALL_FLUIDS ? "honey_logged_slab" : "default_scope_rejected_honey", honeyPos,
                ALL_FLUIDS ? honey : null, ALL_FLUIDS, ALL_FLUIDS ? source : AIR, ALL_FLUIDS);
        if (ALL_FLUIDS) {
            BlockPos dryHoneyRoot = probe.room(DIRT), dryHoneyPos = contact(dryHoneyRoot);
            probe.put(dryHoneyPos, slab, QUIET);
            Fluid dryHoney = WaterloggedBlockApi.getFluidForBlock(disabled.getBlock());
            require(WaterloggedBlockApi.setContainedFluid(probe.world, dryHoneyPos, slab, dryHoney, QUIET), "Missing dry honey control");
            fluid("disabled_honey_logged_slab", dryHoneyPos, dryHoney, true, disabled, true);
            require(!valid(dryHoneyRoot), "Disabled contained honey must not be treated as water");
        }

        BlockPos direct = probe.room(DIRT), directPos = contact(direct);
        int[] levels = {0, 1, 4, 7, 8, 15};
        for (int raw : levels) {
            IBlockState state = raw == 0 ? WATER : Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, raw);
            probe.put(directPos, state, QUIET);
            require(valid(direct), "Native water rule changed for raw " + raw);
            fluid("open_water_LEVEL_" + raw, directPos, FluidRegistry.WATER, raw == 0, state, true);
        }
        for (IBlockState liquid : new IBlockState[]{source, flow}) {
            probe.put(directPos, liquid, QUIET);
            require(valid(direct), "Opt-in honey placement regressed");
            fluid("open_honey_LEVEL_" + liquid.getValue(BlockFluidBase.LEVEL), directPos, honey, liquid == source, liquid, false);
        }
        probe.put(directPos, Blocks.FROSTED_ICE.getDefaultState(), QUIET);
        require(valid(direct), "Frost support regressed");
        fluid("frosted_ice", directPos, null, false, AIR, false);

        // Seed the state FFD's storage path can express; not a public placement or natural spread test.
        BlockPos storedRoot = probe.room(DIRT), stored = contact(storedRoot);
        probe.put(stored, slab, QUIET);
        IBlockState flowing = Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 4);
        FFDStoredFluidStates.set(probe.world, stored, flowing);
        probe.expect(stored, slab);
        fluid("seeded_FFD_stored_water_flow", stored, FluidRegistry.WATER, false, flowing, false);
        require(!valid(storedRoot), "Stored-water mapping must not be enabled by this audit");
        FFDStoredFluidStates.remove(probe.world, stored);
        fluid("cleared_FFD_stored_water_flow", stored, null, false, AIR, false);
    }

    private void fluid(String label, BlockPos pos, Fluid expected, boolean expectedSource, IBlockState liquid, boolean stateOnlyWater) {
        World world = probe.world;
        IBlockState host = world.getBlockState(pos);
        Fluid contained = WaterloggedBlockApi.getContainedFluid(world, pos);
        boolean water = WaterloggedBlockApi.containsWater(world, pos);
        Fluid source = WaterloggedBlockApi.getSourceFluid(world, pos);
        IBlockState restored = WaterloggedBlockApi.getFluidState(world, pos);
        boolean stateWater = WaterloggedBlockApi.containsWater(host);
        require(contained == expected && water == (expected == FluidRegistry.WATER)
                && (expectedSource ? source == expected : source == null) && restored == liquid && stateWater == stateOnlyWater,
                "Wrong FFD projection " + label + ": host=" + host + " fluid=" + contained + " source=" + source
                        + " restored=" + restored + " state-only water=" + stateWater);
        probe.record("ffd/" + label, "host=" + host + " containsWater(world,pos)=" + water + " containsWater(state)=" + stateWater
                + " fluid=" + (contained == null ? "none" : contained.getName()) + " source=" + (source != null) + " fluid_state=" + restored);
    }

    private BlockPos plant(IBlockState support, IBlockState age) {
        BlockPos root = probe.room(DIRT);
        probe.put(contact(root), support, QUIET);
        probe.useReeds(root, true);
        probe.put(root, age, QUIET);
        return root;
    }

    private void unplug(BlockPos root) {
        probe.put(contact(root), AIR, BlockFlags.DEFAULT);
        require(probe.world.getBlockState(root).getBlock() == Blocks.REEDS && !pending(root), "Diagonal loss unexpectedly reached cane");
    }

    private boolean valid(BlockPos root) { return Blocks.REEDS.canBlockStay(probe.world, root); }
    private boolean pending(BlockPos pos) { return probe.world.isUpdateScheduled(pos, Blocks.REEDS); }
    private static BlockPos contact(BlockPos root) { return root.down().east(); }

    private String signature(BlockPos root) {
        List<IBlockState> states = new ArrayList<>();
        states.add(probe.world.getBlockState(root.down()));
        states.add(probe.world.getBlockState(root));
        states.add(probe.world.getBlockState(root.up()));
        for (EnumFacing side : EnumFacing.Plane.HORIZONTAL) states.add(probe.world.getBlockState(root.down().offset(side)));
        return states.stream().map(Object::toString).collect(Collectors.joining("/")) + " stay=" + valid(root) + " pending=" + pending(root);
    }
}
