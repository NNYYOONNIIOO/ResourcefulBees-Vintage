package com.teamresourceful.resourcefulbees.advancement;

import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;

public class LegacyRecipeBookTest {
    private static IsolatedForgeChecks checks;

    @BeforeClass public static void prepareRegistries() throws Throwable {
        checks = new IsolatedForgeChecks(LegacyRecipeBookChecks.class);
        checks.run("loadRegisteredRecipes");
    }

    @AfterClass public static void closeIsolatedLoader() throws IOException {
        if (checks != null) checks.close();
    }

    @Test public void onlyLoadsEligibleRecipeIdsFromBothUpstreamNamespaces() throws Throwable {
        checks.run("onlyLoadsEligibleRecipeIdsFromBothUpstreamNamespaces");
    }

    @Test public void waitsForExactIdsAndResolvesEveryDeferredDefinition() throws Throwable {
        checks.run("waitsForExactIdsAndResolvesEveryDeferredDefinition");
    }

    @Test public void inventoryOrRecipeUnlockCompletesTheEntry() throws Throwable {
        checks.run("inventoryOrRecipeUnlockCompletesTheEntry");
    }

    @Test public void waxBlockUnpacksThroughEitherCriterion() throws Throwable {
        checks.run("waxBlockUnpacksThroughEitherCriterion");
    }

    @Test public void waxPacksThroughEitherCriterion() throws Throwable {
        checks.run("waxPacksThroughEitherCriterion");
    }

    @Test public void honeyBucketUnbottlesThroughEitherCriterion() throws Throwable {
        checks.run("honeyBucketUnbottlesThroughEitherCriterion");
    }

    @Test public void adaptsTagsAndBackportsWithoutBroadeningThemToCraftingOres() throws Throwable {
        checks.run("adaptsTagsAndBackportsWithoutBroadeningThemToCraftingOres");
    }

    @Test public void taggedUnlocksFollowReplacementEmptyAndRestore() throws Throwable {
        checks.run("taggedUnlocksFollowReplacementEmptyAndRestore");
    }

    @Test public void obsidianChildReplacementsStayLive() throws Throwable {
        checks.run("obsidianChildReplacementsStayLive");
    }

    @Test public void waxUnlocksFollowAPublishedTagReplacement() throws Throwable {
        checks.run("waxUnlocksFollowAPublishedTagReplacement");
    }

    @Test public void waxUnlocksHonorAnExplicitlyEmptyTag() throws Throwable {
        checks.run("waxUnlocksHonorAnExplicitlyEmptyTag");
    }

    @Test public void rainbowHoneyBlocksAndBucketsConvertBothWays() throws Throwable {
        checks.run("rainbowHoneyBlocksAndBucketsConvertBothWays");
    }

    @Test public void survivalRecipesCraftAtTheWorkbench() throws Throwable {
        checks.run("survivalRecipesCraftAtTheWorkbench");
    }

    @Test public void apiaryProducesOnlyPollenWithAMutation() throws Throwable {
        checks.run("apiaryProducesOnlyPollenWithAMutation");
    }

    @Test public void rainbowHoneyBottlesPreserveNativeCraftingRemainders() throws Throwable {
        checks.run("rainbowHoneyBottlesPreserveNativeCraftingRemainders");
    }

    @Test public void plainHoneyBucketCompactsToFfdHoneyBlockOnly() throws Throwable {
        checks.run("plainHoneyBucketCompactsToFfdHoneyBlockOnly");
    }

    @Test public void honeyBucketFluidDrainIsNotACraftingRemainder() throws Throwable {
        checks.run("honeyBucketFluidDrainIsNotACraftingRemainder");
    }

    @Test public void showsNoAdvancementTabOrWidget() throws Throwable {
        checks.run("showsNoAdvancementTabOrWidget");
    }
}
