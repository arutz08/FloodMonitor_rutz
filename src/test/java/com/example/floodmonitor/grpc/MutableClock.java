package com.example.floodmonitor.grpc;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** Uhr, die nur durch den Test weitergestellt wird. */
class MutableClock extends Clock {

    private volatile Instant now;

    MutableClock(Instant now) { this.now = now; }

    void set(Instant instant) { now = instant; }
    void advance(Duration d) { now = now.plus(d); }

    @Override public Instant instant() { return now; }
    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return this; }
}
