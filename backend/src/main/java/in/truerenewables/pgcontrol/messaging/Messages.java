package in.truerenewables.pgcontrol.messaging;

import in.truerenewables.pgcontrol.common.Lang;
import in.truerenewables.pgcontrol.common.Phones;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * WhatsApp messages in English, Telugu and Hindi. Messages are always signed by
 * the PG ("Team Sri Rama PG"), never a person. Delivery is a wa.me click-to-chat
 * link sent from the PG's own WhatsApp, so no paid gateway is needed.
 */
public final class Messages {
    private Messages() {}

    public enum Key { RENT_REMINDER, RECEIPT, INVOICE, BIRTHDAY, FESTIVAL, STAFF_INVITE, TENANT_APP_LINK, DAILY_SUMMARY, REQUEST_REPLY }

    private static final Map<Lang, Map<Key, String>> T = new EnumMap<>(Lang.class);

    static {
        Map<Key, String> en = new EnumMap<>(Key.class);
        en.put(Key.RENT_REMINDER, "Hi {name}, your rent of {amount} for {month} is due. Please pay by UPI to {upi}. – Team {pg}");
        en.put(Key.RECEIPT, "Hi {name}, we received {amount} for {month}. Receipt {receipt}: {link} – Team {pg}");
        en.put(Key.INVOICE, "Hi {name}, your rent invoice for {month} is {amount}, due by {due}. Pay by UPI to {upi}. – Team {pg}");
        en.put(Key.BIRTHDAY, "Happy birthday, {name}! Wishing you a wonderful year ahead. – Team {pg}");
        en.put(Key.FESTIVAL, "Happy {festival}, {name}! Warm wishes from all of us. – Team {pg}");
        en.put(Key.STAFF_INVITE, "Hi {name}, you have been added to {pg} on PG Control. Set your PIN here: {link}");
        en.put(Key.TENANT_APP_LINK, "Hi {name}, open your {pg} app here (no install needed): {link} – Team {pg}");
        en.put(Key.DAILY_SUMMARY, "{pg} today: collected {collected}, due {due}, {late} late, {empty} empty beds, {requests} open requests.");
        en.put(Key.REQUEST_REPLY, "Hi {name}, about your {category} request: ");

        Map<Key, String> te = new EnumMap<>(Key.class);
        te.put(Key.RENT_REMINDER, "నమస్కారం {name}, {month} నెల అద్దె {amount} చెల్లించాల్సి ఉంది. దయచేసి UPI ద్వారా {upi} కి చెల్లించండి. – టీమ్ {pg}");
        te.put(Key.RECEIPT, "నమస్కారం {name}, {month} కోసం {amount} అందింది. రసీదు {receipt}: {link} – టీమ్ {pg}");
        te.put(Key.INVOICE, "నమస్కారం {name}, {month} అద్దె బిల్లు {amount}, చివరి తేదీ {due}. UPI ద్వారా {upi} కి చెల్లించండి. – టీమ్ {pg}");
        te.put(Key.BIRTHDAY, "పుట్టినరోజు శుభాకాంక్షలు {name}! మీకు ఈ సంవత్సరం అద్భుతంగా సాగాలని కోరుకుంటున్నాము. – టీమ్ {pg}");
        te.put(Key.FESTIVAL, "{name} గారికి {festival} శుభాకాంక్షలు! – టీమ్ {pg}");
        te.put(Key.STAFF_INVITE, "నమస్కారం {name}, మిమ్మల్ని PG Control లో {pg} కి జోడించాము. మీ PIN ఇక్కడ సెట్ చేయండి: {link}");
        te.put(Key.TENANT_APP_LINK, "నమస్కారం {name}, మీ {pg} యాప్‌ను ఇక్కడ తెరవండి (ఇన్‌స్టాల్ అవసరం లేదు): {link} – టీమ్ {pg}");
        te.put(Key.DAILY_SUMMARY, "{pg} ఈరోజు: వసూలు {collected}, బాకీ {due}, ఆలస్యం {late}, ఖాళీ బెడ్లు {empty}, పెండింగ్ అభ్యర్థనలు {requests}.");
        te.put(Key.REQUEST_REPLY, "నమస్కారం {name}, మీ {category} అభ్యర్థన గురించి: ");

        Map<Key, String> hi = new EnumMap<>(Key.class);
        hi.put(Key.RENT_REMINDER, "नमस्ते {name}, {month} का किराया {amount} बाकी है। कृपया UPI से {upi} पर भुगतान करें। – टीम {pg}");
        hi.put(Key.RECEIPT, "नमस्ते {name}, {month} के लिए {amount} प्राप्त हुआ। रसीद {receipt}: {link} – टीम {pg}");
        hi.put(Key.INVOICE, "नमस्ते {name}, {month} का किराया बिल {amount} है, अंतिम तिथि {due}। UPI से {upi} पर भुगतान करें। – टीम {pg}");
        hi.put(Key.BIRTHDAY, "जन्मदिन की हार्दिक शुभकामनाएँ, {name}! आपका आने वाला साल शानदार हो। – टीम {pg}");
        hi.put(Key.FESTIVAL, "{name}, आपको {festival} की हार्दिक शुभकामनाएँ! – टीम {pg}");
        hi.put(Key.STAFF_INVITE, "नमस्ते {name}, आपको PG Control पर {pg} में जोड़ा गया है। अपना PIN यहाँ सेट करें: {link}");
        hi.put(Key.TENANT_APP_LINK, "नमस्ते {name}, अपना {pg} ऐप यहाँ खोलें (इंस्टॉल की ज़रूरत नहीं): {link} – टीम {pg}");
        hi.put(Key.DAILY_SUMMARY, "{pg} आज: वसूली {collected}, बकाया {due}, देर से {late}, खाली बेड {empty}, खुले अनुरोध {requests}।");
        hi.put(Key.REQUEST_REPLY, "नमस्ते {name}, आपके {category} अनुरोध के बारे में: ");

        T.put(Lang.en, en);
        T.put(Lang.te, te);
        T.put(Lang.hi, hi);
    }

    public static String render(Lang lang, Key key, Map<String, String> vars) {
        String s = T.get(lang).getOrDefault(key, T.get(Lang.en).get(key));
        for (Map.Entry<String, String> e : vars.entrySet()) {
            s = s.replace("{" + e.getKey() + "}", e.getValue() == null ? "" : e.getValue());
        }
        return s;
    }

    public static String month(YearMonth ym, Lang lang) {
        return ym.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.forLanguageTag(lang.name() + "-IN")));
    }

    /** Click-to-chat link that opens WhatsApp with the message ready to send. */
    public static String waLink(String phone10, String text) {
        String encoded = URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
        return phone10 == null ? "https://wa.me/?text=" + encoded : "https://wa.me/" + Phones.whatsapp(phone10) + "?text=" + encoded;
    }

    public record WaMessage(String phone, String text, String link) {
        public static WaMessage of(String phone10, String text) { return new WaMessage(phone10, text, waLink(phone10, text)); }
    }
}
