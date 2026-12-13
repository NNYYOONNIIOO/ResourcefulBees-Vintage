package local.rb112.beepack;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.ResourcePackRepository;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Stock render manager, remote entities and native resource reload; reflection is observation only. */
@Mod(modid = BeeGeometryPackProbe.ID, name = "Bee Geometry Pack Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
@Mod.EventBusSubscriber(modid = BeeGeometryPackProbe.ID, value = Side.CLIENT)
public final class BeeGeometryPackProbe {
    static final String ID = "rb112beegeometrypackprobe";
    private static final String RUN = System.getProperty("rb112.beeGeometryPack.runId", "");
    private static final String WORLD = "bee-geometry-pack-fixture";
    private static final String PACK = "rb-icy-tall-torso-112.zip";
    private static final String RENDERER = "com.teamresourceful.resourcefulbees.client.RenderResourcefulBee";
    private static final String[] TYPES = {"resourcefulbees:icy_bee", "resourcefulbees:coal_bee"};
    private static final String[] MODELS = {"geckolib/models/slime.geo.json", "geckolib/models/ore.geo.json"};
    private static final String[] PHASES = {"disabled", "enabled", "withdrawn"};
    private static final int EDGE = 192, MATTE = 204;
    private static final long DEADLINE = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
    private static FutureTask<Tracked[]> placement;
    private static boolean started, finished;
    private static String waiting = "for the main menu";

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished || RUN.isEmpty()) return;
        Minecraft mc = Minecraft.getMinecraft();
        Path profile = mc.mcDataDir.toPath();
        try {
            require(Files.isRegularFile(profile.resolve(".bee-geometry-pack-fixture")), "Use the designated slot");
            require(System.nanoTime() - DEADLINE < 0, "Timed out " + waiting);
            if (!started && mc.currentScreen instanceof GuiMainMenu) {
                require(!Files.exists(profile.resolve("saves").resolve(WORLD)), "Need a fresh flat world");
                started = true;
                waiting = "for the integrated connection";
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(56L, GameType.CREATIVE, false, false, WorldType.FLAT));
            } else if (started && placement == null && inWorld(mc)) {
                MinecraftServer server = mc.getIntegratedServer();
                require(server != null && mc.world.isRemote, "Need a real integrated connection");
                UUID player = mc.player.getUniqueID();
                placement = new FutureTask<>(() -> spawn(server, player));
                server.addScheduledTask(placement);
                waiting = "for the integrated server thread";
            }
        } catch (Throwable failure) {
            fail(mc, failure);
        }
    }

    @SubscribeEvent public static void render(TickEvent.RenderTickEvent event) {
        // Run after a genuine world frame cached the camera/world/options in RenderManager.
        // Keep all six draws in one callback so there is no client tick between pack phases.
        if (event.phase != TickEvent.Phase.END || finished || placement == null || !placement.isDone()) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (!inWorld(mc)) return;
        try {
            Tracked[] tracked = placement.get(1, TimeUnit.SECONDS);
            EntityLiving[] bees = new EntityLiving[TYPES.length];
            for (int i = 0; i < TYPES.length; ++i) {
                Entity entity = mc.world.getEntityByID(tracked[i].id);
                waiting = "for tracked client " + TYPES[i] + " #" + tracked[i].id;
                if (entity == null || entity.ticksExisted < 3) return;
                require(entity instanceof EntityLiving && tracked[i].uuid.equals(entity.getUniqueID())
                        && new ResourceLocation(TYPES[i]).equals(EntityList.getKey(entity)), "Wrong " + waiting);
                EntityLiving bee = (EntityLiving) entity;
                if (!bee.isAIDisabled() || !bee.hasNoGravity() || bee.getDistanceSq(tracked[i].x, tracked[i].y, tracked[i].z) > .01D) return;
                require(bee.isEntityAlive() && !bee.isChild() && !bee.isInvisible() && !bee.canRenderOnFire(), "Bad bee state: " + waiting);
                bees[i] = bee;
            }
            capture(mc, bees);
            finished = true;
            mc.shutdown();
        } catch (Throwable failure) {
            fail(mc, failure);
        }
    }

    private static Tracked[] spawn(MinecraftServer server, UUID playerId) {
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(playerId);
        require(player != null, "Missing mirrored server player");
        WorldServer world = player.getServerWorld();
        Tracked[] tracked = new Tracked[TYPES.length];
        for (int i = 0; i < TYPES.length; ++i) {
            BlockPos at = player.getPosition().add(i == 0 ? -2 : 2, 2, 4);
            Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(TYPES[i]), world);
            require(entity instanceof EntityLiving, "Could not create " + TYPES[i]);
            EntityLiving bee = (EntityLiving) entity;
            bee.setNoAI(true);
            bee.setNoGravity(true);
            bee.setLocationAndAngles(at.getX() + .5D, at.getY(), at.getZ() + .5D, 0F, 0F);
            require(world.spawnEntity(bee), "Could not spawn " + TYPES[i]);
            tracked[i] = new Tracked(bee);
        }
        return tracked;
    }

    private static void capture(Minecraft mc, EntityLiving[] bees) throws Exception {
        waiting = "at resource pack discovery";
        Path profile = mc.mcDataDir.toPath();
        RenderManager render = mc.getRenderManager();
        require(mc.world.isRemote && mc.getIntegratedServer() != null && render.options == mc.gameSettings,
                "Expected the live integrated world render cache");
        require(OpenGlHelper.isFramebufferEnabled() && !mc.gameSettings.anaglyph && !mc.gameSettings.entityShadows,
                "Expected the staged RGB FBO settings");
        ResourcePackRepository repo = mc.getResourcePackRepository();
        repo.updateRepositoryEntriesAll();
        require(repo.getRepositoryEntries().isEmpty(), "Pack must start disabled");
        ResourcePackRepository.Entry pack = repo.getRepositoryEntriesAll().stream()
                .filter(entry -> PACK.equals(entry.getResourcePackName())).findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing staged " + PACK));
        require(mc.getResourceManager() instanceof IReloadableResourceManager, "Expected native reloadable resource manager");
        IReloadableResourceManager resources = (IReloadableResourceManager) mc.getResourceManager();
        JsonArray callbacks = new JsonArray();
        String[] during = {"register"};
        resources.registerReloadListener(manager -> {
            require(resources == manager && Minecraft.getMinecraft().isCallingFromMinecraftThread(), "Wrong reload delegate/thread");
            callbacks.add(during[0]);
        });

        RenderLivingBase<?>[] renderers = new RenderLivingBase<?>[bees.length];
        ModelBase[] hosts = new ModelBase[bees.length];
        int[] ages = new int[bees.length];
        for (int i = 0; i < bees.length; ++i) {
            Render<?> renderer = render.getEntityRenderObject(bees[i]);
            require(renderer instanceof RenderLivingBase && RENDERER.equals(renderer.getClass().getName()),
                    "Unexpected registered renderer for " + TYPES[i] + ": " + renderer);
            renderers[i] = (RenderLivingBase<?>) renderer;
            hosts[i] = renderers[i].getMainModel();
            ages[i] = bees[i].ticksExisted;
        }

        JsonObject result = new JsonObject();
        result.addProperty("protocol", "rb112-bee-geometry-pack/v1");
        result.addProperty("run_id", RUN);
        result.addProperty("java", System.getProperty("java.version"));
        result.addProperty("gpu", GL11.glGetString(GL11.GL_RENDERER));
        result.addProperty("integrated_remote", true);
        result.addProperty("manager", resources.getClass().getName());
        result.addProperty("edge", EDGE);
        result.addProperty("matte", MATTE);
        result.add("callbacks", callbacks);
        JsonArray phases = new JsonArray();
        result.add("phases", phases);
        BufferedImage sheet = new BufferedImage(EDGE * PHASES.length, EDGE * bees.length, BufferedImage.TYPE_INT_RGB);
        Set<Integer> icyBundled = Collections.emptySet(), icyOverride = Collections.emptySet();
        try (OutputStream raw = Files.newOutputStream(profile.resolve("frames.rgb"), StandardOpenOption.CREATE_NEW)) {
            for (int phase = 0; phase < PHASES.length; ++phase) {
                waiting = "in " + PHASES[phase];
                if (phase != 0) {
                    during[0] = PHASES[phase];
                    repo.setRepositories(phase == 1 ? Collections.singletonList(pack) : Collections.emptyList());
                    mc.refreshResources();
                    during[0] = "outside_refresh";
                }
                require(mc.getResourceManager() == resources && mc.getRenderManager() == render, "Client manager replaced " + waiting);
                JsonObject record = new JsonObject();
                record.addProperty("phase", PHASES[phase]);
                record.addProperty("callbacks", callbacks.size());
                record.addProperty("active_pack_count", repo.getRepositoryEntries().size());
                record.add("bundled_live_before", live(icyBundled));
                record.add("override_live_before", live(icyOverride));
                JsonArray rows = new JsonArray();
                record.add("bees", rows);
                for (int i = 0; i < bees.length; ++i) {
                    EntityLiving bee = bees[i];
                    require(mc.world.getEntityByID(bee.getEntityId()) == bee && bee.ticksExisted == ages[i]
                            && render.getEntityRenderObject(bee) == renderers[i] && renderers[i].getMainModel() == hosts[i],
                            "Entity/age/renderer/host changed " + waiting + ": " + TYPES[i]);
                    JsonObject row = new JsonObject();
                    row.addProperty("type", TYPES[i]);
                    row.addProperty("renderer", renderers[i].getClass().getName());
                    row.addProperty("entity_id", bee.getEntityId());
                    row.addProperty("entity_uuid", bee.getUniqueID().toString());
                    row.addProperty("client_tick", bee.ticksExisted);
                    row.add("resource", resource(resources, MODELS[i]));
                    byte[] image = draw(mc, render, bee);
                    // Never call selectedGeometry from the witness. Only the actual draw may update the selection.
                    ModelBase mesh = currentMesh(hosts[i]);
                    row.addProperty("bundled_mesh", mesh == hosts[i]);
                    row.add("torso_y", torsoY(mesh));
                    Set<Integer> ids = listIds(mesh);
                    row.add("list_ids", numbers(ids));
                    row.add("list_ids_live", live(ids));
                    rows.add(row);
                    // Sample deletion before any subsequent draw has a chance to reuse an ID.
                    if (i == 0) {
                        record.add("bundled_live_after_icy", live(icyBundled));
                        record.add("override_live_after_icy", live(icyOverride));
                        if (phase == 0) icyBundled = ids;
                        if (phase == 1) icyOverride = ids;
                    }
                    raw.write(image);
                    put(sheet, image, phase, i);
                }
                phases.add(record);
                FMLLog.log.info("Bee geometry pack {}: {}", RUN, record);
            }
        }
        require(ImageIO.write(sheet, "PNG", profile.resolve("contact.png").toFile()), "No PNG writer");
        Files.write(profile.resolve("result.json"), result.toString().getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    private static JsonObject resource(IReloadableResourceManager resources, String path) throws Exception {
        ResourceLocation id = new ResourceLocation("resourcefulbees", path);
        JsonObject result = new JsonObject();
        result.addProperty("id", id.toString());
        try (IResource chosen = resources.getResource(id)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            InputStream input = chosen.getInputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = input.read(buffer)) != -1; ) digest.update(buffer, 0, n);
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format("%02x", b & 255));
            result.addProperty("source", chosen.getResourcePackName());
            result.addProperty("sha256", hex.toString());
        }
        return result;
    }

    private static ModelBase currentMesh(ModelBase host) throws ReflectiveOperationException {
        Field field;
        try {
            field = field(host.getClass(), "packed");
        } catch (NoSuchFieldException archivedR55) {
            return host; // Still collect the pack-loading/pixel red on an archived release.
        }
        Object packed = field.get(host);
        Object baked = packed == null ? null : field(packed.getClass(), "baked").get(packed);
        return baked == null ? host : (ModelBase) baked;
    }

    private static JsonArray torsoY(ModelBase mesh) throws ReflectiveOperationException {
        ModelRenderer torso = (ModelRenderer) ((Map<?, ?>) field(mesh.getClass(), "parts").get(mesh)).get("torso");
        require(torso != null && torso.childModels != null, "Missing torso in the live mesh");
        ModelBox box = null;
        for (ModelRenderer child : torso.childModels) for (ModelBox cube : child.cubeList) {
            require(box == null, "Expected one torso cube");
            box = cube;
        }
        require(box != null, "Missing baked torso cube");
        JsonArray ys = new JsonArray();
        ys.add(box.posY1);
        ys.add(box.posY2);
        return ys;
    }

    private static Set<Integer> listIds(ModelBase mesh) throws ReflectiveOperationException {
        Field list;
        try {
            list = field(ModelRenderer.class, "field_78811_r");
        } catch (NoSuchFieldException mapped) {
            list = field(ModelRenderer.class, "displayList");
        }
        Set<Integer> ids = new LinkedHashSet<>();
        for (ModelRenderer part : mesh.boxList) {
            int id = list.getInt(part);
            if (id > 0) require(ids.add(id), "Duplicate ModelRenderer list ID: " + id);
        }
        return ids;
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static JsonArray numbers(Set<Integer> ids) {
        JsonArray result = new JsonArray();
        for (int id : ids) result.add(id);
        return result;
    }

    private static JsonArray live(Set<Integer> ids) {
        JsonArray result = new JsonArray();
        for (int id : ids) if (GL11.glIsList(id)) result.add(id);
        return result;
    }

    private static byte[] draw(Minecraft mc, RenderManager render, EntityLiving bee) {
        Framebuffer fbo = new Framebuffer(EDGE, EDGE, true);
        require(fbo.framebufferObject > 0, "Could not create a real framebuffer");
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GlStateManager.colorMask(true, true, true, true);
        GlStateManager.depthMask(true);
        fbo.setFramebufferColor(MATTE / 255F, MATTE / 255F, MATTE / 255F, 1F);
        fbo.framebufferClear();
        fbo.bindFramebuffer(true);
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        GlStateManager.ortho(-1.10D, 1.10D, -.65D, 1.55D, -8D, 8D);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        try {
            GlStateManager.rotate(12F, 1F, 0F, 0F);
            GlStateManager.rotate(32F, 0F, 1F, 0F);
            mc.entityRenderer.disableLightmap();
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.enableTexture2D();
            GlStateManager.disableLighting();
            GlStateManager.disableFog();
            GlStateManager.disableBlend();
            GlStateManager.enableDepth();
            GlStateManager.depthFunc(GL11.GL_LEQUAL);
            GlStateManager.enableAlpha();
            GlStateManager.alphaFunc(GL11.GL_GREATER, .1F);
            GlStateManager.color(1F, 1F, 1F, 1F);
            // Same fixed partial tick, world renderer and entity each time. Not GUI immediate-mode preview.
            render.renderEntity(bee, 0D, 0D, 0D, 0F, 1F, true);
            ByteBuffer gpu = BufferUtils.createByteBuffer(4 * EDGE * EDGE);
            GL11.glReadPixels(0, 0, EDGE, EDGE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, gpu);
            require(GL11.glGetError() == GL11.GL_NO_ERROR, "GPU readback failed for " + EntityList.getKey(bee));
            byte[] frame = new byte[3 * EDGE * EDGE];
            for (int y = 0; y < EDGE; ++y) for (int x = 0; x < EDGE; ++x) {
                int src = 4 * ((EDGE - 1 - y) * EDGE + x), dst = 3 * (y * EDGE + x);
                for (int c = 0; c < 3; ++c) frame[dst + c] = gpu.get(src + c);
            }
            return frame;
        } finally {
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_PROJECTION);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            fbo.deleteFramebuffer();
            mc.getFramebuffer().bindFramebuffer(true);
        }
    }

    private static void put(BufferedImage sheet, byte[] frame, int phase, int lane) {
        for (int y = 0; y < EDGE; ++y) for (int x = 0; x < EDGE; ++x) {
            int p = 3 * (y * EDGE + x);
            sheet.setRGB(phase * EDGE + x, lane * EDGE + y,
                    (frame[p] & 255) << 16 | (frame[p + 1] & 255) << 8 | (frame[p + 2] & 255));
        }
    }

    private static boolean inWorld(Minecraft mc) {
        return mc.world != null && mc.player != null && mc.currentScreen == null && !mc.isGamePaused();
    }

    private static void fail(Minecraft mc, Throwable failure) {
        finished = true;
        FMLLog.log.error("Bee geometry pack witness failed " + waiting, failure);
        mc.shutdown();
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException(reason);
    }

    private static final class Tracked {
        final int id;
        final UUID uuid;
        final double x, y, z;

        Tracked(EntityLiving bee) {
            id = bee.getEntityId();
            uuid = bee.getUniqueID();
            x = bee.posX;
            y = bee.posY;
            z = bee.posZ;
        }
    }
}
