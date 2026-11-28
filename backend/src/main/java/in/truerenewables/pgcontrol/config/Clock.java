package in.truerenewables.pgcontrol.config;

import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** Business clock in the PG's time zone (IST by default). Overridable in tests. */
@Component
public class Clock {
    private final ZoneId zone;
    private volatile java.time.Clock clock;

    public Clock(AppProperties props) {
        this.zone = ZoneId.of(props.timezone());
        this.clock = java.time.Clock.system(zone);
    }

    public LocalDate today() { return LocalDate.now(clock); }
    public ZonedDateTime now() { return ZonedDateTime.now(clock); }
    public ZoneId zone() { return zone; }

    /** Test hook only. */
    public void fixAt(java.time.Instant instant) { this.clock = java.time.Clock.fixed(instant, zone); }
    public void reset() { this.clock = java.time.Clock.system(zone); }
}
