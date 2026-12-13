package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeDisplay;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Display-only machine data, bound to registries during the same prepare as gameplay recipes. */
public final class MachineDisplays {
    static final MachineDisplays EMPTY = new MachineDisplays(Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyList());

    final List<Solidification> solidifications;
    final List<HoneyFuel> honeyFuels;
    final List<CentrifugeDisplay> centrifuges;
    final List<BreederDisplay> breeding;

    MachineDisplays(List<Solidification> solidifications, List<HoneyFuel> honeyFuels,
                    List<CentrifugeDisplay> centrifuges, List<BreederDisplay> breeding) {
        this.solidifications = Collections.unmodifiableList(new ArrayList<>(solidifications));
        this.honeyFuels = Collections.unmodifiableList(new ArrayList<>(honeyFuels));
        this.centrifuges = Collections.unmodifiableList(new ArrayList<>(centrifuges));
        this.breeding = Collections.unmodifiableList(new ArrayList<>(breeding));
    }

    public static final class Solidification {
        public final ResourceLocation id;
        public final Set<Fluid> fluids;
        public final int amount;
        private final ItemStack result;

        public Solidification(ResourceLocation id, Collection<Fluid> fluids, int amount, ItemStack result) {
            if (amount <= 0 || result.isEmpty()) throw new IllegalArgumentException("Invalid solidification view: " + id);
            this.id = Objects.requireNonNull(id);
            this.fluids = copyFluids(fluids);
            this.amount = amount;
            this.result = result.copy();
        }

        public ItemStack result() { return result.copy(); }
    }

    public static final class HoneyFuel {
        public final ResourceLocation id;
        public final Set<Fluid> fluids;
        public final int energy, drain;

        public HoneyFuel(ResourceLocation id, Collection<Fluid> fluids, int energy, int drain) {
            if (energy < 0 || drain < 0) throw new IllegalArgumentException("Invalid honey fuel view: " + id);
            this.id = Objects.requireNonNull(id);
            this.fluids = copyFluids(fluids);
            this.energy = energy;
            this.drain = drain;
        }
    }

    private static Set<Fluid> copyFluids(Collection<Fluid> fluids) {
        Set<Fluid> result = new LinkedHashSet<>(fluids);
        if (result.isEmpty() || result.contains(null)) throw new IllegalArgumentException("Expected registered fluid alternatives");
        return Collections.unmodifiableSet(result);
    }

    JsonObject encode() throws IOException {
        JsonArray solid = new JsonArray(), fuels = new JsonArray();
        for (Solidification value : solidifications) {
            JsonObject row = row(value.id, value.fluids);
            row.addProperty("amount", value.amount);
            row.addProperty("result", WorldResourceView.writeItem(value.result()));
            solid.add(row);
        }
        for (HoneyFuel value : honeyFuels) {
            JsonObject row = row(value.id, value.fluids);
            row.addProperty("energy", value.energy);
            row.addProperty("drain", value.drain);
            fuels.add(row);
        }
        JsonObject payload = new JsonObject();
        payload.add("solidifications", solid);
        payload.add("honey_fuels", fuels);
        payload.add("centrifuges", CentrifugeDisplayWire.encode(centrifuges));
        payload.add("breeding", BreederDisplayWire.encode(breeding));
        return payload;
    }

    static MachineDisplays decode(JsonObject payload) throws IOException {
        List<Solidification> solid = new ArrayList<>();
        List<HoneyFuel> fuels = new ArrayList<>();
        Set<ResourceLocation> seen = new HashSet<>();
        for (JsonElement raw : payload.getAsJsonArray("solidifications")) {
            JsonObject row = raw.getAsJsonObject();
            ResourceLocation id = readRecipeId(row, seen);
            int amount = WorldResourceView.integer(row, "amount", 1);
            ItemStack result = WorldResourceView.readItem(WorldResourceView.text(row.get("result")));
            Set<Fluid> fluids = readFluids(row);
            if (!fluids.isEmpty() && !result.isEmpty()) solid.add(new Solidification(id, fluids, amount, result));
        }
        seen.clear();
        for (JsonElement raw : payload.getAsJsonArray("honey_fuels")) {
            JsonObject row = raw.getAsJsonObject();
            ResourceLocation id = readRecipeId(row, seen);
            int energy = WorldResourceView.integer(row, "energy", 0);
            int drain = WorldResourceView.integer(row, "drain", 0);
            Set<Fluid> fluids = readFluids(row);
            if (!fluids.isEmpty()) fuels.add(new HoneyFuel(id, fluids, energy, drain));
        }
        return new MachineDisplays(solid, fuels, CentrifugeDisplayWire.decode(payload.getAsJsonArray("centrifuges")),
                BreederDisplayWire.decode(payload.getAsJsonArray("breeding")));
    }

    private static JsonObject row(ResourceLocation id, Set<Fluid> fluids) {
        JsonObject row = new JsonObject();
        row.addProperty("id", id.toString());
        JsonArray names = new JsonArray();
        fluids.stream().map(Fluid::getName).sorted().forEach(names::add);
        row.add("fluids", names);
        return row;
    }

    private static ResourceLocation readRecipeId(JsonObject row, Set<ResourceLocation> seen) {
        ResourceLocation id = BeeTraits.modernId(WorldResourceView.text(row.get("id")));
        if (!seen.add(id)) throw new IllegalArgumentException("Duplicate machine recipe view " + id);
        return id;
    }

    private static Set<Fluid> readFluids(JsonObject row) {
        Set<Fluid> fluids = new LinkedHashSet<>();
        for (JsonElement raw : row.getAsJsonArray("fluids")) {
            String name = WorldResourceView.text(raw);
            if (name.isEmpty() || name.length() > 256) throw new IllegalArgumentException("Invalid machine fluid name");
            Fluid value = FluidRegistry.getFluid(name);
            if (value != null) fluids.add(value);
        }
        return fluids;
    }
}
