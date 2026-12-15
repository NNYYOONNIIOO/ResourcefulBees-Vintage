package com.teamresourceful.resourcefulbees.client;

import com.google.common.cache.CacheBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.function.Supplier;

import static com.teamresourceful.resourcefulbees.client.LegacyGeometry.*;

/** Bakes the original bedrock-format bee geometry into 1.12 model parts. */
final class LegacyBeeModel extends ModelBase {
    // Share across render models/layers, using object identity rather than the recyclable Entity ID.
    // Animation state does not reference its bee, so the cache does not keep removed entities alive.
    private static final Map<EntityResourcefulBee, AnimationState> ANIMATIONS =
            CacheBuilder.newBuilder().weakKeys().<EntityResourcefulBee, AnimationState>build().asMap();
    private final List<ModelRenderer> roots = new ArrayList<>();
    private final Map<String, ModelRenderer> parts = new LinkedHashMap<>();
    private final Map<ModelRenderer, ModelRenderer> parents = new LinkedHashMap<>();
    private final Map<String, List<ModelRenderer>> replacementCubes = new LinkedHashMap<>();
    private final Map<String, float[]> baseAngles = new LinkedHashMap<>();
    private final Map<String, NavigableMap<Float, float[]>> flyTracks = new LinkedHashMap<>();
    private final float flightLength;
    private final boolean hasBobClip;
    final BeePreviewFrame previewFrame;
    @Nullable private final PackedGeometry packed;
    private boolean holdClocks;
    private boolean immediatePreview;

    LegacyBeeModel(ResourceLocation model, ResourceLocation animation) {
        this(model, animation, Collections.emptySet());
    }

    LegacyBeeModel(ResourceLocation model, ResourceLocation animation, Set<String> replacementBones) {
        this(model, animation, replacementBones, LegacyBeeModel::clientResources);
    }

    LegacyBeeModel(ResourceLocation model, ResourceLocation animation, Set<String> replacementBones,
                   Supplier<IResourceManager> resources) {
        this(new ResourceLocation(model.getResourceDomain(), "geckolib/models/" + model.getResourcePath() + ".geo.json"),
                read(animation.getResourceDomain(), "geckolib/animations/" + animation.getResourcePath() + ".animation.json")
                        .getAsJsonObject("animations"), replacementBones, resources);
    }

    private LegacyBeeModel(ResourceLocation geometry, JsonObject animations, Set<String> replacementBones,
                           Supplier<IResourceManager> resources) {
        this(bundledOrBase(geometry), animations, replacementBones,
                geometry, resources);
    }

    // Pack-only models have no classpath entry. Keep the requested path for PackedGeometry
    // so it can resolve the active pack on first render and after every resource reload.
    private static JsonObject bundledOrBase(ResourceLocation geometry) {
        String domain = geometry.getResourceDomain();
        String path = geometry.getResourcePath();
        if (LegacyGeometry.class.getResource("/assets/" + domain + "/" + path) == null) {
            return firstGeometry(read("resourcefulbees", "geckolib/models/base.geo.json"));
        }
        return firstGeometry(read(domain, path));
    }

    LegacyBeeModel(JsonObject geometry, JsonObject animations, Set<String> replacementBones) {
        this(geometry, animations, replacementBones, null, null);
    }

    private LegacyBeeModel(JsonObject geometry, JsonObject animations, Set<String> replacementBones,
                           @Nullable ResourceLocation path, @Nullable Supplier<IResourceManager> resources) {
        JsonObject desc = geometry.getAsJsonObject("description");
        textureWidth = desc.get("texture_width").getAsInt();
        textureHeight = desc.get("texture_height").getAsInt();
        Map<String, float[]> pivots = new LinkedHashMap<>();
        Map<ModelRenderer, Float> previewCubes = new LinkedHashMap<>();
        boolean flowerMoss = new ResourceLocation("resourcefulbees", "geckolib/models/flower_moss.geo.json").equals(path);
        boolean dragon = new ResourceLocation("resourcefulbees", "geckolib/models/dragon.geo.json").equals(path);
        JsonArray bones = geometry.getAsJsonArray("bones");
        for (JsonElement e : bones) {
            JsonObject bone = e.getAsJsonObject();
            String name = bone.get("name").getAsString();
            pivots.put(name, vector(bone, "pivot", new float[3]));
            parts.put(name, new ModelRenderer(this, name));
        }
        for (JsonElement e : bones) {
            JsonObject bone = e.getAsJsonObject();
            String name = bone.get("name").getAsString();
            ModelRenderer part = parts.get(name);
            float[] pivot = pivots.get(name);
            float[] parentPivot = new float[]{0, 24, 0};
            if (bone.has("parent")) {
                String parent = bone.get("parent").getAsString();
                parts.get(parent).addChild(part);
                parents.put(part, parts.get(parent));
                parentPivot = pivots.get(parent);
            } else {
                roots.add(part);
            }
            atPivot(part, pivot, parentPivot);
            float[] angles = vector(bone, "rotation", new float[3]);
            // The stock horns pivot in front of the head. In legacy Y-down space
            // their tips must tilt toward +Z, otherwise the roots float above the skull.
            if (dragon && "horns".equals(name) && angles[0] < 0F) angles[0] = -angles[0];
            setAngles(part, angles[0], angles[1], angles[2]);
            baseAngles.put(name, angles);
            if (bone.has("cubes")) {
                for (JsonElement cube : bone.getAsJsonArray("cubes")) {
                    JsonObject data = cube.getAsJsonObject();
                    ModelRenderer mesh = bakeCube(this, pivot, bone, data);
                    // Keep the four transparent 16x16 mushroom planes in the render,
                    // but frame the JEI icon by the same body and wings as a base bee.
                    if (!flowerMoss || !(name.startsWith("frontMushroom") || name.startsWith("backMushroom"))) {
                        previewCubes.put(mesh, inflate(bone, data));
                    }
                    parents.put(mesh, part);
                    if (replacementBones.contains(name)) {
                        replacementCubes.computeIfAbsent(name, key -> new ArrayList<>()).add(mesh);
                    } else {
                        part.addChild(mesh);
                    }
                }
            }
        }

        BeePreviewFrame bundledFrame = BeePreviewFrame.measure(previewCubes, parents);
        packed = path == null ? null : new PackedGeometry(path, geometry, animations, replacementBones, resources);
        previewFrame = packed == null ? bundledFrame : BeePreviewFrame.live(() -> {
            LegacyBeeModel selected = selectedGeometry();
            return selected == this ? bundledFrame : selected.previewFrame;
        });

        hasBobClip = animations.has("animation.bee.fly.bobbing");
        JsonObject fly = animations.getAsJsonObject("animation.bee.fly");
        flightLength = fly.get("animation_length").getAsFloat();
        for (Map.Entry<String, JsonElement> track : fly.getAsJsonObject("bones").entrySet()) {
            String name = track.getKey();
            NavigableMap<Float, float[]> keys = new TreeMap<>();
            for (Map.Entry<String, JsonElement> key : track.getValue().getAsJsonObject().getAsJsonObject("rotation").entrySet()) {
                float[] rotation = vector(key.getValue());
                // Gecko bakes animation deltas as (-X,-Y,+Z). RenderLivingBase flips X and Y
                // after setAngles, so cancel the X/Z negations for deltas, not the bind pose.
                rotation[0] = -rotation[0];
                rotation[2] = -rotation[2];
                keys.put(Float.parseFloat(key.getKey()), rotation);
            }
            flyTracks.put(name, keys);
        }
    }

    private static JsonObject firstGeometry(JsonObject asset) {
        return asset.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
    }

    @Nullable private static IResourceManager clientResources() {
        Minecraft client = Minecraft.getMinecraft();
        return client == null ? null : client.getResourceManager();
    }

    LegacyBeeModel selectedGeometry() {
        LegacyBeeModel override = packed == null ? null : packed.select();
        return override == null ? this : override;
    }

    @Override
    public void setLivingAnimations(EntityLivingBase entityIn, float limbSwing, float limbAmount, float partialTick) {
        // Fixed preview interpolation (1) holds the clip cursors, not MoLang's render age.
        holdClocks = partialTick == 1F;
    }

    @Override
    public void render(Entity entityIn, float limbSwing, float limbAmount, float age, float yaw, float pitch, float scale) {
        LegacyBeeModel geometry = selectedGeometry();
        geometry.applyPose((EntityResourcefulBee) entityIn, age, scale, holdClocks);
        geometry.drawGeometry(scale, immediatePreview);
    }

    void pose(EntityResourcefulBee bee, float age, float scale) {
        selectedGeometry().applyPose(bee, age, scale, holdClocks);
    }

    private void applyPose(EntityResourcefulBee bee, float age, float scale, boolean holdClocks) {
        // Like Gecko's controller registration, NoAI is sampled only on the first render of this instance.
        AnimationState state = ANIMATIONS.computeIfAbsent(bee, key -> new AnimationState(!key.isAIDisabled()));
        float time = state.fly.sample(age, flightLength, holdClocks);
        double bobLife = hasBobClip ? state.sampleBobLife(age, holdClocks) : -1D;
        for (Map.Entry<String, ModelRenderer> entry : parts.entrySet()) {
            String name = entry.getKey();
            ModelRenderer part = entry.getValue();
            float[] base = baseAngles.get(name);
            NavigableMap<Float, float[]> track = flyTracks.get(name);
            // In Gecko the second, non-additive controller replaces the whole body rotation.
            boolean bobOverrides = bobLife >= 0D && "body".equals(name);
            float[] delta = track == null || time < 0F || bobOverrides ? null : sample(track, time);
            setAngles(part, base[0] + (delta == null ? 0 : delta[0]), base[1] + (delta == null ? 0 : delta[1]),
                    base[2] + (delta == null ? 0 : delta[2]));
        }
        ModelRenderer body = parts.get("body");
        if (body != null) {
            body.offsetY = 0F;
            if (bobLife >= 0D) {
                // The two expressions in the unchanged animation.bee.fly.bobbing track.
                double phase = bobLife * 343.774D;
                body.offsetY = (float) (-1.6D * bobCos(phase)) * scale;
                body.rotateAngleY += (float) Math.toRadians(20D * bobCos(phase / 2D));
            }
        }
        ModelRenderer stinger = parts.get("stinger");
        if (stinger != null) stinger.isHidden = bee.hasStung();
    }

    void withImmediatePreview(Runnable draw) {
        boolean previous = immediatePreview;
        immediatePreview = true;
        try {
            draw.run();
        } finally {
            immediatePreview = previous;
        }
    }

    void renderPosed(float scale) {
        selectedGeometry().drawGeometry(scale, immediatePreview);
    }

    private void drawGeometry(float scale, boolean immediatePreview) {
        for (ModelRenderer root : roots) drawPart(root, scale, immediatePreview);
    }

    private static void drawPart(ModelRenderer part, float scale, boolean immediatePreview) {
        if (!immediatePreview) {
            part.render(scale);
            return;
        }
        if (part.isHidden || !part.showModel) return;
        // Bypass the display list itself, not just RenderManager's outer batch scope.
        // Actinium can capture the inherited vanilla UVs when the list is compiled.
        // Invoke each cube's virtual render method so FaceUvBox supplies its actual faces.
        GlStateManager.pushMatrix();
        try {
            GlStateManager.translate(part.offsetX, part.offsetY, part.offsetZ);
            GlStateManager.translate(part.rotationPointX * scale, part.rotationPointY * scale, part.rotationPointZ * scale);
            rotatePart(part);
            for (ModelBox cube : part.cubeList) cube.render(Tessellator.getInstance().getBuffer(), scale);
            if (part.childModels != null) {
                for (ModelRenderer child : part.childModels) drawPart(child, scale, true);
            }
        } finally {
            GlStateManager.popMatrix();
        }
    }

    boolean hasReplacement(String name) {
        return replacementCubes.containsKey(name);
    }

    void renderReplacement(String name, float scale) {
        selectedGeometry().drawReplacement(name, scale, immediatePreview);
    }

    private void drawReplacement(String name, float scale, boolean immediatePreview) {
        List<ModelRenderer> cubes = replacementCubes.get(name);
        if (cubes == null) return;
        GlStateManager.pushMatrix();
        try {
            // Use the ordinary pose, but don't inherit traversal visibility on a direct submission.
            applyPath(parts.get(name), scale);
            for (ModelRenderer cube : cubes) drawPart(cube, scale, immediatePreview);
        } finally {
            GlStateManager.popMatrix();
        }
    }

    private void applyPath(ModelRenderer part, float scale) {
        ModelRenderer parent = parents.get(part);
        if (parent != null) applyPath(parent, scale);
        GlStateManager.translate(part.offsetX, part.offsetY, part.offsetZ);
        GlStateManager.translate(part.rotationPointX * scale, part.rotationPointY * scale, part.rotationPointZ * scale);
        rotatePart(part);
    }

    private static void rotatePart(ModelRenderer part) {
        float degrees = 180F / (float) Math.PI;
        if (part.rotateAngleZ != 0F) GlStateManager.rotate(part.rotateAngleZ * degrees, 0F, 0F, 1F);
        if (part.rotateAngleY != 0F) GlStateManager.rotate(part.rotateAngleY * degrees, 0F, 1F, 0F);
        if (part.rotateAngleX != 0F) GlStateManager.rotate(part.rotateAngleX * degrees, 1F, 0F, 0F);
    }

    /** Only file-backed bee models take this path, on the client render thread. */
    private static final class PackedGeometry {
        private static final Logger LOG = LogManager.getLogger("resourcefulbees");
        private static final Map<IReloadableResourceManager, Map<ResourceLocation, Optional<JsonObject>>> PACKS =
                new WeakHashMap<>();

        final ResourceLocation path;
        final JsonObject bundled;
        final JsonObject animations;
        final Set<String> replacementBones;
        final Supplier<IResourceManager> resources;
        private Optional<JsonObject> lastResource = Optional.empty();
        @Nullable private JsonObject bakedSource;
        @Nullable private LegacyBeeModel baked;

        PackedGeometry(ResourceLocation path, JsonObject bundled, JsonObject animations, Set<String> replacementBones,
                       Supplier<IResourceManager> resources) {
            this.path = path;
            this.bundled = bundled;
            this.animations = animations;
            this.replacementBones = new HashSet<>(replacementBones);
            this.resources = resources;
        }

        @Nullable LegacyBeeModel select() {
            IResourceManager manager = resources.get();
            Optional<JsonObject> resource = manager instanceof IReloadableResourceManager
                    ? PACKS.computeIfAbsent((IReloadableResourceManager) manager, PackedGeometry::track)
                            .computeIfAbsent(path, key -> readPack(manager, key))
                    : Optional.empty();
            if (resource == lastResource) return baked;
            lastResource = resource;
            JsonObject source = resource.orElse(null);
            if (bundled.equals(source)) source = null;
            if (source == null ? bakedSource == null : source.equals(bakedSource)) return baked;

            LegacyBeeModel next = null;
            if (source != null) {
                try {
                    next = new LegacyBeeModel(source, animations, replacementBones);
                } catch (RuntimeException invalid) {
                    LOG.warn("Cannot bake resource pack bee geometry {}; using bundled geometry", path, invalid);
                }
            }
            if (baked != null) DisplayLists.release(baked);
            baked = next;
            bakedSource = next == null ? null : source;
            return next;
        }

        private static Map<ResourceLocation, Optional<JsonObject>> track(IReloadableResourceManager manager) {
            Map<ResourceLocation, Optional<JsonObject>> entries = new HashMap<>();
            // One listener per resource manager. Leave GL allocation and disposal to the draw thread.
            manager.registerReloadListener(reloaded -> entries.clear());
            return entries;
        }

        private static Optional<JsonObject> readPack(IResourceManager manager, ResourceLocation path) {
            try (IResource resource = manager.getResource(path)) {
                JsonObject geometry = firstGeometry(new JsonParser().parse(
                        new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8)).getAsJsonObject());
                checkGeometry(geometry);
                return Optional.of(geometry);
            } catch (FileNotFoundException missing) {
                return Optional.empty();
            } catch (IOException | RuntimeException invalid) {
                LOG.warn("Cannot read resource pack bee geometry {}; using bundled geometry", path, invalid);
                return Optional.empty();
            }
        }

        private static void checkGeometry(JsonObject geometry) {
            JsonObject description = geometry.getAsJsonObject("description");
            if (description.get("texture_width").getAsInt() <= 0 || description.get("texture_height").getAsInt() <= 0) {
                throw new IllegalArgumentException("Non-positive bee texture dimensions");
            }
            Map<String, String> parents = new HashMap<>();
            for (JsonElement element : geometry.getAsJsonArray("bones")) {
                JsonObject bone = element.getAsJsonObject();
                String name = bone.get("name").getAsString();
                if (parents.containsKey(name)) throw new IllegalArgumentException("Duplicate bone " + name);
                parents.put(name, bone.has("parent") ? bone.get("parent").getAsString() : null);
            }
            for (String name : parents.keySet()) {
                Set<String> seen = new HashSet<>();
                for (String bone = name; bone != null; bone = parents.get(bone)) {
                    if (!parents.containsKey(bone) || !seen.add(bone)) {
                        throw new IllegalArgumentException("Invalid parent chain for " + name);
                    }
                }
            }
        }
    }

    private static final class DisplayLists {
        // ModelRenderer owns these in 1.12 and offers no disposal API. Every part baked by a model
        // is in that model's boxList. Never release the fixed bundled mesh or mutate a live list.
        private static final Field ID = ReflectionHelper.findField(ModelRenderer.class,
                new String[]{"displayList", "field_78811_r"});

        static void release(LegacyBeeModel mesh) {
            for (ModelRenderer part : mesh.boxList) {
                try {
                    int id = ID.getInt(part);
                    if (id > 0) GLAllocation.deleteDisplayLists(id);
                } catch (IllegalAccessException impossible) {
                    throw new IllegalStateException("Cannot release superseded bee mesh", impossible);
                }
            }
        }
    }

    /** Gecko's float degree-to-radian step followed by 26.3 Mth's double-indexed sine lookup. */
    private static float bobCos(double degrees) {
        final double unitsPerRadian = 10430.378350470453D;
        float radians = (float) degrees * 0.017453292F;
        long index = (long) (radians * unitsPerRadian + 16384D) & 65535L;
        return (float) Math.sin(index / unitsPerRadian);
    }

    private static final class AnimationState {
        final LoopClock fly = new LoopClock();
        @Nullable final LoopClock bob;
        private double earliestRenderAge = Double.MAX_VALUE;

        AnimationState(boolean hasBobController) {
            bob = hasBobController ? new LoopClock() : null;
        }

        double sampleBobLife(float age, boolean hold) {
            earliestRenderAge = Math.min(earliestRenderAge, age);
            // Bob has only two constant keyframe expressions and no explicit clip length, so it is unbounded.
            // If the controller drops its state, neither expression should be applied this frame.
            if (bob == null || bob.sample(age, Double.MAX_VALUE, hold) < 0F) return -1D;
            // query.life_time is independent of the clip cursor (including fly's loop and held previews).
            return (age - earliestRenderAge) / 20D;
        }
    }

    /** The pinned zero-transition, single-stage controllers, measured in seconds. */
    private static final class LoopClock {
        private boolean started;
        private double lastAge;
        private double time;

        float sample(float age, double length, boolean hold) {
            double delta = 0;
            if (!hold) {
                double adjustedAge = age;
                // Preserve the sub-tick fraction across a one-tick rollback. Larger jumps only rebase age.
                if (adjustedAge <= lastAge) {
                    adjustedAge = adjustedAge < lastAge - 1 ? lastAge : (int) lastAge + (adjustedAge - (int) adjustedAge);
                }
                delta = (adjustedAge - lastAge) / 20D;
                lastAge = age;
            }
            if (started && delta != 0) {
                if (time < 0) {
                    if (delta > 0) time = 0;
                } else {
                    time += delta;
                    // The reference clamps to the end before looping back, discarding this frame's overshoot.
                    if (time >= length) time = 0;
                    // Backtracking to the beginning stops sampling until a forward frame restarts it.
                    else if (time <= 0 && delta < 0) time = -1;
                }
            }
            started = true;
            return (float) time;
        }
    }

    private static float[] sample(NavigableMap<Float, float[]> track, float time) {
        Map.Entry<Float, float[]> from = track.floorEntry(time);
        Map.Entry<Float, float[]> to = track.ceilingEntry(time);
        if (from == null) return to.getValue();
        if (to == null || to.getKey().equals(from.getKey())) return from.getValue();
        float amount = (time - from.getKey()) / (to.getKey() - from.getKey());
        float[] point = new float[3];
        for (int i = 0; i < point.length; i++) point[i] = from.getValue()[i] + amount * (to.getValue()[i] - from.getValue()[i]);
        return point;
    }

}
