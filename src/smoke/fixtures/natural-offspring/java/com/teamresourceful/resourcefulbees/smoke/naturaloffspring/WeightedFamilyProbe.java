package com.teamresourceful.resourcefulbees.smoke.naturaloffspring;

import com.teamresourceful.resourcefulbees.data.BeeFamilies;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityAgeable;
import net.minecraft.entity.EntityList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Reads the startup-built registry, then scripts only the real weighted selection's nextDouble. */
final class WeightedFamilyProbe implements AutoCloseable {
    static final String A = "offspring_01_parent_a_bee", B = "offspring_02_parent_b_bee", OTHER = "offspring_03_other_bee";
    private static final Field ENTITY_RANDOM = ReflectionHelper.findField(Entity.class, "rand", "field_70146_Z");
    private static final String SELECTOR = BeeFamilies.class.getName();
    final Observation observation = new Observation();
    private final Object pool;
    private final Field poolRandom;
    private final Random initialPoolRandom;
    private final Random probePoolRandom;
    private EntityResourcefulBee actor;
    private Random initialActorRandom;
    private String label;
    private double value;

    WeightedFamilyProbe() {
        BeeFamilies families = BeeContent.families();
        ResourceLocation a = PortContent.id(A), b = PortContent.id(B), other = PortContent.id(OTHER);
        Map<?, ?> loaded = (Map<?, ?>) read(field(BeeFamilies.class, "pairs"), families);
        pool = loaded.get(Arrays.asList(a, b));
        check(pool != null && families.canBreed(a, b) && families.canBreed(b, a), "Both parent orders must be registered");
        observation.reversedSameKey = true;
        observation.unrelatedKey = families.canBreed(a, other);
        Object zeroOnly = loaded.get(Arrays.asList(other, other));
        observation.zeroKey = families.canBreed(other, other);
        observation.zeroEntries = zeroOnly == null ? null : buckets(zeroOnly).size();
        observation.buckets.addAll(buckets(pool));

        if (pool instanceof List<?>) {
            // An exact negative control for the release that draws from the initiating entity.
            poolRandom = null;
            initialPoolRandom = probePoolRandom = null;
            observation.poolKind = "legacy-list";
        } else {
            observation.poolKind = "pair-random";
            poolRandom = field(pool.getClass(), "random");
            initialPoolRandom = (Random) read(poolRandom, pool);
            Object aa = loaded.get(Arrays.asList(a, a)), bb = loaded.get(Arrays.asList(b, b));
            check(aa != null && bb != null && aa != bb && aa != pool && bb != pool, "Missing independent self-family pools");
            Object aaRandom = read(poolRandom, aa), bbRandom = read(poolRandom, bb);
            observation.independentRandoms = initialPoolRandom != aaRandom && initialPoolRandom != bbRandom && aaRandom != bbRandom;
            observation.javaRandom = initialPoolRandom.getClass() == Random.class;
            probePoolRandom = new SelectionTape(initialPoolRandom, "pair");
            write(poolRandom, pool, probePoolRandom);
        }
    }

    void observeGeneric(EntityResourcefulBee a, EntityResourcefulBee b) {
        // Keep this relative order in the receipt; ordinary calls are made before all natural attempts.
        observation.generic.add(genericCall("generic_a", a, b));
        observation.generic.add(genericCall("generic_b", b, a));
    }

    private GenericCall genericCall(String tag, EntityResourcefulBee from, EntityResourcefulBee to) {
        begin(tag, 0.25D, from);
        try {
            EntityAgeable child = ((EntityAgeable) from).createChild(to);
            boolean fresh = child != null && child != from && child != to && child.world == from.world
                    && child.isEntityAlive() && from.world.getEntityByID(child.getEntityId()) == null;
            return new GenericCall(tag, child == null ? null : String.valueOf(EntityList.getKey(child)), fresh);
        } finally {
            end();
        }
    }

    void begin(String caseName, double roll, EntityResourcefulBee initiator) {
        check(label == null && actor == null, "Weighted observation already active");
        label = caseName;
        value = roll;
        actor = initiator;
        initialActorRandom = initiator.getRNG();
        check(initialActorRandom == read(ENTITY_RANDOM, initiator), "Actor's getRNG is not the inherited Entity random");
        write(ENTITY_RANDOM, actor, new SelectionTape(initialActorRandom, "initiator"));
    }

    int drawsInCase() {
        return (int) observation.draws.stream().filter(draw -> draw.label.equals(label)).count();
    }

    void end() {
        if (actor != null) write(ENTITY_RANDOM, actor, initialActorRandom);
        actor = null;
        initialActorRandom = null;
        label = null;
    }

    @Override public void close() {
        end();
        if (poolRandom != null && read(poolRandom, pool) == probePoolRandom) write(poolRandom, pool, initialPoolRandom);
    }

    private static List<Bucket> buckets(Object pool) {
        List<Bucket> view = new ArrayList<>();
        if (pool instanceof List<?>) {
            // Read, don't replace, the pre-fix candidate list. Record its implied bucket order.
            double total = 0D;
            for (Object child : (List<?>) pool) {
                total += (Double) read(field(child.getClass(), "weight"), child);
                view.add(new Bucket(total, ((BeeFamilies.Offspring) child).definition().id().toString()));
            }
        } else {
            Map<?, ?> cutoffs = (Map<?, ?>) read(field(pool.getClass(), "cutoffs"), pool);
            for (Map.Entry<?, ?> entry : cutoffs.entrySet()) {
                view.add(new Bucket((Double) entry.getKey(), ((BeeFamilies.Offspring) entry.getValue()).definition().id().toString()));
            }
        }
        return view;
    }

    private static Field field(Class<?> type, String name) {
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException cause) {
            throw new IllegalStateException("Missing fixture field " + type.getName() + "." + name, cause);
        }
    }

    private static Object read(Field field, Object target) {
        try {
            return field.get(target);
        } catch (IllegalAccessException cause) {
            throw new IllegalStateException("Could not read " + field, cause);
        }
    }

    private static void write(Field field, Object target, Random replacement) {
        try {
            field.set(target, replacement);
            check(field.get(target) == replacement, "Could not install or restore RNG " + field);
        } catch (IllegalAccessException cause) {
            throw new IllegalStateException("Could not install or restore RNG " + field, cause);
        }
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    private final class SelectionTape extends Random {
        private static final long serialVersionUID = 1L;
        private final Random original;
        private final String donor;
        private final Thread owner = Thread.currentThread();

        SelectionTape(Random original, String donor) {
            super(0L);
            this.original = original;
            this.donor = donor;
        }

        @Override public double nextDouble() {
            double natural = original.nextDouble();
            if (Thread.currentThread() == owner) {
                for (StackTraceElement frame : owner.getStackTrace()) {
                    if (frame.getClassName().equals(SELECTOR) && frame.getMethodName().equals("choose")) {
                        check(label != null, "Unexpected family selection outside the scripted window");
                        observation.draws.add(new Draw(label, donor, value));
                        return value;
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
        @Override public float nextFloat() { return original.nextFloat(); }
        @Override public double nextGaussian() { return original.nextGaussian(); }
    }

    static final class Observation {
        String poolKind;
        boolean independentRandoms, javaRandom, reversedSameKey, zeroKey, unrelatedKey;
        Integer zeroEntries;
        final List<Bucket> buckets = new ArrayList<>();
        final List<GenericCall> generic = new ArrayList<>();
        final List<Draw> draws = new ArrayList<>();
    }

    private static final class Bucket {
        final double upperExclusive;
        final String child;
        Bucket(double upperExclusive, String child) { this.upperExclusive = upperExclusive; this.child = child; }
    }

    private static final class GenericCall {
        final String label, child;
        final boolean fresh;
        GenericCall(String label, String child, boolean fresh) { this.label = label; this.child = child; this.fresh = fresh; }
    }

    private static final class Draw {
        final String label, donor;
        final double roll;
        Draw(String label, String donor, double roll) { this.label = label; this.donor = donor; this.roll = roll; }
    }
}
