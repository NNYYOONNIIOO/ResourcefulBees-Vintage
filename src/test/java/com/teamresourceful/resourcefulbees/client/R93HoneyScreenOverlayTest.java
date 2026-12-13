package com.teamresourceful.resourcefulbees.client;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.core.HoneyScreenOverlayTransformer;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import org.junit.BeforeClass;
import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipFile;

import static org.junit.Assert.*;

public class R93HoneyScreenOverlayTest {
    private static final BlockPos POS = new BlockPos(-3, 8, -4);
    private static final String RENDERER = "net.minecraft.client.renderer.ItemRenderer";
    private static final String RENDERER_PATH = RENDERER.replace('.', '/') + ".class";
    private static BlockHoneyLiquid ordinary, noDrown;

    @BeforeClass public static void bootstrap() {
        Bootstrap.register();
        ordinary = honey("r93_screen_ordinary", true);
        noDrown = honey("r93_screen_nodrown", false);
    }

    @Test public void exposedSourceUsesTheEyeAndIncludesItsSurface() {
        Grid world = new Grid();
        world.put(POS, ordinary.getDefaultState());
        world.at(.8, false, ordinary);
        world.at(8F / 9F, false, ordinary);
        world.at(.95, false, null);
        world.at(1.2, false, null); // Feet/body are still in honey.
        world.put(POS, ordinary.getDefaultState().withProperty(BlockHoneyLiquid.LEVEL, 7));
        world.at(.10, false, ordinary);
        world.at(.12, false, null);
    }

    @Test public void coveredSourcesAndSameKindStacksUseTheCameraHeightNotTheBodyHeight() {
        Grid world = new Grid();
        world.put(POS, ordinary.getDefaultState());
        world.put(POS.up(), Blocks.STONE.getDefaultState());
        world.at(.95, false, ordinary);
        world.at(1.0, false, ordinary); // Closed full-cell top; the sample/lighting cell is one higher.
        world.put(POS, ordinary.getDefaultState().withProperty(BlockHoneyLiquid.LEVEL, 4));
        world.at(.40, false, ordinary);
        world.at(.50, false, null); // A roof never lifts a non-source.
        world.put(POS.up(), ordinary.getDefaultState());
        world.at(.95, false, ordinary);
        world.at(1.02, false, ordinary);
        world.put(POS.up(), noDrown.getDefaultState());
        world.at(.95, false, null); // A different honey does not fill the lower cell.
        world.at(1.02, false, noDrown);
    }

    @Test public void nonDrowningHoneyRendersButAnAlternateCameraDoesNot() {
        Grid world = new Grid();
        world.put(POS, noDrown.getDefaultState());
        world.at(.8, false, noDrown);
        assertFalse(world.player.isInsideOfMaterial(Material.WATER));
        world.localView = false;
        world.at(.8, false, null);
        world.put(POS, ordinary.getDefaultState());
        world.at(.8, false, null);
        assertTrue(world.player.isInsideOfMaterial(Material.WATER)); // Breathing still uses the old result.
    }

    @Test public void preservesVanillaWaterAndDoesNotDrawForOtherCellsOrAnAdjacentColumn() {
        Grid world = new Grid();
        world.put(POS, Blocks.WATER.getDefaultState());
        world.at(.5, true, null);
        world.put(POS, Blocks.LAVA.getDefaultState());
        world.at(.5, false, null);
        world.put(POS, Blocks.AIR.getDefaultState());
        world.put(POS.east(), ordinary.getDefaultState());
        world.x = POS.getX() + .99;
        world.at(.5, false, null);
        world.x = POS.east().getX() + .01;
        world.at(.5, false, ordinary);
    }

    @Test public void ordinaryLookupFallsBackUnlessThePackSuppliesTheExactRawId() {
        ResourceLocation png = new ResourceLocation("resourcefulbees", "textures/block/honey/honey_underwater.png");
        SimpleReloadableResourceManager resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        HoneyScreenOverlay.OverlayTextures textures = new HoneyScreenOverlay.OverlayTextures();
        assertEquals(png, textures.resolve(resources, null));

        RawOverlayPack pack = new RawOverlayPack();
        resources.reloadResources(Collections.singletonList(pack));
        assertEquals(pack.raw, textures.resolve(resources, null));
        assertEquals(pack.raw, textures.resolve(resources, null));
        assertEquals(1, pack.opens);
        assertEquals(1, pack.closes);

        resources.reloadResources(Collections.emptyList());
        assertEquals(png, textures.resolve(resources, null));
    }

    private static final class RawOverlayPack implements IResourcePack {
        final ResourceLocation raw = new ResourceLocation("resourcefulbees", "block/honey/honey_underwater");
        int opens, closes;

        @Override public InputStream getInputStream(ResourceLocation id) {
            assertEquals(raw, id);
            opens++;
            return new ByteArrayInputStream(new byte[0]) {
                @Override public void close() { closes++; }
            };
        }

        @Override public boolean resourceExists(ResourceLocation id) { return raw.equals(id); }
        @Override public Set<String> getResourceDomains() { return Collections.singleton("resourcefulbees"); }
        @Override public <T extends IMetadataSection> T getPackMetadata(MetadataSerializer serializer, String section) { return null; }
        @Override public BufferedImage getPackImage() { return null; }
        @Override public String getPackName() { return "R93 overlay override"; }
    }

    @Test public void nativeEntryIsExactlyOneSameStackReplacement() throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/" + RENDERER_PATH)) {
            checkWeave(read(stream), "renderOverlays", "isInsideOfMaterial");
        }
        // The scoped offline runner also supplies the actual Forge SRG archive (not a renamed MCP fixture).
        String srg = System.getProperty("rb112.r93.srgForge");
        if (srg != null) {
            try (ZipFile jar = new ZipFile(srg); InputStream stream = jar.getInputStream(jar.getEntry(RENDERER_PATH))) {
                checkWeave(read(stream), "func_78447_b", "func_70055_a");
            }
        }
    }

    private static void checkWeave(byte[] before, String method, String water) {
        HoneyScreenOverlayTransformer transformer = new HoneyScreenOverlayTransformer();
        assertSame(before, transformer.transform("unrelated", "unrelated", before));
        byte[] after = transformer.transform(RENDERER, RENDERER, before);
        List<String> original = calls(before, method);
        List<String> actual = calls(after, method);
        List<String> expected = new ArrayList<>(original);
        int index = -1;
        for (int i = 0; i < original.size(); i++) {
            if (original.get(i).contains("." + water + "(")) {
                assertEquals(-1, index);
                index = i;
            }
        }
        assertTrue(index > 0);
        assertTrue(original.get(index - 1).contains(".isSpectator()Z")
                || original.get(index - 1).contains(".func_175149_v()Z"));
        assertTrue(original.get(index + 1).contains("ForgeEventFactory.renderWaterOverlay"));
        assertTrue(original.stream().anyMatch(call -> call.contains("ForgeEventFactory.renderFireOverlay")));
        expected.set(index, Opcodes.INVOKESTATIC + ":com/teamresourceful/resourcefulbees/client/HoneyScreenOverlay"
                + ".renderOrUseWater(Lnet/minecraft/client/entity/EntityPlayerSP;Lnet/minecraft/block/material/Material;)Z");
        assertEquals(expected, actual);
    }

    private static List<String> calls(byte[] bytes, String member) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        for (MethodNode method : node.methods) {
            if (!method.name.equals(member) || !method.desc.equals("(F)V")) continue;
            List<String> calls = new ArrayList<>();
            for (AbstractInsnNode instruction : method.instructions.toArray()) {
                if (!(instruction instanceof MethodInsnNode)) continue;
                MethodInsnNode call = (MethodInsnNode) instruction;
                calls.add(call.getOpcode() + ":" + call.owner + "." + call.name + call.desc);
            }
            return calls;
        }
        throw new AssertionError(member);
    }

    private static byte[] read(InputStream stream) throws Exception {
        assertNotNull(stream);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int count; (count = stream.read(buffer)) != -1; ) out.write(buffer, 0, count);
        return out.toByteArray();
    }

    private static BlockHoneyLiquid honey(String name, boolean drown) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", name);
        Fluid fluid = new Fluid(name, id, id);
        assertTrue(FluidRegistry.registerFluid(fluid));
        return new BlockHoneyLiquid(fluid, LegacyColor.WHITE, false, false, drown, false, false, false, false);
    }

    private static final class Grid extends World {
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        final EntityPlayer player;
        boolean localView = true;
        double x = POS.getX() + .5;

        Grid() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                    "r93-honey-overlay"), new WorldProviderSurface(), new Profiler(), true);
            provider.setWorld(this);
            player = new EntityPlayer(this, new GameProfile(new UUID(0L, 93L), "HoneyOverlay")) {
                @Override public boolean isSpectator() { return false; }
                @Override public boolean isCreative() { return false; }
            };
        }

        void at(double height, boolean vanillaWater, BlockHoneyLiquid expected) {
            player.setPosition(x, POS.getY() + height - player.getEyeHeight(), POS.getZ() + .5);
            List<BlockHoneyLiquid> drawn = new ArrayList<>();
            boolean water = HoneyScreenOverlay.resolve(player, Material.WATER, localView, (block, at) -> {
                assertEquals(new BlockPos(player.posX, player.posY + player.getEyeHeight(), player.posZ), at);
                drawn.add(block);
            });
            assertEquals(vanillaWater, water);
            assertEquals(expected == null ? 0 : 1, drawn.size());
            if (expected != null) assertSame(expected, drawn.get(0));
        }

        void put(BlockPos pos, IBlockState state) { states.put(pos, state); }
        @Override public BlockPos getSpawnPoint() { return POS; }
        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override protected IChunkProvider createChunkProvider() { throw new AssertionError("No chunks in the grid"); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
