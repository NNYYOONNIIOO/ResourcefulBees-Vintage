package com.teamresourceful.resourcefulbees.hive;

import net.minecraft.block.SoundType;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

/** The 17 DefaultHiveTypes from 26.3. The 1.12 map palette predates the Nether wood colors. */
public enum NestMaterial {
    ACACIA("acacia"),
    BIRCH("birch"),
    BROWN_MUSHROOM("brown_mushroom", Material.WOOD, MapColor.DIRT, SoundType.WOOD),
    CHORUS("chorus", Material.ROCK, MapColor.MAGENTA, SoundType.STONE),
    CRIMSON("crimson", Material.WOOD, MapColor.RED, FFDSounds.STEM),
    CRIMSON_NYLIUM("crimson_nylium", Material.GRASS, MapColor.NETHERRACK, FFDSounds.STEM),
    DARK_OAK("dark_oak"),
    GRASS("grass", Material.GRASS, MapColor.GRASS, SoundType.PLANT),
    JUNGLE("jungle"),
    NETHERRACK("netherrack", Material.ROCK, MapColor.NETHERRACK, FFDSounds.NETHERRACK),
    OAK("oak"),
    PRISMARINE("prismarine", Material.ROCK, MapColor.DIAMOND, SoundType.STONE),
    RED_MUSHROOM("red_mushroom", Material.WOOD, MapColor.RED, FFDSounds.STEM),
    SPRUCE("spruce"),
    WARPED("warped", Material.WOOD, MapColor.CYAN, FFDSounds.STEM),
    WARPED_NYLIUM("warped_nylium", Material.GRASS, MapColor.CYAN, FFDSounds.STEM),
    WITHER("wither", Material.ROCK, MapColor.BLACK, FFDSounds.BASALT);

    private final String name;
    private final Material material;
    private final MapColor color;
    private final SoundType sound;

    NestMaterial(String name) {
        this(name, Material.WOOD, MapColor.WOOD, SoundType.WOOD);
    }

    NestMaterial(String name, Material material, MapColor color, SoundType sound) {
        this.name = name;
        this.material = material;
        this.color = color;
        this.sound = sound;
    }

    public String registryPath(HiveTier tier) { return "nest/" + name + "/" + tier.number(); }
    public Material material() { return material; }
    public MapColor color() { return color; }
    public SoundType sound() { return sound; }
}
