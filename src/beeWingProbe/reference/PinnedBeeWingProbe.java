package local.rb26.wings;

import com.geckolib.animatable.manager.AnimatableManager;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.geckolib.animation.AnimationController;
import com.geckolib.animation.AnimationProcessor;
import com.geckolib.animation.state.BoneSnapshot;
import com.geckolib.animation.state.ControllerState;
import com.geckolib.cache.GeckoLibResources;
import com.geckolib.cache.model.BakedGeoModel;
import com.geckolib.cache.model.GeoVertex;
import com.geckolib.cache.model.cuboid.CuboidGeoBone;
import com.geckolib.constant.DataTickets;
import com.geckolib.constant.dataticket.DataTicket;
import com.geckolib.loading.math.MolangQueries;
import com.geckolib.renderer.base.BoneSnapshots;
import com.geckolib.renderer.base.GeoRenderState;
import com.geckolib.util.GeckoLibUtil;
import com.geckolib.util.RenderUtil;
import com.mojang.blaze3d.vertex.PoseStack;
import com.teamresourceful.resourcefulbees.client.rendering.entities.models.CustomBeeModel;
import com.teamresourceful.resourcefulbees.common.entities.entity.CustomBeeEntity;
import com.teamresourceful.resourcefulbees.common.entities.entity.ResourcefulBee;
import com.teamresourceful.resourcefulbees.common.setup.data.beedata.DefaultBeeData;
import com.teamresourceful.resourcefulbees.common.setup.data.beedata.rendering.RenderData;
import net.minecraft.SharedConstants;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import sun.misc.Unsafe;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipFile;

/** Runs the shipped bee's controller and GeckoLib bone snapshots without a Minecraft window or level. */
public final class PinnedBeeWingProbe {
    private static final String FLY = "animation.bee.fly";
    private static final String BOB = "animation.bee.fly.bobbing";
    private static final double[] AGE = {12.25, 12.75, 13.25, 13.75, 14.25, 14.75, 15.25, 15.75,
            16.25, 62.75, 63.75, 64.25, 64.75};

    private static final double[] LEFT_Z = {35, 17.5, 0, -17.5, -35, -17.5, 0, 17.5, 35, -17.5, 35, 17.5, 0};

    public static void run(String mod) throws Exception {
        SharedConstants.tryDetectVersion();
        require("26.3".equals(SharedConstants.getCurrentVersion().name()), "Minecraft version");
        Bootstrap.bootStrap();
        File jar = new File(mod);
        loadAssets(jar);
        DefaultBeeData data = loadCoalRendering(jar);

        double[][] air = sample(data, "air", false, false);
        double[][] ground = sample(data, "ground", true, false);
        double[][] transition = sample(data, "transition", false, false);
        double[][] noAi = sample(data, "no-ai", true, true);
        for (int index = 0; index < AGE.length; index++) {
            close(LEFT_Z[index], air[index][1], "reference left Z at " + AGE[index]);
            for (int axis = 0; axis < air[index].length; axis++) {
                close(air[index][axis], ground[index][axis], "stable ground");
                close(air[index][axis], transition[index][axis], "ground transition");
                close(air[index][axis], noAi[index][axis], "NoAI wings");
            }
        }
        System.out.println("RB26_BEE_WING_PROBE_OK frames=" + AGE.length * 4);
        verifyClocks(data);
    }

    private static void loadAssets(File mod) {
        var info = new PackLocationInfo("pinned_rb26", Component.literal("Pinned RB 26.3"), PackSource.DEFAULT, Optional.empty());
        var zip = new FilePackResources(info, new FilePackResources.SharedZipFileAccess(mod), "");
        try (var resources = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(zip))) {
            var listener = new GeckoLibResources();
            var shared = new PreparableReloadListener.SharedState(resources);
            listener.prepareSharedState(shared);
            listener.reload(shared, Runnable::run, new PreparableReloadListener.PreparationBarrier() {
                @Override
                public <T> CompletableFuture<T> wait(T value) {
                    return CompletableFuture.completedFuture(value);
                }
            }, Runnable::run).join();
        }
    }

    private static DefaultBeeData loadCoalRendering(File jar) throws Exception {
        var id = Identifier.parse("resourcefulbees:coal_bee");
        var serializer = RenderData.SERIALIZER;
        try (ZipFile zip = new ZipFile(jar);
             var json = new InputStreamReader(zip.getInputStream(zip.getEntry(
                     "data/resourcefulbees/defaults/default_bees/Coal.json")), StandardCharsets.UTF_8)) {
            var rendering = JsonParser.parseReader(json).getAsJsonObject().getAsJsonObject(serializer.id().toString());
            var decoded = serializer.codec(id).parse(JsonOps.INSTANCE, rendering).getOrThrow();
            return DefaultBeeData.of(id, Map.of(serializer.id(), decoded));
        }
    }

    private static double[][] sample(DefaultBeeData data, String scenario, boolean grounded, boolean noAi) throws Exception {
        CustomBeeEntity bee = renderOnlyBee(data, noAi);
        bee.setId(41);
        var model = new CustomBeeModel();
        require(model.getAnimationResource(bee).toString().equals("resourcefulbees:bee"), "model animation resource");
        require(bee.getRenderData().model().toString().equals("resourcefulbees:ore"), "bundled Coal geometry");
        BakedGeoModel geometry = model.getBakedModel(bee.getRenderData().model());
        require(geometry.boneLookup().get().containsKey("leftWing") && geometry.boneLookup().get().containsKey("rightWing"),
                "bundled wing bones");
        var manager = manager(bee);
        var controllers = manager.getAnimationControllers();
        require(controllers.keySet().equals(noAi ? java.util.Set.of("fly") : java.util.Set.of("fly", "bobbing")),
                "registered controllers: " + controllers.keySet());
        double[][] result = new double[AGE.length][];
        for (int i = 0; i < AGE.length; i++) {
            boolean onGround = grounded || (scenario.equals("transition") && i >= 3 && i <= 5);
            set(Entity.class, bee, "onGround", onGround); // No collision/level: supply the already resolved flag.
            require(bee.onGround() == onGround && bee.isFlying() != onGround, "ground/flight flags");
            float partial = (float)(AGE[i] % 1);
            var frame = new Frame(partial);
            frame.addGeckolibData(DataTickets.TICK, AGE[i]);
            manager.markRenderedAt(frame.getAnimatableAge());
            List<BoneSnapshot> snapshots = new ArrayList<>();
            BoneSnapshots bones = BoneSnapshots.createForModel(geometry, snapshots);
            for (AnimationController<CustomBeeEntity> controller : controllers.values()) {
                var state = controllerState(bee, frame, manager, controller, model);
                require(state != null, "active clip at " + AGE[i]);
                AnimationProcessor.createBoneSnapshots(state, bones);
            }
            var left = bones.get("leftWing").orElseThrow();
            var right = bones.get("rightWing").orElseThrow();
            for (BoneSnapshot bone : List.of(left, right)) {
                close(0, bone.getRotX(), "wing X");
                close(0, bone.getRotY(), "wing Y");
                close(0, bone.getBone().baseRotZ(), "base geometry wing Z");
            }
            double leftZ = Math.toDegrees(left.getRotZ());
            double rightZ = Math.toDegrees(right.getRotZ());
            close(leftZ, -rightZ, "mirrored wings");
            double leftTipY = tipTravel(left);
            double rightTipY = tipTravel(right);
            close(10D / 16 * Math.sin(right.getRotZ()), rightTipY, "right tip travel from the baked model");
            close(-9D / 16 * Math.sin(left.getRotZ()), leftTipY, "left tip travel from the baked model");
            double time = controllers.get("fly").getCurrentAnimationTime();
            System.out.printf(Locale.ROOT, "RB26_BEE_WINGS %s age=%.2f ground=%s fly=%.5f Lz=%+.4f Rz=%+.4f leftTipY=%+.5f rightTipY=%+.5f%n",
                    scenario, AGE[i], onGround, time, leftZ, rightZ, leftTipY, rightTipY);
            result[i] = new double[]{time, leftZ, rightZ, leftTipY, rightTipY};
            snapshots.forEach(BoneSnapshot::cleanup);
        }
        return result;
    }

    private static void verifyClocks(DefaultBeeData data) throws Exception {
        // The controller consults the real game timer for partial=1. Install only the timer on an
        // unconstructed Minecraft object; no window, render thread, or level is started.
        require(Minecraft.getInstance() == null, "Minecraft must not have started");
        var timer = new DeltaTracker.Timer(20F, 0L, value -> value);
        timer.advanceGameTime(25L);
        close(0.5, timer.getGameTimeDeltaPartialTick(false), "non-frozen game timer");
        var client = allocate(Minecraft.class);
        set(Minecraft.class, client, "deltaTracker", timer);
        set(Minecraft.class, null, "instance", client);
        try {
            verifyFlyClock(data);
            verifyBobClock(data);
        } finally {
            set(Minecraft.class, null, "instance", null);
        }
    }

    private static void verifyFlyClock(DefaultBeeData data) throws Exception {
        int frames = 0;
        try (var reader = new BufferedReader(new InputStreamReader(
                PinnedBeeWingProbe.class.getResourceAsStream("/bee-fly-clock-frames.csv"), StandardCharsets.UTF_8))) {
            Map<String, CustomBeeEntity> bees = new HashMap<>();
            var model = new CustomBeeModel();
            BakedGeoModel geometry = model.getBakedModel(data.id().withPath("ore"));
            for (String line; (line = reader.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                String[] row = line.split(",");
                var bee = bees.get(row[1]);
                if (bee == null) {
                    bee = renderOnlyBee(data, false);
                    bee.setId(row[1].equals("b") ? 42 : 41);
                    bee.setUUID(new UUID(0, bee.getId()));
                    if (row[1].equals("c")) {
                        var prior = bees.get("a");
                        require(prior != bee && prior.getId() == bee.getId() && prior.getUUID().equals(bee.getUUID())
                                && manager(prior) != manager(bee), "reused ID/UUID must not reuse the controller");
                    }
                    bees.put(row[1], bee);
                }
                float partial = Float.parseFloat(row[3]);
                float age = Integer.parseInt(row[2]) + partial;
                var frame = new Frame(partial);
                frame.addGeckolibData(DataTickets.TICK, (double)age);
                var manager = manager(bee);
                var fly = manager.getAnimationControllers().get("fly");
                manager.markRenderedAt(age);
                for (int pass = 0; pass < 2; pass++) {
                    List<BoneSnapshot> snapshots = new ArrayList<>();
                    BoneSnapshots bones = BoneSnapshots.createForModel(geometry, snapshots);
                    var state = controllerState(bee, frame, manager, fly, model);
                    double leftZ = Math.toDegrees(geometry.boneLookup().get().get("leftWing").baseRotZ());
                    String phase = "off";
                    require((state == null) == row[4].equals("off"), row[0] + " active clip");
                    if (state != null) {
                        AnimationProcessor.createBoneSnapshots(state, bones);
                        double time = fly.getCurrentAnimationTime();
                        close(Double.parseDouble(row[4]), time, row[0] + " phase");
                        phase = String.format(Locale.ROOT, "%.5f", time);
                        leftZ += Math.toDegrees(bones.get("leftWing").orElseThrow().getRotZ());
                    }
                    System.out.printf(Locale.ROOT, "RB26_BEE_FLY_CLOCK %s pass=%d age=%.3f fly=%s Lz=%+.4f%n",
                            row[0], pass, age, phase, leftZ);
                    close(Double.parseDouble(row[5]), leftZ, row[0] + " left Z");
                    snapshots.forEach(BoneSnapshot::cleanup);
                }
                frames++;
            }
        }
        System.out.println("RB26_BEE_FLY_CLOCK_PROBE_OK frames=" + frames + " evaluations=" + 2 * frames);
    }

    private static void verifyBobClock(DefaultBeeData data) throws Exception {
        Map<String, BobBee> bees = new HashMap<>();
        var model = new CustomBeeModel();
        var geometry = model.getBakedModel(data.id().withPath("ore"));
        List<String> differences = new ArrayList<>();
        int frames = 0;
        try (var reader = new BufferedReader(new InputStreamReader(
                PinnedBeeWingProbe.class.getResourceAsStream("/bee-bob-clock-frames.csv"), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                String[] row = line.split(",", -1);
                require(row.length == 9 && (row[4].equals("false") || row[4].equals("true")), "bad bob row: " + line);
                String alias = row[1];
                float partial = Float.parseFloat(row[3]);
                float age = Integer.parseInt(row[2]) + partial;
                boolean noAi = Boolean.parseBoolean(row[4]);
                var pinned = bees.get(alias);
                var bee = pinned == null ? renderOnlyBee(data, false) : pinned.bee();
                bee.setNoAi(noAi); // Before the lazy cache lookup on the first row, and before each later sample.
                require(bee.isNoAi() == noAi, row[0] + " synced NoAI");
                if (pinned == null) {
                    bee.setId(switch (alias) {
                        case "a", "c" -> 41;
                        case "b" -> 42;
                        case "d" -> 43;
                        case "e" -> 44;
                        default -> throw new AssertionError("unexpected bee alias " + alias);
                    });
                    bee.setUUID(new UUID(0, bee.getId()));
                }
                var manager = manager(bee);
                var controllers = manager.getAnimationControllers();
                var bob = controllers.get("bobbing");
                if (pinned == null) {
                    require(List.copyOf(controllers.keySet()).equals(noAi ? List.of("fly") : List.of("fly", "bobbing")),
                            row[0] + " controllers at first registration: " + controllers.keySet());
                    if (alias.equals("c")) {
                        var old = bees.get("a");
                        require(old != null && bee != old.bee() && bee.getId() == old.bee().getId()
                                        && bee.getUUID().equals(old.bee().getUUID())
                                        && bee.getAnimatableInstanceCache() != old.bee().getAnimatableInstanceCache()
                                        && manager != old.manager() && bob != old.bob(),
                                "replacement must retain ID/UUID but not the instance cache, manager or bob controller");
                    }
                    if (alias.equals("a")) {
                        double bobLength = model.getBakedAnimation(bee, BOB).length();
                        require(bobLength == Double.MAX_VALUE, "unexpected baked bob length: " + bobLength);
                        System.out.println("RB26_BEE_BOB_CLIPS bob_seconds=" + bobLength
                                + " fly_seconds=" + model.getBakedAnimation(bee, FLY).length());
                    }
                    bees.put(alias, new BobBee(bee, manager, bob));
                } else {
                    require(manager == pinned.manager() && bob == pinned.bob(), row[0] + " changed registered controllers");
                }
                var expected = new BobPose(row[5].equals("off") ? -1 : Double.parseDouble(row[5]),
                        Double.parseDouble(row[6]), Double.parseDouble(row[7]), Double.parseDouble(row[8]));
                for (int pass = 1; pass <= 2; pass++) {
                    var frame = new Frame(partial);
                    frame.addGeckolibData(DataTickets.TICK, (double)age);
                    manager.markRenderedAt(frame.getAnimatableAge());
                    double lifeTime = (frame.getAnimatableAge() - manager.getFirstRenderTick()) / 20D;
                    List<ControllerState> states = new ArrayList<>(controllers.size());
                    double seconds = -1;
                    for (var controller : controllers.values()) {
                        var state = controllerState(bee, frame, manager, controller, model);
                        if (state != null) {
                            states.add(state);
                            if (controller == bob) {
                                seconds = controller.getCurrentAnimationTime();
                                var query = state.animationPoint().animation().usedVariables().stream()
                                        .filter(variable -> variable.name().equals(MolangQueries.LIFE_TIME)).findFirst().orElseThrow();
                                close(lifeTime, state.getQueryValue(query), row[0] + " Molang life_time");
                            }
                        }
                    }
                    // As in a render pass, all active states write to the same snapshots in registration order.
                    List<BoneSnapshot> snapshots = new ArrayList<>();
                    var bones = BoneSnapshots.createForModel(geometry, snapshots);
                    try {
                        double flySeconds = -1;
                        double flyPitch = 0;
                        for (var state : states) {
                            AnimationProcessor.createBoneSnapshots(state, bones);
                            if (state.animationPoint().animation().name().equals(FLY)) {
                                flySeconds = state.animationPoint().animTime();
                                flyPitch = Math.toDegrees(bones.get("body").orElseThrow().getRotX());
                            }
                        }
                        if (row[0].equals("e-exact-baked-fly-end")) {
                            double flyLength = model.getBakedAnimation(bee, FLY).length();
                            require(lifeTime == flyLength && seconds == flyLength && flySeconds == 0,
                                    "exact baked fly boundary must reset fly without resetting bob");
                        }
                        var body = bones.get("body").orElseThrow();
                        var actual = new BobPose(seconds, body.getTranslateY(), Math.toDegrees(body.getRotY()),
                                Math.toDegrees(body.getRotX()));
                        if (pass == 1) {
                            System.out.println("RB26_BEE_BOB_CLOCK " + String.join(",", Arrays.copyOf(row, 5)) + "," + actual.csv());
                            System.out.printf(Locale.ROOT, "RB26_BEE_BOB_CONTEXT %s life_time=%.9f fly=%s fly_pitch=%.9f registered=%s%n",
                                    row[0], lifeTime, BobPose.phase(flySeconds), flyPitch, bob != null);
                        }
                        if (!expected.matches(actual)) differences.add(row[0] + " pass=" + pass + ": " + actual.csv());
                    } finally {
                        snapshots.forEach(BoneSnapshot::cleanup);
                    }
                }
                frames++;
            }
        }
        require(frames > 0 && differences.isEmpty(), "bob fixture differences (measured):\n" + String.join("\n", differences));
        System.out.println("RB26_BEE_BOB_CLOCK_PROBE_OK frames=" + frames + " evaluations=" + 2 * frames);
    }

    private record BobBee(CustomBeeEntity bee, AnimatableManager<CustomBeeEntity> manager, AnimationController<CustomBeeEntity> bob) {}

    private record BobPose(double seconds, double y, double yaw, double pitch) {
        boolean matches(BobPose actual) {
            return (seconds < 0 || actual.seconds < 0 ? seconds == actual.seconds : near(seconds, actual.seconds))
                    && near(y, actual.y) && near(yaw, actual.yaw) && near(pitch, actual.pitch);
        }

        String csv() {
            return String.format(Locale.ROOT, "%s,%.9f,%.9f,%.9f", phase(seconds), y, yaw, pitch);
        }

        private static String phase(double seconds) {
            return seconds < 0 ? "off" : String.format(Locale.ROOT, "%.9f", seconds);
        }

        private static boolean near(double expected, double actual) {
            return Math.abs(expected - actual) < 1e-6;
        }
    }

    private static AnimatableManager<CustomBeeEntity> manager(CustomBeeEntity bee) {
        return bee.getAnimatableInstanceCache().getManagerForId(bee.getId());
    }

    private static ControllerState controllerState(CustomBeeEntity bee, Frame frame, AnimatableManager<CustomBeeEntity> manager,
                                                  AnimationController<CustomBeeEntity> controller, CustomBeeModel model) {
        // The shipped clips query life_time, not the level, player or camera.
        var actor = new MolangQueries.Actor<>(bee, frame, controller, frame.getAnimatableAge() - manager.getFirstRenderTick(),
                frame.getPartialTick(), null, null, Vec3.ZERO);
        var state = controller.extractControllerState(bee, frame, manager, actor, model);
        require(state == null || state.animationPoint().animation().name().equals(controller.getName().equals("fly") ? FLY : BOB),
                "active clip at " + frame.getAnimatableAge());
        return state;
    }

    /** Signed vertical displacement at the furthest vertex, relative to the unrotated wing. */
    private static double tipTravel(BoneSnapshot snapshot) {
        var wing = (CuboidGeoBone)snapshot.getBone();
        float pivotX = wing.pivotX() / 16F;
        GeoVertex tip = Arrays.stream(wing.cubes[0].quads()).filter(java.util.Objects::nonNull)
                .flatMap(quad -> Arrays.stream(quad.vertices()))
                .max(Comparator.comparingDouble(vertex -> Math.abs(vertex.posX() - pivotX))).orElseThrow();
        var pose = new PoseStack();
        RenderUtil.prepMatrixForBone(pose, wing);
        return pose.last().pose().transformPosition(new Vector3f(tip.posX(), tip.posY(), tip.posZ())).y - tip.posY();
    }

    private static CustomBeeEntity renderOnlyBee(DefaultBeeData data, boolean noAi) throws Exception {
        // Allocate the actual RB class, but don't construct AI/navigation/world for renderer-only input.
        var bee = allocate(ResourcefulBee.class);
        var builder = new SynchedEntityData.Builder(bee);
        // Entity initializes the base entries in its constructor, before the subclass hook.
        defineBase(builder, "DATA_SHARED_FLAGS_ID", (byte)0);
        defineBase(builder, "DATA_AIR_SUPPLY_ID", bee.getMaxAirSupply());
        defineBase(builder, "DATA_CUSTOM_NAME_VISIBLE", false);
        defineBase(builder, "DATA_CUSTOM_NAME", Optional.empty());
        defineBase(builder, "DATA_SILENT", false);
        defineBase(builder, "DATA_NO_GRAVITY", false);
        defineBase(builder, "DATA_POSE", Pose.STANDING);
        defineBase(builder, "DATA_TICKS_FROZEN", 0);
        var define = CustomBeeEntity.class.getDeclaredMethod("defineSynchedData", SynchedEntityData.Builder.class);
        define.setAccessible(true);
        define.invoke(bee, builder);
        set(Entity.class, bee, "entityData", builder.build());
        set(CustomBeeEntity.class, bee, "beeType", data.id());
        set(CustomBeeEntity.class, bee, "customBeeData", data);
        set(CustomBeeEntity.class, bee, "animationCache", GeckoLibUtil.createInstanceCache(bee));
        bee.setNoAi(noAi);
        return bee;
    }

    private static <T> T allocate(Class<T> type) throws ReflectiveOperationException {
        Field unsafe = Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        return type.cast(((Unsafe)unsafe.get(null)).allocateInstance(type));
    }

    @SuppressWarnings("unchecked")
    private static <T> void defineBase(SynchedEntityData.Builder builder, String name, T value) throws Exception {
        Field accessor = Entity.class.getDeclaredField(name);
        accessor.setAccessible(true);
        builder.define((EntityDataAccessor<T>)accessor.get(null), value);
    }

    private static void set(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private record Frame(float partial, Map<DataTicket<?>, Object> data) implements GeoRenderState {
        Frame(float partial) { this(partial, new HashMap<>()); }

        @Override public float getPartialTick() { return partial; }
        @Override public Map<DataTicket<?>, Object> getDataMap() { return data; }
    }

    private static void close(double expected, double actual, String message) {
        require(Math.abs(expected - actual) < 1e-4, message + ": " + expected + " != " + actual);
    }

    private static void require(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }
}
