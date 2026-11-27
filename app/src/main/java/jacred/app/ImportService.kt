package jacred.app

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.net.*
import android.os.*
import androidx.core.app.NotificationCompat
import jacred.engine.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.concurrent.Executors

data class ImportStatus(val busy:Boolean=false,val message:String="База ещё не импортирована",val bytes:Long=0,val total:Long=-1,val rows:Long=0,val error:Boolean=false)
object ImportProgress {val state=MutableStateFlow(ImportStatus())}
class ImportService:Service(){
 private val executor=Executors.newSingleThreadExecutor();private var cancel:Cancel?=null;private var wake:PowerManager.WakeLock?=null;private var lastNotice=0L;private var lastProgress=0L;private var lastPhase=""
 override fun onBind(intent:Intent?)=null
 override fun onCreate(){super.onCreate();getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("database","Подготовка базы",NotificationManager.IMPORTANCE_LOW))}
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
  if(intent?.action=="stop"){cancel?.stop();if(cancel==null)stopSelf();return START_NOT_STICKY}
  if(cancel!=null||intent==null){if(cancel==null)stopSelf();return START_NOT_STICKY}
  val token=Cancel();cancel=token
  Config(this).prefs.edit().putBoolean("importRunning",true).apply()
  val note=notification("Подготовка локального индекса")
  if(Build.VERSION.SDK_INT>=29)startForeground(41,note,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)else startForeground(41,note)
  wake=(getSystemService(POWER_SERVICE)as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"JacRed:Import").apply{acquire(30*60*1000L)}
  ImportProgress.state.value=ImportStatus(true,"Подготовка базы…")
  executor.execute{
   val snapshot=SnapshotCache(this);val downloading=intent.action=="download"
   try{
    val index=LocalIndex(this);val config=Config(this);val limits=ImportLimits.profile(config.importProfile)
    val input=if(downloading){
      val cm=getSystemService(ConnectivityManager::class.java)
      var lastNetworkCheck=0L
      Api.download(intent.getStringExtra("url")?:error("Не указан URL"),snapshot.file,token,limits.download,{
       val now=SystemClock.elapsedRealtime()
       if(now-lastNetworkCheck>1000){lastNetworkCheck=now
        if(config.wifiOnly&&cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)!=true)error("Wi-Fi отключён. Загрузка приостановлена; продолжи после подключения к Wi-Fi")
       }
      }){done,total->update(ImportStatus(true,"Загрузка снимка",done,total))};snapshot.file.inputStream()
    }else contentResolver.openInputStream(Uri.parse(intent.getStringExtra("uri")?:error("Не выбран файл")))?:error("Не удалось открыть файл")
    update(ImportStatus(true,"Построение индекса…"))
    val started=SystemClock.elapsedRealtime()
    val info=index.import(input,token,limits){bytes,rows,stage->if(SystemClock.elapsedRealtime()-started>30*60*1000L){token.stop();error("Импорт превысил 30 минут. Прежняя база сохранена")};update(ImportStatus(true,stage,bytes,-1,rows))}
    if(downloading)runCatching{snapshot.clear()}
    update(ImportStatus(false,"Индекс готов: ${info.count} записей",info.bytes,info.bytes,info.count))
   }catch(e:Exception){
    val pending=if(downloading)snapshot.state(intent.getStringExtra("url").orEmpty())else null
    val saved=when{pending==null->"";pending.bytes==0L->"\nСнимок ещё не скачан. Повтори после восстановления соединения.";pending.complete->"\nСнимок скачан и сохранён: можно повторить подготовку без загрузки.";pending.resumable->"\nСохранено ${bytes(pending.bytes)}. Нажми «Загрузить / продолжить и подготовить».";else->"\nЧасть файла сохранена, но сервер не дал надёжного признака версии; повторная загрузка начнётся заново."}
    update(ImportStatus(false,(if(token.stopped)"Операция остановлена. Прежний индекс сохранён" else(e.message?:"Не удалось подготовить базу"))+saved,error=!token.stopped))
   }
   finally{cancel=null;Config(this).prefs.edit().putBoolean("importRunning",false).apply();if(wake?.isHeld==true)wake?.release();stopForeground(STOP_FOREGROUND_REMOVE);getSystemService(NotificationManager::class.java).notify(42,NotificationCompat.Builder(this,"database").setSmallIcon(R.drawable.icon_foreground).setContentTitle("JacRed · локальная база").setContentText(ImportProgress.state.value.message).setContentIntent(PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build());stopSelf()}
  };return START_NOT_STICKY
 }
 private fun update(value:ImportStatus){val tick=SystemClock.elapsedRealtime();if(value.busy&&tick-lastProgress<150&&value.message==lastPhase)return;lastProgress=tick;lastPhase=value.message;ImportProgress.state.value=value;if(!value.busy)Config(this).prefs.edit().putString("lastImport",value.message).apply();val now=SystemClock.elapsedRealtime();if(value.busy&&now-lastNotice>1000){lastNotice=now;getSystemService(NotificationManager::class.java).notify(41,notification(value.message+if(value.rows>0)" · ${value.rows}" else if(value.bytes>0)" · ${bytes(value.bytes)}" else ""))}}
 private fun notification(text:String):Notification {
  val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  val stop=PendingIntent.getService(this,1,Intent(this,ImportService::class.java).setAction("stop"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
  return NotificationCompat.Builder(this,"database").setSmallIcon(R.drawable.icon_foreground).setContentTitle("JacRed · локальная база").setContentText(text).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).addAction(0,"Остановить",stop).build()
 }
 override fun onDestroy(){cancel?.stop();executor.shutdown();if(wake?.isHeld==true)wake?.release();super.onDestroy()}
}
