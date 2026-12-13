package local.rb112.jarTooltip;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.entity.RenderEntityItem;
import net.minecraft.client.renderer.entity.RenderItemFrame;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityItemFrame;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.EnumHandSide;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.event.RenderItemInFrameEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.client.event.RenderSpecificHandEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.util.glu.GLU;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

import static local.rb112.jarTooltip.BeeJarTooltipProbe.require;

/** Observe one synchronized capture in the normal world framebuffer; no render or texture replacement. */
final class BeeJarContextsWitness {
    private enum View {
        FIRST_RIGHT("first-right", "FIRST_PERSON_RIGHT_HAND", "RenderSpecificHandEvent", EnumHand.MAIN_HAND, 0),
        THIRD_RIGHT("third-right", "THIRD_PERSON_RIGHT_HAND", "RenderPlayerEvent.Post", EnumHand.MAIN_HAND, 2),
        FIRST_LEFT("first-left", "FIRST_PERSON_LEFT_HAND", "RenderSpecificHandEvent", EnumHand.OFF_HAND, 0),
        THIRD_LEFT("third-left", "THIRD_PERSON_LEFT_HAND", "RenderPlayerEvent.Post", EnumHand.OFF_HAND, 2),
        GROUND("ground", "GROUND", "RenderWorldLastEvent", null, 0),
        FIXED("fixed", "FIXED", "RenderItemInFrameEvent", null, 0);

        final String file, context, callback;
        final EnumHand hand;
        final int perspective;

        View(String file, String context, String callback, EnumHand hand, int perspective) {
            this.file = file;
            this.context = context;
            this.callback = callback;
            this.hand = hand;
            this.perspective = perspective;
        }
    }

    private static final View[] VIEWS = View.values();
    private static final String SPRITES = "resourcefulbees:item/";
    private static final double FRAME_STANDOFF = 2.5, SURVIVAL_ENTITY_REACH = 3.0;
    private final JsonArray frames = new JsonArray(), actions = new JsonArray();
    private FutureTask<Integer> setup;
    private FutureTask<Boolean> onServer;
    private FutureTask<JsonObject> pickupCheck;
    private JsonObject pickupProof;
    // Logical-server-only pickup witness; published to the client by pickupCheck.
    private EntityItem pickupTarget;
    private ItemStack nativePickupStack = ItemStack.EMPTY;
    private long nativePickupTick;
    private int nativePickupEvents, deadIndexPolls;
    private ItemStack jar;
    private BlockPos origin;
    private EntityItem drop;
    private UUID player, dropUuid;
    private int frameId, dropId = -1, next, stable;
    private boolean ready, swapToLeft, swapToRight, dropped, returned, aimingAtFrame, mounted, checkingMount;
    private JsonObject observed, frameTrace, frameAim;

    boolean complete() { return next == VIEWS.length; }
    String stage() {
        if (complete()) return "complete";
        return VIEWS[next] == View.FIXED && frameTrace != null
                ? "fixed (" + frameTrace.get("state").getAsString() + ")" : VIEWS[next].file;
    }

    JsonObject receipt() {
        JsonObject result = new JsonObject();
        result.add("actions", actions);
        result.add("frames", frames);
        if (pickupProof != null) result.add("pickup", pickupProof);
        if (frameTrace != null) result.add("frame_trace", frameTrace);
        if (frameAim != null) result.add("frame_aim", frameAim);
        return result;
    }

    void tick(Minecraft mc, MinecraftServer server, ItemStack synchronizedCoal) throws Exception {
        if (complete()) return;
        if (setup == null) {
            jar = synchronizedCoal.copy();
            player = mc.player.getUniqueID();
            origin = mc.player.getPosition();
            require(!jar.isEmpty() && jar.getCount() == 1 && ItemBeeJar.hasCapturedBee(jar) && !jar.hasEffect()
                    && mc.player.getPrimaryHand() == EnumHandSide.RIGHT && mc.player.getHeldItemOffhand().isEmpty(),
                    "expected a real non-foil capture and right-dominant survival player");
            setup = schedule(server, () -> prepareScene(serverPlayer(server)));
            mc.gameSettings.viewBobbing = false;
            return;
        }
        if (!setup.isDone()) return;
        if (frameId == 0) {
            frameId = setup.get();
            select(mc, BeeJarCaptureZhCn.Sample.COAL.output);
            action("select-capture");
        }
        View view = VIEWS[next];
        mc.gameSettings.thirdPersonView = view.perspective;
        if (view.hand != null) {
            if (view.hand == EnumHand.OFF_HAND && !swapToLeft) {
                require(same(mc.player.getHeldItemMainhand()) && mc.player.getHeldItemOffhand().isEmpty(), "swap-to-left source changed");
                swapToLeft = true;
                swap(mc);
                action("swap-to-offhand");
            }
            stable = matchesHands(mc, view.hand) ? stable + 1 : 0;
            ready = stable >= 8;
        } else if (view == View.GROUND) {
            ground(mc, server);
        } else {
            frame(mc, server);
        }
    }

    private void ground(Minecraft mc, MinecraftServer server) throws Exception {
        if (!swapToRight) {
            require(matchesHands(mc, EnumHand.OFF_HAND), "swap-back source changed");
            swapToRight = true;
            swap(mc);
            action("swap-to-mainhand");
            return;
        }
        if (!dropped) {
            if (!matchesHands(mc, EnumHand.MAIN_HAND)) return;
            dropped = true;
            mc.player.dropItem(false); // EntityPlayerSP -> normal DROP_ITEM packet -> real ItemToss.
            action("drop-one");
            return;
        }
        if (drop == null) {
            for (Entity e : mc.world.loadedEntityList) {
                if (!(e instanceof EntityItem) || !same(((EntityItem) e).getItem())) continue;
                require(drop == null, "multiple copies of tossed capture");
                drop = (EntityItem) e;
            }
            if (drop == null) return;
            dropId = drop.getEntityId();
            dropUuid = drop.getUniqueID();
            onServer = schedule(server, () -> {
                EntityPlayerMP p = serverPlayer(server);
                Entity e = p.world.getEntityByID(dropId);
                return e instanceof EntityItem && same(((EntityItem) e).getItem()) && dropUuid.equals(e.getUniqueID())
                        && p.getName().equals(((EntityItem) e).getThrower()) && p.getHeldItemMainhand().isEmpty();
            });
        }
        if (!onServer.isDone()) return;
        require(onServer.get(), "no authoritative native toss for the observed drop");
        require(drop.isEntityAlive() && mc.world.getEntityByID(dropId) == drop, "tracked drop vanished before the frame");
        aim(mc, drop.posX, drop.posY + .19, drop.posZ);
        ready = drop.getAge() >= 22 && mc.player.getHeldItemMainhand().isEmpty() && mc.player.getHeldItemOffhand().isEmpty();
    }

    private void frame(Minecraft mc, MinecraftServer server) throws Exception {
        if (!returned) {
            returned = true;
            onServer = schedule(server, () -> {
                EntityPlayerMP p = serverPlayer(server);
                Entity e = p.world.getEntityByID(dropId);
                require(e instanceof EntityItem && same(((EntityItem) e).getItem()) && dropUuid.equals(e.getUniqueID()), "drop lost before native pickup");
                pickupTarget = (EntityItem) e;
                p.connection.setPlayerLocation(e.posX, origin.getY(), e.posZ, 180, 0);
                return true; // Position only. Vanilla collision/pickup moves the stack.
            });
            action("approach-for-native-pickup");
            return;
        }
        if (!onServer.isDone()) return;
        require(onServer.get(), "server stage failed in frame scene");
        if (!aimingAtFrame) {
            if (mc.world.getEntityByID(dropId) != null) return;
            int pickupSlot = capturedSlot(mc.player.inventory);
            if (pickupSlot < 0) return; // The collect and slot packets can arrive in different ticks.
            if (pickupCheck == null) {
                pickupCheck = schedule(server, () -> confirmPickup(serverPlayer(server)));
                return;
            }
            if (!pickupCheck.isDone()) return;
            pickupProof = pickupCheck.get();
            pickupCheck = null;
            if (pickupProof == null) return; // The server still indexes the already collected, dead drop.
            require(pickupSlot == pickupProof.get("server_slot").getAsInt(), "native pickup slots differ between client and server");
            pickupProof.addProperty("client_slot", pickupSlot);
            pickupProof.addProperty("client_stack", mc.player.inventory.getStackInSlot(pickupSlot).serializeNBT().toString());
            FMLLog.log.info("[bee jar contexts] authoritative pickup {}", pickupProof);
            aimingAtFrame = true;
            onServer = schedule(server, () -> {
                EntityPlayerMP p = serverPlayer(server);
                require(same(p.inventory.getStackInSlot(pickupSlot)), "recovered stack changed before frame approach");
                Entity target = p.world.getEntityByID(frameId);
                require(target instanceof EntityItemFrame && target.isEntityAlive(), "server wall frame missing before approach: " + frameId);
                EntityItemFrame frame = (EntityItemFrame) target;
                require(frame.facingDirection == EnumFacing.SOUTH && frame.onValidSurface()
                        && frame.getDisplayedItem().isEmpty() && frame.getRotation() == 0, "invalid empty server wall frame");
                // Stand in front of the actual frame, inside the stock 3-block survival entity pick range.
                p.connection.setPlayerLocation(frame.posX, origin.getY(), frame.posZ + FRAME_STANDOFF, 180, 0);
                FMLLog.log.info("[bee jar contexts] approached empty frame {} from {}, center {}, bounds {}",
                        frameId, p.getPositionVector(), frame.getPositionVector(), frame.getEntityBoundingBox());
                return true;
            });
            select(mc, pickupSlot);
            action("recovered-same-stack");
            return;
        }
        Entity e = mc.world.getEntityByID(frameId);
        if (!(e instanceof EntityItemFrame) || !e.isEntityAlive()) {
            traceFrame(mc, null, "waiting-for-tracked-frame");
            return;
        }
        EntityItemFrame frame = (EntityItemFrame) e;
        aim(mc, frame.posX, frame.posY, frame.posZ);
        if (!mounted) {
            // Read the normal rendered mouse-over, not a synthetic hit or a click against a bare ID.
            double hitDistance = traceFrame(mc, frame, "waiting-for-survival-ray");
            RayTraceResult hit = mc.objectMouseOver;
            if (mc.getRenderViewEntity() != mc.player || mc.playerController.extendedReach() || hit == null
                    || hit.typeOfHit != RayTraceResult.Type.ENTITY || hit.entityHit != frame || hitDistance > SURVIVAL_ENTITY_REACH) return;
            if (!matchesHands(mc, EnumHand.MAIN_HAND)) {
                frameTrace.addProperty("state", "waiting-for-recovered-main-hand");
                return;
            }
            require(frame.getDisplayedItem().isEmpty() && frame.facingDirection == EnumFacing.SOUTH && frame.getRotation() == 0,
                    "client wall frame should be empty, south-facing and unrotated");
            frameAim = frameTrace;
            frameAim.addProperty("state", "native-survival-hit");
            FMLLog.log.info("[bee jar contexts] frame aim {}", frameAim);
            mounted = true;
            require(mc.playerController.interactWithEntity(mc.player, frame, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS,
                    "stock frame interaction was not accepted");
            action("insert-via-aimed-use-entity");
            return;
        }
        if (!same(frame.getDisplayedItem()) || !mc.player.getHeldItemMainhand().isEmpty()) {
            traceFrame(mc, frame, "waiting-for-mounted-stack-sync");
            return;
        }
        if (!checkingMount) {
            traceFrame(mc, frame, "waiting-for-authoritative-mount");
            checkingMount = true;
            UUID frameUuid = frame.getUniqueID();
            onServer = schedule(server, () -> {
                EntityPlayerMP p = serverPlayer(server);
                Entity tracked = p.world.getEntityByID(frameId);
                require(tracked instanceof EntityItemFrame && frameUuid.equals(tracked.getUniqueID()) && tracked.isEntityAlive(),
                        "mounted server frame missing or replaced");
                EntityItemFrame mountedFrame = (EntityItemFrame) tracked;
                require(same(mountedFrame.getDisplayedItem()), "mounted server frame did not receive the exact recovered jar");
                require(mountedFrame.getRotation() == 0 && mountedFrame.facingDirection == EnumFacing.SOUTH
                        && p.getHeldItemMainhand().isEmpty(), "mounted server frame changed pose or did not consume the hand stack");
                FMLLog.log.info("[bee jar contexts] authoritative mount {} ({}), rotation 0, empty main hand", frameId, frameUuid);
                return true;
            });
            return;
        }
        traceFrame(mc, frame, "waiting-for-stock-frame-render");
        ready = true;
    }

    private double traceFrame(Minecraft mc, EntityItemFrame frame, String state) {
        Vec3d eye = mc.player.getPositionEyes(1F);
        RayTraceResult ray = mc.objectMouseOver;
        JsonObject trace = new JsonObject();
        trace.addProperty("state", state);
        trace.addProperty("frame_id", frameId);
        trace.addProperty("eye", eye.toString());
        trace.addProperty("first_person_player", mc.getRenderViewEntity() == mc.player && mc.gameSettings.thirdPersonView == 0);
        trace.addProperty("extended_reach", mc.playerController.extendedReach());
        trace.addProperty("selected_slot", mc.player.inventory.currentItem);
        trace.addProperty("recovered_main_hand", matchesHands(mc, EnumHand.MAIN_HAND));
        trace.addProperty("main_hand_empty", mc.player.getHeldItemMainhand().isEmpty());
        if (frame != null) {
            trace.addProperty("frame_uuid", frame.getUniqueID().toString());
            trace.addProperty("center", frame.getPositionVector().toString());
            trace.addProperty("bounds", frame.getEntityBoundingBox().toString());
            trace.addProperty("facing", frame.facingDirection == null ? "unset" : frame.facingDirection.getName());
            trace.addProperty("rotation", frame.getRotation());
            trace.addProperty("displayed_empty", frame.getDisplayedItem().isEmpty());
            trace.addProperty("displayed_matches", same(frame.getDisplayedItem()));
        }
        trace.addProperty("ray_type", ray == null ? "none" : ray.typeOfHit.name());
        if (ray != null && ray.entityHit != null) trace.addProperty("ray_entity_id", ray.entityHit.getEntityId());
        double hitDistance = ray != null && ray.hitVec != null ? eye.distanceTo(ray.hitVec) : Double.POSITIVE_INFINITY;
        if (Double.isFinite(hitDistance)) {
            trace.addProperty("ray_point", ray.hitVec.toString());
            trace.addProperty("ray_distance", hitDistance);
        }
        frameTrace = trace;
        return hitDistance;
    }

    void pickedUp(PlayerEvent.ItemPickupEvent event) {
        if (event.player.world.isRemote || event.getOriginalEntity() != pickupTarget || !event.player.getUniqueID().equals(player)) return;
        // A post-insertion event, carrying the amount actually transferred, not the cancellable pre-event.
        nativePickupEvents++;
        nativePickupStack = event.getStack().copy();
        nativePickupTick = event.player.world.getTotalWorldTime();
    }

    private JsonObject confirmPickup(EntityPlayerMP player) {
        require(nativePickupEvents == 1 && same(nativePickupStack), "missing exact native ItemPickupEvent for the tracked drop");
        int slot = capturedSlot(player.inventory);
        require(slot >= 0 && slot < 9, "authoritative pickup not present in a unique hotbar slot: " + slot);
        Entity indexed = player.world.getEntityByID(dropId);
        if (indexed != null) {
            require(indexed == pickupTarget && !indexed.isEntityAlive(), "collected drop still live or replaced on server");
            // The collect packet and inventory sync precede WorldServer.onEntityRemoved; queued tasks run before that cleanup.
            require(++deadIndexPolls <= 20, "server did not clear the dead drop index after native pickup");
            return null;
        }
        JsonObject row = new JsonObject();
        row.addProperty("callback", "ItemPickupEvent");
        row.addProperty("event_count", nativePickupEvents);
        row.addProperty("drop_id", dropId);
        row.addProperty("drop_uuid", dropUuid.toString());
        row.addProperty("player_uuid", player.getUniqueID().toString());
        row.addProperty("server_tick", nativePickupTick);
        row.addProperty("server_slot", slot);
        row.addProperty("server_stack", player.inventory.getStackInSlot(slot).serializeNBT().toString());
        row.addProperty("event_stack", nativePickupStack.serializeNBT().toString());
        row.addProperty("dead_index_polls", deadIndexPolls);
        row.addProperty("server_drop_unindexed", true);
        return row;
    }

    private int capturedSlot(InventoryPlayer inventory) {
        int slot = -1;
        for (int i = 0; i < inventory.getSizeInventory(); i++) {
            if (!same(inventory.getStackInSlot(i))) continue;
            require(slot == -1, "duplicate captured stack after pickup");
            slot = i;
        }
        return slot;
    }

    private int prepareScene(EntityPlayerMP p) {
        WorldServer world = p.getServerWorld();
        // Extend the capture fixture floor in the throw direction; a separate normal wall frame to the north.
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 8; z++) {
            world.setBlockState(origin.add(x, -1, z), Blocks.GRASS.getDefaultState());
        }
        for (int x = -1; x <= 1; x++) for (int y = 0; y <= 2; y++) {
            world.setBlockState(origin.add(x, y, -4), Blocks.QUARTZ_BLOCK.getDefaultState());
        }
        world.setWorldTime(6000);
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        EntityItemFrame frame = new EntityItemFrame(world, origin.add(0, 1, -3), EnumFacing.SOUTH);
        require(frame.onValidSurface() && world.spawnEntity(frame), "could not place the empty native fixture frame");
        return frame.getEntityId();
    }

    private EntityPlayerMP serverPlayer(MinecraftServer server) {
        EntityPlayerMP p = server.getPlayerList().getPlayerByUUID(player);
        require(p != null && !p.isCreative() && !p.isSpectator(), "no integrated survival player");
        return p;
    }

    private static <T> FutureTask<T> schedule(MinecraftServer server, Callable<T> action) {
        FutureTask<T> task = new FutureTask<>(action);
        server.addScheduledTask(task);
        return task;
    }

    private static void swap(Minecraft mc) { KeyBinding.onTick(mc.gameSettings.keyBindSwapHands.getKeyCode()); }

    private static void select(Minecraft mc, int index) {
        mc.player.inventory.currentItem = index;
        mc.playerController.updateController();
    }

    private static void aim(Minecraft mc, double x, double y, double z) {
        double dx = x - mc.player.posX, dz = z - mc.player.posZ;
        mc.player.rotationYaw = mc.player.prevRotationYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        mc.player.rotationPitch = mc.player.prevRotationPitch = (float) Math.toDegrees(
                Math.atan2(mc.player.posY + mc.player.getEyeHeight() - y, Math.hypot(dx, dz)));
    }

    private boolean same(ItemStack stack) { return ItemStack.areItemStacksEqual(jar, stack); }

    private boolean matchesHands(Minecraft mc, EnumHand hand) {
        return same(mc.player.getHeldItem(hand)) && mc.player.getHeldItem(hand == EnumHand.MAIN_HAND ? EnumHand.OFF_HAND : EnumHand.MAIN_HAND).isEmpty();
    }

    private void action(String name) {
        actions.add(name);
        FMLLog.log.info("[bee jar contexts] {}", name);
    }

    void beginRender() { observed = null; }

    private boolean observing(Minecraft mc, String callback) {
        return ready && !complete() && observed == null && mc.currentScreen == null
                && VIEWS[next].callback.equals(callback) && mc.gameSettings.thirdPersonView == VIEWS[next].perspective;
    }

    void hand(Minecraft mc, RenderSpecificHandEvent event) {
        if (observing(mc, "RenderSpecificHandEvent") && event.getHand() == VIEWS[next].hand && event.getEquipProgress() < .01F
                && event.getSwingProgress() < .01F && same(event.getItemStack()) && matchesHands(mc, event.getHand())) {
            observe(mc, event.getItemStack(), mc.world, mc.player, mc.player, "ItemRenderer");
        }
    }

    void player(Minecraft mc, RenderPlayerEvent.Post event) {
        if (observing(mc, "RenderPlayerEvent.Post") && event.getEntityPlayer() == mc.player && matchesHands(mc, VIEWS[next].hand)) {
            observe(mc, mc.player.getHeldItem(VIEWS[next].hand), mc.world, mc.player, mc.player, "RenderPlayer");
        }
    }

    void dropped(Minecraft mc, RenderWorldLastEvent event) {
        if (!observing(mc, "RenderWorldLastEvent") || !drop.isEntityAlive() || !same(drop.getItem())) return;
        RenderManager manager = mc.getRenderManager();
        require(manager.getEntityRenderObject(drop).getClass() == RenderEntityItem.class, "drop renderer replaced");
        float t = event.getPartialTicks();
        FloatBuffer mv = BufferUtils.createFloatBuffer(16), pr = BufferUtils.createFloatBuffer(16), point = BufferUtils.createFloatBuffer(3);
        IntBuffer vp = BufferUtils.createIntBuffer(16);
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, mv);
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, pr);
        GL11.glGetInteger(GL11.GL_VIEWPORT, vp);
        if (!GLU.gluProject((float) (lerp(drop.lastTickPosX, drop.posX, t) - manager.viewerPosX),
                (float) (lerp(drop.lastTickPosY, drop.posY, t) + .19 - manager.viewerPosY),
                (float) (lerp(drop.lastTickPosZ, drop.posZ, t) - manager.viewerPosZ), mv, pr, vp, point)) return;
        float u = point.get(0), v = mc.displayHeight - point.get(1), depth = point.get(2);
        if (!(u > mc.displayWidth * .25 && u < mc.displayWidth * .75 && v > mc.displayHeight * .25
                && v < mc.displayHeight * .75 && depth > 0 && depth < 1)) return;
        observe(mc, drop.getItem(), mc.world, null, drop, "RenderEntityItem");
        observed.addProperty("projected_x", u);
        observed.addProperty("projected_y", v);
        observed.addProperty("projected_depth", depth);
        observed.addProperty("drop_age", drop.getAge());
    }

    private static double lerp(double a, double b, float t) { return a + (b - a) * t; }

    void framed(Minecraft mc, RenderItemInFrameEvent event) {
        EntityItemFrame frame = event.getEntityItemFrame();
        if (!observing(mc, "RenderItemInFrameEvent") || frameId != frame.getEntityId() || !same(frame.getDisplayedItem())) return;
        require(event.getRenderer().getClass() == RenderItemFrame.class && frame.getRotation() == 0
                && frame.facingDirection == EnumFacing.SOUTH, "expected native, unrotated wall frame renderer");
        observe(mc, frame.getDisplayedItem(), null, null, frame, "RenderItemFrame");
        observed.addProperty("frame_rotation", frame.getRotation());
        observed.addProperty("facing", frame.facingDirection.getName());
        observed.addProperty("lookup_without_world_or_owner", true);
    }

    private void observe(Minecraft mc, ItemStack stack, World world, EntityLivingBase owner, Entity subject, String renderer) {
        require(same(stack) && !stack.hasEffect() && mc.getItemColors().colorMultiplier(stack, 0) == -1
                && mc.getItemColors().colorMultiplier(stack, 1) == BeeJarCaptureZhCn.COAL_TINT, "wrong unenchanted capture tint");
        IBakedModel model = mc.getRenderItem().getItemModelWithOverrides(stack, world, owner);
        require(!model.isBuiltInRenderer() && !model.isGui3d(), "expected native non-built-in generated model");
        int layers = 0;
        for (BakedQuad quad : model.getQuads(null, null, 0L)) {
            int tint = quad.getTintIndex();
            require((tint == 0 || tint == 1) && quad.getSprite().getIconName().equals(SPRITES + (tint == 0 ? "bee_jar_filled" : "bee_face")),
                    "expected captured jar body/face atlas layers");
            layers |= 1 << tint;
        }
        require(layers == 3, "missing body or face layer");
        View view = VIEWS[next];
        JsonObject row = new JsonObject();
        row.addProperty("case", view.file);
        row.addProperty("context", view.context);
        row.addProperty("callback", view.callback);
        row.addProperty("renderer_class", renderer);
        row.addProperty("perspective", view.perspective);
        row.addProperty("hand", view.hand == null ? "none" : view.hand.name());
        row.addProperty("stack", stack.serializeNBT().toString());
        row.addProperty("face_rgb", BeeJarCaptureZhCn.COAL_TINT);
        row.addProperty("subject_id", subject.getEntityId());
        row.addProperty("subject_uuid", subject.getUniqueID().toString());
        row.addProperty("tick", mc.world.getTotalWorldTime());
        observed = row;
    }

    void finishRender(Minecraft mc, Path evidence) throws IOException {
        if (observed == null) return;
        final int w = mc.displayWidth, h = mc.displayHeight;
        require(w == 800 && h == 600 && mc.getFramebuffer().framebufferObject > 0
                && GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING) == mc.getFramebuffer().framebufferObject,
                "expected the bound 800x600 stock main framebuffer");
        ByteBuffer pixels = BufferUtils.createByteBuffer(w * h * 4);
        GL11.glReadPixels(0, 0, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int src = ((h - 1 - y) * w + x) * 4;
            image.setRGB(x, y, (pixels.get(src) & 255) << 16 | (pixels.get(src + 1) & 255) << 8 | (pixels.get(src + 2) & 255));
        }
        String name = VIEWS[next].file + ".png";
        require(!java.nio.file.Files.exists(evidence.resolve(name)) && ImageIO.write(image, "PNG", evidence.resolve(name).toFile()),
                "could not publish the raw world frame: " + name);
        observed.addProperty("width", w);
        observed.addProperty("height", h);
        frames.add(observed);
        FMLLog.log.info("[bee jar contexts] {} {}", VIEWS[next].file, VIEWS[next].callback);
        observed = null;
        stable = 0;
        ready = false;
        next++;
    }
}
