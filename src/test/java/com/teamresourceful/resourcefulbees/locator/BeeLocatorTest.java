package com.teamresourceful.resourcefulbees.locator;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class BeeLocatorTest {
    @Test public void all39601SamplesFollowTheUpstreamRingOrderAndUseTheLiveY() {
        LocatorScan scan = new LocatorScan(new BlockPos(-1, 30, -17), 100);
        int y = 64, count = 1;
        assertEquals(center(0, y, 0), scan.next(y));
        for (int radius = 1; radius < 100; radius++) {
            y = 20 + radius;
            for (int x = -radius; x <= radius; x++) {
                assertEquals(center(x, y, -radius), scan.next(y));
                assertEquals(center(x, y, radius), scan.next(y));
                count += 2;
            }
            for (int z = -radius + 1; z < radius; z++) {
                assertEquals(center(-radius, y, z), scan.next(y));
                assertEquals(center(radius, y, z), scan.next(y));
                count += 2;
            }
        }
        assertEquals(39601, count);
        assertNull(scan.next(200));
        assertNull(scan.next(100));
    }

    @Test public void locatorWireRoundTripsOffhandDimAndCanonicalNamespaces() {
        ByteBuf buf = Unpooled.buffer();
        try {
            ResourceLocation first = new ResourceLocation("a", "nested/bee"), second = new ResourceLocation("rb", "zombee");
            BeeLocatorNetwork.Open out = new BeeLocatorNetwork.Open(-1, 40, Arrays.asList(first, second));
            out.toBytes(buf);
            BeeLocatorNetwork.Open in = new BeeLocatorNetwork.Open();
            in.fromBytes(buf);
            assertEquals(-1, in.dimension);
            assertEquals(40, in.slot);
            assertEquals(out.candidates, in.candidates);
            assertFalse(buf.isReadable());

            new BeeLocatorNetwork.Request(40, first).toBytes(buf.clear());
            BeeLocatorNetwork.Request request = new BeeLocatorNetwork.Request();
            request.fromBytes(buf);
            assertEquals(40, request.slot);
            assertEquals(first, request.bee);

            new BeeLocatorNetwork.Status(40, false).toBytes(buf.clear());
            BeeLocatorNetwork.Status status = new BeeLocatorNetwork.Status();
            status.fromBytes(buf);
            assertEquals(40, status.slot);
            assertFalse(status.active);
        } finally {
            buf.release();
        }
    }

    @Test public void openKeepsFirst128RepresentableChoicesAndSupports255ByteIds() {
        String lastEncodablePath = pathAtWireLimit();
        ResourceLocation atLimit = new ResourceLocation("a", lastEncodablePath);
        List<ResourceLocation> expected = new ArrayList<>();
        expected.add(atLimit);
        for (int i = 0; i < 127; i++) expected.add(new ResourceLocation("addon", "bee_" + i));

        List<ResourceLocation> input = new ArrayList<>(expected);
        // An overlong ID shares the full encodable prefix: never truncate it into another bee.
        input.add(0, new ResourceLocation("a", lastEncodablePath + "c"));
        input.add(2, new ResourceLocation("addon", "not an id"));
        input.add(3, new ResourceLocation("addon", "non_ascii_\u00E9"));
        input.add(new ResourceLocation("addon", "one_choice_too_many"));
        BeeLocatorNetwork.Open out = new BeeLocatorNetwork.Open(-1, 40, input);
        input.clear();

        ByteBuf buf = Unpooled.buffer();
        try {
            out.toBytes(buf);
            assertEquals(128, buf.getUnsignedByte(5));
            assertEquals(255, buf.getUnsignedByte(6));
            BeeLocatorNetwork.Open in = new BeeLocatorNetwork.Open();
            in.fromBytes(buf);
            assertEquals(-1, in.dimension);
            assertEquals(40, in.slot);
            assertEquals(expected, in.candidates);
            assertFalse(buf.isReadable());

            new BeeLocatorNetwork.Request(in.slot, in.candidates.get(0)).toBytes(buf.clear());
            BeeLocatorNetwork.Request request = new BeeLocatorNetwork.Request();
            request.fromBytes(buf);
            assertEquals(40, request.slot);
            assertEquals(atLimit, request.bee);
        } finally {
            buf.release();
        }
    }

    @Test public void openWithOnlyAnOverlongIdIsValidAndEmpty() {
        ResourceLocation overlong = new ResourceLocation("a", pathAtWireLimit() + "c");
        ByteBuf buf = Unpooled.buffer();
        try {
            new BeeLocatorNetwork.Open(0, 0, Collections.singletonList(overlong)).toBytes(buf);
            BeeLocatorNetwork.Open in = new BeeLocatorNetwork.Open();
            in.fromBytes(buf);
            assertEquals(Collections.emptyList(), in.candidates);
            assertFalse(buf.isReadable());
        } finally {
            buf.release();
        }
    }

    @Test public void malformedRequestsCannotBecomeSearches() {
        ByteBuf buf = Unpooled.buffer();
        try {
            for (String malformed : Arrays.asList("Minecraft:bee", "only_path", "x:a:b", "x:bad path", "x:", "x:/\u00E9")) {
                byte[] bytes = malformed.getBytes(StandardCharsets.UTF_8);
                buf.clear().writeByte(0).writeByte(bytes.length).writeBytes(bytes);
                assertBadRequest(buf);
            }
            buf.clear().writeByte(0).writeByte(255);
            assertBadRequest(buf);
            new BeeLocatorNetwork.Request(0, new ResourceLocation("rb", "bee")).toBytes(buf.clear());
            assertBadRequest(buf.writeByte(0));

            buf.clear().writeInt(0).writeByte(0).writeByte(129);
            for (int i = 0; i < 129; i++) buf.writeByte(3).writeBytes(new byte[]{'a', ':', 'b'});
            BeeLocatorNetwork.Open open = new BeeLocatorNetwork.Open();
            open.fromBytes(buf);
            assertNull(open.candidates);
            buf.clear().writeByte(0).writeByte(2);
            BeeLocatorNetwork.Status status = new BeeLocatorNetwork.Status();
            status.fromBytes(buf);
            assertEquals(-1, status.slot);
        } finally {
            buf.release();
        }
    }

    private static String pathAtWireLimit() {
        char[] path = new char[253]; // Plus the one-character namespace and colon.
        Arrays.fill(path, 'b');
        return new String(path);
    }

    private static void assertBadRequest(ByteBuf buf) {
        BeeLocatorNetwork.Request request = new BeeLocatorNetwork.Request();
        request.fromBytes(buf);
        assertNull(request.bee);
    }

    private static BlockPos center(int x, int y, int z) {
        return new BlockPos(-8 + x * 16, y, -24 + z * 16);
    }
}
