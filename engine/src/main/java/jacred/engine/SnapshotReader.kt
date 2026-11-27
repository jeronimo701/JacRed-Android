package jacred.engine

import com.github.luben.zstd.ZstdInputStream
import jacred.core.TarStream
import java.io.*
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** Each container is streamed; budgets include skipped entries and nested output. */
internal class SnapshotReader(private val cancel:Cancel,private val maxDecoded:Long,private val onBytes:(Long)->Unit,private val json:(InputStream)->Unit){
 private var expanded=0L
 private var files=0
 private fun budget(input:InputStream,max:Long=maxDecoded)=BoundedInput(input,max,cancel){n->
  expanded+=n;onBytes(expanded);if(expanded>maxDecoded)throw IOException("Превышен лимит распаковки. Выбери больший профиль базы")
 }
 fun read(input:InputStream){container(budget(NoClose(input)),0)}
 private fun container(input:InputStream,depth:Int){
  if(depth>2)throw IOException("Слишком много вложенных архивов")
  val raw=PushbackInputStream(NoClose(input),512)
  val magic=ByteArray(512);var n=0
  while(n<magic.size){cancel.check();val r=raw.read(magic,n,magic.size-n);if(r<0)break;if(r>0)n+=r}
  if(n>0)raw.unread(magic,0,n)
  when {
   n>=4&&magic[0]==0x28.toByte()&&magic[1]==0xb5.toByte()&&magic[2]==0x2f.toByte()&&magic[3]==0xfd.toByte()->
    ZstdInputStream(raw).use{z->z.setLongMax(27);container(budget(z),depth+1)}
   n>=2&&magic[0]==0x50.toByte()&&magic[1]==0x4b.toByte()->{
    if(depth!=0)throw IOException("Вложенный ZIP не поддерживается")
    ZipInputStream(raw).use{zip->while(true){cancel.check();val e=zip.nextEntry?:break
     if(++files>200000)throw IOException("Слишком много файлов в архиве")
     TarStream.safeName(e.name)
     if(!e.isDirectory)member(e.name,budget(NoClose(zip)),depth)
     zip.closeEntry()
    }}
   }
   n==512&&String(magic,257,5,Charsets.US_ASCII)=="ustar"->{
    TarStream.read(raw){name,data,_->if(++files>200000)throw IOException("Слишком много файлов в архиве");member(name,data,depth)}
   }
   else->parse(raw)
  }
 }
 private fun member(name:String,input:InputStream,depth:Int){
  val path=name.replace('\\','/')
  if(path.endsWith(".tar.zst",true)||path.endsWith(".tar",true)||path.endsWith(".zst",true))container(input,depth+1)
  else if(!path.contains("masterDb",true)&&(path.contains("/fdb/")||path.startsWith("fdb/")||path.endsWith(".json",true)||path.endsWith(".gz",true)||path.endsWith(".bz",true)))parse(input)
  drain(input)
 }
 private fun parse(input:InputStream){
  val raw=PushbackInputStream(NoClose(input),2);val a=raw.read();val b=raw.read();if(b>=0)raw.unread(b);if(a>=0)raw.unread(a)
  val decoded=if(a==0x1f&&b==0x8b)GZIPInputStream(raw)else raw
  budget(decoded,32L*1024*1024).use{json(it)}
 }
 private fun drain(input:InputStream){val b=ByteArray(32768);while(input.read(b)!=-1)cancel.check()}
 private class NoClose(input:InputStream):FilterInputStream(input){override fun close(){}}
}
