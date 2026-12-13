package org.example.rbexternalfixture;

import net.minecraftforge.fml.common.Mod;

/** Test-only FML container. The bee namespace comes from its data tree, not this mod ID. */
@Mod(modid = "rbexternalfixture", name = "External Bee Smoke Fixture", version = "1.0",
        acceptedMinecraftVersions = "[1.12.2]", dependencies = "required-after:resourcefulbees")
public final class ExternalBeeFixture {}
