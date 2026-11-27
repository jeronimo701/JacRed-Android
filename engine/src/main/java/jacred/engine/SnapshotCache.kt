package jacred.engine

import android.content.Context
import jacred.core.SnapshotDownload
import java.io.File

/** App-private durable storage, unlike cacheDir which Android may evict. */
class SnapshotCache(context:Context){
 val file=File(context.filesDir,"downloads/snapshot.part")
 fun state(url:String)=SnapshotDownload.inspect(file,url.trim())
 fun clear()=SnapshotDownload.clear(file)
}
