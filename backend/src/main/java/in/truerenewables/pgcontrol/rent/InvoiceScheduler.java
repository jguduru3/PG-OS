package in.truerenewables.pgcontrol.rent;

import in.truerenewables.pgcontrol.config.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.YearMonth;

/** Separate bean so the call goes through the transactional proxy. */
@Component
@ConditionalOnProperty(name = "app.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class InvoiceScheduler {
    private final InvoiceService invoices;
    private final Clock clock;

    public InvoiceScheduler(InvoiceService invoices, Clock clock) {
        this.invoices = invoices;
        this.clock = clock;
    }

    /** Every night at 00:05 IST: creates the month's invoices on the 1st, catches up on other days. */
    @Scheduled(cron = "0 5 0 * * *", zone = "Asia/Kolkata")
    public void nightly() {
        invoices.generate(YearMonth.from(clock.today()));
    }
}
