package jacred.engine

import android.util.JsonReader
import android.util.JsonToken
import jacred.core.Query
import jacred.core.SearchFailover
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.io.*

object Api {
    internal fun open(url:String,key:String,cancel:Cancel,method:String="GET"):HttpURLConnection {
        cancel.check();val c=URL(url).openConnection()as HttpURLConnection;cancel.connection=c
        c.instanceFollowRedirects=false;c.connectTimeout=8000;c.readTimeout=20000;c.requestMethod=method
        c.setRequestProperty("User-Agent","JacRedAndroid/0.2.0");c.setRequestProperty("Accept","application/json")
        if(key.isNotBlank()){require(!key.contains('\n')&&!key.contains('\r'));c.setRequestProperty("X-Api-Key",key)}
        val status=try{c.responseCode}catch(error:Exception){c.disconnect();cancel.connection=null;throw error}
        if(status !in 200..299){c.disconnect();cancel.connection=null;throw SearchFailover.HttpFailure(status,when(status){401->"HTTP 401: серверу нужен API-ключ";403->"HTTP 403: сервер отклонил доступ. Проверь адрес, ключ и VPN";429->"HTTP 429: слишком много запросов. Попробуй позднее";in 300..399->"Сервер перенаправляет запрос. Укажи конечный адрес API";else->"Сервер ответил HTTP $status"})}
        return c
    }
    fun search(base:String,key:String,query:String,jackett:Boolean,cancel:Cancel):Batch {
        val normalized=Query.normalize(query);val endpoint=if(jackett)"/api/v2.0/indexers/all/results?query=" else "/api/v1.0/torrents?search="
        val c=open(Query.base(base)+endpoint+URLEncoder.encode(normalized,"UTF-8"),key,cancel)
        try {
            val hits=ArrayList<Hit>();var count=0
            c.inputStream.use{input->Formats.results(BoundedInput(input,16L*1024*1024,cancel).reader(Charsets.UTF_8),cancel){if(count++<2000)hits+=it}}
            return Batch(deduplicate(hits),count>2000)
        } catch(error:IllegalStateException){
            throw IOException("Некорректный ответ API поиска",error)
        } finally {c.disconnect();cancel.connection=null}
    }
    fun trackers(base:String,key:String,cancel:Cancel):List<String>{
        val c=open(Query.base(base)+"/api/v1.0/trackers",key,cancel)
        try {val list=mutableListOf<String>();c.inputStream.use{input->val r=JsonReader(BoundedInput(input,1024*1024,cancel).reader());if(r.peek()!=JsonToken.BEGIN_ARRAY)throw IOException("Адрес не вернул каталог JacRed Native API");r.beginArray();while(r.hasNext()){cancel.check();if(r.peek()==JsonToken.STRING){val name=r.nextString();if(name.matches(Regex("[A-Za-z0-9_-]{1,80}")))list+=name}else r.skipValue()};r.endArray()};return list.distinct().sorted()}
        finally{c.disconnect();cancel.connection=null}
    }
    fun probe(base:String,key:String,jackett:Boolean,cancel:Cancel):String {
        val result=search(base,key,"JacRed",jackett,cancel)
        return "API поиска доступен. Проверочный запрос JacRed: ${result.items.size} результатов. Ноль результатов допустим — это проверка соединения и прав поиска."
    }
    fun snapshotSize(url:String,cancel:Cancel):Long {require(URL(url).protocol in listOf("http","https"));val c=open(url,"",cancel,"HEAD");try{return c.contentLengthLong}finally{c.disconnect();cancel.connection=null}}
    fun download(url:String,target:File,cancel:Cancel,maximum:Long=512L*1024*1024,networkCheck:()->Unit={},progress:(Long,Long)->Unit){
        jacred.core.SnapshotDownload.fetch(url.trim(),target,maximum,object:jacred.core.SnapshotDownload.Control{
            override fun check(){cancel.check();if(cancel.connection!=null)networkCheck()}
            override fun connection(connection:HttpURLConnection?){cancel.connection=connection}
        }){done,total->progress(done,total)}
    }
}
class BoundedInput(input:InputStream,private val maximum:Long,private val cancel:Cancel,private val bytes:((Int)->Unit)?=null):FilterInputStream(input){
    private var count=0L
    private fun added(n:Int):Int{if(n>0){count+=n;if(count>maximum)throw IOException("Превышен допустимый объём данных");bytes?.invoke(n)};return n}
    override fun read():Int{cancel.check();val value=super.read();if(value>=0)added(1);return value}
    override fun read(b:ByteArray,off:Int,len:Int):Int{cancel.check();return added(`in`.read(b,off,len))}
}
