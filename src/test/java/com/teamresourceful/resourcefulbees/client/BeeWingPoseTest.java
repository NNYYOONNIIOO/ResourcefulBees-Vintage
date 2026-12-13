package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.Test;

import javax.annotation.Nullable;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

/** Exercises the real Forge model's per-render pose with OpenGL submission disabled. */
public class BeeWingPoseTest {
    private static final float[] AGE = {12.25F, 12.75F, 13.25F, 13.75F, 14.25F, 14.75F, 15.25F, 15.75F,
            16.25F, 62.75F, 63.75F, 64.25F, 64.75F};
    private static final double[] PINNED_LEFT_Z = {35, 17.5, 0, -17.5, -35, -17.5, 0, 17.5, 35, -17.5, 35, 17.5, 0};
    private static final float SCALE = 1F / 16;
    private static final double EPSILON = 0.001;

    @Test
    public void wingPoseDoesNotSwitchClipsOnGroundOrWithNoAi() throws Exception {
        BeeDefinition definition = coalBee();
        double[][] air = sample(definition, "air", false, false);
        double[][] ground = sample(definition, "ground", true, false);
        double[][] transition = sample(definition, "transition", false, false);
        double[][] noAi = sample(definition, "no-ai", true, true);
        for (int i = 0; i < AGE.length; i++) {
            for (int wing = 0; wing < air[i].length; wing++) {
                assertEquals("ground at " + AGE[i], air[i][wing], ground[i][wing], EPSILON);
                assertEquals("transition at " + AGE[i], air[i][wing], transition[i][wing], EPSILON);
                assertEquals("NoAI at " + AGE[i], air[i][wing], noAi[i][wing], EPSILON);
            }
        }
        assertTrue("airborne and grounded bees must actually flap", Math.abs(air[0][0] - air[2][0]) > 20);
        for (int i = 0; i < PINNED_LEFT_Z.length; i++) {
            double leftZ = PINNED_LEFT_Z[i];
            String frame = " at entity age " + AGE[i];
            assertEquals("left wing Z" + frame, leftZ, air[i][0], EPSILON);
            assertEquals("right wing Z" + frame, -leftZ, air[i][1], EPSILON);
            // Coal's ore model has different left and right hinge-to-tip distances (9px and 10px).
            double vertical = -Math.sin(Math.toRadians(leftZ)) / 16;
            assertEquals("left wing tip" + frame, 9 * vertical, air[i][2], EPSILON);
            assertEquals("right wing tip" + frame, 10 * vertical, air[i][3], EPSILON);
        }
        System.out.println("FORGE_BEE_WING_PROBE_OK frames=" + AGE.length * 4);
    }

    @Test
    public void crossingTheLoopDiscardsOvershootEvenWhenFirstAgeIsZero() throws Exception {
        BeeDefinition definition = coalBee();
        EntityResourcefulBee bee = new EntityResourcefulBee(new PoseWorld(), definition) {};
        LegacyBeeModel model = headlessModel(definition, null);
        prepareAndRender(model, bee, 0F);
        bee.ticksExisted = 51;
        prepareAndRender(model, bee, 0.5F);
        assertEquals("loop overshoot", 35, Math.toDegrees(parts(model).get("leftWing").rotateAngleZ), EPSILON);
    }

    @Test
    public void flyClockMatchesPinnedFramesAcrossModelsAndEntityLifetimes() throws Exception {
        BeeDefinition definition = coalBee();
        LegacyBeeModel main = headlessModel(definition, null);
        LegacyBeeModel materialModel = headlessModel(definition, "leftWing");
        Map<String, EntityResourcefulBee> bees = new HashMap<>();
        World world = new PoseWorld();
        int frames = 0;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/bee-fly-clock-frames.csv")), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                String[] row = line.split(",");
                EntityResourcefulBee bee = frameBee(bees, world, definition, row[1]);
                bee.setNoAI(true); // Isolate fly, like the reference's fly-only snapshots.
                bee.ticksExisted = Integer.parseInt(row[2]);
                float partial = Float.parseFloat(row[3]);
                float age = bee.ticksExisted + partial;
                double fly = row[4].equals("off") ? 0 : Double.parseDouble(row[4]);
                double wing = Double.parseDouble(row[5]);
                prepareAndRender(main, bee, partial);
                assertClockPose(row[0] + "/main", main, age, fly, wing);
                // A repeated full-model draw or a model with material routing must keep the same pose.
                main.render(bee, 0, 0, age, 0, 0, SCALE);
                assertClockPose(row[0] + "/shared", main, age, fly, wing);
                prepareAndRender(materialModel, bee, partial);
                assertClockPose(row[0] + "/bone", materialModel, age, fly, wing);
                frames++;
            }
        }
        assertEquals(25, frames);
        System.out.println("FORGE_BEE_FLY_CLOCK_PROBE_OK frames=" + frames + " evaluations=" + 3 * frames);
    }

    @Test
    public void bobClockAndNoAiRegistrationMatchPinnedFrames() throws Exception {
        BeeDefinition definition = coalBee();
        LegacyBeeModel main = headlessModel(definition, null);
        LegacyBeeModel materialModel = headlessModel(definition, "torso");
        Map<String, EntityResourcefulBee> bees = new HashMap<>();
        World world = new PoseWorld();
        int frames = 0;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(getClass().getResourceAsStream("/bee-bob-clock-frames.csv")), StandardCharsets.UTF_8))) {
            for (String line; (line = reader.readLine()) != null;) {
                if (line.startsWith("#")) continue;
                String[] row = line.split(",");
                assertEquals(line, 9, row.length);
                EntityResourcefulBee bee = frameBee(bees, world, definition, row[1]);
                bee.ticksExisted = Integer.parseInt(row[2]);
                float partial = Float.parseFloat(row[3]);
                boolean noAi = Boolean.parseBoolean(row[4]);
                assertEquals(row[0], Boolean.toString(noAi), row[4]);
                bee.setNoAI(noAi);
                double up = Double.parseDouble(row[6]), yaw = Double.parseDouble(row[7]), pitch = Double.parseDouble(row[8]);
                prepareAndRender(main, bee, partial);
                assertBobPose(row[0] + "/main", main, up, yaw, pitch);
                main.render(bee, 0, 0, bee.ticksExisted + partial, 0, 0, SCALE);
                assertBobPose(row[0] + "/shared", main, up, yaw, pitch);
                prepareAndRender(materialModel, bee, partial);
                assertBobPose(row[0] + "/bone", materialModel, up, yaw, pitch);
                frames++;
            }
        }
        assertEquals(39, frames);
        System.out.println("FORGE_BEE_BOB_CLOCK_PROBE_OK frames=" + frames + " evaluations=" + 3 * frames);
    }

    private static EntityResourcefulBee frameBee(Map<String, EntityResourcefulBee> bees, World world,
                                                  BeeDefinition definition, String name) {
        return bees.computeIfAbsent(name, key -> {
            boolean replacement = "c".equals(key);
            EntityResourcefulBee bee = new EntityResourcefulBee(replacement ? new PoseWorld() : world, definition) {};
            if (replacement) {
                EntityResourcefulBee prior = Objects.requireNonNull(bees.get("a"));
                prior.setDead();
                bee.setEntityId(prior.getEntityId());
                bee.setUniqueId(prior.getUniqueID());
                assertNotSame(prior, bee);
                assertEquals("entity ID reuse compares equal in 1.12.2", prior, bee);
            }
            return bee;
        });
    }

    private static void assertBobPose(String frame, LegacyBeeModel model, double up, double yaw, double pitch) throws Exception {
        ModelRenderer body = parts(model).get("body");
        // RenderLivingBase flips X and Y before drawing the model. Y-up displacement is in model pixels.
        double precision = 0.00001;
        assertEquals(frame + " bob Y", up, -body.offsetY / SCALE, precision);
        assertEquals(frame + " bob yaw", yaw, -Math.toDegrees(body.rotateAngleY), precision);
        assertEquals(frame + " composed pitch", pitch, -Math.toDegrees(body.rotateAngleX), precision);
    }

    private static void assertClockPose(String frame, LegacyBeeModel model, float age, double fly, double wing) throws Exception {
        Map<String, ModelRenderer> parts = parts(model);
        ModelRenderer body = parts.get("body");
        // The non-repeating body pitch also distinguishes phases with identical wing roll.
        double pitch = 5 * (fly <= 1.30 ? fly / 1.30 : (2.55 - fly) / 1.25);
        assertEquals(frame + " body X", pitch, Math.toDegrees(body.rotateAngleX), EPSILON);
        assertEquals(frame + " left Z", wing, Math.toDegrees(parts.get("leftWing").rotateAngleZ), EPSILON);
        assertEquals(frame + " right Z", -wing, Math.toDegrees(parts.get("rightWing").rotateAngleZ), EPSILON);

        System.out.printf(Locale.ROOT, "FORGE_BEE_FLY_CLOCK %s age=%.3f Lz=%+.4f bodyX=%+.4f%n",
                frame, age, Math.toDegrees(parts.get("leftWing").rotateAngleZ), Math.toDegrees(body.rotateAngleX));
    }

    private static BeeDefinition coalBee() throws Exception {
        Bootstrap.register();
        BeeDefinition definition = BeeDefinition.load(BundledDefaults.load(), new ResourceLocation("resourcefulbees", "coal_bee"));
        assertEquals(new ResourceLocation("resourcefulbees", "ore"), definition.model());
        assertEquals(new ResourceLocation("resourcefulbees", "bee"), definition.animation());
        return definition;
    }

    @SuppressWarnings("unchecked")
    private static LegacyBeeModel headlessModel(BeeDefinition definition, @Nullable String replacementBone) throws Exception {
        LegacyBeeModel model = new LegacyBeeModel(definition.model(), definition.animation(),
                replacementBone == null ? Collections.emptySet() : Collections.singleton(replacementBone));
        // Skip display-list construction only; render still evaluates every original bone.
        ((List<ModelRenderer>) field(model, "roots")).forEach(root -> root.isHidden = true);
        return model;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, ModelRenderer> parts(LegacyBeeModel model) throws Exception {
        return (Map<String, ModelRenderer>) field(model, "parts");
    }

    private static void prepareAndRender(LegacyBeeModel model, EntityResourcefulBee bee, float partial) {
        // Matches RenderLivingBase's setup and age argument before model/layer rendering.
        model.setLivingAnimations(bee, 0, 0, partial);
        model.render(bee, 0, 0, bee.ticksExisted + partial, 0, 0, SCALE);
    }

    private static double[][] sample(BeeDefinition definition, String scenario, boolean ground, boolean noAi) throws Exception {
        EntityResourcefulBee bee = new EntityResourcefulBee(new PoseWorld(), definition) {};
        bee.setNoAI(noAi);
        assertEquals(noAi, bee.isAIDisabled());
        LegacyBeeModel model = headlessModel(definition, null);
        Map<String, ModelRenderer> parts = parts(model);
        ModelRenderer left = parts.get("leftWing");
        ModelRenderer right = parts.get("rightWing");
        double[][] result = new double[AGE.length][];
        for (int i = 0; i < AGE.length; i++) {
            bee.onGround = ground || (scenario.equals("transition") && i >= 3 && i <= 5);
            bee.ticksExisted = (int) AGE[i];
            prepareAndRender(model, bee, AGE[i] - bee.ticksExisted);
            for (ModelRenderer wing : new ModelRenderer[]{left, right}) {
                assertEquals(0, wing.rotateAngleX, EPSILON);
                assertEquals(0, wing.rotateAngleY, EPSILON);
            }
            double leftZ = Math.toDegrees(left.rotateAngleZ);
            double rightZ = Math.toDegrees(right.rotateAngleZ);
            assertEquals(leftZ, -rightZ, EPSILON);
            double leftTipY = tipTravel(left), rightTipY = tipTravel(right);
            assertEquals(Math.signum(leftTipY), Math.signum(rightTipY), 0);
            result[i] = new double[]{leftZ, rightZ, leftTipY, rightTipY};
            System.out.printf(Locale.ROOT, "FORGE_BEE_WINGS %s age=%.2f ground=%s Lz=%+.4f Rz=%+.4f leftTipY=%+.5f rightTipY=%+.5f%n",
                    scenario, AGE[i], bee.onGround, leftZ, rightZ, leftTipY, rightTipY);
        }
        return result;
    }

    /** Same displacement as the GeckoLib probe, correcting for Forge's Y-down model space. */
    private static double tipTravel(ModelRenderer wing) {
        ModelRenderer child = wing.childModels.get(0);
        ModelBox cube = child.cubeList.get(0);
        float x1 = child.rotationPointX + cube.posX1;
        float x2 = child.rotationPointX + cube.posX2;
        float x = Math.abs(x1) > Math.abs(x2) ? x1 : x2;
        assertEquals(0, child.rotationPointY + cube.posY1, EPSILON);
        assertEquals(0, child.rotationPointY + cube.posY2, EPSILON);
        return -x * Math.sin(wing.rotateAngleZ) / 16;
    }

    private static Object field(LegacyBeeModel model, String name) throws Exception {
        Field field = LegacyBeeModel.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(model);
    }

    private static final class PoseWorld extends World {
        PoseWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "wing-pose"),
                    new WorldProviderSurface(), new Profiler(), true);
            provider.setWorld(this);
        }

        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
