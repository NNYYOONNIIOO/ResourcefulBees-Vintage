package local.rb112.beekeeper;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.RenderVillager;
import net.minecraft.client.renderer.entity.RenderZombieVillager;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.EntityZombieVillager;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.VillagerRegistry;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@Mod(modid = AppearanceProbe.ID, name = "Beekeeper Appearance Probe", version = "2", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1];required-after:jei@[4.16.1.1013]")
@Mod.EventBusSubscriber(modid = AppearanceProbe.ID, value = Side.CLIENT)
public final class AppearanceProbe {
    static final String ID = "rb112beekeeperappearanceprobe";
    private static final ResourceLocation BEEKEEPER = new ResourceLocation("resourcefulbees", "beekeeper");
    private static final String WORLD = "render-only-beekeepers";
    private static final int EDGE = 384;
    private static final int CLEAR_RGB = 0x303030;
    private static final float CLEAR = 48 / 255F;
    private static final float PARTIAL = .25F;
    private static VillagerProfession namesake;
    private static boolean started, finished;
    private static Frame active;

    @SubscribeEvent public static void professions(RegistryEvent.Register<VillagerProfession> event) {
        namesake = new VillagerProfession(ID + ":beekeeper", "minecraft:textures/entity/villager/villager.png",
                "minecraft:textures/entity/zombie_villager/zombie_villager.png");
        event.getRegistry().register(namesake);
    }

    @SubscribeEvent public static void start(TickEvent.ClientTickEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        if (event.phase == TickEvent.Phase.END && !started && mc.currentScreen instanceof GuiMainMenu) {
            started = true;
            require(!Files.exists(mc.mcDataDir.toPath().resolve("saves").resolve(WORLD)), "fresh game directory required");
            mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT));
        }
    }

    @SubscribeEvent public static void observe(RenderLivingEvent.Post<?> event) {
        if (active != null && event.getEntity() == active.entity) {
            active.renderers.add(event.getRenderer().getClass().getName());
        }
    }

    @SubscribeEvent public static void draw(TickEvent.RenderTickEvent event) throws IOException {
        if (event.phase != TickEvent.Phase.END || !started || finished) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.world == null || mc.player == null || mc.currentScreen != null) return;
        finished = true;
        Path game = mc.mcDataDir.toPath();
        List<String> receipt = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        try {
            require(OpenGlHelper.isFramebufferEnabled(), "real framebuffer unavailable");
            VillagerProfession beekeeper = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(BEEKEEPER);
            require(beekeeper != null && namesake != null && beekeeper.getSkin().equals(namesake.getSkin())
                    && beekeeper.getZombieSkin().equals(namesake.getZombieSkin()), "missing matching base skins");
            Path frames = Files.createDirectory(game.resolve("appearance-frames"));
            Framebuffer target = new Framebuffer(EDGE, EDGE, true);
            try {
                require(target.framebufferObject > 0, "framebuffer was not created");
                target.setFramebufferColor(CLEAR, CLEAR, CLEAR, 1);
                for (boolean zombie : new boolean[]{false, true}) {
                    ResourceLocation overlay = overlayPath(zombie);
                    require(mc.getTextureManager().loadTexture(overlay, new TracedTexture(overlay)), "could not load " + overlay);
                }
                EntityLivingBase ffdVillager = nativeFarmer(mc, false);
                EntityLivingBase ffdZombie = nativeFarmer(mc, true);
                Frame liveBefore = capture(mc, target, frames, "ffd-villager-before", ffdVillager);
                Frame zombieBefore = capture(mc, target, frames, "ffd-zombie-villager-before", ffdZombie);
                // Every frame is drawn synchronously in one render tick into the same FBO.
                for (boolean zombie : new boolean[]{false, true}) {
                    String kind = zombie ? "zombie-villager" : "villager";
                    ResourceLocation overlay = overlayPath(zombie);
                    EntityLivingBase entity = fixture(mc, zombie, beekeeper, false, false);
                    freezePose(entity);
                    Render<?> renderer = mc.getRenderManager().getEntityRenderObject(entity);
                    Class<?> stock = zombie ? RenderZombieVillager.class : RenderVillager.class;
                    require(renderer.getClass() == stock, "not the stock renderer for " + kind);
                    List<?> original = layerList(renderer);
                    List<?> layers = new ArrayList<>(original);
                    Frame cold = zombie ? capture(mc, target, frames, kind + "-cold-first-render", entity) : null;
                    // The cold zombie draw lets FFD allocate ForgeData itself. Give the live
                    // fixture a compound up front, before taking any strict NBT snapshots.
                    if (!zombie) entity.getEntityData();
                    Frame adult = compare(mc, target, frames, kind + "-adult", stock, entity, beekeeper, overlay, receipt, failures);
                    if (cold != null) compareColdZombie(cold, adult, overlay, receipt, failures);
                    setChild(entity, true);
                    compare(mc, target, frames, kind + "-baby", stock, entity, beekeeper, null, receipt, failures);
                    entity.setInvisible(true);
                    compare(mc, target, frames, kind + "-invisible-baby", stock, entity, beekeeper, null, receipt, failures);
                    setChild(entity, false);
                    compare(mc, target, frames, kind + "-invisible-adult", stock, entity, beekeeper, null, receipt, failures);
                    boolean unchanged = layerList(renderer) == original && layers.equals(original);
                    receipt.add(kind + " shared_layers_unchanged=" + unchanged + " size=" + layers.size());
                    check(unchanged, kind + " shared layer list changed", failures);
                }
                compareNative(mc, target, frames, "villager", "RenderModernVillager", ffdVillager, liveBefore, receipt, failures);
                compareNative(mc, target, frames, "zombie-villager", "RenderModernZombieVillager", ffdZombie, zombieBefore, receipt, failures);
                reproduceOldFixture(mc, target, frames, beekeeper, receipt, failures);
            } finally {
                target.deleteFramebuffer();
                mc.getFramebuffer().bindFramebuffer(true);
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            failures.add(failure.toString());
        } finally {
            for (String failure : failures) receipt.add("FAIL: " + failure);
            receipt.add((failures.isEmpty() ? "PASS" : "FAIL") + " RB112 BEEKEEPER APPEARANCE");
            try {
                Files.write(game.resolve("appearance-smoke.txt"), receipt, StandardCharsets.UTF_8);
            } finally {
                mc.shutdown();
            }
        }
    }

    private static Frame compare(Minecraft mc, Framebuffer target, Path frames, String label, Class<?> stock,
                                EntityLivingBase entity, VillagerProfession beekeeper, ResourceLocation overlay,
                                List<String> receipt, List<String> failures) throws IOException {
        Frame first = capture(mc, target, frames, label + "-beekeeper", entity);
        setProfession(entity, namesake);
        Frame control = capture(mc, target, frames, label + "-namesake", entity);
        setProfession(entity, beekeeper);
        Frame repeat = capture(mc, target, frames, label + "-beekeeper-repeat", entity);
        boolean stateHeld = first.state.equals(control.state) && first.state.equals(repeat.state)
                && first.state.equals(stateExceptProfession(entity));
        int changed = first.difference(control);
        int repaint = first.difference(repeat);
        receipt.add(label + " changed_pixels=" + changed + " repeat_pixels=" + repaint + " state_held=" + stateHeld
                + " foreground=" + first.foreground() + "/" + control.foreground() + "/" + repeat.foreground()
                + " overlay_requests=" + first.textures + "/" + control.textures + "/" + repeat.textures
                + " completed_renderers=" + first.renderers + "/" + control.renderers + "/" + repeat.renderers);
        check(stateHeld, label + " changed non-profession state", failures);
        check(first.renderedBy(stock.getName()) && control.renderedBy(stock.getName()) && repeat.renderedBy(stock.getName()),
                label + " did not complete all three stock renders", failures);
        check(repaint == 0, label + " is not stable on same-profession redraw", failures);
        check(first.used(overlay) && control.used(null) && repeat.used(overlay), label + " unexpected overlay texture requests", failures);
        check(overlay == null ? changed == 0 : changed > 1000, label + " unexpected profession pixel difference: " + changed, failures);
        if (!entity.isInvisible()) {
            check(first.visibleAndUnclipped() && control.visibleAndUnclipped(), label + " visible frame was blank or clipped", failures);
        }
        return first;
    }

    private static void compareColdZombie(Frame cold, Frame warm, ResourceLocation overlay,
                                          List<String> receipt, List<String> failures) {
        NBTTagCompound coldNbt = (NBTTagCompound) cold.state.get(0);
        NBTTagCompound warmNbt = ((NBTTagCompound) warm.state.get(0)).copy();
        boolean initEmpty = !coldNbt.hasKey("ForgeData") && warmNbt.hasKey("ForgeData", 10)
                && warmNbt.getCompoundTag("ForgeData").hasNoTags();
        warmNbt.removeTag("ForgeData");
        boolean otherwiseSame = coldNbt.equals(warmNbt) && cold.state.subList(1, cold.state.size())
                .equals(warm.state.subList(1, warm.state.size()));
        int changed = cold.difference(warm);
        receipt.add("zombie-villager-cold-first-render empty_forge_data_initialized=" + initEmpty
                + " other_state_held=" + otherwiseSame + " changed_pixels=" + changed);
        check(initEmpty && otherwiseSame && changed == 0 && cold.used(overlay)
                        && cold.renderedBy(RenderZombieVillager.class.getName()),
                "cold zombie differed by more than first allocation of empty ForgeData", failures);
    }

    private static void compareNative(Minecraft mc, Framebuffer target, Path frames, String kind, String expected,
                                      EntityLivingBase entity, Frame before, List<String> receipt, List<String> failures) throws IOException {
        Frame after = capture(mc, target, frames, "ffd-" + kind + "-after", entity);
        int changed = before.difference(after);
        boolean stateHeld = before.state.equals(after.state) && before.state.equals(stateExceptProfession(entity));
        String renderer = "xy177.farmersfuturedelight.client.render." + expected;
        receipt.add("ffd-" + kind + " changed_pixels=" + changed + " state_held=" + stateHeld + " foreground=" + before.foreground() + "/" + after.foreground()
                + " completed_renderers=" + before.renderers + "/" + after.renderers);
        check(before.renderedBy(renderer) && after.renderedBy(renderer) && before.used(null) && after.used(null)
                && changed == 0 && stateHeld && before.visibleAndUnclipped(), "FFD native " + kind + " changed or did not draw", failures);
    }

    private static void reproduceOldFixture(Minecraft mc, Framebuffer target, Path frames, VillagerProfession beekeeper,
                                            List<String> receipt, List<String> failures) throws IOException {
        // The failed v1 test left constructor-generated heading unpinned on two different entities.
        // Use the *same* profession on both here to rule it out as the source of pixel differences.
        EntityLivingBase a = fixture(mc, false, beekeeper, true, false);
        EntityLivingBase b = fixture(mc, false, beekeeper, true, false);
        float aYaw = a.rotationYawHead;
        float bYaw = b.rotationYawHead;
        Frame first = capture(mc, target, frames, "old-fixture-baby-a", a);
        Frame random = capture(mc, target, frames, "old-fixture-baby-b", b);
        b.rotationYaw = a.rotationYaw;
        b.rotationYawHead = a.rotationYawHead;
        Frame aligned = capture(mc, target, frames, "old-fixture-baby-b-aligned", b);
        // Also use a deterministic, in-range heading offset, in case the RNG picked nearly equal angles.
        b.rotationYawHead = aYaw < 3F ? aYaw + 3F : aYaw - 3F;
        Frame yawOnly = capture(mc, target, frames, "old-fixture-baby-b-yaw-only", b);
        int afterAligning = first.difference(aligned);
        int withYawOnly = first.difference(yawOnly);
        receipt.add("old-fixture-baby head_yaw=" + aYaw + "/" + bYaw + " changed_pixels=" + first.difference(random)
                + " aligned_pixels=" + afterAligning + " yaw_only_pixels=" + withYawOnly);
        check(afterAligning == 0 && withYawOnly > 0 && first.visibleAndUnclipped()
                && first.used(null) && random.used(null) && aligned.used(null) && yawOnly.used(null)
                && Arrays.asList(first, random, aligned, yawOnly).stream().allMatch(frame -> frame.renderedBy(RenderVillager.class.getName())),
                "original-fixture heading witness did not isolate a no-overlay pose difference", failures);
    }

    private static List<?> stateExceptProfession(EntityLivingBase entity) {
        NBTTagCompound nbt = entity.writeToNBT(new NBTTagCompound());
        nbt.removeTag("Profession");
        nbt.removeTag("ProfessionName");
        // NBT includes position/rotation, age, equipment and ForgeData (FFD's client state).
        // Pin the interpolated render-only inputs as well; NBT does not include these.
        return Arrays.asList(nbt.copy(), entity.isChild(), entity.isInvisible(), entity.ticksExisted,
                entity.prevRotationPitch, entity.prevRotationYaw, entity.rotationYawHead, entity.prevRotationYawHead,
                entity.renderYawOffset, entity.prevRenderYawOffset, entity.limbSwing, entity.limbSwingAmount,
                entity.prevLimbSwingAmount, entity.getSwingProgress(PARTIAL), entity.hurtTime, entity.deathTime);
    }

    private static void freezePose(EntityLivingBase entity) {
        entity.rotationYaw = entity.prevRotationYaw = entity.renderYawOffset = entity.prevRenderYawOffset = 0;
        entity.rotationYawHead = entity.prevRotationYawHead = 12;
        entity.rotationPitch = entity.prevRotationPitch = -6;
        entity.limbSwing = 1.4F;
        entity.limbSwingAmount = entity.prevLimbSwingAmount = .38F;
    }

    private static ResourceLocation overlayPath(boolean zombie) {
        return new ResourceLocation("resourcefulbees", "textures/entity/"
                + (zombie ? "zombie_villager" : "villager") + "/profession/beekeeper.png");
    }

    private static EntityLivingBase nativeFarmer(Minecraft mc, boolean zombie) {
        EntityLivingBase entity = fixture(mc, zombie, VillagerRegistry.FARMER, false, false);
        freezePose(entity);
        NBTTagCompound state = new NBTTagCompound();
        state.setBoolean("modern", true);
        state.setString("sourceProfession", "minecraft:farmer");
        state.setString("type", "plains");
        state.setString("profession", "farmer");
        state.setInteger("level", 1);
        entity.getEntityData().setTag("farmers_future_delight:" + (zombie ? "zombie_villager" : "villager") + "_client_state", state);
        return entity;
    }

    private static List<?> layerList(Render<?> renderer) {
        return ObfuscationReflectionHelper.getPrivateValue(RenderLivingBase.class, (RenderLivingBase<?>) renderer, "field_177097_h");
    }

    private static EntityLivingBase fixture(Minecraft mc, boolean zombie, VillagerProfession profession, boolean child, boolean invisible) {
        // Attached to the client world for rendering, but never ticked, spawned or saved.
        EntityLivingBase entity = zombie ? new EntityZombieVillager(mc.world) : new EntityVillager(mc.world);
        setProfession(entity, profession);
        setChild(entity, child);
        entity.setPosition(mc.player.posX, mc.player.posY + 2, mc.player.posZ);
        entity.setInvisible(invisible);
        entity.ticksExisted = 120;
        return entity;
    }

    private static void setChild(EntityLivingBase entity, boolean child) {
        if (entity instanceof EntityZombieVillager) ((EntityZombieVillager) entity).setChild(child);
        else ((EntityVillager) entity).setGrowingAge(child ? -24000 : 0);
        require(entity.isChild() == child, "could not set fixture age");
    }

    private static void setProfession(EntityLivingBase entity, VillagerProfession profession) {
        if (entity instanceof EntityZombieVillager) {
            EntityZombieVillager zombie = (EntityZombieVillager) entity;
            zombie.setForgeProfession(profession);
            require(zombie.getForgeProfession() == profession, "could not switch zombie profession");
        } else {
            EntityVillager villager = (EntityVillager) entity;
            villager.setProfession(profession);
            require(villager.getProfessionForge() == profession, "could not switch villager profession");
        }
    }

    private static Frame capture(Minecraft mc, Framebuffer target, Path frames, String name, EntityLivingBase entity) throws IOException {
        Frame frame = new Frame(entity);
        boolean shadows = mc.getRenderManager().isRenderShadow();
        GlStateManager.colorMask(true, true, true, true);
        GlStateManager.depthMask(true);
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glDisable(GL11.GL_DITHER);
        target.framebufferClear();
        target.bindFramebuffer(true);
        mc.entityRenderer.disableLightmap();
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GlStateManager.matrixMode(GL11.GL_TEXTURE);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        GlStateManager.ortho(-1.35, 1.35, -.35, 2.35, -8, 8);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        try {
            GlStateManager.rotate(12, 1, 0, 0);
            GlStateManager.rotate(25, 0, 1, 0);
            GlStateManager.enableDepth();
            GlStateManager.depthFunc(GL11.GL_LEQUAL);
            GlStateManager.disablePolygonOffset();
            GlStateManager.disableRescaleNormal();
            GlStateManager.disableNormalize();
            GlStateManager.disableColorMaterial();
            GlStateManager.bindTexture(0);
            GlStateManager.enableTexture2D();
            GlStateManager.disableLighting();
            GlStateManager.disableFog();
            GlStateManager.disableBlend();
            GlStateManager.enableAlpha();
            GlStateManager.alphaFunc(GL11.GL_GREATER, .1F);
            GlStateManager.color(1, 1, 1, 1);
            mc.getRenderManager().setRenderShadow(false);
            Render<EntityLivingBase> renderer = mc.getRenderManager().getEntityRenderObject(entity);
            active = frame;
            try {
                renderer.doRender(entity, 0, 0, 0, 0, PARTIAL);
            } finally {
                active = null;
            }
            ByteBuffer rgba = BufferUtils.createByteBuffer(4 * EDGE * EDGE);
            GL11.glReadPixels(0, 0, EDGE, EDGE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba);
            int error = GL11.glGetError();
            require(error == GL11.GL_NO_ERROR, name + " OpenGL error " + error);
            for (int i = 0; i < frame.rgb.length; i++) {
                int offset = ((EDGE - 1 - i / EDGE) * EDGE + i % EDGE) * 4;
                frame.rgb[i] = ((rgba.get(offset) & 255) << 16) | ((rgba.get(offset + 1) & 255) << 8) | (rgba.get(offset + 2) & 255);
            }
        } finally {
            mc.getRenderManager().setRenderShadow(shadows);
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.matrixMode(GL11.GL_TEXTURE);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_PROJECTION);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            GlStateManager.popMatrix();
            mc.getFramebuffer().bindFramebuffer(true);
        }
        BufferedImage image = new BufferedImage(EDGE, EDGE, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, EDGE, EDGE, frame.rgb, 0, EDGE);
        require(ImageIO.write(image, "PNG", frames.resolve(name + ".png").toFile()), "no PNG writer");
        return frame;
    }

    /** Normal SimpleTexture loading, with a trace at TextureManager's per-bind ID lookup. */
    private static final class TracedTexture extends SimpleTexture {
        private final ResourceLocation resource;

        private TracedTexture(ResourceLocation resource) {
            super(resource);
            this.resource = resource;
        }

        @Override public int getGlTextureId() {
            if (active != null) active.textures.add(resource);
            return super.getGlTextureId();
        }
    }

    private static final class Frame {
        private final EntityLivingBase entity;
        private final int[] rgb = new int[EDGE * EDGE];
        private final List<ResourceLocation> textures = new ArrayList<>();
        private final List<String> renderers = new ArrayList<>();

        private final List<?> state;

        private Frame(EntityLivingBase entity) {
            this.entity = entity;
            this.state = stateExceptProfession(entity);
        }

        private boolean used(ResourceLocation overlay) {
            return textures.equals(overlay == null ? Collections.emptyList() : Collections.singletonList(overlay));
        }

        private boolean renderedBy(String renderer) { return renderers.equals(Collections.singletonList(renderer)); }

        private int foreground() {
            int count = 0;
            for (int pixel : rgb) if (pixel != CLEAR_RGB) count++;
            return count;
        }

        private boolean visibleAndUnclipped() {
            if (foreground() <= 1000) return false;
            for (int i = 0; i < EDGE; ++i) {
                if (rgb[i] != CLEAR_RGB || rgb[(EDGE - 1) * EDGE + i] != CLEAR_RGB
                        || rgb[i * EDGE] != CLEAR_RGB || rgb[i * EDGE + EDGE - 1] != CLEAR_RGB) return false;
            }
            return true;
        }

        private int difference(Frame other) {
            int count = 0;
            for (int i = 0; i < rgb.length; ++i) if (rgb[i] != other.rgb[i]) count++;
            return count;
        }
    }

    private static void check(boolean condition, String message, List<String> failures) {
        if (!condition) failures.add(message);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
