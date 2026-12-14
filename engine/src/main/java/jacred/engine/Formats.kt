package jacred.engine

import android.util.JsonReader
import android.util.JsonToken
import java.io.Reader
import java.io.IOException
import jacred.core.VideoQuality

/** Streaming readers for the pinned upstream's arrays and FileDB URL dictionaries. */
object Formats {
    private val scalarFields=setOf("title","name","originalname","tracker","trackername","magnet","magneturi","link","url","size","seeders","sid","pir","quality","resolution","updatetime","publishdate","createdate","createtime","torrentfile","torrenturl","downloadurl","download","details")
    fun document(input:Reader,cancel:Cancel,emit:(Hit)->Unit)=read(input,cancel,false,emit)
    fun results(input:Reader,cancel:Cancel,emit:(Hit)->Unit)=read(input,cancel,true,emit)
    private fun read(input:Reader,cancel:Cancel,api:Boolean,emit:(Hit)->Unit){
        val r=JsonReader(GuardedReader(input));r.isLenient=false
        when(r.peek()){
            JsonToken.BEGIN_ARRAY->array(r,cancel,emit)
            JsonToken.BEGIN_OBJECT->{var results=false;r.beginObject();while(r.hasNext()){
                cancel.check();val key=r.nextName()
                when {
                    key=="Results"||key=="results"->{if(results)throw IOException("Повторный список результатов API");results=true;array(r,cancel,emit)}
                    api&&key.equals("error",true)->{if(r.peek()==JsonToken.NULL)r.nextNull()else if(r.peek()==JsonToken.BOOLEAN){if(r.nextBoolean())throw IOException("Сервер вернул ошибку поиска")}else if(r.peek() in listOf(JsonToken.STRING,JsonToken.NUMBER)){val error=r.nextString();if(error.isNotBlank()&&error!="false"&&error!="0")throw IOException("Сервер сообщил об ошибке поиска. Проверь адрес API и ключ")}else throw IOException("Сервер вернул ошибку поиска")}
                    !api&&r.peek()==JsonToken.BEGIN_OBJECT->record(r,key)?.let(emit)
                    else->r.skipValue()
                }
            };r.endObject();if(api&&!results)throw IOException("Адрес не вернул список результатов API JacRed/Jackett")}
            else->throw IOException(if(api)"Сервер вернул страницу вместо результатов API. Проверь адрес и VPN" else "Ожидается JSON-массив результатов или gzip-JSON шард FileDB")
        }
        if(r.peek()!=JsonToken.END_DOCUMENT)throw IOException("Лишние данные после JSON")
    }
    private fun array(r:JsonReader,cancel:Cancel,emit:(Hit)->Unit){
        if(r.peek()!=JsonToken.BEGIN_ARRAY)throw IOException("Сервер вернул неподдерживаемый формат результатов")
        r.beginArray();while(r.hasNext()){cancel.check();if(r.peek()==JsonToken.BEGIN_OBJECT)record(r,"")?.let(emit)else r.skipValue()};r.endArray()
    }
    private fun record(r:JsonReader,fallback:String):Hit? {
        var title="";var name="";var original="";var tracker="";var link="";var page=fallback;var torrent=""
        var bytes=-1L;var seeds=-1;var sid=-1;var peers=false;var quality=0;var resolution=0;var date=""
        r.beginObject()
        while(r.hasNext()){
            val field=r.nextName()
            if(field.lowercase() !in scalarFields){r.skipValue();continue}
            if(r.peek()==JsonToken.NULL){r.nextNull();continue}
            if(r.peek() !in listOf(JsonToken.STRING,JsonToken.NUMBER,JsonToken.BOOLEAN)){r.skipValue();continue}
            val value=r.nextString();if(value.length>65536)throw IOException("Слишком длинное поле записи")
            when(field.lowercase()){
                "title"->title=value;"name"->name=value;"originalname"->original=value
                "tracker","trackername"->tracker=value
                "magnet","magneturi"->if(value.isNotBlank())link=value
                "link"->{if(link.isBlank())link=value;if(value.startsWith("http://")||value.startsWith("https://"))torrent=value}
                "torrentfile","torrenturl","downloadurl","download"->if(value.startsWith("http://")||value.startsWith("https://")){torrent=value;if(link.isBlank())link=value}
                "details"->if(value.startsWith("http://")||value.startsWith("https://"))page=value
                "url"->page=value
                "size"->bytes=value.toDoubleOrNull()?.takeIf{it.isFinite()&&it>=0&&it<=Long.MAX_VALUE.toDouble()}?.toLong()?:-1
                "seeders"->seeds=value.toIntOrNull()?:-1
                "sid"->sid=value.toIntOrNull()?:-1
                "pir"->peers=true
                "quality"->VideoQuality.metadata(value).takeIf{it>0}?.let{quality=it}
                "resolution"->VideoQuality.metadata(value).takeIf{it>0}?.let{resolution=it}
                "updatetime","publishdate","createdate","createtime"->if(value>date)date=value
            }
        };r.endObject()
        if(title.isBlank())title=name
        if(title.isBlank())return null
        if(quality==0)quality=resolution.takeIf{it>0}?:VideoQuality.title(title)
        if(link.isBlank()&&fallback.startsWith("magnet:?"))link=fallback
        // In pinned FileDB/native results sid+pir are peers. A bare sid may be an ID.
        if(seeds<0&&peers)seeds=sid
        if(!jacred.core.Query.safeLink(link))link=""
        if(!page.startsWith("http://")&&!page.startsWith("https://"))page=""
        return Hit(title,link,tracker.ifBlank{"неизвестный"},bytes,seeds,quality,page,"$title $name $original",date,torrent)
    }
    /** Bound strings/nesting before JsonReader allocates a hostile value or deep stack. */
    private class GuardedReader(input:Reader):java.io.FilterReader(input){
        private var quoted=false;private var escaped=false;private var length=0;private var depth=0
        private fun consume(c:Char){
            if(quoted){
                if(++length>65536)throw IOException("Строка JSON длиннее допустимых 64 КиБ")
                if(escaped)escaped=false else if(c=='\\')escaped=true else if(c=='"')quoted=false
            }else when(c){'"'->{quoted=true;length=0};'{','['->{if(++depth>64)throw IOException("JSON слишком глубоко вложен")};'}',']'->depth--}
        }
        override fun read():Int{val c=super.read();if(c>=0)consume(c.toChar());return c}
        override fun read(b:CharArray,off:Int,len:Int):Int{val n=`in`.read(b,off,len);for(i in off until off+n.coerceAtLeast(0))consume(b[i]);return n}
    }
}
