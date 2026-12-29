package me.matl114.hacks.utils.move.travel;

/**
 * The fixed climb and glide pitches, in Minecraft convention, with the highest average horizontal speed over a cycle
 * that climbs {@code height} blocks with fireworks and glides back down.
 *
 * <p>The climb is modelled as a constant {@value #FIREWORK_SPEED} b/t along the view, and the glide with the vanilla
 * elytra formula from the climb velocity. The pitches are found by trying every pair.
 */
public record FireworkGlidePlan(int height, float climbPitch, float glidePitch) {
    private static final double FIREWORK_SPEED = 1.7D;

    private static final int MIN_PLAN_HEIGHT = 16;
    private static final int MAX_PLAN_HEIGHT = 4096;

    private static final int MIN_CLIMB_ANGLE = 10;
    private static final int MAX_CLIMB_ANGLE = 90;
    private static final int CLIMB_ANGLE_STEP = 2;
    private static final int MAX_GLIDE_ANGLE = 60;

    /** Simulated glide ticks; the speed is steady by then and the rest of the glide is extrapolated. */
    private static final int MAX_GLIDE_TICKS = 400;

    private static final double GRAVITY = 0.08D;

    /** The height the plan is calculated for when the band is {@code height} blocks high. */
    public static int clampHeight(int height) {
        return Math.clamp(height, MIN_PLAN_HEIGHT, MAX_PLAN_HEIGHT);
    }

    public static FireworkGlidePlan calculate(int height) {
        double bestSpeed = 0.0D;
        int bestClimb = 45;
        int bestGlide = 45;
        for (int climb = MIN_CLIMB_ANGLE; climb <= MAX_CLIMB_ANGLE; climb += CLIMB_ANGLE_STEP) {
            double climbRadians = Math.toRadians(climb);
            double forward = FIREWORK_SPEED * Math.cos(climbRadians);
            double up = FIREWORK_SPEED * Math.sin(climbRadians);
            for (int glide = 0; glide <= MAX_GLIDE_ANGLE; glide++) {
                double speed = cycleSpeed(height, forward, up, Math.toRadians(glide));
                if (speed > bestSpeed) {
                    bestSpeed = speed;
                    bestClimb = climb;
                    bestGlide = glide;
                }
            }
        }
        return new FireworkGlidePlan(height, -bestClimb, bestGlide);
    }

    /** Average horizontal speed of a climb at ({@code forward}, {@code up}) and the glide down that follows it. */
    private static double cycleSpeed(int height, double forward, double up, double glideRadians) {
        double cos = Math.cos(glideRadians);
        double cosSq = cos * cos;
        double x = forward;
        double y = up;
        double distance = 0.0D;
        double drop = 0.0D;
        double ticks = 0.0D;
        while (ticks < MAX_GLIDE_TICKS && drop < height) {
            double horizontal = x;
            y += GRAVITY * (0.75D * cosSq - 1.0D);
            if (y < 0.0D) {
                double lift = -0.1D * y * cosSq;
                y += lift;
                x += lift;
            }
            x += (horizontal - x) * 0.1D;
            x *= 0.99D;
            y *= 0.98D;
            distance += x;
            drop -= y;
            ticks++;
        }
        // reach exactly the height: extends an unfinished glide, or takes back the overshoot of the last tick
        double rest = (height - drop) / -y;
        distance += x * rest;
        ticks += rest;

        double climbTicks = height / up;
        return (distance + forward * climbTicks) / (ticks + climbTicks);
    }
}
