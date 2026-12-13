package com.teamresourceful.resourcefulbees.smoke.generator;

import com.teamresourceful.resourcefulbees.generator.BlockHoneyGenerator;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.SPacketTimeUpdate;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod(modid = "rbgeneratorwindowclient", name = "RB generator window release probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees")
@Mod.EventBusSubscriber(modid = "rbgeneratorwindowclient", value = Side.CLIENT)
public final class HoneyGeneratorClientProbe {
    private static final String LANGUAGE = System.getProperty("rb.generatorWindowClient.language", "");
    private static final String WORLD = "GeneratorWindowProbe";
    private static final EnumFacing[] FACINGS = {EnumFacing.NORTH, EnumFacing.EAST, EnumFacing.SOUTH, EnumFacing.WEST};
    private static final int[][] WINDOWS = {{10, 5, 0, 16, 13, 12}, {4, 5, 10, 16, 13, 16},
            {0, 5, 4, 6, 13, 16}, {0, 5, 0, 12, 13, 6}};
    private static final String[] FRAMES = {"generator-empty.png", "generator-filled.png", "generator-drained.png"};
    private static final List<String> EVIDENCE = new ArrayList<>();
    private static BlockPos origin;
    private static int[] amounts, capacities;
    private static Future<int[][]> operation;
    private static int phase, scene, frames;
    private static long deadline, captureAfter;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || LANGUAGE.isEmpty() || phase >= 5) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (phase == 0 && mc.currentScreen instanceof GuiMainMenu) {
                Path path = mc.mcDataDir.toPath();
                check(Files.isRegularFile(path.resolve(".rb-generator-window-client")) && !Files.exists(path.resolve("saves/" + WORLD)),
                        "Use a fresh staged private profile");
                check(LANGUAGE.equals(mc.getLanguageManager().getCurrentLanguage().getLanguageCode()), "Wrong locale");
                mc.gameSettings.hideGUI = true;
                mc.gameSettings.fovSetting = 70;
                mc.gameSettings.thirdPersonView = 0;
                mc.gameSettings.clouds = 0;
                mc.gameSettings.pauseOnLostFocus = false;
                phase = 1;
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(140);
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT));
            } else if (phase == 1 && mc.world != null && mc.player != null && mc.getIntegratedServer() != null) {
                origin = mc.player.getPosition().add(4, 3, 4);
                submit(mc);
            } else if (phase == 2 && operation.isDone()) {
                int[][] snapshot = operation.get();
                amounts = snapshot[0];
                capacities = snapshot[1];
                phase = 3;
            } else if (phase == 3 && ready(mc)) {
                verifyMeshes(mc);
                frames = 0;
                // The opening chunk rebuild and daylight/lightmap can lag far more than a few frames on a fast GPU.
                captureAfter = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(scene == 0 ? 3500 : 1000);
                phase = 4;
            }
            if (phase != 0 && phase < 5) check(System.nanoTime() < deadline, "Timed out in scene " + scene + ", phase " + phase);
        } catch (Throwable failure) {
            fail(failure);
        }
    }

    private static void submit(Minecraft mc) {
        IntegratedServer server = mc.getIntegratedServer();
        UUID uuid = mc.player.getUniqueID();
        final int requested = scene;
        operation = server.callFromMainThread(() -> {
            EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(uuid);
            check(player != null, "No integrated player");
            WorldServer world = player.getServerWorld();
            if (requested == 0) place(world, player);
            else {
                TileHoneyGenerator target = tile(world, 0);
                int cap = target.tank().getCapacity();
                if (requested == 1) check(target.tank().fill(new FluidStack(fluid(0), cap), true) == cap, "Could not fill server witness");
                else check(target.tank().drain(cap, true).amount == cap, "Could not drain server witness");
            }
            int[][] data = new int[2][FACINGS.length];
            for (int i = 0; i < FACINGS.length; i++) {
                data[0][i] = tile(world, i).tank().getFluidAmount();
                data[1][i] = tile(world, i).tank().getCapacity();
            }
            return data;
        });
        phase = 2;
    }

    private static void place(WorldServer world, EntityPlayerMP player) {
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.setWorldTime(6000);
        player.connection.sendPacket(new SPacketTimeUpdate(world.getTotalWorldTime(), 6000, false));
        for (int x = -3; x <= 4; x++) for (int y = -2; y <= 3; y++) {
            // A fixed neutral backdrop through the empty window makes the framebuffer check independent of the distant sky.
            world.setBlockState(origin.add(x, y, 2), Blocks.QUARTZ_BLOCK.getDefaultState(), 3);
        }
        int baseCapacity = 0;
        for (int i = 0; i < FACINGS.length; i++) {
            check(world.setBlockState(pos(i), GeneratorContent.GENERATOR.getDefaultState()
                    .withProperty(BlockHoneyGenerator.FACING, FACINGS[i]).withProperty(BlockHoneyGenerator.ACTIVE, i % 2 != 0), 3),
                    "Could not place generator " + FACINGS[i]);
            TileHoneyGenerator tile = tile(world, i);
            tile.energy().receiveEnergy(tile.energy().getMaxEnergyStored(), false);
            if (i == 0) baseCapacity = tile.tank().getCapacity();
            if (i == 3) {
                tile.upgrades().setStackInSlot(0, new ItemStack(GeneratorContent.upgrade(0)));
                check(tile.tank().getCapacity() > baseCapacity, "Real upgrade failed to enlarge the tank");
            }
            if (i > 0) {
                int amount = i * tile.tank().getCapacity() / 4;
                check(tile.tank().fill(new FluidStack(fluid(i), amount), true) == amount, "Could not fill fixture " + FACINGS[i]);
            }
        }
        player.capabilities.allowFlying = true;
        player.capabilities.isFlying = true;
        player.sendPlayerAbilities();
        player.connection.setPlayerLocation(origin.getX() + .8125, origin.getY() + .563 - player.getEyeHeight(), origin.getZ() - 1.85, 0F, 0F);
    }

    private static boolean ready(Minecraft mc) {
        if (mc.player == null || mc.world == null || mc.currentScreen != null || Math.abs(mc.player.posX - origin.getX() - .8125) > .01
                || Math.abs(mc.player.posZ - origin.getZ() + 1.85) > .01) return false;
        for (int i = 0; i < FACINGS.length; i++) {
            TileEntity value = mc.world.getTileEntity(pos(i));
            if (!(value instanceof TileHoneyGenerator)) return false;
            TileHoneyGenerator tile = (TileHoneyGenerator) value;
            if (tile.tank().getFluidAmount() != amounts[i] || tile.tank().getCapacity() != capacities[i]) return false;
        }
        return true;
    }

    private static void verifyMeshes(Minecraft mc) {
        for (int i = 0; i < FACINGS.length; i++) {
            TileHoneyGenerator tile = tile(mc.world, i);
            TileEntitySpecialRenderer<TileHoneyGenerator> renderer = TileEntityRendererDispatcher.instance.getRenderer(tile);
            check(renderer != null && tile.hasFastRenderer() && !tile.shouldRenderInPass(0) && tile.shouldRenderInPass(1),
                    "No live translucent generator renderer: " + FACINGS[i]);
            IBlockState state = mc.world.getBlockState(pos(i));
            check(state.getValue(BlockHoneyGenerator.FACING) == FACINGS[i], "Incorrect synced facing");
            if (scene == 0) verifyWindow(mc, state, WINDOWS[i]);
            if (scene != 0 && i != 0) continue;
            BufferBuilder mesh = new BufferBuilder(2048);
            mesh.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
            renderer.renderTileEntityFast(tile, 0, 0, 0, 0, -1, 1, mesh);
            mesh.finishDrawing();
            int count = mesh.getVertexCount();
            check(count == (amounts[i] == 0 ? 0 : 24), "Wrong liquid vertex count: " + FACINGS[i] + "=" + count);
            if (count > 0) verifyVertices(mc, mesh, count, i);
            EVIDENCE.add(FACINGS[i] + " scene=" + scene + " server/client=" + amounts[i] + "/" + capacities[i] + " mB; vertices=" + count);
        }
    }

    private static void verifyWindow(Minecraft mc, IBlockState state, int[] bounds) {
        check(state.getBlock().canRenderInLayer(state, BlockRenderLayer.CUTOUT_MIPPED), "Binary alpha window is not cutout");
        IBakedModel baked = mc.getBlockRendererDispatcher().getModelForState(state);
        List<BakedQuad> faces = new ArrayList<>(baked.getQuads(state, null, 0));
        for (EnumFacing facing : EnumFacing.values()) faces.addAll(baked.getQuads(state, facing, 0));
        boolean found = false;
        for (BakedQuad quad : faces) {
            if (quad.getFace() != EnumFacing.UP) continue;
            double[] xyz = emptyBounds();
            int[] vertices = quad.getVertexData();
            int stride = vertices.length / 4;
            for (int n = 0; n < 4; n++) grow(xyz, Float.intBitsToFloat(vertices[n * stride]),
                    Float.intBitsToFloat(vertices[n * stride + 1]), Float.intBitsToFloat(vertices[n * stride + 2]));
            if (near(xyz[0], bounds[0] / 16D) && near(xyz[2], bounds[2] / 16D) && near(xyz[3], bounds[3] / 16D)
                    && near(xyz[4], bounds[4] / 16D) && near(xyz[1], xyz[4]) && near(xyz[5], bounds[5] / 16D)) {
                int[] pixels = quad.getSprite().getFrameTextureData(0)[0];
                check(Arrays.stream(pixels).anyMatch(p -> (p >>> 24) == 0) && Arrays.stream(pixels).anyMatch(p -> (p >>> 24) == 255),
                        "Original window alpha was not stitched");
                found = true;
                break;
            }
        }
        check(found, "Baked model has no window in the reference position: " + state);
    }

    private static void verifyVertices(Minecraft mc, BufferBuilder mesh, int count, int index) {
        int[] outer = WINDOWS[index];
        double inset = .1D / 16;
        double bottom = outer[1] / 16D + inset;
        double top = bottom + (outer[4] / 16D - inset - bottom) * (amounts[index] / (float) capacities[index]);
        double[] expected = {outer[0] / 16D + inset, bottom, outer[2] / 16D + inset, outer[3] / 16D - inset, top, outer[5] / 16D - inset};
        double[] actual = emptyBounds();
        ByteBuffer buffer = mesh.getByteBuffer();
        int stride = mesh.getVertexFormat().getNextOffset(), rgb = mesh.getVertexFormat().getColorOffset();
        int tex = mesh.getVertexFormat().getUvOffsetById(0);
        String spriteName = index == 2 ? "resourcefulbees:block/honey/custom_honey_still" : "resourcefulbees:block/honey/honey_still";
        TextureAtlasSprite sprite = mc.getTextureMapBlocks().getAtlasSprite(spriteName);
        check(spriteName.equals(sprite.getIconName()), "Missing original still sprite");
        for (int point = 0; point < count; point++) {
            int p = point * stride;
            grow(actual, buffer.getFloat(p), buffer.getFloat(p + 4), buffer.getFloat(p + 8));
            int r = buffer.get(p + rgb) & 255, g = buffer.get(p + rgb + 1) & 255, b = buffer.get(p + rgb + 2) & 255;
            check((buffer.get(p + rgb + 3) & 255) == 255 && (index == 2 ? Math.min(r, Math.min(g, b)) == 0 : r == 255 && g == 255 && b == 255),
                    "Incorrect fluid vertex tint for " + FACINGS[index]);
            float u = buffer.getFloat(p + tex), v = buffer.getFloat(p + tex + 4);
            check(u >= sprite.getMinU() && u < sprite.getMaxU() && v > sprite.getMinV() && v <= sprite.getMaxV(),
                    "Fluid vertices do not use cropped UVs from the original still sprite");
        }
        for (int k = 0; k < 6; k++) check(near(actual[k], expected[k]), "Wrong rotated mesh: " + FACINGS[index] + " " + Arrays.toString(actual));
    }

    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END || phase != 4 || ++frames < 30 || System.nanoTime() < captureAfter) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            Path screenshots = mc.mcDataDir.toPath().resolve("screenshots");
            ScreenShotHelper.saveScreenshot(mc.mcDataDir, FRAMES[scene], mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
            check(Files.size(screenshots.resolve(FRAMES[scene])) > 1000, "Missing framebuffer witness");
            if (++scene < FRAMES.length) {
                submit(mc);
            } else {
                BufferedImage empty = ImageIO.read(screenshots.resolve(FRAMES[0]).toFile());
                BufferedImage full = ImageIO.read(screenshots.resolve(FRAMES[1]).toFile());
                BufferedImage drained = ImageIO.read(screenshots.resolve(FRAMES[2]).toFile());
                int change = changes(empty, full), restore = changes(empty, drained);
                check(change > 400 && restore < change / 5, "Front window pixels did not follow the server tank: " + change + "/" + restore);
                EVIDENCE.add("real world framebuffer: " + change + " changed center pixels after fill; " + restore + " still changed after drain");
                String sentinel = "PASS RB112 GENERATOR WINDOW CLIENT " + LANGUAGE;
                EVIDENCE.add(sentinel);
                Files.write(mc.mcDataDir.toPath().resolve("generator-window-client-result.txt"), EVIDENCE, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
                FMLLog.log.info(sentinel);
                phase = 5;
                mc.shutdown();
            }
        } catch (Throwable failure) {
            fail(failure);
        }
    }

    private static int changes(BufferedImage before, BufferedImage after) {
        int width = before.getWidth(), height = before.getHeight(), radius = height / 10, changed = 0;
        check(width == after.getWidth() && height == after.getHeight(), "Frame size changed");
        for (int y = height / 2 - radius; y <= height / 2 + radius; y++) for (int x = width / 2 - radius; x <= width / 2 + radius; x++) {
            int a = before.getRGB(x, y), b = after.getRGB(x, y), distance = 0;
            for (int c = 0; c <= 16; c += 8) distance += Math.abs(((a >> c) & 255) - ((b >> c) & 255));
            if (distance > 35) changed++;
        }
        return changed;
    }

    private static BlockPos pos(int i) { return origin.east(i * 3); }
    private static Fluid fluid(int i) {
        Fluid result = HoneyContent.fromUpstream(new ResourceLocation("resourcefulbees", i == 2 ? "rainbow_honey_fluid_source" : "honey_fluid_source"));
        check(result != null, "Unregistered test honey");
        return result;
    }
    private static TileHoneyGenerator tile(World world, int i) {
        TileEntity value = world.getTileEntity(pos(i));
        check(value instanceof TileHoneyGenerator, "Missing tile at " + pos(i));
        return (TileHoneyGenerator) value;
    }
    private static boolean near(double a, double b) { return Math.abs(a - b) < .00001; }
    private static double[] emptyBounds() { return new double[]{1, 1, 1, 0, 0, 0}; }
    private static void grow(double[] xyz, double x, double y, double z) {
        xyz[0] = Math.min(xyz[0], x); xyz[1] = Math.min(xyz[1], y); xyz[2] = Math.min(xyz[2], z);
        xyz[3] = Math.max(xyz[3], x); xyz[4] = Math.max(xyz[4], y); xyz[5] = Math.max(xyz[5], z);
    }
    private static void check(boolean pass, String description) { if (!pass) throw new AssertionError(description); }
    private static void fail(Throwable failure) {
        phase = 6;
        FMLLog.log.error("Honey generator window client probe failed", failure);
        FMLCommonHandler.instance().exitJava(1, false);
    }
}
