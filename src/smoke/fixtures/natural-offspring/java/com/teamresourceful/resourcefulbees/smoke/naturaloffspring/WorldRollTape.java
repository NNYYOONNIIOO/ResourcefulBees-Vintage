package com.teamresourceful.resourcefulbees.smoke.naturaloffspring;

import net.minecraft.world.World;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Random;
import java.util.function.BiConsumer;

/** Forces the hatch roll in the scoped callback; optionally observes its particle draws. */
final class WorldRollTape extends Random {
    private static final long serialVersionUID = 1L;
    private static final Field WORLD_RANDOM = ReflectionHelper.findField(World.class, "rand", "field_73012_v");
    private static final String BREED_GOAL = "com.teamresourceful.resourcefulbees.entity.BeeBreedGoal";

    private final Random original;
    private final Thread owner = Thread.currentThread();
    private final float forced;
    private final List<Double> draws;
    private BiConsumer<String, Double> observer;

    private WorldRollTape(Random original, float forced, List<Double> draws) {
        super(0L);
        this.original = original;
        this.forced = forced;
        this.draws = draws;
    }

    static WorldRollTape install(World world, float forced, List<Double> draws) {
        if (world.rand instanceof WorldRollTape) throw new IllegalStateException("Nested world RNG probe");
        WorldRollTape tape = new WorldRollTape(world.rand, forced, draws);
        write(world, tape);
        if (world.rand != tape) {
            write(world, tape.original);
            throw new IllegalStateException("Live world RNG was not intercepted");
        }
        return tape;
    }

    static void observeBreedDraws(World world, BiConsumer<String, Double> observer) {
        if (!(world.rand instanceof WorldRollTape)) throw new IllegalStateException("No active hatch roll scope");
        WorldRollTape tape = (WorldRollTape) world.rand;
        if (Thread.currentThread() != tape.owner || tape.observer != null) {
            throw new IllegalStateException("Unexpected particle observer for the active hatch roll scope");
        }
        tape.observer = observer;
    }

    // Call directly from an overridden Random draw. Exclude sound/packet dispatch and other RNG
    // activity under breed(), and do not count the delegate's internal Gaussian draws as nextDouble.
    static boolean calledDirectlyByBreed(Thread owner) {
        if (Thread.currentThread() != owner) return false;
        StackTraceElement[] stack = owner.getStackTrace(); // getStackTrace, this helper, Random override, caller
        return stack.length > 3 && BREED_GOAL.equals(stack[3].getClassName()) && "breed".equals(stack[3].getMethodName());
    }

    void restore(World world) {
        if (world.rand != this) throw new IllegalStateException("World random replaced during probe callback");
        write(world, original);
        if (world.rand != original) throw new IllegalStateException("World RNG was not restored");
    }

    private static void write(World world, Random random) {
        try {
            WORLD_RANDOM.set(world, random);
        } catch (IllegalAccessException error) {
            throw new IllegalStateException("Unable to set world random for the optional callback fixture", error);
        }
    }

    @Override public float nextFloat() {
        float natural = original.nextFloat();
        if (Thread.currentThread() == owner) {
            for (StackTraceElement frame : owner.getStackTrace()) {
                if (EventBus.class.getName().equals(frame.getClassName())) return natural;
                if (BREED_GOAL.equals(frame.getClassName())) {
                    // Only the first targeted draw is replaced; extra draws are recorded and fail the gate.
                    float measured = draws.isEmpty() ? forced : natural;
                    draws.add((double) measured);
                    if (observer != null) observer.accept("float", (double) measured);
                    return measured;
                }
            }
        }
        return natural;
    }

    @Override protected int next(int bits) { return original.nextInt() >>> (32 - bits); }
    @Override public void nextBytes(byte[] bytes) { original.nextBytes(bytes); }
    @Override public int nextInt() { return original.nextInt(); }
    @Override public int nextInt(int bound) { return original.nextInt(bound); }
    @Override public long nextLong() { return original.nextLong(); }
    @Override public boolean nextBoolean() { return original.nextBoolean(); }
    @Override public double nextDouble() {
        double value = original.nextDouble();
        if (observer != null && calledDirectlyByBreed(owner)) observer.accept("double", value);
        return value;
    }

    @Override public double nextGaussian() {
        double value = original.nextGaussian();
        if (observer != null && calledDirectlyByBreed(owner)) observer.accept("gaussian", value);
        return value;
    }
}
