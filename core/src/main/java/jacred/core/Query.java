package jacred.core;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Protocol helpers reused from Neon's own search client, independent of Android UI. */
public final class Query {
    private static final Pattern MARKS=Pattern.compile("\\p{M}+");
    private static final Pattern SEPARATORS=Pattern.compile("[^\\p{L}\\p{N}]+");
    private Query() {}
    public static String normalize(String raw) {
        String value=raw.trim();
        if(value.isEmpty()||value.length()>240)throw new IllegalArgumentException("Введи название, код KP/IMDb или ссылку, до 240 символов");
        if(value.matches("(?i)kp[1-9][0-9]*|tt[0-9]{7,12}"))return value.toLowerCase(Locale.ROOT);
        if(!value.matches("(?is)^https?://.*"))return value;
        URI uri;
        try { uri=URI.create(value); }catch(Exception e){throw new IllegalArgumentException("Проверь ссылку Кинопоиска или IMDb");}
        String host=uri.getHost()==null?"":uri.getHost().toLowerCase(Locale.ROOT).replaceFirst("^www\\.","");
        String path=uri.getPath()==null?"":uri.getPath();
        if(host.equals("kinopoisk.ru")&&path.matches("/(film|series)/[1-9][0-9]*/?"))return "kp"+path.replaceAll("[^0-9]","");
        if((host.equals("imdb.com")||host.equals("m.imdb.com"))&&path.matches("(?i)/title/tt[0-9]{7,12}/?"))return path.split("/")[2].toLowerCase(Locale.ROOT);
        throw new IllegalArgumentException("Нужна страница фильма/сериала Кинопоиска или IMDb, либо обычное название");
    }
    public static String base(String raw) {
        URI uri;
        try {uri=URI.create(raw.trim());}catch(Exception e){throw new IllegalArgumentException("Проверь адрес сервера");}
        if(!("http".equals(uri.getScheme())||"https".equals(uri.getScheme()))||uri.getHost()==null||uri.getRawUserInfo()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null)
            throw new IllegalArgumentException("Нужен http(s)://сервер[:порт], без пароля, запроса и #");
        return raw.trim().replaceAll("/+$","");
    }
    public static boolean identifier(String value){return value.matches("(?i)kp[0-9]+|tt[0-9]+");}
    public static String text(String value) {
        return SEPARATORS.matcher(MARKS.matcher(Normalizer.normalize(value,Normalizer.Form.NFKD)).replaceAll("").toLowerCase(Locale.ROOT).replace('ё','е')).replaceAll(" ").trim();
    }
    public static String fts(String value){
        String normalized=text(value);
        if(normalized.isEmpty())throw new IllegalArgumentException("Нужны буквы или цифры в названии");
        String[] words=normalized.split(" +");StringBuilder out=new StringBuilder();
        // FTS4 builds may use standard query syntax: a space is the portable AND.
        // text() leaves only lowercase letters/digits, so no query operators can escape.
        for(int i=0;i<Math.min(words.length,16);i++){if(i>0)out.append(' ');out.append(words[i]).append('*');}
        return out.toString();
    }
    public static String linkKey(String link) {
        if(link.startsWith("magnet:?"))for(String part:link.substring(8).split("&"))if(part.startsWith("xt="))try{return URLDecoder.decode(part.substring(3),"UTF-8").toLowerCase(Locale.ROOT);}catch(Exception ignored){return link;}
        return link;
    }
    public static boolean safeLink(String link){return link.startsWith("magnet:?")||link.startsWith("https://")||link.startsWith("http://");}
    public static boolean transferable(String link){
        if(!safeLink(link))return false;
        if(link.startsWith("magnet:?"))return TransferPolicy.magnet(link);
        try{URI uri=URI.create(link);if(uri.getHost()==null||uri.getRawUserInfo()!=null)return false;
            String query=uri.getRawQuery();if(query!=null)for(String pair:query.split("&")){
                String name=URLDecoder.decode(pair.split("=",2)[0],"UTF-8").toLowerCase(Locale.ROOT);
                if(name.matches("apikey|api_key|access_token|token|password|pass|authorization|key|passkey|auth|signature|sig|x-amz-signature"))return false;
            }return true;
        }catch(Exception e){return false;}
    }
}
