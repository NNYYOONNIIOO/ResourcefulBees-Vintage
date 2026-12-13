package local.rb112.r89;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketCustomPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.network.internal.FMLProxyPacket;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.IdentityHashMap;
import java.util.List;

import static local.rb112.r89.R89CraftingTagProbe.require;

/** Only observes the already-published RB references and the real inbound Forge PLAY frames. */
final class R89Resources {
    static final ResourceLocation WAX = new ResourceLocation("c:wax"), CHAINS = new ResourceLocation("c:chains");
    private static final String RB = "com.teamresourceful.resourcefulbees.";
    private static final String TAP = "rb_r89_crafting_tag_wire";
    private static final int WIRE_KIND = 5, WIRE_VERSION = 8, WIRE_LIMIT = 896 * 1024;

    // Reflection is limited to mod-owned, non-SRG names. The compile does not need the R89 Port JAR.
    private final boolean measureChains;
    private final Field serverData, clientData, installedConnection;
    private final Method contains, displayStacks;
    private final IdentityHashMap<Object, Integer> serverRefs = new IdentityHashMap<>(), clientRefs = new IdentityHashMap<>();

    R89Resources(boolean measureChains) throws ReflectiveOperationException {
        this.measureChains = measureChains;
        Class<?> runtime = Class.forName(RB + "data.BeeTraitRuntime");
        serverData = field(runtime, "serverData");
        clientData = field(runtime, "clientData");
        installedConnection = field(Class.forName(RB + "proxy.ClientProxy"), "worldResourceConnection");
        Class<?> tags = Class.forName(RB + "data.RecipeItemTags");
        contains = tags.getMethod("contains", ResourceLocation.class);
        displayStacks = tags.getMethod("displayStacks", ResourceLocation.class);
    }

    Server observeServer(MinecraftServer server, int stage) throws ReflectiveOperationException {
        require(server.isCallingFromMinecraftThread() && FMLCommonHandler.instance().getEffectiveSide().isServer(),
                "server resource sample was not on the logical server thread");
        Object snapshot = serverData.get(null);
        require(snapshot != null && read(snapshot, "server") == server, "not the current published server snapshot");
        int epoch = token(serverRefs, snapshot);
        Object tags = read(read(snapshot, "recipes"), "itemTags");
        JsonArray wax = representatives(tags, WAX);
        require(epoch == epoch(stage) && wax.equals(expectedWax(stage)), "wrong published server #c:wax or reference");
        JsonArray chains = measureChains ? representatives(tags, CHAINS) : null;
        if (measureChains) require(chains.equals(singleton(stage == 0 ? R89Workbench.CHAIN : R89Workbench.BARS, 0)),
                "wrong published server #c:chains");
        return new Server(epoch, wax, chains, sha256((byte[]) read(snapshot, "packet")));
    }

    JsonObject observeClient(Minecraft mc, WireTap tap, Server expected, int clientTick) throws ReflectiveOperationException {
        require(mc.isCallingFromMinecraftThread() && FMLCommonHandler.instance().getEffectiveSide().isClient(),
                "client sample was not on the logical client thread");
        require(mc.getConnection() != null && mc.getConnection().getNetworkManager() == tap.manager && tap.manager.isChannelOpen(),
                "the measured PLAY connection changed");
        Frame wire = tap.frame;
        if (tap.failure != null) throw new IllegalStateException("could not read inbound ResourceView", tap.failure);
        if (wire == null || wire.count < expected.epoch) return null;
        require(wire.count == expected.epoch && wire.sha256.equals(expected.digest) && wire.waxSize == expected.wax.size()
                && (!measureChains || wire.chainSize == expected.chains.size()),
                "wrong inbound crafting view count, frame digest or crafting tag array");
        Object view = clientData.get(null);
        if (view == null || installedConnection.get(null) == null) return null;
        require(installedConnection.get(null) == tap.manager, "installed view belongs to another connection");
        int epoch = token(clientRefs, view);
        if (epoch < expected.epoch) return null;  // Normal client task queue has not installed the new view yet.
        require(epoch == expected.epoch, "installed view changed without a successful reload");
        Object tags = read(view, "craftingTags");
        JsonArray wax = representatives(tags, WAX);
        require(wax.equals(expected.wax), "wire view did not install exact client #c:wax members");
        JsonObject matching = R89Workbench.clientMatchingStacks(measureChains);
        for (String recipe : new String[]{R89Workbench.BEE_BOX, R89Workbench.PLANKS}) {
            require(matching.get(recipe).equals(wax), "registered client wax ingredient did not read the installed view");
        }
        JsonObject row = new JsonObject();
        row.addProperty("connection", 1); // Same actual manager is checked against the pre-login tap on every sample.
        row.addProperty("tick", clientTick);
        row.addProperty("snapshot", epoch);
        row.addProperty("packets", wire.count);
        row.addProperty("wire_sha256", wire.sha256);
        row.addProperty("wire_has_wax", true); // A Frame is created only after an exact c:wax array is observed.
        row.add("wax", wax);
        if (measureChains) {
            JsonArray chains = representatives(tags, CHAINS);
            require(chains.equals(expected.chains) && chains.equals(matching.get(R89Workbench.SIGN)),
                    "installed #c:chains or hanging sign ingredient differs from the wire view");
            row.add("chains", chains);
            row.addProperty("wire_has_chains", wire.chainSize >= 0);
        }
        row.add("matching_stacks", matching);
        return row;
    }

    private JsonArray representatives(Object tags, ResourceLocation id) throws ReflectiveOperationException {
        require(tags != null && (Boolean) contains.invoke(tags, id), "#" + id + " absent; explicit empty must not fall back");
        JsonArray result = new JsonArray();
        for (Object stack : (List<?>) displayStacks.invoke(tags, id)) result.add(R89Workbench.stack((ItemStack) stack));
        return result;
    }

    private static JsonArray expectedWax(int stage) {
        if (stage == 0) return singleton("resourcefulbees:wax", 0);
        if (stage == 1) return singleton("minecraft:dye", 1);
        return new JsonArray();
    }

    private static JsonArray singleton(String id, int metadata) {
        JsonArray stacks = new JsonArray(), stack = new JsonArray();
        stack.add(id);
        stack.add(metadata);
        stack.add(1);
        stacks.add(stack);
        return stacks;
    }

    private static int epoch(int stage) { return Math.min(stage + 1, 3); }

    private static int token(IdentityHashMap<Object, Integer> refs, Object ref) {
        return refs.computeIfAbsent(ref, ignored -> refs.size() + 1);
    }

    static Object read(Object object, String name) throws ReflectiveOperationException {
        return field(object.getClass(), name).get(object);
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field result = owner.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest) hex.append(Character.forDigit((b & 0xff) >> 4, 16)).append(Character.forDigit(b & 15, 16));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static final class Server {
        final int epoch;
        final JsonArray wax, chains;
        final String digest;

        Server(int epoch, JsonArray wax, JsonArray chains, String digest) {
            this.epoch = epoch;
            this.wax = wax;
            this.chains = chains;
            this.digest = digest;
        }
    }

    static final class WireTap extends ChannelInboundHandlerAdapter {
        final NetworkManager manager;
        private final boolean measureChains;
        private volatile Frame frame;
        private volatile Throwable failure;

        WireTap(NetworkManager manager, boolean measureChains) {
            this.manager = manager;
            this.measureChains = measureChains;
            // Forge's NetworkDispatcher can consume custom payloads before vanilla packet_handler.
            manager.channel().pipeline().addBefore("fml:packet_handler", TAP, this);
        }

        @Override public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
            try {
                ByteBuf payload = payload(message);
                if (payload != null && payload.isReadable() && payload.getUnsignedByte(payload.readerIndex()) == WIRE_KIND) {
                    int size = payload.readableBytes() - 1;
                    require(size > 8 && size <= WIRE_LIMIT, "invalid ResourceView frame size");
                    byte[] bytes = new byte[size];
                    payload.getBytes(payload.readerIndex() + 1, bytes);  // Don't move the producer's readerIndex.
                    ByteBuffer header = ByteBuffer.wrap(bytes);
                    require(header.getInt() == WIRE_VERSION, "unexpected ResourceView version");
                    int traits = header.getInt();
                    require(traits > 0 && traits < header.remaining(), "invalid ResourceView trait frame length");
                    int jsonStart = header.position() + traits;
                    JsonObject view = new JsonParser().parse(new String(bytes, jsonStart, size - jsonStart, StandardCharsets.UTF_8))
                            .getAsJsonObject();
                    JsonObject tags = view.getAsJsonObject("crafting_item_tags");
                    require(tags != null && tags.has("c:wax"), "no c:wax in real wire crafting_item_tags");
                    int chains = -1;
                    if (measureChains) {
                        require(tags.has("c:chains"), "no c:chains in real wire crafting_item_tags");
                        chains = tags.getAsJsonArray("c:chains").size();
                    }
                    int count = frame == null ? 1 : frame.count + 1;
                    frame = new Frame(count, sha256(bytes), tags.getAsJsonArray("c:wax").size(), chains);
                }
            } catch (RuntimeException invalid) {
                if (failure == null) failure = invalid;
            } finally {
                super.channelRead(context, message); // Even an observation error never intercepts the production dispatch.
            }
        }

        private static ByteBuf payload(Object message) {
            if (message instanceof FMLProxyPacket) {
                FMLProxyPacket packet = (FMLProxyPacket) message;
                return "resourcefulbees".equals(packet.channel()) ? packet.payload() : null;
            }
            if (message instanceof SPacketCustomPayload) {
                SPacketCustomPayload packet = (SPacketCustomPayload) message;
                return "resourcefulbees".equals(packet.getChannelName()) ? packet.getBufferData() : null;
            }
            return null;
        }
    }

    private static final class Frame {
        final int count, waxSize, chainSize;
        final String sha256;

        Frame(int count, String sha256, int waxSize, int chainSize) {
            this.count = count;
            this.sha256 = sha256;
            this.waxSize = waxSize;
            this.chainSize = chainSize;
        }
    }
}
