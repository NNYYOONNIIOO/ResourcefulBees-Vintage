package local.rb26.render;

import com.geckolib.cache.GeckoLibResources;
import com.geckolib.constant.DataTickets;
import com.geckolib.renderer.GeoEntityRenderer;
import com.geckolib.renderer.base.GeoRenderState;
import com.geckolib.renderer.base.RenderPassInfo;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.serialization.JsonOps;
import com.teamresourceful.resourcefulbees.api.data.bee.base.BeeData;
import com.teamresourceful.resourcefulbees.client.rendering.entities.CustomBeeRenderer;
import com.teamresourceful.resourcefulbees.common.entities.entity.CustomBeeEntity;
import com.teamresourceful.resourcefulbees.common.entities.entity.ResourcefulBee;
import com.teamresourceful.resourcefulbees.common.setup.data.beedata.CombatData;
import com.teamresourceful.resourcefulbees.common.setup.data.beedata.DefaultBeeData;
import com.teamresourceful.resourcefulbees.common.setup.data.beedata.rendering.RenderData;
import java.io.File;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipFile;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.feature.CustomFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.state.level.CameraRenderState;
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
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.WalkAnimationState;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import sun.misc.Unsafe;

/** Measures the stock RB renderer through the unmodified GeckoLib submit/build path, before drawing. */
public final class PinnedBeeRenderScaleProbe {
    private static final List<Sample> SAMPLES = List.of(
            new Sample("Coal", null, 1F, 1F, .5F),
            new Sample("Dragon", null, 1F, 1F, .5F),
            new Sample("Icy", null, .75F, .75F, .28125F),
            new Sample("Coal", .5F, .5F, .5F, .125F),
            new Sample("Coal", 2F, 2F, 2F, 2F));
    private static Observation observation;

    private record Sample(String resource, Float override, float modifier, float adult, float baby) {
        Identifier id() { return Identifier.parse("resourcefulbees:" + resource.toLowerCase(Locale.ROOT) + "_bee"); }
        String source() { return override == null ? "shipped" : "codec-" + override; }
    }

    private static final class Observation {
        RenderPassInfo<?> pass;
        Matrix4f before;
        Matrix4f after;
        float width;
        float height;
    }

    public static <R extends LivingEntityRenderState & GeoRenderState> void run(String mod) throws Exception {
        SharedConstants.tryDetectVersion();
        require("26.3".equals(SharedConstants.getCurrentVersion().name()), "Minecraft version");
        Bootstrap.bootStrap();
        require(Minecraft.getInstance() == null, "Minecraft must not have started");
        File jar = new File(mod);
        loadAssets(jar);
        var resolver = new ItemModelResolver(null); // Head slot is empty; its model manager is never used.
        var context = new EntityRendererProvider.Context(null, null, resolver, null, null, null, null, null, null, null, null);
        var level = allocate(ClientLevel.class);
        field(Level.class, "isClientSide").setBoolean(level, true); // Only supplies the client-side age lookup.
        var extractLiving = method(GeoEntityRenderer.class, "extractLivingEntityRenderState",
                LivingEntity.class, LivingEntityRenderState.class, float.class, ItemModelResolver.class);
        try (ZipFile zip = new ZipFile(jar)) {
            for (Sample sample : SAMPLES) {
                var data = loadData(zip, sample);
                var rendering = data.getRenderData();
                close(sample.modifier, rendering.sizeModifier(), "decoded sizeModifier " + sample);
                var renderer = new CustomBeeRenderer<R>(context, rendering);
                for (boolean baby : new boolean[] {false, true}) {
                    var bee = renderOnlyBee(data, level, baby);
                    var state = renderer.createRenderState(bee, (Void)null);
                    require(state.getClass() == LivingEntityRenderState.class, "expected the transformed vanilla living state");
                    // Use GeckoLib's real extraction of living-entity state. Only the unrelated
                    // full-world EntityRenderer extraction (camera, shadow, lighting) is bypassed.
                    extractLiving.invoke(renderer, bee, state, 0F, resolver);
                    renderer.addRenderData(bee, null, state, 0F);
                    renderer.getGeoModel().addAdditionalStateData(bee, null, state);
                    renderer.getRenderLayers().forEach(layer -> layer.addRenderData(bee, null, state, 0F));
                    state.addGeckolibData(DataTickets.PACKED_LIGHT, LightCoordsUtil.FULL_BRIGHT);
                    state.addGeckolibData(DataTickets.PACKED_OVERLAY, renderer.getPackedOverlay(bee, null, 0F, 0F));
                    measure(sample, renderer, state, baby);
                }
            }
            measureColored(zip, context, level, resolver, extractLiving);
        }
        require(Minecraft.getInstance() == null, "Minecraft must not have started");
        System.out.println("RB26_BEE_ROOT_SCALE_OK rows=" + (SAMPLES.size() * 2));
    }

    private static <R extends LivingEntityRenderState & GeoRenderState> void measureColored(ZipFile archive,
            EntityRendererProvider.Context context, ClientLevel level, ItemModelResolver resolver, Method extractLiving) throws Exception {
        // Only the codec fixture's layer path differs. The alternate is intentionally present in the fixed archive.
        String pair = "icy/icy_bee";
        require(archive.getEntry("assets/resourcefulbees/textures/entity/" + pair + ".png") != null
                && archive.getEntry("assets/resourcefulbees/textures/entity/" + pair + "_angry.png") != null,
                "Missing paired texture control");
        for (String fixture : new String[]{"stock", "paired"}) {
            boolean paired = fixture.equals("paired");
            var data = loadData(archive, SAMPLES.getFirst(), paired ? pair : null);
            var renderer = new CustomBeeRenderer<R>(context, data.getRenderData());
            require(renderer.getRenderLayers().size() == 1, "Expected one ordinary layer");
            var expectedTexture = Identifier.parse("resourcefulbees:textures/entity/" + (paired ? pair : "custom_nectar") + ".png");
            var expectedType = RenderTypes.entityTranslucent(expectedTexture);
            for (String mode : new String[]{"dry", "calm-wet", "angry-wet", "hurt-wet"}) {
                boolean wet = !mode.equals("dry"), hurt = mode.equals("hurt-wet");
                var bee = renderOnlyBee(data, level, false);
                if (hurt) bee.hurtTime = 6;
                var state = renderer.createRenderState(bee, (Void)null);
                extractLiving.invoke(renderer, bee, state, 0F, resolver);
                renderer.addRenderData(bee, null, state, 0F);
                state.addGeckolibData(CustomBeeRenderer.HAS_NECTAR, wet);
                state.addGeckolibData(CustomBeeRenderer.IS_ANGRY, mode.equals("angry-wet"));
                renderer.getGeoModel().addAdditionalStateData(bee, null, state);
                int packedLight = hurt ? 0 : LightCoordsUtil.FULL_BRIGHT;
                int packedOverlay = renderer.getPackedOverlay(bee, null, 0F, 0F);
                require(packedOverlay == OverlayTexture.pack(0F, hurt), "Unexpected packed overlay");
                state.addGeckolibData(DataTickets.PACKED_LIGHT, packedLight);
                state.addGeckolibData(DataTickets.PACKED_OVERLAY, packedOverlay);
                var collector = submit(renderer, state, new PoseStack(), new Observation());
                List<CustomFeatureRenderer.Submit> geometry = new ArrayList<>();
                collector.drainPhases(phase -> phase.sortInto((node, sorted) -> {
                    if (node instanceof CustomFeatureRenderer.Submit draw) geometry.add(draw);
                }));
                require(geometry.size() == (wet ? 2 : 1), "Unexpected stock base/ordinary submissions: " + fixture + "/" + mode);
                var layer = geometry.stream().filter(draw -> draw.renderType() == expectedType).toList();
                require(layer.size() == (wet ? 1 : 0), "Ordinary color pass did not select its authored texture: " + fixture + "/" + mode);
                var base = geometry.stream().filter(draw -> draw.renderType() != expectedType).findFirst().orElseThrow();
                var baseVertices = new ColoredVertices(0xffffffff, packedLight, packedOverlay);
                base.customGeometryRenderer().render(base.pose(), baseVertices);
                require(baseVertices.count > 0 && baseVertices.colors == baseVertices.count, "Missing white base geometry");
                int vertices = 0;
                if (wet) {
                    var draw = layer.getFirst();
                    var pipeline = draw.renderType().pipeline();
                    var shader = Identifier.parse("minecraft:core/entity");
                    require(pipeline.getLocation().equals(Identifier.parse("minecraft:pipeline/entity_translucent"))
                                    && pipeline.getShaders().equals(Map.of(ShaderType.VERTEX, shader, ShaderType.FRAGMENT, shader))
                                    && pipeline.getShaderDefines().flags().contains("PER_FACE_LIGHTING")
                                    && !pipeline.getShaderDefines().flags().contains("NO_OVERLAY")
                                    && !pipeline.getShaderDefines().flags().contains("EMISSIVE")
                                    && pipeline.getShaderDefines().values().get("ALPHA_CUTOUT").equals("0.1")
                                    && pipeline.getColorTargetStates().getFirst().blendFunction().orElseThrow().equals(BlendFunction.TRANSLUCENT)
                                    && pipeline.getDepthStencilState().writeDepth()
                                    && pipeline.getDepthStencilState().depthTest() == CompareOp.GREATER_THAN_OR_EQUAL,
                            "Unexpected classic ordinary translucent pipeline: " + pipeline.getLocation());
                    var inputs = new ColoredVertices(0xff494b3f, packedLight, packedOverlay);
                    draw.customGeometryRenderer().render(draw.pose(), inputs);
                    vertices = inputs.count;
                    require(vertices == baseVertices.count && inputs.colors == vertices,
                            "Ordinary color pass did not cover all base vertices");
                }
                System.out.printf(Locale.ROOT, "RB26_BEE_COLORED\t%s\t%s\t%s\t%d\t%08x\t%d\t%d%n",
                        fixture, mode, wet ? expectedTexture : "-", vertices, wet ? 0xff494b3f : 0, packedLight, packedOverlay);
            }
        }
    }

    private static final class ColoredVertices implements VertexConsumer {
        private final int color, light, overlay;
        private int count, colors;

        ColoredVertices(int color, int light, int overlay) {
            this.color = color;
            this.light = light;
            this.overlay = overlay;
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) { count++; return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return setColor(a << 24 | r << 16 | g << 8 | b); }
        @Override public VertexConsumer setColor(int input) {
            require(input == color, String.format(Locale.ROOT, "Expected vertex ARGB %08x, got %08x", color, input));
            colors++;
            return this;
        }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { require((u | v << 16) == overlay, "Wrong vertex overlay"); return this; }
        @Override public VertexConsumer setUv2(int u, int v) { require((u | v << 16) == light, "Wrong vertex light"); return this; }
        @Override public VertexConsumer setUv3(float u, float v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        @Override public VertexConsumer setLineWidth(float width) { return this; }
    }

    private static <R extends LivingEntityRenderState & GeoRenderState> void measure(Sample sample, CustomBeeRenderer<R> renderer,
                                R state, boolean baby) {
        String label = sample.id() + " " + sample.source() + " " + (baby ? "baby" : "adult");
        close(1F, state.scale, label + " living scale");
        close(baby ? .5F : 1F, state.ageScale, label + " living ageScale");
        require(state.isBaby == baby, "living state age " + label);
        var pose = new PoseStack();
        var root = pose.last();
        var captured = new Observation();
        var submits = submit(renderer, state, pose, captured);
        require(captured.before != null && captured.after != null, "stock renderer call not observed: " + label);
        require(captured.pass.willRender() && !submits.getSubmitsPerOrder().isEmpty(), "no render submission: " + label);
        require(!captured.pass.model().boneLookup().get().isEmpty(), "no baked model bones: " + label);
        require(pose.last() == root && pose.last().pose().equals(new Matrix4f(), 1e-6F), "unbalanced pose: " + label);
        close(1F, captured.width, label + " caller width");
        close(1F, captured.height, label + " caller height");
        float expected = baby ? sample.baby : sample.adult;
        require(captured.before.equals(new Matrix4f(), 1e-6F), "non-identity input: " + label);
        require(captured.after.equals(new Matrix4f().scaling(expected), 1e-6F), "root matrix: " + label + " " + captured.after);
        var model = captured.pass.getModelRenderMatrixState().getScale(new Vector3f());
        close(expected, model.x, label + " submitted X");
        close(expected, model.y, label + " submitted Y");
        close(expected, model.z, label + " submitted Z");
        System.out.printf(Locale.ROOT, "RB26_BEE_ROOT_SCALE\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s%n",
                sample.id(), sample.source(), baby ? "baby" : "adult", sample.modifier, state.scale, state.ageScale,
                captured.width, captured.height, captured.after.m00(), captured.after.m11(), captured.after.m22(),
                model.x, model.y, model.z);
        if (!baby && sample.override == null && (sample.resource.equals("Dragon") || sample.resource.equals("Coal"))) {
            boolean glow = sample.resource.equals("Dragon");
            verifyGlow(sample.id(), "full", submits, glow);
            state.addGeckolibData(DataTickets.PACKED_LIGHT, 0);
            verifyGlow(sample.id(), "dark", submit(renderer, state, new PoseStack(), new Observation()), glow);
        }
    }

    private static <R extends LivingEntityRenderState & GeoRenderState> SubmitNodeStorage submit(
            CustomBeeRenderer<R> renderer, R state, PoseStack pose, Observation captured) {
        observation = captured;
        var submits = new SubmitNodeStorage();
        try {
            renderer.submit(state, pose, submits, new CameraRenderState());
            return submits;
        } finally {
            observation = null;
        }
    }

    private static void verifyGlow(Identifier bee, String light, SubmitNodeStorage storage, boolean expected) {
        List<RenderType> types = new ArrayList<>();
        storage.drainPhases(phase -> phase.sortInto((node, sorted) -> {
            if (node instanceof CustomFeatureRenderer.Submit geometry) types.add(geometry.renderType());
        }));
        var glow = types.stream().filter(type -> type.pipeline().getShaderDefines().flags().contains("EMISSIVE")).toList();
        require(types.size() > glow.size() && glow.size() == (expected ? 1 : 0),
                "unexpected stock base/glow submissions for " + bee + " at " + light + ": " + types);
        if (expected) {
            var pipeline = glow.getFirst().pipeline();
            var shader = Identifier.parse("minecraft:core/entity");
            require(pipeline.getShaders().equals(Map.of(ShaderType.VERTEX, shader, ShaderType.FRAGMENT, shader)),
                    "unexpected glow shader: " + pipeline.getShaders());
            var defines = pipeline.getShaderDefines();
            require(defines.flags().containsAll(Set.of("EMISSIVE", "NO_CARDINAL_LIGHTING", "NO_OVERLAY"))
                            && !defines.values().containsKey("ALPHA_CUTOUT"), "unexpected glow defines: " + defines);
            require(pipeline.getColorTargetStates().getFirst().blendFunction().orElseThrow().equals(BlendFunction.TRANSLUCENT)
                            && !pipeline.getDepthStencilState().writeDepth()
                            && pipeline.getDepthStencilState().depthTest() == CompareOp.GREATER_THAN_OR_EQUAL,
                    "unexpected glow blend/depth contract");
        }
        System.out.printf(Locale.ROOT, "RB26_BEE_GLOW\t%s\t%s\t%d\t%s%n",
                bee, light, glow.size(), expected ? glow.getFirst().pipeline().getLocation() : "-");
    }

    public static void beforeScale(RenderPassInfo<?> pass, float width, float height) {
        Observation target = observation;
        require(target != null && target.before == null, "expected one stock scale call per submit");
        require(pass.renderer().getClass() == CustomBeeRenderer.class, "not the stock renderer instance");
        require(StackWalker.getInstance().walk(frames -> frames.anyMatch(frame ->
                        frame.getClassName().equals("com.geckolib.renderer.base.GeoRenderer")
                                && frame.getMethodName().equals("performRenderPass"))),
                "not the default GeckoLib render-pass caller");
        target.pass = pass;
        target.width = width;
        target.height = height;
        target.before = new Matrix4f(pass.poseStack().last().pose());
    }

    public static void afterScale(RenderPassInfo<?> pass) {
        Observation target = observation;
        require(target != null && target.pass == pass && target.after == null, "unmatched scale return");
        target.after = new Matrix4f(pass.poseStack().last().pose());
    }

    private static DefaultBeeData loadData(ZipFile jar, Sample sample) throws Exception {
        return loadData(jar, sample, null);
    }

    private static DefaultBeeData loadData(ZipFile jar, Sample sample, String ordinaryTextureOverride) throws Exception {
        String entry = "data/resourcefulbees/defaults/default_bees/" + sample.resource + ".json";
        try (var reader = new InputStreamReader(jar.getInputStream(jar.getEntry(entry)), StandardCharsets.UTF_8)) {
            var json = JsonParser.parseReader(reader).getAsJsonObject();
            var render = RenderData.SERIALIZER;
            var rendering = json.getAsJsonObject(render.id().toString());
            if (sample.override != null) rendering.addProperty("sizeModifier", sample.override);
            if (ordinaryTextureOverride != null) {
                rendering.getAsJsonArray("layers").get(0).getAsJsonObject().addProperty("texture", ordinaryTextureOverride);
            }
            Map<Identifier, BeeData<?>> sections = new HashMap<>();
            sections.put(render.id(), render.codec(sample.id()).parse(JsonOps.INSTANCE, rendering).getOrThrow());
            var combat = CombatData.SERIALIZER;
            if (json.has(combat.id().toString())) {
                sections.put(combat.id(), combat.codec(sample.id()).parse(JsonOps.INSTANCE, json.get(combat.id().toString())).getOrThrow());
            }
            return DefaultBeeData.of(sample.id(), sections);
        }
    }

    private static ResourcefulBee renderOnlyBee(DefaultBeeData data, ClientLevel level, boolean baby) throws Exception {
        // Construct only the inputs consumed by renderer state capture, not AI or chunk state.
        var bee = allocate(ResourcefulBee.class);
        bee.setId(41);
        field(Entity.class, "level").set(bee, level);
        field(CustomBeeEntity.class, "beeType").set(bee, data.id());
        field(CustomBeeEntity.class, "customBeeData").set(bee, data);
        // Seed the real vanilla SCALE default plus RB's combat overrides. Other base
        // attributes can depend on deferred NeoForge registrations (e.g. swim speed).
        var attributes = data.getCombatData().buildAttributes(AttributeSupplier.builder().add(Attributes.SCALE));
        field(LivingEntity.class, "attributes").set(bee, new AttributeMap(attributes.build()));
        field(LivingEntity.class, "equipment").set(bee, new EntityEquipment());
        field(LivingEntity.class, "walkAnimation").set(bee, new WalkAnimationState());
        var builder = new SynchedEntityData.Builder(bee);
        defineBase(builder, "DATA_SHARED_FLAGS_ID", (byte)0);
        defineBase(builder, "DATA_AIR_SUPPLY_ID", bee.getMaxAirSupply());
        defineBase(builder, "DATA_CUSTOM_NAME_VISIBLE", false);
        defineBase(builder, "DATA_CUSTOM_NAME", Optional.empty());
        defineBase(builder, "DATA_SILENT", false);
        defineBase(builder, "DATA_NO_GRAVITY", false);
        defineBase(builder, "DATA_POSE", Pose.STANDING);
        defineBase(builder, "DATA_TICKS_FROZEN", 0);
        method(CustomBeeEntity.class, "defineSynchedData", SynchedEntityData.Builder.class).invoke(bee, builder);
        var synced = builder.build();
        // Seed the synchronized age value as if received by a client. Skip update callbacks
        // that would recalculate entity bounds and touch chunks outside this fixture.
        var age = field(AgeableMob.class, "DATA_BABY_ID").get(null);
        Object item = method(SynchedEntityData.class, "getItem", EntityDataAccessor.class).invoke(synced, age);
        method(item.getClass(), "setValue", Object.class).invoke(item, baby);
        field(Entity.class, "entityData").set(bee, synced);
        require(bee.isBaby() == baby, "real client age flag");
        return bee;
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
                public <T> CompletableFuture<T> wait(T value) { return CompletableFuture.completedFuture(value); }
            }, Runnable::run).join();
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> void defineBase(SynchedEntityData.Builder builder, String name, T value) throws Exception {
        builder.define((EntityDataAccessor<T>)field(Entity.class, name).get(null), value);
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        return type.cast(((Unsafe)field(Unsafe.class, "theUnsafe").get(null)).allocateInstance(type));
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(Class<?> owner, String name, Class<?>... params) throws Exception {
        Method method = owner.getDeclaredMethod(name, params);
        method.setAccessible(true);
        return method;
    }

    private static void close(float expected, float actual, String message) {
        require(Float.isFinite(actual) && Math.abs(expected - actual) <= 1e-6F, message + ": expected " + expected + ", got " + actual);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
