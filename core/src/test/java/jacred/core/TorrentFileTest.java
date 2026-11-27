package jacred.core;

import com.sun.net.httpserver.HttpServer;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

public class TorrentFileTest {
 @Rule public TemporaryFolder temporary=new TemporaryFolder();
 private final List<HttpServer> servers=new ArrayList<>();
 private final SnapshotDownload.Control control=new SnapshotDownload.Control(){public void check(){}public void connection(HttpURLConnection c){}};
 @After public void close(){for(HttpServer server:servers)server.stop(0);}
 private static byte[] torrent(){return ("d4:infod6:lengthi1e4:name4:test12:piece lengthi16384e6:pieces20:"+"x".repeat(20)+"ee").getBytes(StandardCharsets.US_ASCII);}
 private String serve(com.sun.net.httpserver.HttpHandler handler) throws IOException {
  HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);server.createContext("/",handler);server.start();servers.add(server);return "http://127.0.0.1:"+server.getAddress().getPort();
 }
 @Test public void preparesValidatedContentNamedFileAndRejectsHtmlOrBrokenMetainfo() throws Exception {
  File directory=temporary.newFolder();File file=TorrentFile.prepare(new ByteArrayInputStream(torrent()),directory,torrent().length,control);
  assertTrue(file.getName().matches("[a-f0-9]{64}\\.torrent"));assertArrayEquals(torrent(),Files.readAllBytes(file.toPath()));
  for(String invalid:Arrays.asList("<html>Login</html>","{}","d4:infodee",new String(torrent(),StandardCharsets.US_ASCII)+"trailing","d4:infod4:name4:testee")){
   try{TorrentFile.prepare(new ByteArrayInputStream(invalid.getBytes(StandardCharsets.UTF_8)),directory,-1,control);fail(invalid);}catch(IOException expected){}
  }
  assertEquals(1,Objects.requireNonNull(directory.list()).length);
 }
 @Test public void supportsV2AndMultiFileMetadata() throws Exception {
  for(String valid:Arrays.asList("d4:infod5:filesld6:lengthi1e4:pathl1:aeee4:name1:t12:piece lengthi16384e6:pieces20:"+"x".repeat(20)+"ee", "d4:infod9:file treed1:ad0:d6:lengthi1eeee12:meta versioni2e4:name1:t12:piece lengthi16384eee")){
   File f=TorrentFile.prepare(new ByteArrayInputStream(valid.getBytes(StandardCharsets.US_ASCII)),temporary.newFolder(),-1,control);assertTrue(f.exists());
  }
 }
 @Test public void canceledAndTruncatedImportsLeaveNoPartialFile() throws Exception {
  File dir=temporary.newFolder();try{TorrentFile.prepare(new ByteArrayInputStream(torrent()),dir,999,control);fail();}catch(IOException expected){}
  SnapshotDownload.Control canceled=new SnapshotDownload.Control(){public void check()throws IOException{throw new InterruptedIOException();}public void connection(HttpURLConnection c){}};
  try{TorrentFile.prepare(new ByteArrayInputStream(torrent()),dir,-1,canceled);fail();}catch(IOException expected){}
  assertEquals(0,Objects.requireNonNull(dir.list()).length);
 }
 @Test public void validatesCredentialScopeAndMagnetIds() {
  assertTrue(TransferPolicy.trusted("https://example.org/base/api/dl?apikey=secret","https://example.org/base"));
  for(String link:Arrays.asList("https://evil.example/base/dl","http://example.org/base/dl","https://example.org:444/base/dl","https://example.org/base2/dl","https://example.org/base/%2e%2e/other"))assertFalse(link,TransferPolicy.trusted(link,"https://example.org/base"));
  assertTrue(TransferPolicy.magnet("magnet:?xt=urn:btih:"+"a".repeat(40)));assertTrue(TransferPolicy.magnet("magnet:?xt=urn:btmh:1220"+"a".repeat(64)));
  assertFalse(TransferPolicy.magnet("magnet:?hello=world"));assertFalse(TransferPolicy.magnet("javascript:alert(1)"));
  assertEquals("A_B_C.torrent",TransferPolicy.displayName("A/B:C"));
  assertEquals("https://example.org/base/file?id=123",TransferPolicy.reference("https://example.org/base/file?apikey=secret&id=123","https://example.org/base"));
  assertEquals("",TransferPolicy.reference("https://other.example/file?apikey=secret","https://example.org/base"));
  assertEquals("",TransferPolicy.reference("https://example.org/base/file?token=private","https://example.org/base"));
 }
 @Test public void keepsApiKeyOnConfiguredOriginAndBlocksProtectedRedirect() throws Exception {
  AtomicReference<String> header=new AtomicReference<>();AtomicInteger otherHits=new AtomicInteger();String other=serve(e->{otherHits.incrementAndGet();assertNull(e.getRequestHeaders().getFirst("X-Api-Key"));e.sendResponseHeaders(200,torrent().length);e.getResponseBody().write(torrent());e.close();});
  String base=serve(e->{header.set(e.getRequestHeaders().getFirst("X-Api-Key"));if(e.getRequestURI().getPath().equals("/redirect")){e.getResponseHeaders().set("Location",other+"/file");e.sendResponseHeaders(302,-1);}else{e.sendResponseHeaders(200,torrent().length);e.getResponseBody().write(torrent());}e.close();});
  File dir=temporary.newFolder();TorrentFile.fetch(base+"/file",base,"private-key",dir,control);assertEquals("private-key",header.get());
  try{TorrentFile.fetch(base+"/redirect",base,"private-key",dir,control);fail();}catch(IOException expected){}assertEquals(0,otherHits.get());
  TorrentFile.fetch(other+"/file",base,"private-key",dir,control);assertEquals(1,otherHits.get());
 }
 @Test public void publicRedirectAndCacheClearWorkWithoutLeakingUrls() throws Exception {
  String target=serve(e->{e.sendResponseHeaders(200,torrent().length);e.getResponseBody().write(torrent());e.close();});
  String base=serve(e->{e.getResponseHeaders().set("Location",target+"/file");e.sendResponseHeaders(302,-1);e.close();});
  File dir=temporary.newFolder();File file=TorrentFile.fetch(base+"/redirect",base,"",dir,control);assertTrue(file.exists());assertTrue(TorrentFile.size(dir)>0);TorrentFile.clear(dir);assertEquals(0,TorrentFile.size(dir));
 }
}
