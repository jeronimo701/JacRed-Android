package jacred.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import jacred.engine.Hit

internal const val BG=0xFF101216.toInt()
internal const val INK=0xFFF1F3F7.toInt()
internal const val MUTED=0xFFA1A9B7.toInt()
internal const val ACCENT=0xFFFF675F.toInt()
internal fun Context.dp(n:Int)=(resources.displayMetrics.density*n).toInt()
internal fun Context.tvMode():Boolean=when(getSharedPreferences("jacred",Context.MODE_PRIVATE).getString("interfaceMode","auto")){"tv"->true;"phone"->false;else->(getSystemService(android.app.UiModeManager::class.java).currentModeType==android.content.res.Configuration.UI_MODE_TYPE_TELEVISION||packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK))}
internal fun Context.column()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
internal fun Context.text(value:String,size:Int=15,muted:Boolean=false,bold:Boolean=false)=TextView(this).apply{text=value;textSize=(size+if(tvMode())3 else 0).toFloat();setTextColor(if(muted)MUTED else INK);setLineSpacing(dp(3).toFloat(),1f);if(bold)setTypeface(typeface,Typeface.BOLD)}
internal fun Context.surface(active:Boolean=false):StateListDrawable {
 fun shape(focused:Boolean,selected:Boolean=false)=GradientDrawable().apply{setColor(if(focused)0xFF4A2930.toInt()else if(selected)0xFF352327.toInt()else 0xFF1C2027.toInt());cornerRadius=dp(14).toFloat();setStroke(dp(if(focused)3 else 1),if(focused||selected)ACCENT else 0xFF343B47.toInt())}
 return StateListDrawable().apply{addState(intArrayOf(android.R.attr.state_pressed),shape(true));addState(intArrayOf(android.R.attr.state_focused),shape(true));addState(intArrayOf(),shape(false,active))}
}
internal fun Context.button(title:String,primary:Boolean=false,action:()->Unit)=TextView(this).apply{
 text=title;contentDescription=title;textSize=if(tvMode())18f else 15f;val color=if(primary)ACCENT else INK;setTextColor(color);gravity=Gravity.CENTER;minHeight=dp(if(tvMode())56 else 48);setPadding(dp(14),dp(12),dp(14),dp(12));background=surface(primary);isFocusable=true;isClickable=true;setOnClickListener{action()}
 setOnFocusChangeListener{v,on->setTextColor(if(on)android.graphics.Color.WHITE else color);v.animate().scaleX(if(on)1.015f else 1f).scaleY(if(on)1.015f else 1f).setDuration(100).start()}
 setOnKeyListener{_,code,event->if(code in listOf(android.view.KeyEvent.KEYCODE_DPAD_CENTER,android.view.KeyEvent.KEYCODE_ENTER,android.view.KeyEvent.KEYCODE_NUMPAD_ENTER)){if(event.action==android.view.KeyEvent.ACTION_UP&&!event.isCanceled)performClick();true}else false}
}
internal fun LinearLayout.space(n:Int=10){addView(View(context),LinearLayout.LayoutParams(1,context.dp(n)))}
internal fun LinearLayout.note(value:String){addView(context.text(value,14,true),LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=context.dp(12)})}
internal fun bytes(value:Long):String=when{value<0->"размер неизвестен";value>=1024L*1024*1024->String.format(java.util.Locale.ROOT,"%.1f ГиБ",value/(1024.0*1024*1024));value>=1024*1024->String.format(java.util.Locale.ROOT,"%.1f МиБ",value/(1024.0*1024));else->"${value/1024} КиБ"}
internal class HitRows(private val context:Context,private val hits:List<Hit>,private val favorites:Set<String>):BaseAdapter(){
 override fun getCount()=hits.size
 override fun getItem(position:Int)=hits[position]
 override fun getItemId(position:Int)=position.toLong()
 override fun getView(position:Int,convert:View?,parent:ViewGroup):View {
  val hit=hits[position];val outer=(convert as? FrameLayout)?:FrameLayout(context);outer.removeAllViews();outer.setPadding(0,context.dp(5),0,context.dp(5))
  val box=context.column().apply{background=context.surface();setPadding(context.dp(14),context.dp(14),context.dp(14),context.dp(14))}
  val title=context.text((if(hit.key in favorites)"★ " else "")+hit.title,16,bold=true)
  if(hit.quality>0){
   val heading=LinearLayout(context).apply{gravity=Gravity.TOP}
   heading.addView(title,LinearLayout.LayoutParams(0,-2,1f))
   val quality=context.text("${hit.quality}p",12,bold=true).apply{
    isFocusable=false;isClickable=false
    setTextColor(0xFFFF918B.toInt())
    setPadding(context.dp(8),context.dp(3),context.dp(8),context.dp(3))
    background=context.surface(active=true)
   }
   heading.addView(quality,LinearLayout.LayoutParams(-2,-2).apply{marginStart=context.dp(8)})
   box.addView(heading,LinearLayout.LayoutParams(-1,-2))
  }else box.addView(title)
  box.addView(context.text("${bytes(hit.bytes)}  ·  Сиды: ${if(hit.seeds<0)"—" else hit.seeds}  ·  ${hit.tracker}",13,true).apply{setPadding(0,context.dp(9),0,0)})
  if(hit.link.isBlank()&&hit.torrent.isBlank())box.addView(context.text("Доступна страница источника",12,true))
  box.addView(context.text(listOfNotNull(if(jacred.core.TransferPolicy.magnet(hit.link))"magnet" else null,if(hit.torrent.isNotBlank()||hit.link.startsWith("http"))"файл .torrent" else null).joinToString("  ·  "),12,true))
  outer.addView(box,FrameLayout.LayoutParams(-1,-2));return outer
 }
}
