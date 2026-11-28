package in.truerenewables.pgcontrol.common;

import java.time.LocalDate;

/** Indian financial year helpers (April to March), e.g. "2026-27". */
public final class Fy {
    private Fy() {}

    public static String of(LocalDate d) {
        int start = d.getMonthValue() >= 4 ? d.getYear() : d.getYear() - 1;
        return label(start);
    }

    public static String label(int startYear) {
        return startYear + "-" + String.format("%02d", (startYear + 1) % 100);
    }

    public static int startYear(String fy) {
        if (fy == null || !fy.matches("\\d{4}-\\d{2}")) {
            throw ApiException.badRequest("BAD_FY", "Financial year must look like 2026-27");
        }
        int start = Integer.parseInt(fy.substring(0, 4));
        if (!label(start).equals(fy)) {
            throw ApiException.badRequest("BAD_FY", "Financial year must look like 2026-27");
        }
        return start;
    }

    public static LocalDate start(String fy) { return LocalDate.of(startYear(fy), 4, 1); }

    public static LocalDate end(String fy) { return LocalDate.of(startYear(fy) + 1, 3, 31); }
}
