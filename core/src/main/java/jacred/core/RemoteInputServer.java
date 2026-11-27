package jacred.core;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;

/** Foreground-only LAN keyboard. It has no database, files, credentials, or playback endpoints. */
public final class RemoteInputServer implements Closeable {
    public interface Listener { void receive(String query,boolean search) throws IOException; }
    private final ServerSocket server;
    private final Listener listener;
    private final String code,nonce,authority;
    private final Thread acceptor;
    private final ThreadPoolExecutor workers;
    private final Set<Socket> clients=ConcurrentHashMap.newKeySet();
    private final Object rateLock=new Object();
    private long failedWindow=System.nanoTime(),lastRequest;
    private int failedCodes;
    private volatile boolean closed;

    public RemoteInputServer(InetAddress address,int port,Listener listener) throws IOException {
        if(!(address instanceof Inet4Address)||(!address.isSiteLocalAddress()&&!address.isLoopbackAddress()))throw new IOException("Нужен IPv4-адрес домашней сети");
        this.listener=Objects.requireNonNull(listener);
        SecureRandom random=new SecureRandom();code=String.format(Locale.ROOT,"%06d",random.nextInt(1000000));
        byte[] token=new byte[16];random.nextBytes(token);StringBuilder encoded=new StringBuilder();for(byte b:token)encoded.append(String.format(Locale.ROOT,"%02x",b));nonce=encoded.toString();
        server=bind(address,port);authority=address.getHostAddress()+":"+server.getLocalPort();
        workers=new ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(4),r->{Thread t=new Thread(r,"JacRed-browser-client");t.setDaemon(true);return t;});
        acceptor=new Thread(this::accept,"JacRed-browser-listener");acceptor.setDaemon(true);acceptor.start();
    }
    private static ServerSocket bind(InetAddress address,int port) throws IOException {
        ServerSocket socket=new ServerSocket();socket.setReuseAddress(true);
        try {socket.bind(new InetSocketAddress(address,port),4);return socket;}
        catch(BindException error){socket.close();if(port==0)throw error;socket=new ServerSocket();try{socket.bind(new InetSocketAddress(address,0),4);return socket;}catch(IOException e){socket.close();throw e;}}
        catch(IOException error){socket.close();throw error;}
    }
    public String url(){return "http://"+authority+"/";}
    public String code(){return code;}
    public boolean isOpen(){return !closed&&!server.isClosed();}
    private void accept(){
        while(!closed)try {
            Socket socket=server.accept();clients.add(socket);socket.setSoTimeout(2500);
            if(!socket.getInetAddress().isSiteLocalAddress()&&!socket.getInetAddress().isLoopbackAddress()){clients.remove(socket);socket.close();continue;}
            try{workers.execute(()->handle(socket));}catch(RejectedExecutionException busy){clients.remove(socket);socket.close();}
        }catch(IOException error){if(!closed){try{close();}catch(IOException ignored){}}}
    }
    private void handle(Socket socket){
        try(Socket connection=socket){
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
            BufferedInputStream in=new BufferedInputStream(connection.getInputStream());
            String request=line(in,2048,deadline);String[] parts=request.split(" ");
            if(parts.length!=3||!parts[2].equals("HTTP/1.1")){reply(socket,400,"application/json",json(false,"Некорректный запрос"));return;}
            Map<String,String> headers=new HashMap<>();int size=request.length();
            while(true){String line=line(in,2048,deadline);size+=line.length()+2;if(size>8192)throw new IOException("Headers too long");if(line.isEmpty())break;
                int colon=line.indexOf(':');if(colon<1)throw new IOException("Invalid header");String key=line.substring(0,colon).toLowerCase(Locale.ROOT);
                if(!key.matches("[a-z0-9-]+")||headers.put(key,line.substring(colon+1).trim())!=null)throw new IOException("Duplicate or invalid header");
            }
            if(!authority.equals(headers.get("host"))){reply(socket,421,"application/json",json(false,"Открой адрес, показанный в JacRed"));return;}
            if(parts[0].equals("GET")&&parts[1].equals("/")){reply(socket,200,"text/html",page());return;}
            if(parts[0].equals("GET")&&parts[1].equals("/favicon.ico")){reply(socket,204,"text/plain","");return;}
            if(!parts[1].equals("/query")){reply(socket,404,"application/json",json(false,"Страница не найдена"));return;}
            if(!parts[0].equals("POST")){reply(socket,405,"application/json",json(false,"Используй форму ввода"));return;}
            String origin=headers.get("origin");
            if(origin!=null&&!origin.equals("http://"+authority)){reply(socket,403,"application/json",json(false,"Открой страницу напрямую по адресу JacRed"));return;}
            String contentType=headers.getOrDefault("content-type","");
            if(headers.containsKey("transfer-encoding")||!contentType.equalsIgnoreCase("application/x-www-form-urlencoded")){
                reply(socket,415,"application/json",json(false,"Неподдерживаемая форма"));return;
            }
            int length;try{length=Integer.parseInt(headers.getOrDefault("content-length","-1"));}catch(NumberFormatException e){length=-1;}
            if(length<0||length>8192){reply(socket,413,"application/json",json(false,"Запрос слишком длинный"));return;}
            byte[] body=new byte[length];int read=0;while(read<length){if(System.nanoTime()>deadline)throw new SocketTimeoutException();int n=in.read(body,read,length-read);if(n<0)throw new EOFException();read+=n;}
            Map<String,String> form=new HashMap<>();
            try{for(String field:new String(body,StandardCharsets.UTF_8).split("&")){int eq=field.indexOf('=');if(eq<1)throw new IllegalArgumentException();String key=URLDecoder.decode(field.substring(0,eq),"UTF-8"),value=URLDecoder.decode(field.substring(eq+1),"UTF-8");if(form.put(key,value)!=null)throw new IllegalArgumentException();}}
            catch(IllegalArgumentException invalid){reply(socket,400,"application/json",json(false,"Некорректная форма"));return;}
            if(!equal(nonce,form.get("nonce"))){reply(socket,403,"application/json",json(false,"Сеанс обновился. Обнови страницу браузера"));return;}
            synchronized(rateLock){
                long now=System.nanoTime();if(now-failedWindow>TimeUnit.MINUTES.toNanos(1)){failedWindow=now;failedCodes=0;}
                if(failedCodes>=10){reply(socket,429,"application/json",json(false,"Слишком много неверных кодов. Повтори через минуту"));return;}
                if(!equal(code,form.get("code"))){failedCodes++;reply(socket,401,"application/json",json(false,"Введи шестизначный код с экрана JacRed"));return;}
                if(lastRequest!=0&&now-lastRequest<TimeUnit.MILLISECONDS.toNanos(700)){reply(socket,429,"application/json",json(false,"Подожди секунду перед следующим запросом"));return;}
            }
            String query=form.getOrDefault("query","");String action=form.get("action");
            if(query.length()>240||(!"search".equals(action)&&!"fill".equals(action))){reply(socket,400,"application/json",json(false,"Введи название до 240 символов"));return;}
            try{query=Query.normalize(query);}catch(IllegalArgumentException invalid){reply(socket,400,"application/json",json(false,"Проверь название, код или ссылку на Кинопоиск / IMDb"));return;}
            synchronized(rateLock){
                long now=System.nanoTime();if(lastRequest!=0&&now-lastRequest<TimeUnit.MILLISECONDS.toNanos(700)){reply(socket,429,"application/json",json(false,"Подожди секунду перед следующим запросом"));return;}
                if(closed)return;
                try{listener.receive(query,"search".equals(action));lastRequest=now;}
                catch(IOException|RuntimeException unavailable){reply(socket,409,"application/json",json(false,"JacRed занят или свёрнут. Вернись в приложение и повтори"));return;}
            }
            reply(socket,200,"application/json",json(true,"search".equals(action)?"Запрос передан. Результаты смотри в JacRed на устройстве.":"Название вставлено в поиск JacRed."));
        }catch(IOException ignored){}finally{clients.remove(socket);}
    }
    private static boolean equal(String expected,String actual){return actual!=null&&MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),actual.getBytes(StandardCharsets.UTF_8));}
    private static String line(InputStream in,int limit,long deadline) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();while(true){if(System.nanoTime()>deadline)throw new SocketTimeoutException();int c=in.read();if(c<0)throw new EOFException();if(c=='\n'){byte[] b=bytes.toByteArray();if(b.length==0||b[b.length-1]!='\r')throw new IOException("CRLF required");return new String(b,0,b.length-1,StandardCharsets.US_ASCII);}if(c<32&&c!='\r')throw new IOException("Control character");if(bytes.size()>=limit)throw new IOException("Line too long");bytes.write(c);}
    }
    private void reply(Socket socket,int status,String type,String body) throws IOException {
        byte[] bytes=body.getBytes(StandardCharsets.UTF_8);String reason=status==200?"OK":status==204?"No Content":"Request rejected";
        String header="HTTP/1.1 "+status+" "+reason+"\r\nContent-Type: "+type+"; charset=utf-8\r\nContent-Length: "+bytes.length+"\r\nConnection: close\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nContent-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'nonce-"+nonce+"'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'\r\n\r\n";
        OutputStream out=socket.getOutputStream();out.write(header.getBytes(StandardCharsets.US_ASCII));out.write(bytes);out.flush();
    }
    private static String json(boolean ok,String text){return "{\"ok\":"+ok+",\"message\":\""+text.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n").replace("\r","")+"\"}";}
    private String page(){return HTML.replace("SESSION_NONCE",nonce);}
    @Override public void close() throws IOException {
        closed=true;server.close();for(Socket socket:clients)try{socket.close();}catch(IOException ignored){}clients.clear();workers.shutdownNow();
    }
    private static final String HTML="""
<!doctype html><html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>JacRed · ввод с телефона</title>
<style>
:root{color-scheme:dark;font:16px/1.5 system-ui,sans-serif;background:#0c0e13;color:#f3f4f8}*{box-sizing:border-box}body{margin:0;padding:32px 18px}main{max-width:520px;margin:4vh auto}small{color:#ffa3a8;letter-spacing:.13em;font-weight:700}.brand{display:flex;align-items:center;gap:12px;margin-bottom:36px}.logo{display:grid;place-items:center;width:44px;height:44px;border-radius:15px;background:#f25161;color:#101116;font-size:25px;font-weight:800}.brand strong{font-size:22px}h1{font-size:30px;line-height:1.2;margin:12px 0}p{color:#aeb5c5}form{margin:28px 0;padding:24px;border:1px solid #303644;border-radius:24px;background:#161b24}label{display:block;font-weight:600;margin-bottom:9px}input,textarea,button{font:inherit;width:100%;border-radius:13px}input,textarea{background:#0e121a;border:1px solid #434c60;color:#fff;padding:13px;margin-bottom:20px}input:focus,textarea:focus{outline:2px solid #f67b88;outline-offset:2px}input{letter-spacing:.35em;max-width:220px}textarea{resize:vertical;min-height:116px}button{border:0;padding:14px;background:#f25161;color:#11131a;font-weight:750;cursor:pointer;margin-bottom:10px}button.secondary{background:#293140;color:#e0e5f2}button:focus-visible{outline:3px solid white;outline-offset:2px}button:disabled{opacity:.5;cursor:wait}.hint{font-size:13px;margin:0 0 24px}.status{min-height:48px;color:#c8d2e7;margin:10px 0 0}.status.error{color:#ffa3a8}footer{color:#8993a8;font-size:13px}#paired{color:#93d7ad}.hidden{display:none}@media(max-width:380px){form{padding:18px}h1{font-size:26px}}
</style></head><body><main><div class="brand"><span class="logo" aria-hidden="true">J</span><strong>JacRed</strong></div><small>ВВОД С ТЕЛЕФОНА ИЛИ КОМПЬЮТЕРА</small><h1>Пульт может отдохнуть</h1><p>Напиши название здесь. Поиск и результаты откроются на устройстве с JacRed.</p>
<form id="remote" action="/query" method="post"><div id="pair"><label for="code">Код с экрана JacRed</label><input id="code" name="code" type="password" inputmode="numeric" pattern="[0-9]{6}" maxlength="6" required autocomplete="off" placeholder="••••••"><p class="hint">Шесть цифр показаны рядом с адресом в приложении.</p></div><p id="paired" class="hidden">Подключено к JacRed</p><label for="query">Что ищем?</label><textarea id="query" name="query" maxlength="240" required placeholder="Название, код или ссылка на Кинопоиск / IMDb"></textarea><input type="hidden" name="nonce" value="SESSION_NONCE"><button type="submit" name="action" value="search">Найти на устройстве</button><button type="submit" name="action" value="fill" class="secondary">Только вставить название</button><p class="status" id="status" role="status" aria-live="polite"></p></form><footer>Оба устройства должны быть в одной домашней сети. JacRed должен оставаться открытым. При повторном запуске проверь код на экране.</footer></main>
<script nonce="SESSION_NONCE">
const form=document.getElementById('remote'),status=document.getElementById('status');
form.addEventListener('submit',async(event)=>{event.preventDefault();const data=new URLSearchParams(new FormData(form));data.set('action',event.submitter?.value||'search');const buttons=[...form.querySelectorAll('button')];buttons.forEach(b=>b.disabled=true);status.className='status';status.textContent='Передаём запрос…';try{const response=await fetch('/query',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:data.toString(),cache:'no-store'});const result=await response.json();status.textContent=result.message;status.classList.toggle('error',!result.ok);if(result.ok){document.getElementById('pair').classList.add('hidden');document.getElementById('paired').classList.remove('hidden');document.getElementById('query').focus();}else if(response.status===401){document.getElementById('pair').classList.remove('hidden');document.getElementById('paired').classList.add('hidden');document.getElementById('code').focus();}}catch(error){status.textContent='Нет связи. Проверь, что JacRed открыт и оба устройства в одной сети. Если приложение перезапускалось, обнови страницу и проверь адрес и код.';status.classList.add('error');}finally{buttons.forEach(b=>b.disabled=false);}});
</script></body></html>
""";
}
