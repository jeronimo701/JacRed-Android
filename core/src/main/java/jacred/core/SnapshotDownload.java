package jacred.core;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.Properties;
import java.util.regex.*;

/** Private, URL-bound partial download. Never combines different representations. */
public final class SnapshotDownload {
    private static final long RESERVE=64L*1024*1024;
    private static final Pattern RANGE=Pattern.compile("bytes (\\d+)-(\\d+)/(\\d+)");
    public interface Control {
        void check() throws IOException;
        void connection(HttpURLConnection connection);
    }
    public interface Progress { void update(long done,long total) throws IOException; }
    public static final class State {
        public final long bytes,total;
        public final boolean complete,resumable;
        private final Properties properties;
        private State(File file,Properties p) {
            properties=p;bytes=file.length();total=Long.parseLong(p.getProperty("total","-1"));
            complete=Boolean.parseBoolean(p.getProperty("complete"))&&bytes==total;
            resumable=!p.getProperty("validator", "").isEmpty()&&bytes>0;
        }
    }
    private SnapshotDownload() {}
    private static File metadata(File file) { return new File(file.getPath()+".resume"); }
    public static State inspect(File file,String url) {
        try {
            File meta=metadata(file);
            if(!file.isFile()||!meta.isFile()||meta.length()>16384) return null;
            Properties p=new Properties();try(InputStream in=new FileInputStream(meta)){p.load(in);}
            if(!hash(url).equals(p.getProperty("urlHash"))) return null;
            State state=new State(file,p);
            if(state.total< -1 || (state.total>=0&&state.bytes>state.total))return null;
            String validator=p.getProperty("validator","");
            if(validator.length()>1024||validator.contains("\r")||validator.contains("\n")) return null;
            if(!validator.isEmpty()&&!strongTag(validator)&&date(validator)<0)return null;
            return state;
        } catch(Exception e) { return null; }
    }
    public static void clear(File file) throws IOException {
        Files.deleteIfExists(metadata(file).toPath());
        Files.deleteIfExists(new File(metadata(file).getPath()+".tmp").toPath());
        Files.deleteIfExists(file.toPath());
    }
    public static void fetch(String url,File file,long maximum,Control control,Progress progress) throws IOException {
        URL source=new URL(url);
        if(!source.getProtocol().equals("https")&&!source.getProtocol().equals("http"))throw new IOException("Нужна прямая HTTP(S)-ссылка на снимок");
        if(source.getUserInfo()!=null||source.getRef()!=null)throw new IOException("Логин в URL и фрагменты ссылки снимка не поддерживаются");
        if(maximum<1)throw new IOException("Неверный лимит загрузки");
        File directory=file.getAbsoluteFile().getParentFile();
        if(!directory.isDirectory()&&!directory.mkdirs())throw new IOException("Не удалось создать папку загрузки");
        control.check();
        State saved=inspect(file,url);
        if(saved!=null&&saved.complete) {
            if(saved.bytes>maximum)throw new IOException("Скачанный снимок больше выбранного лимита");
            progress.update(saved.bytes,saved.bytes);return;
        }
        // One retry without Range if the previous length is no longer satisfiable.
        for(int attempt=0;attempt<2;attempt++) {
            long offset=attempt==0&&saved!=null&&saved.resumable?saved.bytes:0;
            HttpURLConnection c=(HttpURLConnection)source.openConnection();
            try {
                c.setInstanceFollowRedirects(false);c.setConnectTimeout(8000);c.setReadTimeout(20000);
                c.setRequestProperty("User-Agent","JacRedAndroid/0.2.0");
                c.setRequestProperty("Accept-Encoding","identity");
                if(offset>0) {
                    c.setRequestProperty("Range","bytes="+offset+"-");
                    c.setRequestProperty("If-Range",saved.properties.getProperty("validator"));
                }
                control.connection(c);control.check();
                int status=c.getResponseCode();
                if(status==416&&offset>0&&attempt==0)continue;
                if(status!=200&&status!=206)throw new IOException(httpError(status));
                String encoding=c.getHeaderField("Content-Encoding");
                if(encoding!=null&&!encoding.equalsIgnoreCase("identity"))throw new IOException("Сервер изменил кодировку снимка. Укажи прямую ссылку без HTTP-сжатия");
                long total,expectedBody;
                boolean append=status==206;
                if(append) {
                    if(offset==0)throw new IOException("Сервер прислал незапрошенный диапазон снимка");
                    Matcher match=RANGE.matcher(value(c,"Content-Range"));
                    if(!match.matches())throw new IOException("Некорректный Content-Range; скачивание не продолжено");
                    long start=number(match.group(1)),end=number(match.group(2));total=number(match.group(3));
                    if(start!=offset||end<start||end>=total||total<1)throw new IOException("Диапазон снимка не совпал с сохранённой частью");
                    if(saved.total>=0&&total!=saved.total)throw new IOException("Размер снимка изменился. Начни загрузку заново");
                    String validator=saved.properties.getProperty("validator");
                    String response=strongTag(validator)?value(c,"ETag"):value(c,"Last-Modified");
                    if(!validator.equals(response))throw new IOException("Версия снимка изменилась. Начни загрузку заново");
                    expectedBody=end-start+1;
                    long length=c.getContentLengthLong();
                    if(length>=0&&length!=expectedBody)throw new IOException("Некорректная длина диапазона снимка");
                } else { offset=0;total=c.getContentLengthLong();expectedBody=total; }
                if(total>maximum||offset>maximum)throw new IOException("Снимок больше выбранного лимита загрузки");
                long remaining=total<0?0:total-offset;
                if(directory.getUsableSpace()-RESERVE<remaining)throw new IOException("Недостаточно места для снимка и запаса 64 МиБ");
                Properties meta;
                if(append)meta=saved.properties;
                else {
                    // Invalidate old metadata before replacing its bytes, even if the process dies.
                    Files.deleteIfExists(metadata(file).toPath());
                    try(RandomAccessFile out=new RandomAccessFile(file,"rw")){out.setLength(0);out.getFD().sync();}
                    meta=new Properties();meta.setProperty("urlHash",hash(url));meta.setProperty("total",Long.toString(total));
                    meta.setProperty("validator",validator(c));meta.setProperty("complete","false");save(file,meta);
                }
                long done=offset,body=0;
                progress.update(done,total);
                try(InputStream in=c.getInputStream();RandomAccessFile out=new RandomAccessFile(file,"rw")) {
                    if(out.length()!=offset)throw new IOException("Сохранённый файл изменился; начни загрузку заново");
                    out.seek(offset);long synced=done;
                    try {
                        byte[] buffer=new byte[65536];
                        while(true) {
                            control.check();int n=in.read(buffer);if(n<0)break;if(n==0)continue;
                            control.check();
                            if(n>maximum-done)throw new IOException("Превышен лимит загрузки");
                            if(expectedBody>=0&&n>expectedBody-body)throw new IOException("Сервер передал лишние данные снимка");
                            if(directory.getUsableSpace()<RESERVE)throw new IOException("Мало места: загрузка приостановлена");
                            out.write(buffer,0,n);done+=n;body+=n;
                            if(done-synced>=4L*1024*1024){out.getFD().sync();synced=done;}
                            progress.update(done,total);
                        }
                    } finally { out.getFD().sync(); }
                }
                if((expectedBody>=0&&body!=expectedBody)||(total>=0&&done!=total))throw new EOFException("Загрузка оборвалась. Повтори загрузку — скачанная часть сохранена");
                control.check();meta.setProperty("total",Long.toString(done));meta.setProperty("complete","true");save(file,meta);
                progress.update(done,done);return;
            } finally {c.disconnect();control.connection(null);}
        }
        throw new IOException("Не удалось продолжить загрузку");
    }
    private static String validator(HttpURLConnection c) {
        String tag=value(c,"ETag");
        if(strongTag(tag))return tag;
        // RFC 9110 8.8.2.2: Last-Modified is strong for a client only with a sufficient Date gap.
        String modified=value(c,"Last-Modified");long time=date(modified),server=date(value(c,"Date"));
        return tag.isEmpty()&&time>=0&&server>=time&&server-time>=60000?modified:"";
    }
    private static boolean strongTag(String s) {
        if(s.length()<2||s.length()>1024||s.charAt(0)!='"'||s.charAt(s.length()-1)!='"')return false;
        for(int i=1;i<s.length()-1;i++){char c=s.charAt(i);if(c=='"'||c<33||c==127)return false;}return true;
    }
    private static long date(String s) {try{return ZonedDateTime.parse(s,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();}catch(Exception e){return -1;}}
    private static long number(String s) throws IOException {try{return Long.parseLong(s);}catch(NumberFormatException e){throw new IOException("Некорректный размер диапазона",e);}}
    private static String value(HttpURLConnection c,String name) {String s=c.getHeaderField(name);return s==null?"":s;}
    private static void save(File target,Properties properties) throws IOException {
        File meta=metadata(target),temp=new File(meta.getPath()+".tmp");
        try(FileOutputStream out=new FileOutputStream(temp)){properties.store(out,"JacRed private download state");out.getFD().sync();}
        Files.move(temp.toPath(),meta.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }
    private static String hash(String value) {
        try {byte[] digest=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));StringBuilder s=new StringBuilder();for(byte b:digest)s.append(String.format("%02x",b));return s.toString();}
        catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private static String httpError(int status) {
        if(status==401||status==403)return "HTTP "+status+": проверь ссылку и доступ к серверу/VPN";
        if(status==404)return "HTTP 404: по этой ссылке снимок не найден";
        if(status>=300&&status<400)return "Сервер перенаправляет запрос. Укажи конечную прямую ссылку на снимок";
        if(status==429)return "HTTP 429: сервер ограничил запросы. Повтори позже";
        return "Не удалось загрузить снимок: HTTP "+status;
    }
}
