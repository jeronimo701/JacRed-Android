package jacred.core;

import com.sun.net.httpserver.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

public class SnapshotDownloadTest {
    @Rule public TemporaryFolder folder=new TemporaryFolder();
    private HttpServer server;
    private final byte[] original=new byte[200000];
    public SnapshotDownloadTest(){new Random(123).nextBytes(original);}
    @After public void stop(){if(server!=null)server.stop(0);}
    private String serve(HttpHandler handler) throws IOException {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);server.createContext("/snapshot",handler);server.start();
        return "http://127.0.0.1:"+server.getAddress().getPort()+"/snapshot";
    }
    private final SnapshotDownload.Control running=new SnapshotDownload.Control(){public void check(){}public void connection(HttpURLConnection c){}};
    private void reply(HttpExchange e,byte[] data,String etag,boolean ranged) throws IOException {
        try {
            e.getResponseHeaders().set("ETag",etag);
            String range=e.getRequestHeaders().getFirst("Range");int start=ranged&&range!=null?Integer.parseInt(range.substring(6,range.length()-1)):0;
            if(start>=data.length){e.getResponseHeaders().set("Content-Range","bytes */"+data.length);e.sendResponseHeaders(416,-1);return;}
            if(start>0)e.getResponseHeaders().set("Content-Range","bytes "+start+"-"+(data.length-1)+"/"+data.length);
            e.sendResponseHeaders(start>0?206:200,data.length-start);
            e.getResponseBody().write(data,start,data.length-start);
        } finally {e.close();}
    }
    private long interrupt(String url,File file) throws IOException {
        AtomicBoolean cancelled=new AtomicBoolean();
        SnapshotDownload.Control token=new SnapshotDownload.Control(){public void check() throws IOException {if(cancelled.get())throw new InterruptedIOException("Test pause");}public void connection(HttpURLConnection c){}};
        try {SnapshotDownload.fetch(url,file,1000000,token,(done,total)->{if(done>=65536)cancelled.set(true);});fail();}
        catch(InterruptedIOException expected){}
        assertTrue(file.length()>0);assertTrue(file.length()<original.length);return file.length();
    }
    @Test public void resumesInterruptedTransferAndReusesCompletedSnapshot() throws Exception {
        List<String> ranges=new ArrayList<>(),validators=new ArrayList<>();
        String url=serve(e->{ranges.add(e.getRequestHeaders().getFirst("Range"));validators.add(e.getRequestHeaders().getFirst("If-Range"));reply(e,original,"\"v1\"",true);});
        File file=new File(folder.getRoot(),"snapshot.part");long offset=interrupt(url,file);
        SnapshotDownload.State partial=SnapshotDownload.inspect(file,url);assertNotNull(partial);assertTrue(partial.resumable);assertFalse(partial.complete);
        SnapshotDownload.fetch(url,file,1000000,running,(done,total)->{});
        assertArrayEquals(original,Files.readAllBytes(file.toPath()));assertEquals("bytes="+offset+"-",ranges.get(1));assertEquals("\"v1\"",validators.get(1));
        assertTrue(SnapshotDownload.inspect(file,url).complete);
        SnapshotDownload.fetch(url,file,1000000,running,(done,total)->{});assertEquals(2,ranges.size());
        SnapshotDownload.clear(file);assertFalse(file.exists());assertNull(SnapshotDownload.inspect(file,url));
    }
    @Test public void fullResponseAfterChangeReplacesRatherThanAppends() throws Exception {
        AtomicInteger requests=new AtomicInteger();byte[] changed=new byte[300000];Arrays.fill(changed,(byte)7);
        String url=serve(e->{if(requests.getAndIncrement()==0)reply(e,original,"\"old\"",false);else reply(e,changed,"\"new\"",false);});
        File file=new File(folder.getRoot(),"data");interrupt(url,file);
        SnapshotDownload.fetch(url,file,1000000,running,(done,total)->{});
        assertArrayEquals(changed,Files.readAllBytes(file.toPath()));
    }
    @Test public void mismatchedRangeOrValidatorNeverAppends() throws Exception {
        AtomicInteger request=new AtomicInteger();
        String url=serve(e->{int n=request.getAndIncrement();if(n==0){reply(e,original,"\"old\"",false);return;}
            try {String range=e.getRequestHeaders().getFirst("Range");int offset=Integer.parseInt(range.substring(6,range.length()-1));
                e.getResponseHeaders().set("ETag",n==1?"\"other\"":"\"old\"");
                e.getResponseHeaders().set("Content-Range","bytes "+(n==1?offset:offset-1)+"-199999/200000");
                e.sendResponseHeaders(206,200000-offset);e.getResponseBody().write(original,offset,200000-offset);
            }finally{e.close();}});
        File file=new File(folder.getRoot(),"data");interrupt(url,file);byte[] partial=Files.readAllBytes(file.toPath());
        for(int i=0;i<2;i++){try{SnapshotDownload.fetch(url,file,1000000,running,(done,total)->{});fail();}catch(IOException expected){};assertArrayEquals(partial,Files.readAllBytes(file.toPath()));}
    }
    @Test public void weakOrMissingValidatorRestartsWithoutRange() throws Exception {
        List<String> ranges=new ArrayList<>();
        String url=serve(e->{ranges.add(e.getRequestHeaders().getFirst("Range"));reply(e,original,"W/\"weak\"",true);});
        File file=new File(folder.getRoot(),"data");interrupt(url,file);
        assertFalse(SnapshotDownload.inspect(file,url).resumable);
        SnapshotDownload.fetch(url,file,1000000,running,(done,total)->{});assertNull(ranges.get(1));assertArrayEquals(original,Files.readAllBytes(file.toPath()));
    }
    @Test public void changedUrlDoesNotReusePreviousBytesAndMetadataHasNoUrl() throws Exception {
        List<String> ranges=new ArrayList<>();String url=serve(e->{ranges.add(e.getRequestHeaders().getFirst("Range"));reply(e,original,"\"version\"",true);});
        File file=new File(folder.getRoot(),"data");interrupt(url+"?token=unique-secret-349",file);
        assertFalse(Files.readString(Paths.get(file+".resume")).contains("unique-secret-349"));assertNull(SnapshotDownload.inspect(file,url));
        SnapshotDownload.fetch(url,file,1000000,running,(done,total)->{});assertNull(ranges.get(1));assertArrayEquals(original,Files.readAllBytes(file.toPath()));
    }
    @Test public void redirectPreservesPartial() throws Exception {
        AtomicInteger requests=new AtomicInteger();String url=serve(e->{if(requests.getAndIncrement()==0)reply(e,original,"\"v\"",false);else{e.getResponseHeaders().set("Location","http://example.invalid/");e.sendResponseHeaders(302,-1);e.close();}});
        File file=new File(folder.getRoot(),"data");interrupt(url,file);byte[] partial=Files.readAllBytes(file.toPath());
        try{SnapshotDownload.fetch(url,file,1000000,running,(d,t)->{});fail();}catch(IOException expected){assertTrue(expected.getMessage().contains("перенаправляет"));}
        assertArrayEquals(partial,Files.readAllBytes(file.toPath()));
    }
    @Test public void strongLastModifiedCanResume() throws Exception {
        List<String> validators=new ArrayList<>();String modified="Wed, 25 Nov 2026 10:00:00 GMT";
        String url=serve(e->{validators.add(e.getRequestHeaders().getFirst("If-Range"));e.getResponseHeaders().set("Last-Modified",modified);
            try {String range=e.getRequestHeaders().getFirst("Range");int start=range==null?0:Integer.parseInt(range.substring(6,range.length()-1));
                if(start>0)e.getResponseHeaders().set("Content-Range","bytes "+start+"-199999/200000");e.sendResponseHeaders(start>0?206:200,original.length-start);e.getResponseBody().write(original,start,original.length-start);
            }finally{e.close();}});
        File file=new File(folder.getRoot(),"data");interrupt(url,file);assertTrue(SnapshotDownload.inspect(file,url).resumable);
        SnapshotDownload.fetch(url,file,1000000,running,(d,t)->{});assertEquals(modified,validators.get(1));assertArrayEquals(original,Files.readAllBytes(file.toPath()));
    }
    @Test public void range416RetriesFullAndRespectsLimit() throws Exception {
        AtomicInteger requests=new AtomicInteger();
        String url=serve(e->{int n=requests.getAndIncrement();if(n==1){e.getResponseHeaders().set("Content-Range","bytes */200000");e.sendResponseHeaders(416,-1);e.close();}else reply(e,original,"\"v\"",false);});
        File file=new File(folder.getRoot(),"data");interrupt(url,file);
        SnapshotDownload.fetch(url,file,1000000,running,(d,t)->{});assertEquals(3,requests.get());assertArrayEquals(original,Files.readAllBytes(file.toPath()));
        try{SnapshotDownload.fetch(url,file,1000,running,(d,t)->{});fail();}catch(IOException expected){}
        assertEquals(3,requests.get());assertArrayEquals(original,Files.readAllBytes(file.toPath()));
    }
    @Test public void truncatedHttpBodyIsRetainedAndCanResume() throws Exception {
        AtomicInteger requests=new AtomicInteger();
        String url=serve(e->{if(requests.getAndIncrement()==0){try{
            e.getResponseHeaders().set("ETag","\"v\"");e.sendResponseHeaders(200,original.length);e.getResponseBody().write(original,0,4096);
        }finally{e.close();}}else reply(e,original,"\"v\"",true);});
        File file=new File(folder.getRoot(),"data");
        try{SnapshotDownload.fetch(url,file,1000000,running,(d,t)->{});fail();}catch(IOException expected){}
        assertEquals(4096,file.length());assertTrue(SnapshotDownload.inspect(file,url).resumable);assertFalse(SnapshotDownload.inspect(file,url).complete);
        SnapshotDownload.fetch(url,file,1000000,running,(d,t)->{});assertArrayEquals(original,Files.readAllBytes(file.toPath()));
    }
}
