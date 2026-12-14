package jacred.app

import android.content.Intent
import android.view.KeyEvent
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TvRemoteFocusTest {
 @Test fun dpadOpensFormAndBackRestoresTheInvokingControl() {
  val i=InstrumentationRegistry.getInstrumentation()
  val c=i.targetContext
  Config(c).prefs.edit().clear().putBoolean("done",true)
   .putString("interfaceMode","tv").putBoolean("browserInput",false).commit()
  try {
   ActivityScenario.launch<MainActivity>(Intent(c,MainActivity::class.java)).use { scenario ->
    fun label():String {
     i.waitForIdleSync()
     var result=""
     scenario.onActivity {
      val focused=it.currentFocus
      result=(focused as? TextView)?.contentDescription?.toString().orEmpty()
      if(result.isNotEmpty()) assertTrue("Focused control has a focus-state background",
       focused?.background?.state?.contains(android.R.attr.state_focused)==true)
     }
     return result
    }
    val search=label()
    assertTrue("Initial Search focus is visible",search.isNotEmpty())
    i.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
    val server=label()
    assertTrue("D-pad finds next control",server.isNotEmpty()&&server!=search)
    i.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
    assertNotEquals("OK enters a new screen",server,label())
    i.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
    assertEquals("Back restores the initiating control",server,label())
   }
  } finally { Config(c).prefs.edit().clear().commit() }
 }
}
