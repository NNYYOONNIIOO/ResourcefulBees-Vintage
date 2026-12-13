package com.teamresourceful.resourcefulbees.smoke.openworldnether;

import com.google.gson.JsonObject;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLCommonHandler;
import xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Narrow adapter to the unchanged scout sidecar. No old frame, separate JVM, or detached biome source. */
final class FrozenScout implements AutoCloseable {
    private final AutoCloseable worlds;
    private final Field overworld, nether;
    private final Method load, source, scout;

    FrozenScout(MinecraftServer server, FMLCommonHandler fml) throws Exception {
        Class<?> probe = NetherScoutProbe.class;
        Class<?> pair = Class.forName(probe.getName() + "$Worlds", false, probe.getClassLoader());
        Constructor<?> constructor = pair.getDeclaredConstructor(MinecraftServer.class, FMLCommonHandler.class);
        constructor.setAccessible(true);
        overworld = field(pair, "over");
        nether = field(pair, "nether");
        load = method("load", WorldServer.class);
        source = method("attachedSource", pair, long.class, JsonObject.class);
        scout = method("scout", NetherBiomeSource.class, String.class, JsonObject.class);
        worlds = (AutoCloseable) constructor.newInstance(server, fml);
    }

    static void runtimeIdentity(JsonObject proof) throws Exception { invoke(method("runtimeIdentity", JsonObject.class), proof); }

    void load(WorldServer world, boolean isNether) throws Exception {
        (isNether ? nether : overworld).set(worlds, world);
        invoke(load, world);
    }

    NetherBiomeSource source(long seed, JsonObject proof) throws Exception {
        return (NetherBiomeSource) invoke(source, worlds, seed, proof);
    }

    JsonObject sample(NetherBiomeSource attached, String id, JsonObject rules) throws Exception {
        return (JsonObject) invoke(scout, attached, id, rules);
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Method method(String name, Class<?>... types) throws Exception {
        Method method = NetherScoutProbe.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method;
    }

    private static Object invoke(Method method, Object... args) throws Exception {
        try {
            return method.invoke(null, args);
        } catch (InvocationTargetException wrapped) {
            Throwable cause = wrapped.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw wrapped;
        }
    }

    @Override public void close() throws Exception { worlds.close(); }
}
