package rbfluidprobe;

import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.renderer.ActiveRenderInfo;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.client.model.pipeline.LightUtil;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.property.IExtendedBlockState;
import net.minecraftforge.common.property.IUnlistedProperty;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidActionResult;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.io.File;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

@Mod(modid = NativeHoneyFluidProbe.MOD, name = "RB Native Honey Fluid Probe", version = "1",
     dependencies = "required-after:resourcefulbees", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = NativeHoneyFluidProbe.MOD, value = Side.CLIENT)
public final class NativeHoneyFluidProbe {
    public static final String MOD = "rbfluidprobe";
    private static final String WORLD = "RB-Native-Fluid-Smoke";
    private static final String[] COLUMNS = {"lava", "water", "honey", "rainbow", "mint"};
    private static final ResourceLocation[] STEMS = {new ResourceLocation("resourcefulbees", "honey"),
            new ResourceLocation("resourcefulbees", "rainbow_honey"), new ResourceLocation(MOD, "orchard/mint_honey")};
    private static final String[] FORGE_NAMES = {"resourcefulbees_honey", "resourcefulbees_rainbow_honey",
            "resourcefulbees_external/rbfluidprobe/orchard/mint_honey"};
    private static final int MINT = 0xFF63CE91;
    private static final BlockPos CHEST = new BlockPos(8, 8, 13);
    private static final BlockPos TRANSFER = new BlockPos(8, 10, 14);
    private static final List<String> ROWS = new ArrayList<>();
    private static final FloatBuffer MODELVIEW = GLAllocation.createDirectFloatBuffer(16);
    private static final FloatBuffer PROJECTION = GLAllocation.createDirectFloatBuffer(16);
    private static final long START = System.nanoTime();
    private static final Set<Integer> RAINBOW_COLORS = new LinkedHashSet<>();
    private static final Set<Integer> RAINBOW_STACK_COLORS = new LinkedHashSet<>();
    private static final boolean BASELINE = Boolean.getBoolean("rb.fluid.baseline");
    private static final boolean REOPEN = Boolean.getBoolean("rb.fluid.reopen");
    private static int phase, ticks, images;
    private static boolean armed, ready;

    public NativeHoneyFluidProbe() {}

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || phase < 0) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(System.nanoTime() - START < TimeUnit.SECONDS.toNanos(155), "timeout in phase " + phase);
            if (phase == 0) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                require(new File(mc.mcDataDir, ".rb-native-fluid-fixture").isFile(), "not the isolated profile");
                require(new File(mc.mcDataDir, "saves/" + WORLD).exists() == REOPEN, "wrong fresh/reopen profile");
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.viewBobbing = false;
                ROWS.add("runtime\t" + ForgeVersion.getVersion() + "\t"
                        + Loader.instance().getIndexedModList().get("farmers_future_delight").getVersion()
                        + "\t" + Loader.isModLoaded("actinium"));
                mc.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT).enableCommands());
                next(1);
                return;
            }
            if (mc.world == null || mc.player == null || mc.getIntegratedServer() == null) return;
            ++ticks;
            if (phase == 1 && mc.currentScreen == null && mc.player.ticksExisted > 12) {
                server(mc, () -> { setup(mc); return true; });
                next(2);
            } else if (phase == 2 && ticks >= 75 && sourceAndFlowReady(mc)) {
                inspectWorld(mc);
                ready = true;
                next(3);
            } else if (phase == 3 && !armed && (images == 0 || ticks >= 12)) {
                sampleAnimation(mc);
                armed = true;
            } else if (phase == 4) {
                ItemStack[] stacks = stacks();
                boolean synced = true;
                for (int i = 0; i < stacks.length; ++i) {
                    if (!ItemStack.areItemsEqual(mc.player.inventory.getStackInSlot(i), stacks[i])) synced = false;
                }
                if (synced) {
                    inspectBuckets(mc);
                    mc.displayGuiScreen(new GuiInventory(mc.player));
                    images = 0;
                    next(5);
                }
            } else if (phase == 5 && mc.currentScreen instanceof GuiInventory && !armed && ticks >= 14) {
                sampleAnimation(mc);
                armed = true;
            } else if (phase == 6) {
                require(BASELINE ? RAINBOW_COLORS.size() == 1 : RAINBOW_COLORS.size() >= 3,
                        "wrong Fluid#getColor() rainbow phase count: " + RAINBOW_COLORS);
                require(BASELINE ? RAINBOW_STACK_COLORS.size() == 1 : RAINBOW_STACK_COLORS.size() >= 3,
                        "wrong Fluid#getColor(FluidStack) rainbow phase count: " + RAINBOW_STACK_COLORS);
                ROWS.add("rainbow-API\t" + RAINBOW_COLORS.size() + "\t" + RAINBOW_STACK_COLORS.size());
                finish(mc, "PASS");
            }
        } catch (Throwable error) { fail(mc, error); }
    }

    @SubscribeEvent public static void worldRendered(RenderWorldLastEvent event) {
        if (phase != 3 || !armed || !ready) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, MODELVIEW);
            GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, PROJECTION);
            for (int i = 0; i < COLUMNS.length; ++i) {
                int x = column(i);
                for (int z : new int[]{4, 8}) {
                    // Project a small area on the sky-lit channel's surface, away from its edge faces.
                    BlockPos at = new BlockPos(x, 8, z);
                    IBlockState state = mc.world.getBlockState(at);
                    double y = 8.75;
                    if (state.getBlock() instanceof BlockFluidBase) {
                        IExtendedBlockState ex = (IExtendedBlockState) state.getBlock().getExtendedState(state, mc.world, at);
                        y = 8;
                        for (IUnlistedProperty<Float> corner : BlockFluidBase.LEVEL_CORNERS)
                            y += ex.getValue(corner) / 4F;
                    }
                    int[] a = project(mc, event.getPartialTicks(), x + .4, y, z + .42);
                    int[] b = project(mc, event.getPartialTicks(), x + .6, y, z + .58);
                    ROWS.add("world-crop\t" + images + "\t" + COLUMNS[i] + "\t" + (z == 4 ? "source" : "flow")
                            + "\t" + ((a[0] + b[0]) / 2) + "\t" + ((a[1] + b[1]) / 2));
                }
            }
        } catch (Throwable error) { fail(mc, error); }
    }

    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !armed || !(phase == 3 || phase == 5)) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (phase == 3) {
                photograph(mc, "world-" + images);
                if (++images >= 4) next(4);
                else { armed = false; ticks = 0; }
            } else {
                GuiInventory gui = (GuiInventory) mc.currentScreen;
                int scale = new ScaledResolution(mc).getScaleFactor();
                for (int i = 0; i < COLUMNS.length + 1; ++i) {
                    Slot slot = gui.inventorySlots.getSlot(36 + i);
                    require(ItemStack.areItemsEqual(slot.getStack(), stacks()[i]), "wrong real inventory slot " + i);
                    ROWS.add("bucket-crop\t" + images + "\t" + (i == COLUMNS.length ? "empty" : COLUMNS[i])
                            + "\t" + (gui.getGuiLeft() + slot.xPos) * scale + "\t" + (gui.getGuiTop() + slot.yPos) * scale
                            + "\t" + scale);
                }
                photograph(mc, "inventory-" + images);
                if (++images >= 4) next(6);
                else { armed = false; ticks = 0; }
            }
        } catch (Throwable error) { fail(mc, error); }
    }

    private static void setup(Minecraft mc) {
        EntityPlayerMP player = mc.getIntegratedServer().getPlayerList().getPlayers().get(0);
        WorldServer world = (WorldServer) player.world;
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.setWorldTime(6000L);
        world.getWorldInfo().setRaining(false);
        world.getWorldInfo().setThundering(false);
        if (!REOPEN) {
            for (int i = 0; i < COLUMNS.length; ++i) {
                int x = column(i);
                for (int z = 6; z <= 11; ++z) {
                    for (int dx = -1; dx <= 1; ++dx) {
                        world.setBlockState(new BlockPos(x + dx, 7, z), Blocks.QUARTZ_BLOCK.getDefaultState());
                        if (dx != 0 || z == 6 || z == 11)
                            world.setBlockState(new BlockPos(x + dx, 8, z), Blocks.STONEBRICK.getDefaultState());
                    }
                }
                world.setBlockState(new BlockPos(x, 8, 10), sourceBlock(i).getDefaultState());
                // A contained pool has a level surface, so native ModelFluid selects its still sprite.
                for (int dx = -1; dx <= 1; ++dx) for (int z = 3; z <= 5; ++z) {
                    world.setBlockState(new BlockPos(x + dx, 7, z), Blocks.QUARTZ_BLOCK.getDefaultState());
                    if (dx != 0 || z != 4) world.setBlockState(new BlockPos(x + dx, 8, z), Blocks.STONEBRICK.getDefaultState());
                }
                world.setBlockState(new BlockPos(x, 8, 4), sourceBlock(i).getDefaultState());
            }
            world.setBlockState(CHEST, Blocks.CHEST.getDefaultState());
            TileEntityChest chest = (TileEntityChest) world.getTileEntity(CHEST);
            for (int i = 0; i < STEMS.length; ++i) {
                BlockPos p = CHEST.add(i - 1, 0, 1);
                world.setBlockState(p, HoneyPotContent.POT.getDefaultState());
                TileHoneyPot pot = (TileHoneyPot) world.getTileEntity(p);
                require(pot.tank().fill(new FluidStack(variant(i).fluid(), 500 + i), true) == 500 + i, "failed initial tank fill");
                chest.setInventorySlotContents(i, new ItemStack(variant(i).bucket()));
            }
        }
        TileEntityChest chest = (TileEntityChest) world.getTileEntity(CHEST);
        for (int i = 0; i < STEMS.length; ++i) {
            HoneyContent.Variant v = variant(i);
            checkIds(v, i);
            assertContents(chest.getStackInSlot(i), v);
            TileHoneyPot pot = (TileHoneyPot) world.getTileEntity(CHEST.add(i - 1, 0, 1));
            FluidStack stored = pot.tank().getFluid();
            require(stored != null && stored.getFluid() == v.fluid() && stored.amount == 500 + i, "wrong saved tank contents: " + v.stem);
            require(world.getBlockState(new BlockPos(column(i + 2), 8, 4)).getBlock() == v.liquid(), "wrong saved source block " + v.stem);
            verifyTransfer(world, player, v);
            ROWS.add("save\t" + (REOPEN ? "reopened" : "created") + "\t" + v.bucket().getRegistryName()
                    + "\t" + v.liquid().getRegistryName() + "\t" + v.fluid().getName() + "\t" + stored.amount);
        }
        ItemStack[] shown = stacks();
        for (int i = 0; i < shown.length; ++i) player.inventory.setInventorySlotContents(i, shown[i]);
        player.inventory.currentItem = 8;
        player.inventoryContainer.detectAndSendChanges();
        player.capabilities.allowFlying = true;
        player.capabilities.isFlying = true;
        player.sendPlayerAbilities();
        player.connection.setPlayerLocation(8.5D, 14.75D, -2.0D, 0F, 44F);
    }

    private static void verifyTransfer(WorldServer world, EntityPlayerMP player, HoneyContent.Variant v) {
        ItemStack full = new ItemStack(v.bucket());
        assertContents(new ItemStack(full.writeToNBT(new NBTTagCompound())), v);
        FluidStack stack = new FluidStack(v.fluid(), Fluid.BUCKET_VOLUME);
        NBTTagCompound tag = stack.writeToNBT(new NBTTagCompound());
        require(v.fluid().getName().equals(tag.getString("FluidName")), "wrong legacy fluid NBT name");
        require(FluidStack.loadFluidStackFromNBT(tag).getFluid() == v.fluid(), "world fluid NBT is not round-trippable");
        IFluidHandlerItem handler = FluidUtil.getFluidHandler(full.copy());
        require(handler.drain(1000, true).getFluid() == v.fluid() && handler.getContainer().getItem() == Items.BUCKET,
                "full bucket capability should drain to an empty vanilla bucket");
        world.setBlockToAir(TRANSFER);
        FluidActionResult placed = FluidUtil.tryPlaceFluid(player, world, TRANSFER, full.copy(), stack);
        require(placed.isSuccess() && placed.getResult().getItem() == Items.BUCKET
                && world.getBlockState(TRANSFER).getBlock() == v.liquid(), "Forge capability place went wrong: " + v.stem);
        ActionResult<ItemStack> result = ForgeEventFactory.onBucketUse(player, world, new ItemStack(Items.BUCKET),
                new RayTraceResult(new Vec3d(TRANSFER).addVector(.5, .9, .5), EnumFacing.UP, TRANSFER));
        require(result != null && result.getType() == EnumActionResult.SUCCESS && world.isAirBlock(TRANSFER), "vanilla bucket fill failed: " + v.stem);
        assertContents(result.getResult(), v);
    }

    private static boolean sourceAndFlowReady(Minecraft mc) {
        for (int i = 2; i < COLUMNS.length; ++i)
            if (mc.world.getBlockState(new BlockPos(column(i), 8, 8)).getBlock() != sourceBlock(i)) return false;
        return true;
    }

    private static void inspectWorld(Minecraft mc) {
        for (int i = 0; i < STEMS.length; ++i) {
            HoneyContent.Variant v = variant(i);
            checkIds(v, i);
            Fluid f = v.fluid();
            int color = f.getColor();
            int want = BASELINE || i == 0 ? -1 : i == 2 ? MINT : color;
            require((color >>> 24) == 255 && color == want && (BASELINE || i != 1 || saturated(color)), "wrong Forge world/base RGB " + v.stem);
            BlockPos p = new BlockPos(column(i + 2), 8, 4);
            require(i == 1 && !BASELINE ? saturated(f.getColor(mc.world, p)) : f.getColor(mc.world, p) == want,
                    "wrong world-aware Fluid#getColor for " + v.stem);
            if (i == 2) require(f.getStill().toString().equals("rbfluidprobe:blocks/mint_still")
                    && f.getFlowing().toString().equals("rbfluidprobe:blocks/mint_flow"), "custom still/flow was lost");
            inspectWorldModel(mc, v, i, p, f.getStill(), "source");
            inspectWorldModel(mc, v, i, p.south(4), f.getFlowing(), "flow");
            ROWS.add("api\t" + COLUMNS[i + 2] + "\t" + hex(color) + "\t" + f.getStill() + "\t" + f.getFlowing());
            // Exercise the actual Forge world fog path that reads the Fluid rather than BlockColors.
            EntityOtherPlayerMP eye = new EntityOtherPlayerMP(mc.world, mc.player.getGameProfile());
            Vec3d offset = ActiveRenderInfo.getCameraPosition();
            eye.setPosition(p.getX() + .5 - offset.x, p.getY() + .2 - offset.y, p.getZ() + .5 - offset.z);
            Vec3d fog = v.liquid().getFogColor(mc.world, p, mc.world.getBlockState(p), eye, new Vec3d(.43, .29, .17), 1F);
            int rgb = (int) Math.round(fog.x * 255) << 16 | (int) Math.round(fog.y * 255) << 8 | (int) Math.round(fog.z * 255);
            require(i == 1 && !BASELINE ? saturated(rgb) : rgb == (want & 0xFFFFFF), "incorrect world fog color " + fog);
            ROWS.add("fog\t" + COLUMNS[i + 2] + "\t" + hex(0xFF000000 | rgb));
        }
    }

    private static void inspectWorldModel(Minecraft mc, HoneyContent.Variant v, int i, BlockPos p, ResourceLocation sprite, String kind) {
        IBlockState state = mc.world.getBlockState(p);
        require(state.getBlock() == v.liquid() && (state.getValue(BlockFluidBase.LEVEL) == 0) == kind.equals("source"), "wrong world " + kind);
        IBakedModel baked = mc.getBlockRendererDispatcher().getModelForState(state);
        List<BakedQuad> top = baked.getQuads(v.liquid().getExtendedState(state, mc.world, p), EnumFacing.UP, 0L);
        require(top.size() >= 1, "no rendered top face " + kind + " " + v.stem);
        BakedQuad quad = top.get(0);
        require(quad.getSprite().getIconName().equals(sprite.toString()), "wrong atlas sprite on world " + kind + ": " + quad.getSprite().getIconName());
        int multiplier = mc.getBlockColors().colorMultiplier(state, mc.world, p, quad.getTintIndex());
        int bakedColor = vertexColor(quad);
        String colors = hex(bakedColor) + "/" + hex(multiplier) + " with index " + quad.getTintIndex();
        ROWS.add("quad\t" + COLUMNS[i + 2] + "\t" + kind + "\t" + hex(bakedColor) + "\t" + hex(multiplier)
                + "\t" + quad.getSprite().getIconName());
        if (i == 0) require(bakedColor == -1 && neutral(multiplier), "ordinary honey art must not be tinted twice: " + colors);
        if (i == 1) require(bakedColor == -1 && saturated(multiplier), "rainbow world quads must leave tint to the live pass: " + colors);
        if (i == 2) {
            require(BASELINE ? bakedColor == -1 && (multiplier & 0xFFFFFF) == (MINT & 0xFFFFFF)
                    : bakedColor == MINT && neutral(multiplier), "mint should have exactly one color source: " + colors);
        }
    }

    private static void inspectBuckets(Minecraft mc) {
        for (int i = 0; i < STEMS.length; ++i) {
            HoneyContent.Variant v = variant(i);
            ItemStack stack = new ItemStack(v.bucket());
            assertContents(stack, v);
            IBakedModel baked = mc.getRenderItem().getItemModelWithOverrides(stack, mc.world, mc.player);
            Set<String> base = new LinkedHashSet<>(), fluid = new LinkedHashSet<>(), cover = new LinkedHashSet<>();
            for (BakedQuad q : baked.getQuads(null, null, 0L)) {
                String name = q.getSprite().getIconName();
                if (q.getTintIndex() == 0) base.add(name);
                if (q.getTintIndex() == 1) { fluid.add(name); require(vertexColor(q) == -1, "bucket liquid should have neutral vertex tint"); }
                if (q.getTintIndex() == 2) cover.add(name);
            }
            if (BASELINE) require(base.contains("minecraft:items/bucket_empty") && cover.isEmpty()
                    && !fluid.contains(v.fluid().getStill().toString()), "baseline is not the old overlay model");
            else require(base.size() == 1 && base.contains("forge:items/bucket_base")
                    && fluid.size() == 1 && fluid.contains(v.fluid().getStill().toString())
                    && cover.size() == 1 && cover.contains("forge:items/bucket_cover"),
                    "bucket did not use Forge's native base, real still sprite and vanilla cover: " + base + " " + fluid + " " + cover);
            int tint = mc.getItemColors().colorMultiplier(stack, 1);
            require(i == 0 ? neutral(tint) : i == 1 ? saturated(tint) : (tint & 0xFFFFFF) == (MINT & 0xFFFFFF), "wrong item liquid tint");
            require(neutral(mc.getItemColors().colorMultiplier(stack, 0)) && neutral(mc.getItemColors().colorMultiplier(stack, 2)),
                    "wrong tint on metal bucket base/cover");
            ROWS.add("bucket\t" + COLUMNS[i + 2] + "\t" + baked.getClass().getName() + "\t" + base + "\t" + fluid + "\t" + cover + "\t" + hex(tint));
        }
        TextureAtlasSprite mask = mc.getTextureMapBlocks().getAtlasSprite("forge:items/bucket_fluid");
        ROWS.add("mask\t" + mask.getIconName() + "\t" + mask.getIconWidth() + "\t" + mask.getIconHeight());
        if (!BASELINE) require("forge:items/bucket_fluid".equals(mask.getIconName()), "native bucket mask was not stitched");
    }

    private static int vertexColor(BakedQuad quad) {
        for (int i = 0; i < quad.getFormat().getElementCount(); ++i) {
            if (quad.getFormat().getElement(i).getUsage() != VertexFormatElement.EnumUsage.COLOR) continue;
            float[] data = new float[4];
            LightUtil.unpack(quad.getVertexData(), data, quad.getFormat(), 0, i);
            return Math.round(data[3] * 255) << 24 | Math.round(data[0] * 255) << 16
                    | Math.round(data[1] * 255) << 8 | Math.round(data[2] * 255);
        }
        throw new AssertionError("missing color vertex element");
    }

    private static void sampleAnimation(Minecraft mc) {
        HoneyContent.Variant v = variant(1);
        int color = v.fluid().getColor(), stack = v.fluid().getColor(new FluidStack(v.fluid(), 1000));
        RAINBOW_COLORS.add(color);
        RAINBOW_STACK_COLORS.add(stack);
        ROWS.add("phase\t" + (phase == 3 ? "world" : "inventory") + "\t" + images + "\t" + hex(color) + "\t" + hex(stack));
        // The production block also marks visible rainbow chunks dirty from ordinary random display ticks.
        // Test rebuild timing deterministically without replacing the world renderer or altering the color clock.
        if (phase == 3) {
            BlockPos p = new BlockPos(column(3), 8, 8);
            v.liquid().randomDisplayTick(mc.world.getBlockState(p), mc.world, p, mc.world.rand);
        }
    }

    private static int[] project(Minecraft mc, float partial, double x, double y, double z) {
        Entity e = mc.getRenderViewEntity();
        float[] at = {(float) (x - (e.lastTickPosX + (e.posX - e.lastTickPosX) * partial)),
                (float) (y - (e.lastTickPosY + (e.posY - e.lastTickPosY) * partial)),
                (float) (z - (e.lastTickPosZ + (e.posZ - e.lastTickPosZ) * partial)), 1};
        float[] eye = transform(MODELVIEW, at), clip = transform(PROJECTION, eye);
        return new int[]{Math.round((.5F + .5F * clip[0] / clip[3]) * mc.displayWidth),
                Math.round((.5F - .5F * clip[1] / clip[3]) * mc.displayHeight)};
    }

    private static float[] transform(FloatBuffer matrix, float[] value) {
        float[] out = new float[4];
        for (int i = 0; i < 4; ++i)
            for (int j = 0; j < 4; ++j) out[i] += matrix.get(i + j * 4) * value[j];
        return out;
    }

    private static void checkIds(HoneyContent.Variant v, int i) {
        require(v.fluid().getName().equals(FORGE_NAMES[i]) && FluidRegistry.getFluid(FORGE_NAMES[i]) == v.fluid()
                && HoneyContent.fromUpstream(v.id("_fluid_source")) == v.fluid()
                && HoneyContent.fromUpstream(v.id("_fluid_flowing")) == v.fluid()
                && Block.REGISTRY.getObject(v.id("_fluid_block")) == v.liquid()
                && Item.REGISTRY.getObject(v.id("_bucket")) == v.bucket(), "registry or old fluid IDs changed for " + v.stem);
    }
    private static void assertContents(ItemStack stack, HoneyContent.Variant v) {
        FluidStack f = FluidUtil.getFluidContained(stack);
        require(stack.getItem() == v.bucket() && f != null && f.getFluid() == v.fluid() && f.amount == 1000,
                "wrong dedicated bucket stack/capability " + v.stem);
    }
    private static Block sourceBlock(int i) { return i == 0 ? Blocks.LAVA : i == 1 ? Blocks.WATER : variant(i - 2).liquid(); }
    private static int column(int i) { return 2 + 3 * i; }
    private static ItemStack[] stacks() {
        return new ItemStack[]{new ItemStack(Items.LAVA_BUCKET), new ItemStack(Items.WATER_BUCKET),
                new ItemStack(variant(0).bucket()), new ItemStack(variant(1).bucket()), new ItemStack(variant(2).bucket()), new ItemStack(Items.BUCKET)};
    }
    private static HoneyContent.Variant variant(int i) {
        return HoneyContent.variants().stream().filter(v -> v.stem.equals(STEMS[i])).findFirst()
                .orElseThrow(() -> new AssertionError("missing " + STEMS[i]));
    }
    private static boolean neutral(int color) { return (color & 0xFFFFFF) == 0xFFFFFF; }
    private static boolean saturated(int color) { return (color & 0xFFFFFF) != 0xFFFFFF && (color & 0xFFFFFF) != 0; }
    private static String hex(int c) { return String.format("%08x", c); }
    private static <T> T server(Minecraft mc, Callable<T> call) throws Exception {
        FutureTask<T> task = new FutureTask<>(call);
        mc.getIntegratedServer().addScheduledTask(task);
        return task.get(8, TimeUnit.SECONDS);
    }
    private static void next(int value) { phase = value; ticks = 0; armed = false; }
    private static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
    private static void photograph(Minecraft mc, String name) throws Exception {
        File dir = new File(mc.mcDataDir, "fluid-captures");
        dir.mkdirs();
        require(ImageIO.write(ScreenShotHelper.createScreenshot(mc.displayWidth, mc.displayHeight, mc.getFramebuffer()), "PNG", new File(dir, name + ".png")), "no PNG encoder");
    }
    private static void fail(Minecraft mc, Throwable error) {
        error.printStackTrace();
        finish(mc, "FAIL phase=" + phase + ": " + error);
    }
    private static void finish(Minecraft mc, String result) {
        phase = -1;
        ROWS.add(0, result);
        try { Files.write(new File(mc.mcDataDir, "rb-native-fluid-results.tsv").toPath(), ROWS, StandardCharsets.UTF_8); }
        catch (Exception error) { throw new IllegalStateException(error); }
        finally { mc.shutdown(); }
    }
}
