package jacred.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.widget.TextView
import android.widget.RadioButton
import android.widget.EditText
import android.view.*
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import kotlinx.coroutines.*

@RunWith(AndroidJUnit4::class)
class SetupTest {
 private fun views(root:View):List<View> = listOf(root)+(if(root is ViewGroup)(0 until root.childCount).flatMap{views(root.getChildAt(it))}else emptyList())
 private fun tap(a:MainActivity,label:String){val root=a.findViewById<View>(android.R.id.content);val v=views(root).filterIsInstance<TextView>().first{it.text.toString()==label};assertTrue(v.performClick())}
 @Test fun explicitImportRunsAsForegroundJob():Unit=runBlocking {
  val c=InstrumentationRegistry.getInstrumentation().targetContext;Config(c).prefs.edit().clear().putBoolean("done",true).putString("mode","local").commit();val index=jacred.engine.LocalIndex(c);index.clear()
  val file=File(c.cacheDir,"service-input.json").apply{writeText("""[{"title":"Service Fixture","tracker":"fixture","magnet":"magnet:?xt=urn:btih:0123456789012345678901234567890123456789","size":1000}]""")}
  ActivityScenario.launch<MainActivity>(Intent(c,MainActivity::class.java)).use{scenario->
   scenario.onActivity{it.startForegroundService(Intent(it,ImportService::class.java).setAction("import").putExtra("uri",android.net.Uri.fromFile(file).toString()))}
   withTimeout(15000){while(index.info()==null||ImportProgress.state.value.busy||Config(c).prefs.getBoolean("importRunning",false))delay(100)}
   assertEquals(1L,index.info()!!.count);assertEquals(1,index.search("Service",jacred.engine.Cancel()).items.size)
  };index.clear();file.delete();ImportProgress.state.value=ImportStatus();Config(c).prefs.edit().remove("lastImport").apply()
 }
 @Test fun onlineWizardKeepsUnsavedKeyOutOfPreferences(){
  val c=InstrumentationRegistry.getInstrumentation().targetContext;Config(c).prefs.edit().clear().commit()
  ActivityScenario.launch<MainActivity>(Intent(c,MainActivity::class.java)).use{scenario->
   scenario.onActivity{a->tap(a,"Далее");tap(a,"Далее");assertEquals(3,Config(a).step)
    val inputs=views(a.findViewById(android.R.id.content)).filterIsInstance<EditText>();inputs[0].setText("http://127.0.0.1:9117");inputs[1].setText("temporary-key");assertFalse(inputs[1].isSaveEnabled);tap(a,"Далее")
    assertFalse(jacred.engine.Secrets(a).saved("http://127.0.0.1:9117"));assertFalse(Config(a).prefs.all.values.any{it.toString().contains("temporary-key")});assertEquals(4,Config(a).step)
   }
   scenario.recreate()
   scenario.onActivity{a->assertEquals(4,Config(a).step);tap(a,"Далее");assertEquals(6,Config(a).step);tap(a,"Готово");assertTrue(Config(a).done);assertEquals("online",Config(a).mode)}
  }
 }
 @Test fun onlineWizardKeepsExistingLocalIndexAndRestoresStep(){
  val c=InstrumentationRegistry.getInstrumentation().targetContext;val index=jacred.engine.LocalIndex(c);index.clear()
  index.import(java.io.ByteArrayInputStream("""[{"title":"Preserved Local Fixture","tracker":"fixture"}]""".toByteArray()),jacred.engine.Cancel()){_,_,_->}
  Config(c).prefs.edit().clear().putString("mode","local").putBoolean("browserInput",false).commit()
  try{ActivityScenario.launch<MainActivity>(Intent(c,MainActivity::class.java)).use{scenario->
   scenario.onActivity{a->assertEquals("online",Config(a).mode);assertEquals(1L,index.info()!!.count);tap(a,"Далее");assertEquals(2,Config(a).step)}
   scenario.recreate()
   scenario.onActivity{a->assertEquals(2,Config(a).step);tap(a,"Назад");assertEquals(0,Config(a).step);tap(a,"Далее");tap(a,"Далее");assertEquals(3,Config(a).step);tap(a,"Далее");tap(a,"Далее");assertEquals(6,Config(a).step);tap(a,"Готово");assertEquals("online",Config(a).mode);assertEquals(1L,index.info()!!.count)}
  }}finally{index.clear()}
 }
}
