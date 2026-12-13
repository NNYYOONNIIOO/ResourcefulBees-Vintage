package com.teamresourceful.resourcefulbees.client;

import org.junit.Test;

import java.time.Instant;
import java.time.ZoneId;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class BeeOverviewTimeTest {
    private static final long AT = Instant.parse("2026-11-30T20:34:56Z").getEpochSecond();
    private static final ZoneId LOS_ANGELES = ZoneId.of("America/Los_Angeles");

    @Test public void formatsTheExactInstantInTheViewersTimeZone() {
        assertEquals("2026-11-30 12:34:56", BeeOverview.DiscoveryTime.at(AT, AT, LOS_ANGELES).exact);
        assertEquals("2026-12-01 04:34:56", BeeOverview.DiscoveryTime.at(AT, AT, ZoneId.of("Asia/Shanghai")).exact);
        long summer = Instant.parse("2026-07-01T04:05:06Z").getEpochSecond();
        assertEquals("2026-06-30 21:05:06", BeeOverview.DiscoveryTime.at(summer, summer, LOS_ANGELES).exact);
    }

    @Test public void floorsEachElapsedUnitAndSwitchesAtTheReferenceBoundaries() {
        age(-1L, "now", 0L);
        age(0L, "seconds_ago", 0L);
        age(59L, "seconds_ago", 59L);
        age(60L, "minutes_ago", 1L);
        age(3_599L, "minutes_ago", 59L);
        age(3_600L, "hours_ago", 1L);
        age(86_399L, "hours_ago", 23L);
        age(86_400L, "days_ago", 1L);
        age(2 * 86_400L + 31L, "days_ago", 2L);
    }

    @Test public void keepsMissingAndOutOfRangeTimestampsOutOfDateFormatting() {
        for (long unknown : new long[]{0L, -1L, Long.MAX_VALUE}) {
            BeeOverview.DiscoveryTime date = BeeOverview.DiscoveryTime.at(unknown, AT, LOS_ANGELES);
            assertNull(date.unit);
            assertEquals("N/A", date.exact);
            assertEquals(0L, date.count);
        }
    }

    private static void age(long delta, String unit, long count) {
        BeeOverview.DiscoveryTime age = BeeOverview.DiscoveryTime.at(AT, AT + delta, LOS_ANGELES);
        assertEquals(unit, age.unit);
        assertEquals(count, age.count);
        assertEquals("2026-11-30 12:34:56", age.exact);
    }
}
