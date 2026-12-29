package me.vangoo.mysteries.gametest;

/**
 * How fast a client scene waits. The client and the server of a client game test tick in lockstep, so a scene that waits
 * forty ticks sees the same forty ticks at any speed, and only the clock on the wall goes slower.
 */
public final class TestPace {
    /** A tick while a scene merely waits; the game's own is 50. */
    public static final float MILLIS = 1000f / 120f;

    public static volatile boolean waiting;

    private TestPace() {
    }
}
