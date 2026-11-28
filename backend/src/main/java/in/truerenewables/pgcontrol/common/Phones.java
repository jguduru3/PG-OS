package in.truerenewables.pgcontrol.common;

/** Indian mobile numbers are stored as 10 digits; WhatsApp links use 91 + number. */
public final class Phones {
    private Phones() {}

    public static String normalize(String raw) {
        if (raw == null) throw ApiException.badRequest("BAD_PHONE", "Mobile number is required");
        String d = raw.replaceAll("[^0-9]", "");
        if (d.length() == 12 && d.startsWith("91")) d = d.substring(2);
        if (d.length() == 11 && d.startsWith("0")) d = d.substring(1);
        if (!d.matches("[6-9]\\d{9}")) {
            throw ApiException.badRequest("BAD_PHONE", "Enter a valid 10-digit Indian mobile number");
        }
        return d;
    }

    public static boolean isValid(String raw) {
        try { normalize(raw); return true; } catch (ApiException e) { return false; }
    }

    public static String whatsapp(String tenDigit) { return "91" + tenDigit; }
}
