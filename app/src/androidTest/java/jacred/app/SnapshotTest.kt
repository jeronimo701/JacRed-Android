package jacred.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.After
import org.junit.Assert.*
import org.junit.runner.RunWith
import jacred.engine.*
import java.io.*
import java.util.zip.*

@RunWith(AndroidJUnit4::class)
class SnapshotTest {
 private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
 private val index get()=LocalIndex(instrumentation.targetContext)
 private fun fixture(name:String)=instrumentation.context.assets.open(name).use{it.readBytes()}
 @After fun cleanup(){index.clear()}
 private fun zstd(data:ByteArray):ByteArray {
  // Independent RFC 8878 single-segment frame, one uncompressed last block.
  // Avoid using the Android compressor to test the production decoder.
  require(data.size in 256..65791)
  val bytes=ByteArrayOutputStream();bytes.write(byteArrayOf(0x28,0xb5.toByte(),0x2f,0xfd.toByte(),0x60))
  val size=data.size-256;bytes.write(size and 255);bytes.write(size shr 8)
  val block=(data.size shl 3) or 1
  bytes.write(block and 255);bytes.write((block shr 8) and 255);bytes.write((block shr 16) and 255);bytes.write(data)
  return bytes.toByteArray()
 }
 private fun import(data:ByteArray)=index.import(ByteArrayInputStream(data),Cancel()){_,_,_->}
 @Test fun tarVariantsAndNativeZstdAndZipWrapper(){
  for(name in listOf("snapshot-ustar.tar","snapshot-pax.tar","snapshot-gnu.tar")){
   val tar=fixture(name)
   assertEquals(1L,import(tar).count)
   val compressed=zstd(tar);assertEquals(1L,import(compressed).count)
   val zip=ByteArrayOutputStream();ZipOutputStream(zip).use{it.putNextEntry(ZipEntry("latest.tar.zst"));it.write(compressed);it.closeEntry()}
   assertEquals(1L,import(zip.toByteArray()).count)
   assertEquals(12,index.search("Snapshot",Cancel()).items.single().seeds)
  }
 }
 @Test fun corruptTarZstdAndLimitsKeepPreviousIndex(){
  val tar=fixture("snapshot-ustar.tar");import(tar)
  val corrupt=tar.copyOf().apply{this[0]=(this[0].toInt() xor 1).toByte()}
  val cases=listOf(corrupt,tar.copyOf(700),fixture("snapshot-link.tar"),zstd(tar).dropLast(4).toByteArray())
  for(data in cases){try{import(data);fail("Must reject corrupt/special archive")}catch(expected:IOException){};assertEquals(1L,index.info()!!.count)}
  try{index.import(ByteArrayInputStream(zstd(tar)),Cancel(),ImportLimits(decoded=100)){_,_,_->};fail()}catch(expected:IOException){}
  assertEquals(1L,index.info()!!.count)
 }
}
