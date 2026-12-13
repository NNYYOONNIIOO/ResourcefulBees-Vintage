package com.teamresourceful.resourcefulbees.data;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraft.util.ResourceLocation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class WorkbenchTagFixture {
    public static void accept(ItemStack plank, ItemStack wax) throws IOException {
        Map<ResourceLocation, List<ItemStack>> tags = new LinkedHashMap<>();
        tags.put(new ResourceLocation("minecraft", "planks"), entries(plank));
        tags.put(new ResourceLocation("c", "wax"), entries(wax));
        BeeTraitData traits = BeeTraitData.fromPacket("{\"traits\":{},\"abilities\":{},\"profiles\":{}}".getBytes(StandardCharsets.UTF_8));
        byte[] packet = WorldResourceView.encode(traits, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyList(),
                Collections.emptyList(), MachineDisplays.EMPTY, Collections.emptyMap(), null, tags);
        if (!BeeTraitRuntime.applyClient(packet)) throw new AssertionError("Rejected the fixture wire view");
    }

    public static void acceptMachines(boolean populated) throws IOException {
        MachineDisplays machines = populated ? new MachineDisplays(Arrays.asList(
                new MachineDisplays.Solidification(new ResourceLocation("r92fixture:solid_water"),
                        Collections.singleton(FluidRegistry.WATER), 1000, new ItemStack(Items.IRON_INGOT)),
                new MachineDisplays.Solidification(new ResourceLocation("r92fixture:solid_lava"),
                        Collections.singleton(FluidRegistry.LAVA), 1000, new ItemStack(Items.GOLD_INGOT))), Arrays.asList(
                new MachineDisplays.HoneyFuel(new ResourceLocation("r92fixture:fuel_water"), Collections.singleton(FluidRegistry.WATER), 100, 10),
                new MachineDisplays.HoneyFuel(new ResourceLocation("r92fixture:fuel_lava"), Collections.singleton(FluidRegistry.LAVA), 200, 20)),
                Collections.emptyList(), Collections.emptyList()) : MachineDisplays.EMPTY;
        BeeTraitData traits = BeeTraitData.fromPacket("{\"traits\":{},\"abilities\":{},\"profiles\":{}}".getBytes(StandardCharsets.UTF_8));
        byte[] packet = WorldResourceView.encode(traits, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyList(),
                Collections.emptyList(), machines, Collections.emptyMap());
        if (!BeeTraitRuntime.applyClient(packet)) throw new AssertionError("Rejected machine fixture wire view");
    }

    private static List<ItemStack> entries(ItemStack stack) {
        return stack.isEmpty() ? Collections.emptyList() : Collections.singletonList(stack);
    }
}
