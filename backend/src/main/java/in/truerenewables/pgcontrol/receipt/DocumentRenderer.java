package in.truerenewables.pgcontrol.receipt;

import in.truerenewables.pgcontrol.common.Money;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.math.BigDecimal;
import java.time.LocalDate;

import static in.truerenewables.pgcontrol.receipt.Html.esc;

/** Printable, branded HTML for receipts, invoices and HRA receipts. */
public final class DocumentRenderer {
    private static final DateTimeFormatter D = DateTimeFormatter.ofPattern("d MMM yyyy");
    private static final DateTimeFormatter M = DateTimeFormatter.ofPattern("MMMM yyyy");
    private DocumentRenderer() {}

    public static String receipt(ReceiptService.ReceiptDoc r) {
        String body = """
                <p class="muted">Payment receipt</p>
                <table>
                <tr><th>Receipt no.</th><td>%s</td></tr>
                <tr><th>Date</th><td>%s</td></tr>
                <tr><th>Received from</th><td>%s</td></tr>
                <tr><th>Room / bed</th><td>%s / %s</td></tr>
                <tr><th>For</th><td>Rent, %s</td></tr>
                <tr><th>Mode</th><td>%s %s</td></tr>
                </table>
                <p class="amt">%s</p>
                <p class="muted">%s<br>%s</p>
                """.formatted(esc(r.receiptNo()), esc(D.format(r.issuedAt().atZone(ZoneId.of("Asia/Kolkata")))), esc(r.tenantName()),
                esc(r.room()), esc(r.bed()), esc(M.format(r.period())), esc(r.method()),
                r.reference() == null ? "" : "(ref " + esc(r.reference()) + ")", esc(Money.inr(r.amount())),
                esc(r.propertyName()), esc(r.propertyAddress()));
        return Html.page("Receipt " + r.receiptNo(), r.brandColor(), r.logoUrl(), r.brandName(), body);
    }

    public record InvoiceDoc(Long id, LocalDate period, BigDecimal amount, BigDecimal paid, LocalDate due, String status,
                             String tenantName, String room, String bed, String propertyName, String address, String upiId,
                             String brandName, String brandColor, String logoUrl, String gstNumber) {}

    public static String invoice(InvoiceDoc d) {
        BigDecimal remaining = d.amount().subtract(d.paid());
        String upi = d.upiId() == null || remaining.signum() <= 0 ? "" :
                "<p><a class=\"btn\" href=\"" + esc(upiLink(d.upiId(), d.brandName(), remaining, "Rent " + M.format(d.period()))) + "\">Pay "
                        + esc(Money.inr(remaining)) + " by UPI</a></p><p class=\"muted\">UPI ID: " + esc(d.upiId()) + "</p>";
        String body = """
                <p class="muted">Rent invoice INV-%d%s</p>
                <table>
                <tr><th>Tenant</th><td>%s</td></tr>
                <tr><th>Room / bed</th><td>%s / %s</td></tr>
                <tr><th>Period</th><td>%s</td></tr>
                <tr><th>Due by</th><td>%s</td></tr>
                <tr><th>Amount</th><td>%s</td></tr>
                <tr><th>Paid</th><td>%s</td></tr>
                <tr><th>Status</th><td>%s</td></tr>
                </table>
                %s
                <p class="muted">%s<br>%s</p>
                """.formatted(d.id(), d.gstNumber() == null ? "" : " · GSTIN " + esc(d.gstNumber()), esc(d.tenantName()), esc(d.room()),
                esc(d.bed()), esc(M.format(d.period())), esc(D.format(d.due())), esc(Money.inr(d.amount())), esc(Money.inr(d.paid())),
                esc(d.status()), upi, esc(d.propertyName()), esc(d.address()));
        return Html.page("Invoice " + M.format(d.period()), d.brandColor(), d.logoUrl(), d.brandName(), body);
    }

    public static String hra(HraService.HraReceipt h) {
        StringBuilder rows = new StringBuilder();
        for (HraService.Month m : h.months()) {
            rows.append("<tr><td>").append(esc(M.format(m.period()))).append("</td><td class=\"right\">")
                    .append(esc(Money.inr(m.paid()))).append("</td></tr>");
        }
        String pan = h.landlordPan() != null ? "PAN: " + esc(h.landlordPan())
                : h.panRequired() ? "<strong>Landlord PAN required (annual rent above ₹1,00,000) — add it in Settings.</strong>" : "";
        String body = """
                <h2>Rent receipt for HRA, financial year %s</h2>
                <p>Received from <strong>%s</strong> a total of <strong>%s</strong> towards rent for accommodation at
                %s, %s, as below.</p>
                <table><tr><th>Month</th><th class="right">Rent paid</th></tr>%s
                <tr><th>Total</th><th class="right">%s</th></tr></table>
                <h2>Landlord</h2><p>%s<br>%s</p>
                <p class="muted">Generated from payment records; individual receipts are available for each month.</p>
                """.formatted(esc(h.fy()), esc(h.tenantName()), esc(Money.inr(h.total())), esc(h.propertyName()),
                esc(h.propertyAddress()), rows, esc(Money.inr(h.total())), esc(h.landlordName() == null ? h.brandName() : h.landlordName()), pan);
        return Html.page("HRA receipt " + h.fy(), h.brandColor(), h.logoUrl(), h.brandName(), body);
    }

    /** NPCI UPI deep link: opens any UPI app with payee and amount filled in. */
    public static String upiLink(String vpa, String payee, BigDecimal amount, String note) {
        return "upi://pay?pa=" + enc(vpa) + "&pn=" + enc(payee) + "&am=" + Money.of(amount).toPlainString() + "&cu=INR&tn=" + enc(note);
    }

    private static String enc(String s) { return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8).replace("+", "%20"); }
}
