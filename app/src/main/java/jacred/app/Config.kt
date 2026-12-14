package jacred.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import jacred.engine.Hit

class Config(context:Context){
 val prefs=context.getSharedPreferences("jacred",Context.MODE_PRIVATE)
 var mode:String get()=prefs.getString("mode","online")!!;set(v){prefs.edit().putString("mode",v).apply()}
 var server:String get()=prefs.getString("server","https://jac.red")!!;set(v){prefs.edit().putString("server",v).apply()}
 var fallbackJackett:String get()=prefs.getString("fallbackJackett","")!!;set(v){prefs.edit().putString("fallbackJackett",v).apply()}
 var jackett:Boolean get()=prefs.getBoolean("jackett",false);set(v){prefs.edit().putBoolean("jackett",v).apply()}
 var interfaceMode:String get()=prefs.getString("interfaceMode","auto")!!;set(v){prefs.edit().putString("interfaceMode",v).apply()}
 var browserInput:Boolean get()=prefs.getBoolean("browserInput",true);set(v){prefs.edit().putBoolean("browserInput",v).apply()}
 var snapshot:String get()=prefs.getString("snapshot","")!!;set(v){prefs.edit().putString("snapshot",v).apply()}
 var allSources:Boolean get()=prefs.getBoolean("allSources",true);set(v){prefs.edit().putBoolean("allSources",v).apply()}
 var trackers:Set<String> get()=prefs.getStringSet("trackers",emptySet())!!.toSet();set(v){prefs.edit().putStringSet("trackers",v).apply()}
 var step:Int get()=prefs.getInt("step",0);set(v){prefs.edit().putInt("step",v).apply()}
 var done:Boolean get()=prefs.getBoolean("done",false);set(v){prefs.edit().putBoolean("done",v).apply()}
 var importProfile:Int get()=prefs.getInt("importProfile",0).coerceIn(0,2);set(v){prefs.edit().putInt("importProfile",v.coerceIn(0,2)).apply()}
 var wifiOnly:Boolean get()=prefs.getBoolean("wifiOnly",true);set(v){prefs.edit().putBoolean("wifiOnly",v).apply()}
 var sort:String get()=prefs.getString("sort","seeds")!!;set(v){prefs.edit().putString("sort",v).apply()}
 var quality:Int get()=prefs.getInt("quality",0);set(v){prefs.edit().putInt("quality",v).apply()}
 var torr:String get()=prefs.getString("torr","http://127.0.0.1:8090")!!;set(v){prefs.edit().putString("torr",v).apply()}
 var torrUser:String get()=prefs.getString("torrUser","")!!;set(v){prefs.edit().putString("torrUser",v).apply()}
 var lastQuery:String get()=prefs.getString("lastQuery","")!!;set(v){prefs.edit().putString("lastQuery",v).apply()}
 val selected get()=if(allSources)emptySet()else trackers
 fun remember(query:String){val rows=listOf(query)+history().filter{it!=query};prefs.edit().putString("history",JSONArray(rows.take(20)).toString()).apply()}
 fun history():List<String> = runCatching{val a=JSONArray(prefs.getString("history","[]"));(0 until a.length()).map{a.getString(it)}}.getOrDefault(emptyList())
 fun favorites():List<Hit> = runCatching{val a=JSONArray(prefs.getString("favorites","[]"));(0 until a.length()).map{decode(a.getJSONObject(it))}}.getOrDefault(emptyList())
 fun favorite(hit:Hit){val list=favorites();val next=if(list.any{it.key==hit.key})list.filter{it.key!=hit.key}else listOf(hit)+list;prefs.edit().putString("favorites",JSONArray(next.take(500).map(::encode)).toString()).apply()}
 private fun encode(h:Hit)=JSONObject().put("title",h.title).put("link",jacred.core.TransferPolicy.reference(h.link,server)).put("tracker",h.tracker).put("bytes",h.bytes).put("seeds",h.seeds).put("quality",h.quality).put("page",h.page.takeIf{jacred.core.Query.transferable(it)}.orEmpty()).put("date",h.date).put("torrent",jacred.core.TransferPolicy.reference(h.torrent,server))
 private fun decode(o:JSONObject)=Hit(o.getString("title"),o.optString("link"),o.optString("tracker"),o.optLong("bytes",-1),o.optInt("seeds",-1),o.optInt("quality"),o.optString("page"),date=o.optString("date"),torrent=o.optString("torrent"))
}
