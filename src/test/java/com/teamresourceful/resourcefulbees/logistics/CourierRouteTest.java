package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.FilterMode;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class CourierRouteTest {
    private static final Endpoint FROM = new Endpoint(new BlockPos(1, -60, 3), EnumFacing.UP);
    private static final Endpoint TO = new Endpoint(new BlockPos(17, -60, 3), EnumFacing.WEST);

    @Test public void savesTypedSidedEndpointsAndDefaultsWithoutLosingFilterIds() {
        CourierRoute base = route(4, 0, true);
        NBTTagCompound minimal = base.write();
        assertFalse(minimal.hasKey("execution_mode"));
        assertEquals(base, CourierRoute.read(minimal));
        ResourceLocation rainbow = new ResourceLocation("resourcefulbees:rainbow_honey_fluid_source");
        Filter whitelist = new Filter(FilterMode.WHITELIST, Collections.singletonList(rainbow));
        CourierRoute edited = base.withSettings(Resource.FLUID, false, 100, Execution.INSTANT, whitelist);
        assertEquals(edited, CourierRoute.read(edited.write()));
        assertTrue(whitelist.allows(rainbow));
        assertFalse(whitelist.allows(new ResourceLocation("minecraft:water")));
        assertTrue(new Filter(FilterMode.BLACKLIST, Collections.emptyList()).allows(rainbow));
        assertFalse(new Filter(FilterMode.WHITELIST, Collections.emptyList()).allows(rainbow));
        assertTrue(base.within(FROM.pos, 16));
        assertFalse(base.within(FROM.pos.up(), 16));
        assertThrows(IllegalArgumentException.class, () -> base.withEndpoints(TO, TO));
        CourierRoute oppositeSides = base.withEndpoints(FROM, new Endpoint(FROM.pos, EnumFacing.DOWN));
        assertEquals(oppositeSides, CourierRoute.read(oppositeSides.write()));
    }

    @Test public void rejectsCorruptRouteTagsInsteadOfInventingEndpoints() {
        NBTTagCompound raw = route(2, 0, true).write();
        raw.getCompoundTag("source").setString("side", "wrong");
        assertThrows(IllegalArgumentException.class, () -> CourierRoute.read(raw));
        NBTTagCompound priority = route(3, 0, true).write();
        priority.setInteger("priority", 101);
        assertThrows(IllegalArgumentException.class, () -> CourierRoute.read(priority));
        NBTTagCompound mode = route(3, 0, true).write();
        mode.setInteger("execution_mode", 0);
        assertThrows(IllegalArgumentException.class, () -> CourierRoute.read(mode));
    }

    @Test public void enforcesCadencePriorityUuidOrderingAndEligibility() {
        CourierRouteScheduler scheduler = new CourierRouteScheduler();
        CourierRoute highFirst = route(1, 10, true), highSecond = route(5, 10, true), low = route(4, 1, true), disabled = route(3, 90, false);
        List<CourierRoute> routes = Arrays.asList(low, highSecond, disabled, highFirst);
        List<CourierRoute> moved = new ArrayList<>();
        scheduler.tick(routes, 0, any -> true, moved::add);
        for (int i = 1; i < 20; i++) scheduler.tick(routes, i, any -> true, moved::add);
        scheduler.tick(routes, 20, any -> true, moved::add);
        scheduler.tick(routes, 40, any -> true, moved::add);
        scheduler.tick(routes, 60, only -> only == low, moved::add);
        scheduler.tick(routes, 80, none -> false, moved::add);
        scheduler.tick(routes, 100, any -> true, moved::add);
        assertEquals(Arrays.asList(highFirst, highSecond, highFirst, low, highFirst), moved);
    }

    @Test public void advancesPastAFailedExecutorAndResetsWithTheController() {
        CourierRouteScheduler scheduler = new CourierRouteScheduler();
        scheduler.setInterval(0);
        CourierRoute first = route(1, 10, true), second = route(3, 10, true);
        List<CourierRoute> routes = Arrays.asList(second, first);
        List<CourierRoute> moved = new ArrayList<>();
        assertThrows(IllegalStateException.class, () -> scheduler.tick(routes, 50L, any -> true, route -> {
            assertEquals(first, route);
            throw new IllegalStateException("test refused the first route");
        }));
        scheduler.tick(routes, 50L, any -> true, moved::add);
        scheduler.tick(routes, 51L, any -> true, moved::add);
        scheduler.reset();
        scheduler.tick(routes, 51L, any -> true, moved::add);
        assertEquals(Arrays.asList(second, first), moved);
    }

    private static CourierRoute route(int part, int priority, boolean enabled) {
        return new CourierRoute(new UUID(0, part), Resource.ITEM, FROM, TO, enabled, priority, Execution.COURIER, Filter.NONE);
    }
}
