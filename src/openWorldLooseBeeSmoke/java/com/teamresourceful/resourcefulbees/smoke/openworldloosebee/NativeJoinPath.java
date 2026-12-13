package com.teamresourceful.resourcefulbees.smoke.openworldloosebee;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Exact SRG path at the nearest event dispatch, not an arbitrary stack substring. */
final class NativeJoinPath {
    private static final List<String> SRG = Collections.unmodifiableList(Arrays.asList(
            "net.minecraftforge.fml.common.eventhandler.EventBus.post",
            "net.minecraft.world.World.func_72838_d",
            "net.minecraft.world.WorldServer.func_72838_d",
            "net.minecraft.world.WorldEntitySpawner.func_77192_a",
            "net.minecraft.world.WorldServer.func_72835_b",
            "net.minecraft.server.MinecraftServer.func_71190_q",
            "net.minecraft.server.MinecraftServer.func_71217_p",
            "net.minecraft.server.integrated.IntegratedServer.func_71217_p"));

    private NativeJoinPath() {}

    static List<String> match(StackTraceElement[] stack) {
        for (int i = 0; i < stack.length; ++i) {
            if (!SRG.get(0).equals(name(stack[i]))) continue;
            if (stack.length - i < SRG.size()) return Collections.emptyList();
            for (int j = 1; j < SRG.size(); ++j) {
                if (!SRG.get(j).equals(name(stack[i + j]))) return Collections.emptyList();
            }
            return SRG;
        }
        return Collections.emptyList();
    }

    private static String name(StackTraceElement frame) {
        return frame.getClassName() + "." + frame.getMethodName();
    }
}
