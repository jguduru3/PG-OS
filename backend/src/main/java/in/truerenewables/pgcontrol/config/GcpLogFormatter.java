package in.truerenewables.pgcontrol.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import org.springframework.boot.logging.structured.StructuredLogFormatter;

import java.time.Instant;

/**
 * One JSON object per line in the shape Google Cloud Logging understands:
 * "severity" sets the level, "message" carries the stack trace so Error Reporting
 * groups exceptions, and the request id is a label for filtering.
 * Enabled by the "gcp" profile.
 */
public class GcpLogFormatter implements StructuredLogFormatter<ILoggingEvent> {

    @Override
    public String format(ILoggingEvent e) {
        StringBuilder msg = new StringBuilder(e.getFormattedMessage() == null ? "" : e.getFormattedMessage());
        IThrowableProxy t = e.getThrowableProxy();
        if (t != null) msg.append('\n').append(ThrowableProxyUtil.asString(t));
        StringBuilder b = new StringBuilder(256);
        b.append("{\"severity\":\"").append(severity(e.getLevel())).append('"');
        b.append(",\"time\":\"").append(Instant.ofEpochMilli(e.getTimeStamp())).append('"');
        b.append(",\"message\":\"").append(esc(msg.toString())).append('"');
        b.append(",\"logger\":\"").append(esc(e.getLoggerName())).append('"');
        b.append(",\"thread\":\"").append(esc(e.getThreadName())).append('"');
        String rid = e.getMDCPropertyMap() == null ? null : e.getMDCPropertyMap().get("requestId");
        if (rid != null) b.append(",\"logging.googleapis.com/labels\":{\"requestId\":\"").append(esc(rid)).append("\"}");
        if (t != null) b.append(",\"@type\":\"type.googleapis.com/google.devtools.clouderrorreporting.v1beta1.ReportedErrorEvent\"");
        return b.append("}\n").toString();
    }

    private static String severity(Level l) {
        if (l == null) return "DEFAULT";
        return switch (l.toInt()) {
            case Level.ERROR_INT -> "ERROR";
            case Level.WARN_INT -> "WARNING";
            case Level.INFO_INT -> "INFO";
            default -> "DEBUG";
        };
    }

    private static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> { if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c); }
            }
        }
        return b.toString();
    }
}
