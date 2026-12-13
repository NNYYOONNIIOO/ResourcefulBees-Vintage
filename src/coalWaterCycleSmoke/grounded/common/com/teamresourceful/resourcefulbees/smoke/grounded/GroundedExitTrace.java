package com.teamresourceful.resourcefulbees.smoke.grounded;

import java.util.Arrays;
import java.util.List;

public final class GroundedExitTrace {
    public static final String SCHEMA = "coal-grounded-exit-v1";
    public static final String FILE = "coal-grounded-exit-result.txt";
    public static final String SENTINEL = "PASS\t" + SCHEMA;
    public static final List<String> CASES = Arrays.asList("still-off", "still-on", "upward-off", "upward-on");
    public static final int EXIT_AGE = 3;

    private GroundedExitTrace() {}

    public static double incoming(int lane) { return lane >= 2 ? 0.6D : 0D; }
    public static boolean request(int lane) { return (lane & 1) != 0; }
    // The first nextFloat after seeding is below 0.8 for zero and above it for 2048.
    public static long exitSeed(int lane) { return request(lane) ? 0L : 2048L; }
    public static int floorY(int lane) { return 72 + 8 * lane; }

    public static String sample(String actor, int lane, int age, boolean wetBefore, boolean grounded,
                                boolean body, boolean eye, boolean running, boolean request,
                                double incoming, int jumps, double impulse, double rise, double velocity) {
        String label = actor + '/' + CASES.get(lane);
        require(age == EXIT_AGE && wetBefore && grounded && !body && !eye, label + ": missing supported dry exit");
        require(running == !actor.equals("ffd"), label + ": unexpected exit goal state");
        require(request == request(lane) && jumps == (request ? 1 : 0), label + ": wrong request or ground-jump count");
        return String.join("\t", "sample", actor, CASES.get(lane), Integer.toString(age),
                Boolean.toString(wetBefore), Boolean.toString(grounded), Boolean.toString(body), Boolean.toString(eye),
                Boolean.toString(running), Boolean.toString(request), Double.toString(incoming), Integer.toString(jumps),
                jumps == 0 ? "-" : Double.toString(impulse), Double.toString(rise), Double.toString(velocity));
    }

    public static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
