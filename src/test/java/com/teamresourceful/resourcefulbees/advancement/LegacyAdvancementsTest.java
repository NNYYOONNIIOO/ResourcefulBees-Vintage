package com.teamresourceful.resourcefulbees.advancement;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;

public class LegacyAdvancementsTest {
    private static IsolatedForgeChecks checks;

    @BeforeClass public static void prepareRegistries() throws Throwable {
        checks = new IsolatedForgeChecks(LegacyAdvancementChecks.class);
        checks.run("loadForgeAdvancements");
    }

    @AfterClass public static void closeIsolatedLoader() throws IOException {
        if (checks != null) checks.close();
    }

    @Test public void keepsTheOriginalParentsAndDisplayFlags() throws Throwable {
        checks.run("keepsTheOriginalParentsAndDisplayFlags");
    }

    @Test public void usesOrdinaryAndGeneratedHoneycombsAndEachMemberOfTheNestTag() throws Throwable {
        checks.run("usesOrdinaryAndGeneratedHoneycombsAndEachMemberOfTheNestTag");
    }

    @Test public void gameplayTagsFollowReplacementEmptyAndRestore() throws Throwable {
        checks.run("gameplayTagsFollowReplacementEmptyAndRestore");
    }

    @Test public void checksJarSpeciesNotAnOptionalCapturedEntityPayload() throws Throwable {
        checks.run("checksJarSpeciesNotAnOptionalCapturedEntityPayload");
    }

    @Test public void sendsFilledJarIconsInTheAdvancementPacket() throws Throwable {
        checks.run("sendsFilledJarIconsInTheAdvancementPacket");
    }

    @Test public void doesNotConflateLostAndReusableBoxes() throws Throwable {
        checks.run("doesNotConflateLostAndReusableBoxes");
    }
}
