package com.teamresourceful.resourcefulbees.data;

import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBed;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Checks the measured 26.3 domains plus the two documented default-tag repairs on Forge. */
public final class DefaultFlowerDomainChecks {
    private static final ResourceLocation FLOWERS = new ResourceLocation("minecraft", "flowers");
    // Neither stock 1.12.2 nor the exact 9963505 FFD file registers these blocks. No substitutes.
    private static final Set<ResourceLocation> UNAVAILABLE = ids("minecraft:cactus_flower,minecraft:closed_eyeblossom,"
            + "minecraft:open_eyeblossom,minecraft:wildflowers");

    private DefaultFlowerDomainChecks() {}

    public static Map<ResourceLocation, IBlockState> verify() throws IOException {
        Map<ResourceLocation, String[]> rows = readReference();
        require(rows.keySet().equals(BeeContent.definitions().stream().map(BeeDefinition::id)
                .filter(BeeContent::hasBundledType).collect(Collectors.toSet())), "Default bees differ from the 30 reference rows");
        Map<ResourceLocation, Set<ResourceLocation>> resolved = LegacyBeeIngredients.prepareBlockTags(Collections.emptyMap());
        Map<ResourceLocation, FlowerState> states = new LinkedHashMap<>();
        Set<ResourceLocation> missing = new LinkedHashSet<>();
        Set<ResourceLocation> ordinaryFlowers = new LinkedHashSet<>();
        for (String[] row : rows.values()) {
            Set<ResourceLocation> expected = expectedBlockIds(row);
            if (FLOWERS.toString().equals(row[1])) ordinaryFlowers.addAll(expected);
            for (ResourceLocation id : expected) {
                if (states.containsKey(id) || missing.contains(id)) continue;
                IBlockState state = LegacyBeeIngredients.flowerDisplayState(id);
                if (state == null) missing.add(id);
                else states.put(id, new FlowerState(id, state));
            }
        }
        equalIds("Skipped 26.3 vanilla blocks", UNAVAILABLE, missing);
        for (ResourceLocation vanillaId : UNAVAILABLE) {
            assertNoPortRegistration(vanillaId.getResourcePath());
        }
        assertNoPortRegistration("potted_open_eyeblossom");
        assertNoPortRegistration("potted_closed_eyeblossom");
        require(!ForgeRegistries.RECIPES.containsKey(PortContent.id("suspicious_stew_from_open_eyeblossom"))
                && !ForgeRegistries.RECIPES.containsKey(PortContent.id("suspicious_stew_from_closed_eyeblossom")),
                "The removed vanilla flowers must not add stew recipes");
        for (Map.Entry<ResourceLocation, String[]> row : rows.entrySet()) {
            ResourceLocation id = row.getKey();
            String[] fields = row.getValue();
            BeeDefinition bee = BeeContent.definition(id);
            BeeSelector selector = bee.flowers();
            require(fields[1].equals(selector.tag().map(ResourceLocation::toString).orElse("-")), "Wrong block selector for " + id);
            require("-".equals(fields[2]) && fields[4].isEmpty() && bee.entityFlowers().isEmpty(), "Wrong entity selector for " + id);
            Set<ResourceLocation> expected = expectedBlockIds(fields);
            expected.removeAll(missing);
            equalIds("Bundled selector for " + id, expected, LegacyBeeIngredients.flowerBlockIds(selector));
            Set<ResourceLocation> effective = selector.tag().map(tag -> resolved.getOrDefault(tag, Collections.emptySet()))
                    .orElseGet(() -> selector.ids().stream().filter(states::containsKey).collect(Collectors.toSet()));
            equalIds("Effective default domain for " + id, expected, effective);
            Set<ResourceLocation> matches = states.entrySet().stream()
                    .filter(entry -> LegacyBeeIngredients.isFlower(selector, entry.getValue(), BlockPos.ORIGIN))
                    .map(Map.Entry::getKey).collect(Collectors.toSet());
            equalIds("Legacy state matches for " + id, expected, matches);
        }
        Map<ResourceLocation, IBlockState> availableFlowers = new LinkedHashMap<>();
        ordinaryFlowers.forEach(id -> {
            FlowerState sample = states.get(id);
            if (sample != null) availableFlowers.put(id, sample.state);
        });
        FMLLog.log.info("[flower domains] {} default bees, {} represented block IDs, {}/{} ordinary flowers; absent {}",
                rows.size(), states.size(), availableFlowers.size(), ordinaryFlowers.size(), missing);
        return availableFlowers;
    }

    private static Set<ResourceLocation> expectedBlockIds(String[] row) {
        switch (row[1]) {
            case "minecraft:mushroom_grow_block":
                require(row[3].isEmpty(), "The fixed 26.3 mushroom reference must remain unmodified");
                return ids("minecraft:mycelium,minecraft:podzol,minecraft:crimson_nylium,minecraft:warped_nylium");
            case "c:storage_blocks/quartz":
                require(row[3].isEmpty(), "The fixed 26.3 quartz reference must remain unmodified");
                return ids("minecraft:quartz_block");
            default:
                return ids(row[3]);
        }
    }

    private static void assertNoPortRegistration(String path) {
        ResourceLocation id = PortContent.id(path);
        require(!ForgeRegistries.BLOCKS.containsKey(id) && !ForgeRegistries.ITEMS.containsKey(id),
                "Unexpected vanilla backport registration: " + id);
    }

    private static Map<ResourceLocation, String[]> readReference() throws IOException {
        try (InputStream stream = DefaultFlowerDomainChecks.class.getResourceAsStream("/rb-jei-probe/flower-domains.tsv")) {
            if (stream == null) throw new IOException("Missing fixed 26.3 flower-domain resource");
            BufferedReader lines = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
            require("bee\tblock_tag\tentity_tag\tblock_ids\tentity_ids".equals(lines.readLine()), "Invalid flower-domain header");
            Map<ResourceLocation, String[]> rows = new LinkedHashMap<>();
            String line;
            while ((line = lines.readLine()) != null && !"PASS RB26 DEFAULT FLOWER DOMAINS".equals(line)) {
                String[] cells = line.split("\t", -1);
                require(cells.length == 5 && rows.put(BeeSelector.parseId(cells[0]), cells) == null, "Invalid flower-domain row: " + line);
            }
            require(line != null && rows.size() == 30 && lines.readLine() == null, "Incomplete fixed flower domains");
            return rows;
        }
    }

    private static Set<ResourceLocation> ids(String csv) {
        Set<ResourceLocation> result = new LinkedHashSet<>();
        if (!csv.isEmpty()) for (String id : csv.split(",")) result.add(BeeSelector.parseId(id));
        return result;
    }

    private static void equalIds(String label, Set<ResourceLocation> expected, Set<ResourceLocation> actual) {
        require(expected.equals(actual), label + ": expected " + expected + ", got " + actual);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class FlowerState implements IBlockAccess {
        private final IBlockState state;
        private final TileEntityBed bed;

        FlowerState(ResourceLocation id, IBlockState state) {
            this.state = state;
            if (state.getBlock() == Blocks.BED) {
                String dye = id.getResourcePath().substring(0, id.getResourcePath().length() - "_bed".length());
                EnumDyeColor color = "light_gray".equals(dye) ? EnumDyeColor.SILVER : EnumDyeColor.valueOf(dye.toUpperCase(java.util.Locale.ROOT));
                bed = new TileEntityBed();
                bed.setColor(color);
            } else bed = null;
        }

        @Override public IBlockState getBlockState(BlockPos pos) { return pos.equals(BlockPos.ORIGIN) ? state : Blocks.AIR.getDefaultState(); }
        @Override public TileEntity getTileEntity(BlockPos pos) { return pos.equals(BlockPos.ORIGIN) ? bed : null; }
        @Override public Biome getBiome(BlockPos pos) { return Biomes.PLAINS; }
        @Override public boolean isAirBlock(BlockPos pos) { return getBlockState(pos).getBlock() == Blocks.AIR; }
        @Override public int getCombinedLight(BlockPos pos, int amount) { return 0xf00000 | (amount << 4); }
        @Override public int getStrongPower(BlockPos pos, EnumFacing side) { return 0; }
        @Override public WorldType getWorldType() { return WorldType.FLAT; }
        @Override public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean fallback) { return false; }
    }
}
