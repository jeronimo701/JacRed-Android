package jacred.core;

import org.junit.*;
import static org.junit.Assert.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.*;

public class RemoteInputServerTest {
    private RemoteInputServer server;
    private final AtomicReference<String> received=new AtomicReference<>();
    private final AtomicReference<Boolean> searches=new AtomicReference<>();
    @After public void stop() throws IOException {if(server!=null)server.close();}
    private void start() throws IOException {server=new RemoteInputServer(InetAddress.getByName("127.0.0.1"),0,(query,search)->{received.set(query);searches.set(search);});}
    private static final class Response {int status;String body;Map<String,List<String>> headers;}
    private Response request(String method,String path,String body,String origin) throws IOException {
        URL url=new URL(server.url());byte[] bytes=body==null?new byte[0]:body.getBytes(StandardCharsets.UTF_8);
        try(Socket socket=new Socket(url.getHost(),url.getPort())) {
            socket.setSoTimeout(3000);
            String head=method+" /"+path+" HTTP/1.1\r\nHost: "+url.getAuthority()+"\r\nConnection: close\r\n";
            if(origin!=null)head+="Origin: "+origin+"\r\n";
            if(body!=null)head+="Content-Type: application/x-www-form-urlencoded\r\nContent-Length: "+bytes.length+"\r\n";
            socket.getOutputStream().write((head+"\r\n").getBytes(StandardCharsets.US_ASCII));socket.getOutputStream().write(bytes);socket.getOutputStream().flush();
            String wire=new String(socket.getInputStream().readAllBytes(),StandardCharsets.UTF_8);int separator=wire.indexOf("\r\n\r\n");assertTrue(separator>=0);
            String[] headers=wire.substring(0,separator).split("\r\n");Response result=new Response();result.status=Integer.parseInt(headers[0].split(" ")[1]);result.body=wire.substring(separator+4);result.headers=new HashMap<>();
            for(int i=1;i<headers.length;i++){int colon=headers[i].indexOf(':');result.headers.put(headers[i].substring(0,colon),Collections.singletonList(headers[i].substring(colon+1).trim()));}
            return result;
        }
    }
    private String nonce() throws IOException {Matcher m=Pattern.compile("name=\"nonce\" value=\"([a-f0-9]{32})\"").matcher(request("GET","",null,null).body);assertTrue(m.find());return m.group(1);}
    private String form(String nonce,String code,String query,String action) throws IOException {return "nonce="+nonce+"&code="+code+"&query="+URLEncoder.encode(query,"UTF-8")+"&action="+action;}
    @Test public void servesSelfContainedPageAndAcceptsUnicodeSearch() throws Exception {
        start();Response page=request("GET","",null,null);assertEquals(200,page.status);assertTrue(page.body.contains("Найти на устройстве"));assertTrue(page.body.contains("Только вставить"));assertFalse(page.body.contains("value=\""+server.code()+"\""));
        assertTrue(page.headers.entrySet().stream().noneMatch(e->e.getKey()!=null&&e.getKey().equalsIgnoreCase("Access-Control-Allow-Origin")));
        assertTrue(server.code().matches("[0-9]{6}"));Response result=request("POST","query",form(nonce(),server.code(),"Ёжик в тумане","search"),server.url().replaceAll("/$",""));
        assertEquals(200,result.status);assertTrue(result.body.contains("\"ok\":true"));assertEquals("Ёжик в тумане",received.get());assertTrue(searches.get());
    }
    @Test public void fillNormalizesBrowserLinksWithoutStartingSearch() throws Exception {
        start();Response r=request("POST","query",form(nonce(),server.code(),"https://www.kinopoisk.ru/series/178707/?x=y","fill"),null);
        assertEquals(200,r.status);assertEquals("kp178707",received.get());assertFalse(searches.get());
    }
    @Test public void rejectsWrongCodeNonceOriginAndGetMutation() throws Exception {
        start();String nonce=nonce();String wrong=server.code().equals("000000")?"000001":"000000";
        assertEquals(401,request("POST","query",form(nonce,wrong,"Film","search"),null).status);
        assertEquals(403,request("POST","query",form("expired",server.code(),"Film","search"),null).status);
        assertEquals(403,request("POST","query",form(nonce,server.code(),"Film","search"),"http://attacker.invalid").status);
        assertEquals(405,request("GET","query",null,null).status);assertNull(received.get());
    }
    @Test public void rejectsWrongHostAndHiddenEndpoints() throws Exception {
        start();URL url=new URL(server.url());
        try(Socket socket=new Socket(url.getHost(),url.getPort())){
            socket.setSoTimeout(2000);socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: attacker.invalid\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            String response=new String(socket.getInputStream().readAllBytes(),StandardCharsets.UTF_8);assertTrue(response.startsWith("HTTP/1.1 421"));
        }
        assertEquals(404,request("GET","settings",null,null).status);assertEquals(404,request("GET","files",null,null).status);assertNull(received.get());
    }
    @Test public void limitsCodeGuessesAndRequestBursts() throws Exception {
        start();String nonce=nonce();String wrong=server.code().equals("000000")?"000001":"000000";
        for(int i=0;i<10;i++)assertEquals(401,request("POST","query",form(nonce,wrong,"Film","search"),null).status);
        assertEquals(429,request("POST","query",form(nonce,server.code(),"Film","search"),null).status);assertNull(received.get());
        server.close();start();nonce=nonce();String body=form(nonce,server.code(),"One","search");
        assertEquals(200,request("POST","query",body,null).status);assertEquals(429,request("POST","query",form(nonce,server.code(),"Two","search"),null).status);assertEquals("One",received.get());
    }
    @Test public void rejectsOversizeDuplicateInvalidAndUnavailableRequests() throws Exception {
        start();String nonce=nonce();assertEquals(400,request("POST","query",form(nonce,server.code(),"x".repeat(513),"search"),null).status);
        assertEquals(400,request("POST","query",form(nonce,server.code()," ","fill"),null).status);
        assertEquals(400,request("POST","query",form(nonce,server.code(),"Film","search")+"&query=other",null).status);
        assertEquals(413,request("POST","query","x="+"a".repeat(8192),null).status);assertNull(received.get());
        server.close();server=new RemoteInputServer(InetAddress.getByName("127.0.0.1"),0,(q,s)->{throw new IOException("Not active");});
        assertEquals(409,request("POST","query",form(nonce(),server.code(),"Film","search"),null).status);
    }
    @Test public void closesListenerAndRefusesWildcardBinding() throws Exception {
        try{new RemoteInputServer(InetAddress.getByName("0.0.0.0"),0,(q,s)->{});fail();}catch(IOException expected){}
        start();URL url=new URL(server.url());server.close();assertFalse(server.isOpen());
        try(Socket ignored=new Socket(url.getHost(),url.getPort())){fail();}catch(IOException expected){}
    }
}
