package com.zettab.ahms.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/**
 * The test context's {@code Clock}: real time unless a test freezes or moves it. Every suite shares one context, so a
 * test that moves it must call {@link #reset()} afterwards.
 */
public final class MutableClock extends Clock {

    private final Clock real = Clock.systemUTC();
    private volatile Instant frozen;
    private volatile Duration offset = Duration.ZERO;

    /** Stops time at the current whole second, so boundaries can be tested exactly. */
    public void freeze() {
        frozen = instant().truncatedTo(ChronoUnit.SECONDS);
        offset = Duration.ZERO;
    }

    /** Stops time at a given instant. */
    public void set(Instant instant) {
        frozen = instant;
        offset = Duration.ZERO;
    }

    public void advance(Duration by) {
        offset = offset.plus(by);
    }

    public void reset() {
        frozen = null;
        offset = Duration.ZERO;
    }

    @Override
    public Instant instant() {
        Instant base = frozen;
        return (base == null ? real.instant() : base).plus(offset);
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return Clock.fixed(instant(), zone);
    }
}
