package in.truerenewables.pgcontrol.receipt;

/** Tiny HTML helpers for printable documents. Every dynamic value goes through esc(). */
public final class Html {
    private Html() {}

    public static String esc(Object o) {
        if (o == null) return "";
        String s = o.toString();
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (char c : s.toCharArray()) {
            switch (c) {
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '&' -> b.append("&amp;");
                case '"' -> b.append("&quot;");
                case '\'' -> b.append("&#39;");
                default -> b.append(c);
            }
        }
        return b.toString();
    }

    /** Only #RRGGBB reaches CSS; anything else falls back to the default. */
    public static String color(String c) { return c != null && c.matches("^#[0-9A-Fa-f]{6}$") ? c : "#1F6FEB"; }

    public static String page(String title, String brandColor, String logoUrl, String brandName, String body) {
        String logo = logoUrl != null && logoUrl.startsWith("https://") ? "<img src=\"" + esc(logoUrl) + "\" alt=\"\" style=\"height:48px\">" : "";
        return """
                <!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                <title>%s</title><style>
                body{font-family:system-ui,-apple-system,"Noto Sans","Noto Sans Telugu","Noto Sans Devanagari",sans-serif;margin:0;color:#1b1f24;background:#fff}
                .wrap{max-width:720px;margin:24px auto;padding:24px;border:1px solid #e3e6ea;border-radius:12px}
                header{display:flex;align-items:center;gap:12px;border-bottom:4px solid %s;padding-bottom:12px;margin-bottom:16px}
                h1{font-size:20px;margin:0}h2{font-size:16px;margin:16px 0 8px}
                table{width:100%%;border-collapse:collapse}td,th{padding:8px;border-bottom:1px solid #eef0f2;text-align:left}
                .amt{font-size:28px;font-weight:700}.muted{color:#5b6570;font-size:13px}.right{text-align:right}
                .btn{display:inline-block;background:%s;color:#fff;padding:10px 16px;border-radius:8px;text-decoration:none}
                @media print{.noprint{display:none}.wrap{border:none}}
                </style></head><body><div class="wrap"><header>%s<h1>%s</h1></header>%s
                <p class="noprint"><a class="btn" href="javascript:window.print()">Print</a></p></div></body></html>
                """.formatted(esc(title), color(brandColor), color(brandColor), logo, esc(brandName), body);
    }
}
