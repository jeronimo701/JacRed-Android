package jacred.core;

import java.net.URI;
import java.net.URLDecoder;
import java.util.Locale;

public final class TransferPolicy {
 private TransferPolicy(){}
 public static URI http(String value){
  URI uri;try{uri=URI.create(value);}catch(Exception e){throw new IllegalArgumentException("Некорректная ссылка на .torrent");}
  String scheme=uri.getScheme();
  if(!("http".equalsIgnoreCase(scheme)||"https".equalsIgnoreCase(scheme))||uri.getHost()==null||uri.getRawUserInfo()!=null||uri.getFragment()!=null)throw new IllegalArgumentException("Нужна HTTP(S)-ссылка без логина в адресе и без #");
  return uri;
 }
 private static int port(URI uri){return uri.getPort()<0?("https".equalsIgnoreCase(uri.getScheme())?443:80):uri.getPort();}
 public static boolean trusted(String url,String base){
  try{URI u=http(url),b=http(Query.base(base));String prefix=b.getPath()==null?"":b.getPath().replaceAll("/+$","");String path=u.getPath()==null?"":u.getPath();for(String part:path.split("/"))if(part.equals("..")||part.equals("."))return false;if(path.contains("\\"))return false;
   return u.getScheme().equalsIgnoreCase(b.getScheme())&&u.getHost().equalsIgnoreCase(b.getHost())&&port(u)==port(b)&&(prefix.isEmpty()||path.equals(prefix)||path.startsWith(prefix+"/"));
  }catch(Exception e){return false;}
 }
 public static boolean sensitive(String url){return !Query.transferable(url);}
 public static String reference(String url,String base){
  if(url.startsWith("magnet:?"))return magnet(url)?url:"";
  try{http(url);}catch(Exception invalid){return "";}
  if(Query.transferable(url))return url;
  if(!trusted(url,base))return "";
  try{URI u=http(url);ListBuilder parts=new ListBuilder();String query=u.getRawQuery();if(query!=null)for(String pair:query.split("&")){
   String name=URLDecoder.decode(pair.split("=",2)[0],"UTF-8").toLowerCase(Locale.ROOT);
   if(!name.equals("apikey")&&!name.equals("api_key"))parts.add(pair);
  }
   String prefix=url.split("\\?",2)[0];String clean=prefix+(parts.empty()?"":"?"+parts.value());return Query.transferable(clean)?clean:"";
  }catch(Exception e){return "";}
 }
 private static final class ListBuilder {private final java.util.List<String> values=new java.util.ArrayList<>();void add(String s){values.add(s);}boolean empty(){return values.isEmpty();}String value(){return String.join("&",values);}}
 public static boolean magnet(String value){
  if(value==null||value.length()>16384||!value.startsWith("magnet:?"))return false;
  try{URI.create(value);for(String field:value.substring(8).split("&"))if(field.startsWith("xt=")){
   String xt=URLDecoder.decode(field.substring(3),"UTF-8").toLowerCase(Locale.ROOT);
   if(xt.matches("urn:btih:([0-9a-f]{40}|[a-z2-7]{32})")||xt.matches("urn:btmh:1220[0-9a-f]{64}"))return true;
  }}catch(Exception ignored){}return false;
 }
 public static String displayName(String title){String clean=title.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]","_").trim();if(clean.isEmpty())clean="Раздача";if(clean.length()>100)clean=clean.substring(0,100);return clean.endsWith(".torrent")?clean:clean+".torrent";}
}
