package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonNull;
import com.google.gson.JsonParser;
import net.minecraft.block.BlockCrops;
import net.minecraft.block.BlockTrapDoor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import org.junit.BeforeClass;
import org.junit.Test;

import java.math.BigDecimal;

import static net.minecraft.block.BlockTrapDoor.DoorHalf.BOTTOM;
import static net.minecraft.block.BlockTrapDoor.DoorHalf.TOP;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class BeeSpawnStatePredicateTest {
    private static final String FIELD = "spawnPredicate.block.state";

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void absentNullAndEmptyStateAreUnconstrained() {
        for (BeeSpawnStatePredicate predicate : new BeeSpawnStatePredicate[]{
                BeeSpawnStatePredicate.parse(null, FIELD), BeeSpawnStatePredicate.parse(JsonNull.INSTANCE, FIELD),
                parse("{}")
        }) {
            assertTrue(predicate.matches(Blocks.AIR.getDefaultState()));
            assertTrue(predicate.matches(name -> { throw new AssertionError(name); },
                    (name, value) -> { throw new AssertionError(name); }));
        }
    }

    @Test public void exactStringsUseTheActualPropertyParsersAndAllMustMatch() {
        BeeSpawnStatePredicate trapdoor = parse("{\"open\":\"true\",\"half\":\"top\"}");
        assertTrue(trapdoor.matches(trapdoor(true, TOP)));
        assertFalse(trapdoor.matches(trapdoor(false, TOP)));
        assertFalse(trapdoor.matches(trapdoor(true, BOTTOM)));
        assertTrue(parse("{\"age\":\"03\"}").matches(wheat(3)));
        assertFalse(parse("{\"open\":\"TRUE\"}").matches(trapdoor(true, TOP)));
        assertFalse(parse("{\"half\":\"TOP\"}").matches(trapdoor(true, TOP)));
        assertFalse(parse("{\"age\":\"3.0\"}").matches(wheat(3)));
    }

    @Test public void rangesAreClosedAndCompareValuesRatherThanNames() {
        BeeSpawnStatePredicate age = parse("{\"age\":{\"min\":\"2\",\"max\":\"5\"}}");
        for (int stage = 0; stage <= 7; stage++) {
            assertEquals("age=" + stage, stage >= 2 && stage <= 5, age.matches(wheat(stage)));
        }
        // DoorHalf compares TOP before BOTTOM even though its serialized names sort in reverse.
        BeeSpawnStatePredicate half = parse("{\"half\":{\"min\":\"top\",\"max\":\"bottom\"}}");
        assertTrue(half.matches(trapdoor(false, TOP)));
        assertTrue(half.matches(trapdoor(false, BOTTOM)));
        BeeSpawnStatePredicate open = parse("{\"open\":{\"min\":\"true\"}}");
        assertTrue(open.matches(trapdoor(true, TOP)));
        assertFalse(open.matches(trapdoor(false, TOP)));
    }

    @Test public void omittedAndNullBoundsLeaveTheOtherBoundInEffect() {
        BeeSpawnStatePredicate lower = parse("{\"age\":{\"min\":\"3\",\"max\":null}}");
        assertFalse(lower.matches(wheat(2)));
        assertTrue(lower.matches(wheat(3)));
        assertTrue(lower.matches(wheat(7)));
        BeeSpawnStatePredicate upper = parse("{\"age\":{\"max\":\"3\"}}");
        assertTrue(upper.matches(wheat(0)));
        assertTrue(upper.matches(wheat(3)));
        assertFalse(upper.matches(wheat(4)));
    }

    @Test public void badDomainValuesAndReversedRangesNeverMatch() {
        assertFalse(parse("{\"age\":\"8\"}").matches(wheat(7)));
        assertFalse(parse("{\"age\":{\"max\":\"8\"}}").matches(wheat(7)));
        assertFalse(parse("{\"open\":{\"min\":\"0\"}}").matches(trapdoor(true, TOP)));
        BeeSpawnStatePredicate reversed = parse("{\"age\":{\"min\":\"5\",\"max\":\"2\"}}");
        for (int stage = 0; stage <= 7; stage++) assertFalse(reversed.matches(wheat(stage)));
    }

    @Test public void evenAnUnboundedRangeRequiresTheProperty() {
        for (String range : new String[]{"{}", "{\"min\":null,\"max\":null}", "{\"ignored\":\"ignored\"}"}) {
            BeeSpawnStatePredicate predicate = parse("{\"age\":" + range + "}");
            assertTrue(predicate.matches(wheat(0)));
            assertFalse(predicate.matches(Blocks.STONE.getDefaultState()));
            assertFalse(predicate.matches(name -> null, (name, value) -> { throw new AssertionError(name); }));
        }
        assertFalse(parse("{\"age\":\"0\"}").matches(Blocks.STONE.getDefaultState()));
    }

    @Test public void malformedJsonNamesTheInvalidField() {
        invalid("[]", FIELD);
        invalid("{\"open\":true}", FIELD + ".open");
        invalid("{\"age\":3}", FIELD + ".age");
        invalid("{\"age\":null}", FIELD + ".age");
        invalid("{\"age\":[\"3\"]}", FIELD + ".age");
        invalid("{\"age\":{\"min\":2}}", FIELD + ".age.min");
        invalid("{\"open\":{\"max\":false}}", FIELD + ".open.max");
        invalid("{\"age\":{\"max\":{}}}", FIELD + ".age.max");
    }

    @Test public void virtualStateUsesTheNamedParserAndComparableEquality() {
        BeeSpawnStatePredicate predicate = parse("{\"level\":\"3\"}");
        assertTrue(predicate.matches(name -> "level".equals(name) ? new BigDecimal("3.00") : null,
                (name, value) -> "level".equals(name) ? new BigDecimal(value) : null));
        assertFalse(predicate.matches(name -> 3, (name, value) -> null));
        assertFalse(predicate.matches(name -> 3, (name, value) -> value));
        assertFalse(parse("{\"level\":{\"min\":\"3\",\"max\":\"5\"}}").matches(name -> 6,
                (name, value) -> "level".equals(name) ? Integer.valueOf(value) : null));
    }

    private static BeeSpawnStatePredicate parse(String json) {
        return BeeSpawnStatePredicate.parse(new JsonParser().parse(json), FIELD);
    }

    private static void invalid(String json, String path) {
        IllegalArgumentException invalid = assertThrows(IllegalArgumentException.class, () -> parse(json));
        assertTrue(invalid.getMessage(), invalid.getMessage().startsWith(path + " "));
    }

    private static IBlockState wheat(int age) {
        return Blocks.WHEAT.getDefaultState().withProperty(BlockCrops.AGE, age);
    }

    private static IBlockState trapdoor(boolean open, BlockTrapDoor.DoorHalf half) {
        return Blocks.TRAPDOOR.getDefaultState().withProperty(BlockTrapDoor.OPEN, open).withProperty(BlockTrapDoor.HALF, half);
    }
}
