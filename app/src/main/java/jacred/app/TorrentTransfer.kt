package jacred.app

import android.content.*
import android.net.Uri
import androidx.core.content.FileProvider
import jacred.core.TorrentFile
import jacred.core.TransferPolicy
import jacred.engine.Cancel
import java.io.File
import java.net.HttpURLConnection

class TorrentTransfer(private val context:Context){
 val directory=File(context.cacheDir,"torrents")
 private fun control(cancel:Cancel)=object:jacred.core.SnapshotDownload.Control {
  override fun check(){cancel.check()}
  override fun connection(connection:HttpURLConnection?){cancel.connection=connection}
 }
 fun fetch(url:String,base:String,key:String,cancel:Cancel)=TorrentFile.fetch(url,base,key,directory,control(cancel))
 fun import(uri:Uri,cancel:Cancel):File {
  require(uri.scheme=="content"){"Выбери файл через системное окно Android"}
  return (context.contentResolver.openInputStream(uri)?:error("Не удалось прочитать выбранный файл")).use{TorrentFile.prepare(it,directory,-1,control(cancel))}
 }
 fun fileIntent(file:File,title:String,share:Boolean=false):Intent {
  require(file.parentFile?.canonicalFile==directory.canonicalFile&&file.name.matches(Regex("[a-f0-9]{64}\\.torrent"))){"Файл недоступен для передачи"}
  val uri=FileProvider.getUriForFile(context,context.packageName+".torrentfiles",file,TransferPolicy.displayName(title))
  return (if(share)Intent(Intent.ACTION_SEND).setType("application/x-bittorrent").putExtra(Intent.EXTRA_STREAM,uri)else Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/x-bittorrent")).apply{
   addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);clipData=ClipData.newUri(context.contentResolver,"Раздача",uri)
  }
 }
 fun clear()=TorrentFile.clear(directory)
 fun bytes()=TorrentFile.size(directory)
}
