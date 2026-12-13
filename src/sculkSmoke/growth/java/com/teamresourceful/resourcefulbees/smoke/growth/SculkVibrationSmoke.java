package com.teamresourceful.resourcefulbees.smoke.growth;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.PlaySoundAtEntityEvent;
import net.minecraftforge.event.world.NoteBlockEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.block.BlockSculkSensor;
import xy177.farmersfuturedelight.common.block.BlockSculkSensor.Phase;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDSounds;
import xy177.farmersfuturedelight.common.tile.TileEntitySculkSensor;
import xy177.farmersfuturedelight.common.vibration.FFDVibrations;

import java.util.UUID;

/** Observes normal FFD tile registration, vibration travel, redstone and sound in a loaded world. */
public final class SculkVibrationSmoke implements FFDVibrations.Receiver {
    private static final int SENSOR_RADIUS = 8;
    private static final int STEP_FREQUENCY = 1, NOTE_FREQUENCY = 10;
    private static final int WET_TRAVEL = 4, WET_POWER = 8, DRY_TRAVEL = 5, DRY_POWER = 6;
    private static final int ACTIVE_TICKS = 30, COOLDOWN_TICKS = 10;

    private final WorldServer world;
    private final BlockPos dry, note;
    private UUID steppingBee;
    private int beeSteps, notes, spreadSounds, clicks, clickStops;

    private SculkVibrationSmoke(WorldServer world, BlockPos dry, BlockPos note) {
        this.world = world;
        this.dry = dry;
        this.note = note;
    }

    static void verify(WorldServer world, BlockPos wet, Runnable growWetSensor) {
        // Outside the six-block growth fixture and inside the eight-block sensor radius.
        BlockPos dry = wet.north(7);
        world.getChunkFromBlockCoords(dry);
        require(world.isAirBlock(dry) && world.setBlockState(dry, FFDBlocks.SCULK_SENSOR.getDefaultState(), 3),
                "Could not place the dry control at " + dry);
        TileEntitySculkSensor dryTile = sensorAt(world, dry);
        check(world, dryTile, false, Phase.INACTIVE, 0, false, false);

        BlockPos note = wet.add(3, 0, -3); // Distances sqrt(18) (wet) and 5 (dry).
        SculkVibrationSmoke witness = new SculkVibrationSmoke(world, dry, note);
        witness.registerForgeListeners();
        try {
            // A busy native candidate slot can hide a second event. Observe dispatch beside the
            // dry tile only while the real bee pollinates, converts substrate and grows the sensor.
            FFDVibrations.track(world, witness);
            try {
                growWetSensor.run();
            } finally {
                FFDVibrations.untrack(world, witness);
            }
            TileEntitySculkSensor wetTile = sensorAt(world, wet);
            int spread = witness.spreadSounds;
            require(spread > 0, "The wet growth lane did not emit a spread sound");
            require(witness.beeSteps > 0, "No native bee step reached the growth observer");
            witness.checkBeeCandidate(dryTile, false);
            witness.checkBeeCandidate(wetTile, true);

            // checkGrowth removed the bee. Let tile ticking drain the real movement pulse; do
            // not clear a candidate by hand, replace either sensor, or reuse its sound counts.
            for (int elapsed = 0; elapsed < SENSOR_RADIUS + ACTIVE_TICKS + COOLDOWN_TICKS; ++elapsed) tick(world);
            check(world, dryTile, false, Phase.INACTIVE, 0, false, false);
            check(world, wetTile, true, Phase.INACTIVE, 0, false, false);
            require(witness.clicks == 1 && witness.clickStops == 1,
                    "Expected one dry step pulse before the note: " + witness.clicks + "/" + witness.clickStops);
            witness.clicks = witness.clickStops = 0;

            require(world.isAirBlock(note) && world.isAirBlock(note.down()) && world.isAirBlock(note.up())
                            && world.setBlockState(note, Blocks.NOTEBLOCK.getDefaultState(), 3)
                            && world.setBlockState(note.down(), Blocks.REDSTONE_BLOCK.getDefaultState(), 3),
                    "Could not power the native note block at " + note);
            for (int elapsed = 0; elapsed <= DRY_TRAVEL + ACTIVE_TICKS + COOLDOWN_TICKS; ++elapsed) {
                tick(world);
                checkPulse(world, wetTile, true, elapsed, WET_TRAVEL, WET_POWER);
                checkPulse(world, dryTile, false, elapsed, DRY_TRAVEL, DRY_POWER);
                require(witness.notes == 1 && witness.clicks == (elapsed >= DRY_TRAVEL ? 1 : 0)
                                && witness.clickStops == (elapsed >= DRY_TRAVEL + ACTIVE_TICKS + COOLDOWN_TICKS ? 1 : 0),
                        "Unexpected note or sensor click at +" + elapsed + ": " + witness.notes + "/"
                                + witness.clicks + "/" + witness.clickStops);
            }
            SculkGrowthEvidence.note("growth", "native-vibration: bee steps=%s frequency=%s drained; "
                            + "spread sounds=%s, no spread signal; note count=%s frequency=%s; "
                            + "wet arrival=+%s power=%s; dry arrival=+%s power=%s; "
                            + "active %s cooldown %s; clicking start/stop=%s/%s (dry only)",
                    witness.beeSteps, STEP_FREQUENCY, spread, witness.notes, NOTE_FREQUENCY,
                    WET_TRAVEL, WET_POWER, DRY_TRAVEL, DRY_POWER, ACTIVE_TICKS, COOLDOWN_TICKS,
                    witness.clicks, witness.clickStops);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(witness);
        }
    }

    private void registerForgeListeners() {
        Loader loader = Loader.instance();
        ModContainer owner = loader.getIndexedModList().get(ResourcefulBees.MOD_ID);
        require(owner != null, "Resourceful Bees is not loaded");
        ModContainer previous = loader.activeModContainer();
        loader.setActiveModContainer(owner);
        try {
            MinecraftForge.EVENT_BUS.register(this);
        } finally {
            loader.setActiveModContainer(previous);
        }
    }

    @Override public BlockPos vibrationPosition() { return dry; }
    @Override public int vibrationRadius() { return SENSOR_RADIUS; }

    @Override public boolean accepts(FFDVibrations.Event event, int frequency, BlockPos origin, Entity source) {
        return true; // No phase/queue filter; do not mask a vibration behind a bee step.
    }

    @Override public void offer(FFDVibrations.Event event, int frequency, Vec3d origin, Entity source, float distance, long tick) {
        require(event == FFDVibrations.Event.STEP && frequency == STEP_FREQUENCY && source instanceof EntityResourcefulBee,
                "Unexpected growth vibration at tick " + tick + ": " + event + "/" + frequency + " from " + origin);
        UUID id = source.getUniqueID();
        require(steppingBee == null || steppingBee.equals(id), "More than one bee at the wet growth site");
        steppingBee = id;
        ++beeSteps;
    }

    private void checkBeeCandidate(TileEntitySculkSensor sensor, boolean wet) {
        NBTTagCompound data = sensor.writeToNBT(new NBTTagCompound());
        boolean queued = data.hasKey("Candidate");
        require(wet || queued, "The dry tile never queued the observed bee step");
        check(world, sensor, wet, Phase.INACTIVE, 0, queued, false);
        if (queued) {
            NBTTagCompound signal = data.getCompoundTag("Candidate");
            require(signal.getInteger("Frequency") == STEP_FREQUENCY && signal.hasUniqueId("Source")
                            && steppingBee.equals(signal.getUniqueId("Source")),
                    "Native sensor did not queue the observed bee's step: " + signal);
        }
    }

    @SubscribeEvent public void onNote(NoteBlockEvent.Play event) {
        if (event.getWorld() == world && event.getPos().equals(note)) ++notes;
    }

    @SubscribeEvent public void onSound(PlaySoundAtEntityEvent event) {
        // The level and tile sounds use World.playSound(null, pos, ...).
        if (event.getEntity() != null) return;
        SoundEvent sound = event.getSound();
        if (sound == FFDSounds.SCULK_SPREAD) ++spreadSounds;
        if (sound == FFDSounds.SCULK_SENSOR_CLICKING) ++clicks;
        if (sound == FFDSounds.SCULK_SENSOR_CLICKING_STOP) ++clickStops;
    }

    private static void tick(WorldServer world) {
        world.tick(); // Handles the redstone note's queued block event.
        world.resetUpdateEntityTick(); // Headless world has no player to keep tile ticks awake.
        world.updateEntities();
    }

    private static void checkPulse(WorldServer world, TileEntitySculkSensor sensor, boolean wet,
                                   int elapsed, int travel, int power) {
        int age = elapsed - travel;
        Phase expected = Phase.INACTIVE;
        if (age >= 0 && age < ACTIVE_TICKS) expected = Phase.ACTIVE;
        if (age >= ACTIVE_TICKS && age < ACTIVE_TICKS + COOLDOWN_TICKS) expected = Phase.COOLDOWN;
        check(world, sensor, wet, expected, expected == Phase.ACTIVE ? power : 0, elapsed == 0,
                elapsed > 0 && elapsed < travel);
    }

    private static TileEntitySculkSensor sensorAt(WorldServer world, BlockPos pos) {
        TileEntity tile = world.getTileEntity(pos);
        require(world.getBlockState(pos).getBlock() == FFDBlocks.SCULK_SENSOR
                        && tile != null && tile.getClass() == TileEntitySculkSensor.class,
                "Expected the native FFD sensor and tile at " + pos);
        return (TileEntitySculkSensor) tile;
    }

    private static void check(WorldServer world, TileEntitySculkSensor sensor, boolean wet, Phase phase, int power,
                              boolean candidate, boolean travelling) {
        BlockPos pos = sensor.getPos();
        IBlockState state = world.getBlockState(pos);
        NBTTagCompound data = sensor.writeToNBT(new NBTTagCompound());
        int frequency = phase == Phase.ACTIVE ? NOTE_FREQUENCY : 0;
        require(world.getTileEntity(pos) == sensor && state.getBlock() == FFDBlocks.SCULK_SENSOR
                        && state.getValue(BlockSculkSensor.PHASE) == phase
                        && state.getWeakPower(world, pos, EnumFacing.UP) == power
                        && state.getComparatorInputOverride(world, pos) == frequency
                        && WaterloggedBlockApi.isWaterlogged(world, pos) == wet
                        && WaterloggedBlockApi.isWaterSource(world, pos) == wet
                        && data.hasKey("Candidate") == candidate && data.hasKey("Travelling") == travelling,
                "Sensor at " + pos + " expected " + phase + ", power=" + power + ", frequency=" + frequency
                        + ", queued=" + candidate + ", travelling=" + travelling + ", wet=" + wet + ": " + state + " " + data);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
