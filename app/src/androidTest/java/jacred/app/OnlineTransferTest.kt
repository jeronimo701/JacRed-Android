package jacred.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import android.content.Intent
import android.provider.OpenableColumns
import jacred.core.TorrentFile
import jacred.engine.*
import java.io.*
import java.net.HttpURLConnection

@RunWith(AndroidJUnit4::class)
class OnlineTransferTest {
 private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
 @Test fun jackettRetainsMagnetAndProtectedFileAndRejectsApiError(){
  val hits=mutableListOf<Hit>();val magnet="magnet:?xt=urn:btih:"+"a".repeat(40)
  Formats.results(StringReader("""{"Results":[{"Title":"Movie","MagnetUri":"$magnet","Link":"https://server.example/dl?apikey=private","Details":"https://tracker.example/topic/1"}],"Error":false}"""),Cancel()){hits+=it}
  assertEquals(magnet,hits.single().link);assertEquals("https://server.example/dl?apikey=private",hits.single().torrent)
  for(json in listOf("""{"Error":"invalid API key"}""","""{"unexpected":[]} ""","<html>Login</html>")){
   try{Formats.results(StringReader(json),Cancel()){};fail(json)}catch(expected:Exception){}
  }
 }
 @Test fun providerGrantsReadOnlyContentUriAndCorrectMimeAndName(){
  val transfer=TorrentTransfer(context)
  val data=("d4:infod6:lengthi1e4:name4:test12:piece lengthi16384e6:pieces20:"+"x".repeat(20)+"ee").toByteArray()
  val control=object:jacred.core.SnapshotDownload.Control{override fun check(){};override fun connection(connection:HttpURLConnection?){}}
  val file=TorrentFile.prepare(ByteArrayInputStream(data),transfer.directory,data.size.toLong(),control)
  try{
   val view=transfer.fileIntent(file,"Movie");assertEquals(Intent.ACTION_VIEW,view.action);assertEquals("content",view.data!!.scheme);assertEquals("application/x-bittorrent",view.type)
   assertTrue(view.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION!=0);assertEquals(0,view.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION);assertNotNull(view.clipData)
   assertEquals("application/x-bittorrent",context.contentResolver.getType(view.data!!))
   context.contentResolver.query(view.data!!,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)!!.use{assertTrue(it.moveToFirst());assertEquals("Movie.torrent",it.getString(0))}
   context.contentResolver.openInputStream(view.data!!)!!.use{assertArrayEquals(data,it.readBytes())}
   assertEquals(Intent.ACTION_SEND,transfer.fileIntent(file,"Movie",true).action)
  }finally{file.delete()}
 }
}
