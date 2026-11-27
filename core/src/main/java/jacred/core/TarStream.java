package jacred.core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Sequential tar reader; never extracts names to the filesystem. */
public final class TarStream {
    public interface Visitor { void file(String name, InputStream data, long size) throws IOException; }
    private static final long MAX_MEMBER = 256L * 1024 * 1024;
    private TarStream() {}
    public static void read(InputStream in, Visitor visitor) throws IOException {
        byte[] header = new byte[512];
        Map<String,String> pax = new HashMap<>();
        String longName = null;
        int files = 0;
        while (true) {
            exact(in, header);
            if (zero(header)) {
                exact(in, header);
                if (!zero(header)) throw new IOException("Повреждён конец TAR");
                if (longName != null || !pax.isEmpty()) throw new IOException("Оборванные метаданные TAR");
                // Consume frame trailer/ZIP CRC as well, rejecting concatenated hidden archives.
                byte[] tail = new byte[32768]; int n;
                while ((n=in.read(tail))!=-1) for(int i=0;i<n;i++) if(tail[i]!=0) throw new IOException("Лишние данные после TAR");
                return;
            }
            if (++files > 200000) throw new IOException("Слишком много файлов в TAR");
            long sum=0; for(int i=0;i<512;i++) sum += i>=148&&i<156 ? 32 : header[i]&255;
            if(number(header,148,8)!=sum) throw new IOException("Не совпала контрольная сумма TAR");
            String name=string(header,0,100), prefix=string(header,345,155);
            if(!prefix.isEmpty() && string(header,257,6).startsWith("ustar")) name=prefix+"/"+name;
            long size=number(header,124,12);
            int type=header[156]&255;
            if(type=='x' || type=='g' || type=='L') {
                if(size>65536) throw new IOException("Слишком большие метаданные TAR");
                byte[] data=new byte[(int)size]; exact(in,data);
                if(type=='L') longName=string(data,0,data.length).replaceFirst("\\n$", "");
                else {
                    Map<String,String> parsed=pax(data);
                    if(type=='g' && (parsed.containsKey("path")||parsed.containsKey("size")||parsed.containsKey("linkpath")))
                        throw new IOException("Глобальная подмена пути/размера TAR не поддерживается");
                    if(type=='x') pax.putAll(parsed);
                }
            } else {
                if(longName!=null) name=longName;
                if(pax.containsKey("path")) name=pax.get("path");
                if(pax.containsKey("size")) {
                    try { size=Long.parseLong(pax.get("size")); } catch(NumberFormatException e) { throw new IOException("Неверный PAX-размер",e); }
                }
                safeName(name);
                if(size<0 || size>MAX_MEMBER) throw new IOException("Файл TAR больше 256 МиБ");
                if(type!=0 && type!='0' && type!='5') throw new IOException("Ссылки и специальные файлы TAR не поддерживаются");
                if(type=='5' && size!=0) throw new IOException("Неверный размер папки TAR");
                Entry entry=new Entry(in,size);
                if(type!='5') visitor.file(name,entry,size);
                byte[] buffer=new byte[32768]; while(entry.read(buffer)!=-1) {}
                longName=null; pax.clear();
            }
            int padding=(int)((512-size%512)%512);
            if(padding>0) exact(in,new byte[padding]);
        }
    }
    public static void safeName(String name) throws IOException {
        String n=name.replace('\\','/');
        if(n.isEmpty()||n.startsWith("/")||n.matches("^[A-Za-z]:.*")||n.indexOf('\0')>=0) throw new IOException("Небезопасный путь внутри архива");
        for(String part:n.split("/")) if(part.equals("..")) throw new IOException("Небезопасный путь внутри архива");
    }
    private static Map<String,String> pax(byte[] data) throws IOException {
        Map<String,String> out=new HashMap<>(); int pos=0;
        while(pos<data.length) {
            int space=pos; while(space<data.length && data[space]!=' ') space++;
            if(space==data.length) throw new IOException("Повреждён PAX");
            int len;
            try { len=Integer.parseInt(new String(data,pos,space-pos,StandardCharsets.US_ASCII)); }
            catch(NumberFormatException e) { throw new IOException("Повреждён PAX",e); }
            if(len<=space-pos+2 || len>data.length-pos || data[pos+len-1]!='\n') throw new IOException("Повреждён PAX");
            String value=new String(data,space+1,pos+len-space-2,StandardCharsets.UTF_8);
            int eq=value.indexOf('='); if(eq<1) throw new IOException("Повреждён PAX");
            String key=value.substring(0,eq);
            if(key.startsWith("GNU.sparse")||key.startsWith("SCHILY.realsize")) throw new IOException("Разрежённый TAR не поддерживается");
            out.put(key,value.substring(eq+1)); pos+=len;
        }
        return out;
    }
    private static long number(byte[] b,int start,int length) throws IOException {
        if((b[start]&128)!=0) throw new IOException("Двоичный TAR-размер не поддерживается");
        String s=string(b,start,length).trim(); if(s.isEmpty()) return 0;
        try { return Long.parseLong(s,8); } catch(NumberFormatException e) { throw new IOException("Неверное число TAR",e); }
    }
    private static String string(byte[] b,int off,int len) {
        int end=off; while(end<off+len&&b[end]!=0) end++;
        return new String(b,off,end-off,StandardCharsets.UTF_8);
    }
    private static boolean zero(byte[] b) { for(byte v:b) if(v!=0) return false; return true; }
    private static void exact(InputStream in,byte[] b) throws IOException {
        int done=0; while(done<b.length) { int n=in.read(b,done,b.length-done); if(n<0) throw new EOFException("Оборванный TAR"); if(n>0) done+=n; }
    }
    private static final class Entry extends InputStream {
        private final InputStream in; private long left;
        Entry(InputStream in,long size) { this.in=in;left=size; }
        public int read() throws IOException { byte[] b=new byte[1]; return read(b,0,1)<0?-1:b[0]&255; }
        public int read(byte[] b,int off,int len) throws IOException {
            if(len==0) return 0; if(left==0) return -1;
            int n=in.read(b,off,(int)Math.min(len,left)); if(n<0) throw new EOFException("Оборванный файл TAR"); left-=n;return n;
        }
        public void close() {} // Parent archive owns the stream.
    }
}
