package jacred.core;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class VideoQuality {
    private VideoQuality() {}

    private static final String HEIGHT = "360|400|480|540|576|720|1080|1440|2160|4320";
    private static final Pattern EXPLICIT = Pattern.compile("^(?:(" + HEIGHT + ")(?:p|\\.0+)?|[0-9]{3,5}[xх×](" + HEIGHT + "))$", Pattern.CASE_INSENSITIVE);
    private static final Pattern TITLE = Pattern.compile("(?<![\\p{L}\\p{N}])(?:(" + HEIGHT + ")p|[0-9]{3,5}[xх×](" + HEIGHT + ")|(4k|8k))(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE);

    public static int metadata(String value) {
        String token = value.trim().toLowerCase(Locale.ROOT);
        if (token.equals("4k") || token.equals("uhd")) return 2160;
        if (token.equals("8k")) return 4320;
        Matcher m = EXPLICIT.matcher(token);
        if (!m.matches()) return 0;
        return Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2));
    }

    public static int title(String value) {
        Matcher m = TITLE.matcher(value);
        if (!m.find()) return 0;
        if (m.group(3) != null) return m.group(3).equalsIgnoreCase("4k") ? 2160 : 4320;
        return Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2));
    }
}
