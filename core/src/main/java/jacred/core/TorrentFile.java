package jacred.core;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Downloads only metainfo; this app never downloads the video payload itself. */
public final class TorrentFile {
 public static final long MAXIMUM=16L*1024*1024;
 private static final long CACHE_LIMIT=64L*1024*1024;
 private TorrentFile(){}
 public static File fetch(String url,String base,String key,File directory,SnapshotDownload.Control control) throws IOException {
  URI current=TransferPolicy.http(url);boolean confidential=false;
  for(int redirects=0;redirects<=3;redirects++){
   control.check();HttpURLConnection c=(HttpURLConnection)current.toURL().openConnection();
   try{
    c.setInstanceFollowRedirects(false);c.setConnectTimeout(8000);c.setReadTimeout(20000);c.setRequestProperty("Accept-Encoding","identity");c.setRequestProperty("User-Agent","JacRedAndroid/0.2.0");c.setRequestProperty("Accept","application/x-bittorrent, application/octet-stream");
    boolean authorized=!key.isEmpty()&&TransferPolicy.trusted(current.toString(),base);
    if(authorized){if(key.contains("\r")||key.contains("\n"))throw new IOException("Некорректный API-ключ");c.setRequestProperty("X-Api-Key",key);}
    confidential=confidential||authorized||TransferPolicy.sensitive(current.toString());control.connection(c);control.check();int status;
    try{status=c.getResponseCode();}catch(IOException error){throw new IOException("Не удалось связаться с сервером .torrent. Проверь сеть и VPN");}
    if(status>=300&&status<400){
     String location=c.getHeaderField("Location");if(location==null||redirects==3)throw new IOException("Слишком много перенаправлений файла");
     URI next;try{next=TransferPolicy.http(current.resolve(location).toString());}catch(Exception e){throw new IOException("Некорректное перенаправление .torrent");}
     if("https".equalsIgnoreCase(current.getScheme())&&!"https".equalsIgnoreCase(next.getScheme()))throw new IOException("Сервер переводит загрузку с HTTPS на HTTP");
     if(confidential&&!TransferPolicy.trusted(next.toString(),base))throw new IOException("Защищённая загрузка перенаправляется за пределы настроенного сервера. Используй magnet или конечный адрес этого сервера");
     current=next;continue;
    }
    if(status!=200)throw new IOException("Файл .torrent: HTTP "+status+". Проверь доступ, API-ключ и VPN");
    long length=c.getContentLengthLong();if(length>MAXIMUM)throw new IOException("Файл .torrent больше 16 МиБ");
    String encoding=c.getHeaderField("Content-Encoding");if(encoding!=null&&!encoding.equalsIgnoreCase("identity"))throw new IOException("Неподдерживаемая кодировка .torrent на сервере");
    try(InputStream in=c.getInputStream()){return prepare(in,directory,length,control);}
   }finally{c.disconnect();control.connection(null);}
  }
  throw new IOException("Не удалось получить файл .torrent");
 }
 public static File prepare(InputStream input,File directory,long expected,SnapshotDownload.Control control) throws IOException {
  if(!directory.isDirectory()&&!directory.mkdirs())throw new IOException("Не удалось подготовить папку передачи");
  prune(directory);long existing=size(directory);
  if(expected>MAXIMUM||expected< -1)throw new IOException("Файл .torrent больше 16 МиБ");
  File temp=new File(directory,UUID.randomUUID()+".part");
  try{
   MessageDigest hash;try{hash=MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
   long total=0;
   try(FileOutputStream out=new FileOutputStream(temp)){
    byte[] buffer=new byte[32768];while(true){control.check();int n=input.read(buffer);if(n<0)break;if(n==0)continue;total+=n;
     if(total>MAXIMUM)throw new IOException("Файл .torrent больше 16 МиБ");
     if(total+existing>CACHE_LIMIT)throw new IOException("Папка передачи заполнена. Очисти временные .torrent в настройках");
     if(directory.getUsableSpace()<32L*1024*1024)throw new IOException("Недостаточно места для передачи файла");
     hash.update(buffer,0,n);out.write(buffer,0,n);
    };out.getFD().sync();
   }
   if(expected>=0&&total!=expected)throw new IOException("Файл .torrent скачан не полностью. Повтори загрузку");
   validate(temp,control);control.check();StringBuilder name=new StringBuilder();for(byte b:hash.digest())name.append(String.format(Locale.ROOT,"%02x",b));
   File ready=new File(directory,name+".torrent");Files.move(temp.toPath(),ready.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);ready.setLastModified(System.currentTimeMillis());return ready;
  }finally{Files.deleteIfExists(temp.toPath());}
 }
 public static void validate(File file,SnapshotDownload.Control control) throws IOException {
  if(file.length()>MAXIMUM)throw new IOException("Файл .torrent больше 16 МиБ");
  try(InputStream in=new BufferedInputStream(new FileInputStream(file))){Parser parser=new Parser(in,control);if(parser.peek()!='d')throw new IOException("Сервер вернул не .torrent — возможно, страницу входа или ошибку");parser.dictionary(0,true,false);if(!parser.info||parser.read()!=-1)throw new IOException("Неполный или некорректный файл .torrent");}
 }
 public static long size(File dir){File[] files=dir.listFiles();if(files==null)return 0;long total=0;for(File f:files)if(f.isFile())total+=f.length();return total;}
 public static void clear(File directory) throws IOException {File[] files=directory.listFiles();if(files!=null)for(File f:files)if(f.isFile()&&(f.getName().endsWith(".torrent")||f.getName().endsWith(".part")))Files.delete(f.toPath());}
 private static void prune(File directory){long now=System.currentTimeMillis();File[] files=directory.listFiles();if(files!=null)for(File f:files)if(f.isFile()&&now-f.lastModified()>7L*24*60*60*1000&&(f.getName().endsWith(".torrent")||f.getName().endsWith(".part")))f.delete();}
 private static final class Value {char type;long number=-1,size;Value(char type,long n,long size){this.type=type;number=n;this.size=size;}}
 private static final class Parser {
  private final InputStream in;private final SnapshotDownload.Control control;private final byte[] skipBuffer=new byte[8192];private int next=-2,tokens;private long bytes;boolean info;
  Parser(InputStream in,SnapshotDownload.Control control){this.in=in;this.control=control;}
  int read() throws IOException {control.check();if(next!= -2){int n=next;next=-2;return n;}int n=in.read();if(n>=0&&++bytes>MAXIMUM)throw new IOException("Слишком большой .torrent");return n;}
  int peek() throws IOException {if(next== -2){next=in.read();if(next>=0&&++bytes>MAXIMUM)throw new IOException("Слишком большой .torrent");}return next;}
  void check(int depth) throws IOException {control.check();if(depth>64||++tokens>300000)throw new IOException("Слишком сложный .torrent");}
  byte[] string(boolean key) throws IOException {
   StringBuilder len=new StringBuilder();int c;while((c=read())!=':'){if(c<'0'||c>'9'||len.length()>=9)throw new IOException("Некорректный bencode");len.append((char)c);}
   if(len.length()==0||(len.length()>1&&len.charAt(0)=='0'))throw new IOException("Некорректная длина bencode");
   long size=Long.parseLong(len.toString());if(size>MAXIMUM||(key&&size>1024))throw new IOException("Слишком длинное поле .torrent");
   byte[] kept=key?new byte[(int)size]:null;byte[] scratch=key?kept:skipBuffer;long done=0;
   while(done<size){control.check();int n=in.read(scratch,key?(int)done:0,(int)Math.min(size-done,key?size-done:scratch.length));if(n<0)throw new EOFException("Оборванный .torrent");bytes+=n;if(bytes>MAXIMUM)throw new IOException("Слишком большой .torrent");done+=n;}
   lastLength=size;return kept;
  }
  long lastLength;
  Value value(int depth) throws IOException {
   check(depth);int c=peek();if(c=='d')return dictionary(depth,false,false);
   if(c=='l'){read();long count=0;while(peek()!='e'){value(depth+1);count++;}read();return new Value('l',-1,count);}
   if(c=='i'){read();StringBuilder n=new StringBuilder();while((c=read())!='e'){if((c!='-'&&(c<'0'||c>'9'))||n.length()>=80)throw new IOException("Некорректное число .torrent");n.append((char)c);}String text=n.toString();if(!text.matches("0|-?[1-9][0-9]*"))throw new IOException("Некорректное число .torrent");long number;try{number=Long.parseLong(text);}catch(NumberFormatException e){number=-1;}return new Value('i',number,0);}
   if(c>='0'&&c<='9'){string(false);return new Value('s',-1,lastLength);}
   throw new IOException("Некорректный bencode в .torrent");
  }
  Value dictionary(int depth,boolean root,boolean information) throws IOException {
   check(depth);if(read()!='d')throw new IOException("Нет словаря info");byte[] previous=null;long count=0;
   boolean name=false,pieceLength=false,pieces=false,length=false,files=false,v2=false,tree=false;
   while(peek()!='e'){
    byte[] key=string(true);if(previous!=null&&compare(previous,key)>=0)throw new IOException("Повторные или неупорядоченные ключи .torrent");previous=key;count++;
    String text=new String(key,StandardCharsets.UTF_8);Value v;
    if(root&&text.equals("info")){if(info||peek()!='d')throw new IOException("Некорректный info");dictionary(depth+1,false,true);info=true;continue;}
    v=value(depth+1);
    if(information)switch(text){
     case "name":name=v.type=='s'&&v.size>0;break;
     case "piece length":pieceLength=v.type=='i'&&v.number>0;break;
     case "pieces":pieces=v.type=='s'&&v.size%20==0;break;
     case "length":length=v.type=='i'&&v.number>=0;break;
     case "files":files=v.type=='l'&&v.size>0;break;
     case "meta version":v2=v.type=='i'&&v.number==2;break;
     case "file tree":tree=v.type=='d'&&v.size>0;break;
    }
   };read();
   if(information&&(!name||!pieceLength||!((pieces&&(length||files))||(v2&&tree))))throw new IOException("В файле нет полных метаданных BitTorrent");
   return new Value('d',-1,count);
  }
  private static int compare(byte[] a,byte[] b){for(int i=0;i<Math.min(a.length,b.length);i++){int n=(a[i]&255)-(b[i]&255);if(n!=0)return n;}return a.length-b.length;}
 }
}
