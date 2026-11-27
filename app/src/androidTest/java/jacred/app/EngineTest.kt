package jacred.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.After
import org.junit.Assert.*
import org.junit.runner.RunWith
import jacred.engine.*
import java.io.*
import java.net.ServerSocket
import java.util.zip.*

@RunWith(AndroidJUnit4::class)
class EngineTest {
 private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
 @After fun cleanup(){LocalIndex(context).clear();Secrets(context).clear()}
 private val row="""{"title":"Ёжик в тумане 1080p","name":"Ёжик в тумане","originalname":"Hedgehog in the Fog","trackerName":"rutor","size":1073741824,"sid":42,"pir":3,"quality":1080,"magnet":"magnet:?xt=urn:btih:0123456789012345678901234567890123456789"}"""
 private fun gzip(text:String):ByteArray{val out=ByteArrayOutputStream();GZIPOutputStream(out).use{it.write(text.toByteArray())};return out.toByteArray()}
 @Test fun nativeGzipShardBuildsIndexAndRollbackPreservesIt(){
  val index=LocalIndex(context);index.clear()
  val source=gzip("{\"https://rutor.example/topic/1\":$row}")
  val info=index.import(ByteArrayInputStream(source),Cancel()){_,_,_->};assertEquals(1L,info.count)
  val found=index.search("ежик тум",Cancel()).items.single();assertEquals(42,found.seeds);assertEquals(1073741824L,found.bytes)
  assertEquals(1,index.search("Hedgehog Fog",Cancel()).items.size)
  try{index.import(ByteArrayInputStream("not json".toByteArray()),Cancel()){_,_,_->};fail()}catch(expected:Exception){}
  assertEquals(1L,index.info()!!.count)
  try{index.import(ByteArrayInputStream(("[{\"title\":\""+"x".repeat(70000)+"\"}]").toByteArray()),Cancel()){_,_,_->};fail()}catch(expected:IOException){}
  assertEquals(1L,index.info()!!.count)
  val cancelled=Cancel().apply{stop()};try{index.import(ByteArrayInputStream(source),cancelled){_,_,_->};fail()}catch(expected:Exception){}
  assertEquals(1,index.search("ежик",Cancel()).items.size)
  try{index.search("kp123",Cancel());fail()}catch(expected:IllegalArgumentException){}
 }
 @Test fun zipPathIsRejectedWithoutReplacingIndex(){
  val index=LocalIndex(context);if(index.info()==null)index.import(ByteArrayInputStream(gzip("{\"id\":$row}")),Cancel()){_,_,_->}
  val out=ByteArrayOutputStream();ZipOutputStream(out).use{it.putNextEntry(ZipEntry("../outside.json"));it.write("[]".toByteArray());it.closeEntry()}
  try{index.import(ByteArrayInputStream(out.toByteArray()),Cancel()){_,_,_->};fail()}catch(expected:IOException){}
  assertNotNull(index.info());assertFalse(File(context.filesDir,"outside.json").exists())
 }
 @Test fun validZipStreamsRealFileDbWithoutExtension(){
  val out=ByteArrayOutputStream();ZipOutputStream(out).use{z->z.putNextEntry(ZipEntry("Data/fdb/ab/012345"));z.write(gzip("{\"source-id\":$row}"));z.closeEntry();z.putNextEntry(ZipEntry("Data/masterDb.bz"));z.write(gzip("{}"));z.closeEntry()}
  val index=LocalIndex(context);assertEquals(1L,index.import(ByteArrayInputStream(out.toByteArray()),Cancel()){_,_,_->}.count)
 }
 @Test fun nativeApiRequestUsesHeaderAndCorrectSidContext(){
  val server=ServerSocket(0);var request=""
  val thread=Thread{server.accept().use{socket->val reader=socket.getInputStream().bufferedReader();val lines=mutableListOf<String>();while(true){val line=reader.readLine()?:break;if(line.isEmpty())break;lines+=line};request=lines.joinToString("\n");val data="[$row]".toByteArray();socket.getOutputStream().apply{write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${data.size}\r\nConnection: close\r\n\r\n".toByteArray());write(data);flush()}};server.close()};thread.start()
  val result=Api.search("http://127.0.0.1:${server.localPort}","fixture-key","https://www.kinopoisk.ru/series/178707/",false,Cancel());thread.join(3000)
  assertTrue(request.contains("search=kp178707"));assertTrue(request.lowercase().contains("x-api-key: fixture-key"));assertEquals(42,result.items.single().seeds)
  val bare=mutableListOf<Hit>();Formats.document(StringReader("""[{"Title":"Example","sid":12345678,"MagnetUri":"magnet:?xt=urn:btih:0123456789012345678901234567890123456789"}]"""),Cancel()){bare+=it};assertEquals(-1,bare.single().seeds)
 }
 @Test fun storedSecretsAreEncryptedAndIsolatedByServer(){val s=Secrets(context);s.clear();s.put("https://server-a.example","test-api-secret",true);assertEquals("test-api-secret",s.get("https://server-a.example"));assertEquals("",s.get("https://server-b.example"));assertFalse(context.getSharedPreferences("secrets",0).all.values.any{it.toString().contains("test-api-secret")});s.clear()}
}
