package in.truerenewables.pgcontrol.common;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;

public final class Money {
    private Money() {}

    public static BigDecimal of(BigDecimal v) { return v == null ? BigDecimal.ZERO.setScale(2) : v.setScale(2, RoundingMode.HALF_UP); }

    /** Rent for the days left in the month including the move-in day, rounded to the rupee. */
    public static BigDecimal prorate(BigDecimal monthlyRent, LocalDate moveIn) {
        YearMonth ym = YearMonth.from(moveIn);
        int days = ym.lengthOfMonth();
        int remaining = days - moveIn.getDayOfMonth() + 1;
        if (remaining == days) return of(monthlyRent);
        return monthlyRent.multiply(BigDecimal.valueOf(remaining))
                .divide(BigDecimal.valueOf(days), 0, RoundingMode.HALF_UP)
                .setScale(2, RoundingMode.UNNECESSARY);
    }

    public static String inr(BigDecimal v) {
        // Indian digit grouping: 1,23,45,678
        long rupees = of(v).setScale(0, RoundingMode.HALF_UP).longValueExact();
        boolean neg = rupees < 0;
        String s = Long.toString(Math.abs(rupees));
        StringBuilder out = new StringBuilder();
        if (s.length() > 3) {
            String head = s.substring(0, s.length() - 3);
            String tail = s.substring(s.length() - 3);
            for (int i = 0; i < head.length(); i++) {
                if (i > 0 && (head.length() - i) % 2 == 0) out.append(',');
                out.append(head.charAt(i));
            }
            out.append(',').append(tail);
        } else {
            out.append(s);
        }
        return (neg ? "-₹" : "₹") + out;
    }
}
