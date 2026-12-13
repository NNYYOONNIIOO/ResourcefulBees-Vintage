package local.rb26.item;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

@Mod(HoneyItemProbe.ID)
public final class HoneyItemProbe {
    static final String ID = "rb26_honey_item_probe";
    private static final Identifier TEST = Identifier.fromNamespaceAndPath(ID, "buoyancy");
    private static final String PASS = "PASS RB26 HONEY ITEM: 96 still/shifts, 6 currents";
    private static final int FLAGS = Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE;
    private static final double MIN_DEPTH = 0.1F, LIMIT = 0.06F, LIFT = 0.0005F, DRAG = 0.98F;
    private static final double EPS = 0x1p-20;
    private static final Vec3 HORIZONTAL = new Vec3(.02, 0, -.015);
    private static Path profile;

    public HoneyItemProbe(IEventBus bus) {
        var functions = DeferredRegister.create(Registries.TEST_FUNCTION, ID);
        functions.register(TEST.getPath(), () -> this::test);
        functions.register(bus);
        bus.addListener(this::registerTest);
    }

    private void registerTest(RegisterGameTestsEvent event) {
        var environment = event.registerEnvironment(Identifier.fromNamespaceAndPath(ID, "empty"),
                new TestEnvironmentDefinition.AllOf(List.of()));
        event.registerTest(TEST, new FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, TEST),
                new TestData<>(environment, Identifier.withDefaultNamespace("empty"), 100, 0, true)));
    }

    public static void run(Path game) throws Exception {
        profile = game;
        require(SharedConstants.getCurrentVersion().id().equals("26.3"), "Expected fixed Minecraft 26.3");
        var storage = LevelStorageSource.createDefault(game.resolve("test-worlds")).createAccess("honey-item");
        var packs = ServerPacksSource.createPackRepository(storage);
        MinecraftServer.spin(thread -> GameTestServer.create(thread, storage, packs, Optional.of(TEST.toString()), false, 1))
                .getRunningThread().join();
    }

    private void test(GameTestHelper helper) {
        ServerLevel world = helper.getLevel();
        var server = world.getServer();
        require(server instanceof GameTestServer && !server.isPublished() && !server.isDedicatedServer(),
                "Expected unpublished, non-dedicated GameTest");
        if (Boolean.getBoolean("rb.reference.honeyHorizontal")) {
            HoneyHorizontalReference.run(helper, profile);
            helper.succeed();
            return;
        }
        var chunk = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        var bench = new BlockPos(chunk.getMinBlockX() + 7, 64, chunk.getMinBlockZ() + 7);
        if (Boolean.getBoolean("rb.reference.honeyContact")) {
            HoneyContactReference.run(world, bench, honey(world, "honey", true, true).fluid, profile);
            helper.succeed();
            return;
        }
        var media = List.of(honey(world, "honey", true, true), honey(world, "rainbow_honey", true, true),
                honey(world, "motion_push_probe_honey", true, true), honey(world, "motion_no_push_probe_honey", false, true),
                honey(world, "motion_no_swim_probe_honey", true, false), new Medium("water", Fluids.WATER, .014, true),
                new Medium("lava", Fluids.LAVA, 0, false), new Medium("air", null, 0, false));
        var rows = new ArrayList<String>();
        rows.add("mode=GameTestServer dedicated=false published=false version=26.3");
        for (var medium : media) {
            stage(world, bench, medium, false);
            for (var sample : List.of(new Sample("surface", -.002, 0), new Sample("below", MIN_DEPTH - EPS, 0),
                    new Sample("at", MIN_DEPTH, 0), new Sample("above", MIN_DEPTH + EPS, 0),
                    new Sample("fall", .30, -.125), new Sample("limit_minus", .30, Math.nextDown(LIMIT)),
                    new Sample("limit", .30, LIMIT), new Sample("limit_plus", .30, Math.nextUp(LIMIT)),
                    new Sample("no_gravity_deep", .30, 0, true, false),
                    new Sample("no_gravity_shallow", .05, 0, true, false),
                    new Sample("enter", MIN_DEPTH - EPS, -.025, false, true),
                    new Sample("exit", MIN_DEPTH + EPS, .020, false, true))) {
                sample(world, bench, medium, sample, false, rows);
            }
            if (medium.fluid != null && medium.fluid != Fluids.LAVA) {
                stage(world, bench, medium, true);
                sample(world, bench, medium, new Sample("stream", .16, 0), true, rows);
            }
        }
        rows.add(PASS);
        try {
            Files.write(profile.resolve("honey-item-evidence.txt"), rows);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        helper.succeed();
    }

    private static Medium honey(ServerLevel world, String name, boolean push, boolean swim) {
        var fluid = (FlowingFluid) BuiltInRegistries.FLUID.getOptional(Identifier.fromNamespaceAndPath(
                "resourcefulbees", name + "_fluid_source")).orElseThrow();
        var type = fluid.getFluidType();
        var item = new ItemEntity(world, 0, 64, 0, new ItemStack(Items.IRON_INGOT));
        require(Identifier.fromNamespaceAndPath("resourcefulbees", name).equals(NeoForgeRegistries.FLUID_TYPES.getKey(type))
                && !type.isVanilla() && type.getIsWaterLike() && type.canPushEntity(item) == push && type.canSwim(item) == swim
                && type.motionScale(item) == .0115,
                "wrong registered honey type: " + name);
        return new Medium(name, fluid, push ? .0115 : 0, true);
    }

    private static void stage(ServerLevel world, BlockPos at, Medium m, boolean stream) {
        for (int x = -2; x <= 2; x++) {
            set(world, at.offset(x, -1, 0), Blocks.STONE.defaultBlockState());
            set(world, at.offset(x, 0, 1), Blocks.STONE.defaultBlockState());
            set(world, at.offset(x, 0, -1), Blocks.STONE.defaultBlockState());
        }
        set(world, at.above(), Blocks.AIR.defaultBlockState());
        set(world, at.west(2), Blocks.STONE.defaultBlockState());
        set(world, at.east(2), Blocks.STONE.defaultBlockState());
        set(world, at.west(), stream ? m.state(8) : Blocks.STONE.defaultBlockState());
        set(world, at.east(), stream ? m.state(2) : Blocks.STONE.defaultBlockState());
        set(world, at, m.state(stream ? 4 : 8));
    }

    private static void set(ServerLevel world, BlockPos at, BlockState state) {
        if (world.getBlockState(at) != state) require(world.setBlock(at, state, FLAGS), "stage " + at + " / " + state);
    }

    private static void sample(ServerLevel world, BlockPos at, Medium m, Sample s, boolean stream, List<String> rows) {
        var state = world.getFluidState(at);
        require(state.isEmpty() == (m.fluid == null) && (state.isEmpty() || state.getFluidType() == m.fluid.getFluidType()),
                "wrong staged fluid: " + m.name);
        double top = (double) at.getY() + (state.isEmpty() ? 8F / 9F : state.getHeight(world, at));
        if (!state.isEmpty()) {
            var raw = state.getFlow(world, at);
            near(m.name + " raw flow x", raw.x, stream ? 1 : 0);
            near(m.name + " raw flow y", raw.y, 0);
            near(m.name + " raw flow z", raw.z, 0);
        }
        // Vanilla fire-resistant item is used in lava so destruction cannot hide its movement branch.
        var item = new ObservedItem(world, at.getX() + .5, top - s.depth, at.getZ() + .5, m,
                new ItemStack(m.fluid == Fluids.LAVA ? Items.NETHERITE_INGOT : Items.IRON_INGOT));
        item.setNoGravity(s.noGravity);
        item.setDeltaMovement(HORIZONTAL.x, s.vy, HORIZONTAL.z);
        var first = tick(item, m, top, stream, s.name);
        String second = "";
        if (s.shift) {
            require(m.fluid == null || (top - item.getY() > MIN_DEPTH) == s.name.equals("enter"),
                    m.name + " shift did not cross float line");
            second = " next{" + tick(item, m, top, stream, s.name + "/next") + "}";
        }
        rows.add((stream ? "current=" : "item=") + m.name + " case=" + s.name + " " + first + second);
        item.discard();
    }

    private static String tick(ObservedItem item, Medium m, double top, boolean stream, String name) {
        Vec3 before = item.position(), old = item.getDeltaMovement();
        double depth = top - item.getBoundingBox().minY;
        double trackedDepth = visibleDepth(item, m, top);
        boolean floats = trackedDepth > MIN_DEPTH;
        double factor = floats ? (m.fluid == Fluids.LAVA ? .95F : .99F) : 1;
        double dx = (old.x + (stream ? m.current : 0)) * factor;
        double dy = old.y + (floats ? (old.y < LIMIT ? LIFT : 0) : item.isNoGravity() ? 0 : -.04);
        double dz = old.z * factor;
        item.samples = 0;
        item.commonTick();
        item.tick();
        String key = m.name + "/" + name;
        require(item.isAlive() && !item.onGround(), key + " hit solid ground or died");
        require(item.samples == 2, key + " wrong count of fluid updates");
        near(key + " pre-move depth", item.firstDepth, trackedDepth);
        near(key + " post-move depth", item.depth(), visibleDepth(item, m, top));
        require(item.firstWet == (m.wet && trackedDepth > 0)
                && item.isInWater() == (m.wet && item.depth() > 0), key + " wrong water-like contact");
        Vec3 delta = item.position().subtract(before), motion = item.getDeltaMovement();
        near(key + " dx", delta.x, dx);
        near(key + " dy", delta.y, dy);
        near(key + " dz", delta.z, dz);
        // Separate RB26 block speed factor, applied by Entity.move even if the item is above the liquid surface.
        double blockSpeed = m.fluid != null && !m.fluid.getFluidType().isVanilla() ? .15F : 1;
        near(key + " block speed", item.level().getBlockState(item.blockPosition()).getBlock().getSpeedFactor(), blockSpeed);
        near(key + " vx", motion.x, dx * blockSpeed * DRAG + (stream ? m.current : 0));
        near(key + " vy", motion.y, dy * DRAG);
        near(key + " vz", motion.z, dz * blockSpeed * DRAG);
        return String.format(Locale.ROOT, "depth=%s sampled=%s sampledAfter=%s vy0=%s noGravity=%s wetBefore=%s wet=%s dx=%.12f dy=%.12f dz=%.12f vx=%.12f vy=%.12f vz=%.12f",
                Double.toHexString(depth), Double.toHexString(item.firstDepth), Double.toHexString(item.depth()),
                Double.toHexString(old.y), item.isNoGravity(), item.firstWet, item.isInWater(), delta.x, delta.y, delta.z, motion.x, motion.y, motion.z);
    }

    private static double visibleDepth(ItemEntity item, Medium m, double top) {
        return m.fluid != null && top >= item.getFluidInteractionBox().minY ? top - item.getBoundingBox().minY : 0;
    }

    // Only observe the two real engine samples. No movement, contact or velocity is supplied by the probe.
    private static final class ObservedItem extends ItemEntity {
        private final Medium medium;
        int samples;
        double firstDepth;
        boolean firstWet;

        ObservedItem(ServerLevel world, double x, double y, double z, Medium medium, ItemStack stack) {
            super(world, x, y, z, stack);
            this.medium = medium;
        }

        double depth() { return medium.fluid == null ? 0 : getFluidTypeHeight(medium.fluid.getFluidType()); }

        @Override
        protected boolean updateFluidInteraction() {
            boolean result = super.updateFluidInteraction();
            if (samples++ == 0) {
                firstDepth = depth();
                firstWet = isInWater();
            }
            return result;
        }
    }

    private record Medium(String name, FlowingFluid fluid, double current, boolean wet) {
        BlockState state(int amount) {
            return fluid == null ? Blocks.AIR.defaultBlockState() : (amount == 8 ? fluid.getSource(false)
                    : fluid.getFlowing(amount, false)).createLegacyBlock();
        }
    }

    private record Sample(String name, double depth, double vy, boolean noGravity, boolean shift) {
        Sample(String name, double depth, double vy) { this(name, depth, vy, false, false); }
    }

    private static void require(boolean ok, String key) {
        if (!ok) throw new AssertionError(key);
    }

    private static void near(String key, double actual, double expected) {
        require(Math.abs(actual - expected) < 5e-9, key + ": expected " + expected + ", got " + actual);
    }
}
