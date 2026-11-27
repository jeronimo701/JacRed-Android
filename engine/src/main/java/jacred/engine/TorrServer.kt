package jacred.engine

import jacred.core.Query
import org.json.JSONObject
import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import java.io.IOException

object TorrServer {
    fun add(base:String,hit:Hit,user:String,password:String,cancel:Cancel):String {
        require(Query.safeLink(hit.link)){"У раздачи нет magnet/torrent-ссылки"}
        val c=URL(Query.base(base)+"/torrents").openConnection()as HttpURLConnection;cancel.connection=c
        c.instanceFollowRedirects=false;c.connectTimeout=6000;c.readTimeout=20000;c.requestMethod="POST";c.doOutput=true;c.setRequestProperty("Content-Type","application/json")
        if(user.isNotBlank())c.setRequestProperty("Authorization","Basic "+Base64.encodeToString("$user:$password".toByteArray(),Base64.NO_WRAP))
        try{
            cancel.check();val body=JSONObject().put("action","add").put("link",hit.link).put("title",hit.title).put("save_to_db",true)
            c.outputStream.use{it.write(body.toString().toByteArray())}
            val code=c.responseCode;if(code !in 200..299)throw IOException("TorrServer: HTTP $code, проверь адрес и вход")
            val result=c.inputStream.use{JSONObject(BoundedInput(it,1024*1024,cancel).reader().readText())}
            return result.optString("hash").takeIf{it.isNotBlank()}?:throw IOException("TorrServer не вернул hash")
        }finally{c.disconnect();cancel.connection=null}
    }
}
