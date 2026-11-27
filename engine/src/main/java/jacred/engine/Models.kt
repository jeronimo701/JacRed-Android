package jacred.engine

import jacred.core.Query
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicBoolean

data class Hit(val title:String,val link:String,val tracker:String,val bytes:Long=-1,val seeds:Int=-1,val quality:Int=0,val page:String="",val searchText:String=title,val date:String="",val torrent:String="") {
    val key get()=Query.linkKey(link.ifBlank{page.ifBlank{tracker+title}})
}
data class Batch(val items:List<Hit>,val limited:Boolean=false)
class Cancel {
    private val cancelled=AtomicBoolean(false)
    private val deadline=System.nanoTime()+30L*60*1_000_000_000
    @Volatile var connection:HttpURLConnection?=null
    fun check(){if(cancelled.get()||Thread.currentThread().isInterrupted)throw InterruptedIOException("Операция отменена");if(System.nanoTime()>deadline)throw InterruptedIOException("Операция превысила 30 минут")}
    fun stop(){cancelled.set(true);connection?.disconnect()}
    val stopped get()=cancelled.get()
}
fun deduplicate(hits:List<Hit>):List<Hit> {
    val unique=linkedMapOf<String,Hit>()
    for(hit in hits){val old=unique[hit.key];if(old==null||old.seeds<hit.seeds)unique[hit.key]=hit}
    return unique.values.toList()
}
fun ordered(hits:List<Hit>,sort:String,trackers:Set<String>,quality:Int):List<Hit> {
    val selected=trackers.map{it.lowercase(java.util.Locale.ROOT)}.toSet()
    val list=deduplicate(hits.filter{(selected.isEmpty()||it.tracker.lowercase(java.util.Locale.ROOT) in selected)&&(quality==0||it.quality==quality||Regex("(?<![0-9])${quality}p?(?![0-9])",RegexOption.IGNORE_CASE).containsMatchIn(it.title))})
    return when(sort){"size"->list.sortedByDescending{it.bytes};"name"->list.sortedBy{it.title.lowercase()};"date"->list.sortedByDescending{it.date};else->list.sortedByDescending{it.seeds}}
}
