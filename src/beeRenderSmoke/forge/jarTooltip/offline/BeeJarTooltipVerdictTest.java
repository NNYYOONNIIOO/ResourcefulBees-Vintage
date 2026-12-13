package local.rb112.jarTooltip;

/** Exercise the sidecar receipt condition only; no Minecraft instance or renderer is started. */
public final class BeeJarTooltipVerdictTest {
    public static void main(String[] args) {
        check("completed world scenario does not require tooltip rows", true, null, 0, true, null, false);
        check("missing last world frame", false, null, 0, false, null, false);
        check("incomplete world cannot fall back to icons or hover", false, null, 0, false, true, true);
        check("completed world does not fall back to incomplete icons", true, null, 0, true, false, false);
        check("world exception", false, new IllegalStateException("synthetic"), 0, true, null, false);
        check("failed case", false, null, 1, true, null, false);
        check("complete inventory icons", true, null, 0, null, true, false);
        check("incomplete inventory icons", false, null, 0, null, false, true);
        check("complete tooltip rows", true, null, 0, null, null, true);
        check("incomplete tooltip rows", false, null, 0, null, null, false);
        check("hover exception despite complete rows", false, new IllegalStateException("synthetic"), 0, null, null, true);
        check("icon failure despite completion", false, null, 1, null, true, false);
        System.out.println("PASS: 12 sidecar completion gates (world, icon, tooltip, failures)");
    }

    private static void check(String lane, boolean expected, Throwable error, int failures,
                              Boolean world, Boolean icons, boolean hoverRows) {
        if (BeeJarTooltipProbe.receiptPassed(error, failures, world, icons, hoverRows) != expected) {
            throw new AssertionError(lane);
        }
    }
}
