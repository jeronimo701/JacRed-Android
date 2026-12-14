package jacred.app

import android.Manifest
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.*
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import jacred.core.Query
import jacred.core.TransferPolicy
import java.io.File
import jacred.engine.*
import kotlinx.coroutines.*

class MainActivity:ComponentActivity(){
 private lateinit var config:Config;private lateinit var secrets:Secrets;private lateinit var index:LocalIndex
 private lateinit var root:FrameLayout;private lateinit var page:LinearLayout
 private var screen="home";private var dataParent="home";private var batch=Batch(emptyList());private var resultTitle="Результаты";private var resultOrigin="";private var sortButton:TextView?=null;private var qualityButton:TextView?=null;private var trackersButton:TextView?=null;private var rowsView:ListView?=null;private var countView:TextView?=null
 private var importLabel:TextView?=null;private var cancel:Cancel?=null;private var request:Job?=null;private var pendingImport:Intent?=null
 private lateinit var transfer:TorrentTransfer
 private var pendingTorrent:File?=null;private var pendingTitle="Раздача";private var handledIntent=false;private var formParent="settings"
 private lateinit var browser:BrowserKeyboard
 private var browserLabel:TextView?=null;private var browserParent="home"
 @Volatile private var visible=false
 private var incoming="";private var beforeNext:(()->Unit)?=null
 private val common=listOf("anibelka","anidub","anifilm","aniliberty","animelayer","anistar","baibako","bitru","kinozal","korsars","leproduction","lostfilm","mazepa","megapeer","nnmclub","rudub","rutor","rutracker","selezen","subsplease","toloka","torrentby","ultradox","viruseproject")
 private val torrentPicker=registerForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)importTorrent(uri)}
 private val saveTorrent=registerForActivityResult(ActivityResultContracts.CreateDocument("application/x-bittorrent")){uri->
  val file=pendingTorrent;pendingTorrent=null
  if(uri!=null&&file!=null&&file.exists())task("Сохраняем .torrent",{token->
   (contentResolver.openOutputStream(uri)?:error("Не удалось создать файл")).use{output->file.inputStream().use{input->val buffer=ByteArray(32768);while(true){token.check();val n=input.read(buffer);if(n<0)break;output.write(buffer,0,n)}}};true
  }){android.widget.Toast.makeText(this,"Файл .torrent сохранён",android.widget.Toast.LENGTH_SHORT).show()}
 }
 private val picker=registerForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null){runCatching{contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)};launchImport(Intent(this,ImportService::class.java).setAction("import").putExtra("uri",uri.toString()))}}
 private val notifyPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){pendingImport?.let{pendingImport=null;startForegroundService(it)}}
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState);config=Config(this);secrets=Secrets(this);index=LocalIndex(this);transfer=TorrentTransfer(this)
  // New scope: keep the published local index intact, route current flows to online search.
  config.mode="online"
  if(tvMode())window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
  handledIntent=savedInstanceState?.getBoolean("handledIntent")?:false
  savedInstanceState?.getString("pendingTorrent")?.takeIf{it.matches(Regex("[a-f0-9]{64}\\.torrent"))}?.let{pendingTorrent=File(transfer.directory,it).takeIf{f->f.exists()}}
  pendingTitle=savedInstanceState?.getString("pendingTitle")?:"Раздача"
  if(!ImportProgress.state.value.busy){
   if(config.prefs.getBoolean("importRunning",false)){config.prefs.edit().putBoolean("importRunning",false).apply();ImportProgress.state.value=ImportStatus(message="Предыдущая операция прервалась. Прежняя база сохранена. Для снимка по ссылке нажми «Загрузить / продолжить и подготовить»; файл с устройства выбери повторно")}
   else config.prefs.getString("lastImport",null)?.let{ImportProgress.state.value=ImportStatus(message=it)}
  }
  browser=BrowserKeyboard(this){query,runSearch->
   if(!visible||!config.done||!config.browserInput)throw java.io.IOException("Application is not available")
   runOnUiThread{
    if(visible&&config.done&&config.browserInput){
     cancel?.stop();request?.cancel();config.lastQuery=query;incoming=query;screen="home";render()
     if(runSearch)search(query)
    }
   }
  }
  root=FrameLayout(this).apply{setBackgroundColor(BG)};setContentView(root)
  WindowCompat.setDecorFitsSystemWindows(window,false)
  WindowCompat.getInsetsController(window,root).apply{isAppearanceLightStatusBars=false;isAppearanceLightNavigationBars=false}
  ViewCompat.setOnApplyWindowInsetsListener(root){view,insets->val safe=insets.getInsets(WindowInsetsCompat.Type.systemBars()or WindowInsetsCompat.Type.displayCutout());view.setPadding(safe.left,safe.top,safe.right,safe.bottom);insets}
  onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true){override fun handleOnBackPressed(){back()}})
  incoming=""
  screen=if(config.done)"home" else "wizard";render()
  if(!handledIntent)root.post{handleIncoming(intent)}
  lifecycleScope.launch{repeatOnLifecycle(Lifecycle.State.STARTED){browser.state.collect{browserLabel?.text=it.summary()}}}
  lifecycleScope.launch{repeatOnLifecycle(Lifecycle.State.STARTED){var wasBusy=ImportProgress.state.value.busy;ImportProgress.state.collect{value->importLabel?.text=importText(value);if(wasBusy&&!value.busy&&(screen=="data"||(screen=="wizard"&&config.step==5)))render();wasBusy=value.busy}}}
 }
 override fun onSaveInstanceState(out:Bundle){out.putBoolean("handledIntent",handledIntent);out.putString("pendingTorrent",pendingTorrent?.name);out.putString("pendingTitle",pendingTitle);super.onSaveInstanceState(out)}
 override fun onNewIntent(value:Intent){super.onNewIntent(value);setIntent(value);handleIncoming(value)}
 override fun onStart(){super.onStart();visible=true;syncBrowser()}
 override fun onStop(){visible=false;if(::browser.isInitialized)browser.stop();super.onStop()}
 private fun syncBrowser(){if(::browser.isInitialized){if(visible&&config.done&&config.browserInput)browser.start()else browser.stop()}}
 override fun onConfigurationChanged(newConfig:Configuration){super.onConfigurationChanged(newConfig);page.layoutParams=FrameLayout.LayoutParams(minOf(resources.displayMetrics.widthPixels,dp(if(tvMode())1100 else 860)),-1,Gravity.CENTER_HORIZONTAL)}
 override fun onDestroy(){if(::browser.isInitialized)browser.stop();cancel?.stop();request?.cancel();super.onDestroy()}
 private var queryDraft:String?=null
 private var lastResultKey:String?=null
 private var renderedFocusScope=""
 private var renderedPage:LinearLayout?=null
 private val lastFocus=mutableMapOf<String,String>()
 private fun focusScope()=if(screen=="wizard")"wizard:"+config.step else screen
 private fun focusKey(view:View):String=when(view){
  is ListView->"results:list"
  is EditText->"field:"+view.hint
  is TextView->"control:"+(view.contentDescription?:view.text)
  else->""
 }
 private fun saveTvFocus(){
  if(!tvMode())return
  val v=renderedPage?.findFocus()?:return
  if(v is ListView)lastResultKey=(v.selectedItem as? Hit)?.key
  focusKey(v).takeIf{it.isNotEmpty()}?.let{lastFocus[renderedFocusScope]=it}
 }
 private fun restoreTvFocus(scope:String){
  if(!tvMode())return
  val frame=page
  renderedPage=frame;renderedFocusScope=scope
  frame.post{
   if(frame!==page||!frame.isAttachedToWindow)return@post
   val candidates=frame.getFocusables(View.FOCUS_FORWARD).filter{it.isEnabled}
   val saved=lastFocus[scope]
   val target=candidates.firstOrNull{saved!=null&&focusKey(it)==saved}
     ?:frame.findViewWithTag<View>("tv-default")?.takeIf{it.isFocusable&&it.isShown}
     ?:candidates.firstOrNull{it !is EditText}
     ?:candidates.firstOrNull()
   target?.requestFocus()
  }
 }
 private fun render(){
  saveTvFocus()
  syncBrowser()
  rowsView=null;countView=null;importLabel=null;browserLabel=null;beforeNext=null;root.removeAllViews()
  page=column().apply{setPadding(dp(if(tvMode())32 else 18),dp(if(tvMode())22 else 12),dp(if(tvMode())32 else 18),dp(12))}
  root.addView(page,FrameLayout.LayoutParams(minOf(resources.displayMetrics.widthPixels,dp(if(tvMode())1100 else 860)),-1,Gravity.CENTER_HORIZONTAL))
  when(screen){"wizard"->wizard();"settings"->settings();"browser"->browserPage();"data"->dataPage();"results"->results();else->home()}
  restoreTvFocus(focusScope())
 }
 private fun header(title:String,back:Boolean=screen!="home",action:(()->Unit)?=null){
  val row=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
  if(back)row.addView(button(if(tvMode())"Назад" else "‹"){this@MainActivity.back()},LinearLayout.LayoutParams(dp(if(tvMode())112 else 46),dp(if(tvMode())56 else 48)))
  row.addView(text(title,23,bold=true).apply{setPadding(if(back)dp(10)else 0,0,dp(6),0)},LinearLayout.LayoutParams(0,-2,1f))
  action?.let{row.addView(button(if(tvMode())"Настройки" else "⚙",false,it),LinearLayout.LayoutParams(dp(if(tvMode())140 else 48),dp(if(tvMode())56 else 48)))}
  page.addView(row);page.space(12)
 }
 private fun body():LinearLayout {val content=column();val scroll=ScrollView(this).apply{isFillViewport=true;addView(content)};page.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));return content}
 private fun addButton(parent:LinearLayout,label:String,primary:Boolean=false,action:()->Unit){parent.addView(button(label,primary,action),LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(9)})}
 private fun edit(parent:LinearLayout,hint:String,value:String="",secret:Boolean=false):EditText {
  val field=EditText(this).apply{this.hint=hint;setText(value);textSize=16f;isSingleLine=true;inputType=if(secret)InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT;isSaveEnabled=!secret;if(tvMode()){background=surface();setTextColor(INK);setPadding(dp(12),dp(6),dp(12),dp(6));minHeight=dp(54)}}
  parent.addView(field,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)});return field
 }
 private fun watch(field:EditText,change:(String)->Unit){field.addTextChangedListener(object:TextWatcher{override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){};override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){change(s.toString())};override fun afterTextChanged(s:Editable?) {}})}
 private fun check(parent:LinearLayout,title:String,value:Boolean,change:(Boolean)->Unit):CheckBox=CheckBox(this).apply{text=title;isChecked=value;if(tvMode()){background=surface();minHeight=dp(54)};parent.addView(this);setOnCheckedChangeListener{_,v->change(v)}}
 private fun choices(parent:LinearLayout,labels:List<String>,selected:Int,onSelect:(Int)->Unit){val group=RadioGroup(this);labels.forEachIndexed{i,label->group.addView(RadioButton(this).apply{id=View.generateViewId();text=label;tag=i;isChecked=i==selected;if(tvMode()){background=surface();minHeight=dp(54)}})};group.setOnCheckedChangeListener{g,id->(g.findViewById<RadioButton>(id)?.tag as? Int)?.let(onSelect)};parent.addView(group)}
 private fun wizardSteps()=listOf(0,2,3,4,6)
 private fun wizard(){
  val steps=wizardSteps();if(config.step !in steps)config.step=steps.firstOrNull{it>config.step}?:6
  header("JacRed · настройка",false)
  val step=config.step;page.addView(text("Шаг ${steps.indexOf(step)+1} из ${steps.size}",13,true));page.space()
  val content=body()
  when(step){
   0->{content.addView(text("Торренты — в одном поиске",25,bold=true));content.space();content.note("Ищи по названию, коду или ссылке на Кинопоиск/IMDb. Открывай результат в Neon, другом клиенте или добавляй в TorrServer. Плеер и декодеры сюда не включены.");content.note("Сначала выберем источник поиска. Для поиска достаточно адреса сервера; базу на устройство скачивать не нужно.")}
   1->{content.addView(text("Где искать?",22,bold=true));content.space();choices(content,listOf("Онлайн · без базы на телефоне","Локально · по импортированной FileDB"),if(config.mode=="online")0 else 1){config.mode=if(it==0)"online" else "local"};content.note("Онлайн обращается к выбранному серверу. Локальный режим ищет по названиям без сети, после подготовки индекса. Исходная база при переключении сохраняется.")}
   2->{content.addView(text("Доступ к источникам",22,bold=true));content.space();content.note("Если сервер или трекер недоступен из твоей сети, включи свой VPN. Само наличие VPN не гарантирует доступ; без него тоже можно продолжить.");addButton(content,"Открыть настройки VPN"){runCatching{startActivity(Intent(Settings.ACTION_VPN_SETTINGS))}.onFailure{message("Открой VPN в системных настройках Android")}};addButton(content,"Проверить выбранный сервер"){probe()}}
   3->if(config.mode=="online")serverFields(content)else{content.addView(text("Настройка локальной базы",22,bold=true));content.space();content.note("Хранилище: внутренняя папка приложения. Свободно ${bytes(filesDir.usableSpace)}. База и индекс остаются на устройстве.");content.note("Можно импортировать JSON, gzip-JSON, TAR, tar.zst или ZIP с такими файлами. На этом шаге ничего не скачивается: загрузка запускается отдельной кнопкой на следующем экране. После обрыва можно продолжить загрузку, если сервер поддерживает безопасную докачку.");content.note("При проверке 25.11.2026 адрес снимка из установщика отвечал 404. Можно импортировать имеющуюся базу или указать свой совместимый снимок, либо подготовить её позже.");val url=edit(content,"HTTP(S)-адрес снимка FileDB",config.snapshot);watch(url){config.snapshot=it};check(content,"Загрузка только по Wi-Fi",config.wifiOnly){config.wifiOnly=it};addButton(content,"Проверить адрес снимка"){snapshotInfo()}}
   4->sourcesFields(content)
   5->databaseFields(content)
   6->{content.addView(text("Можно начинать",23,bold=true));content.space();content.note(if(config.mode=="online")"Поиск: онлайн\nСервер: ${config.server}\nAPI: ${if(config.jackett)"Jackett" else "JacRed Native"}" else "Поиск: локальная FileDB\n${index.info()?.let{"Индекс готов: ${it.count} записей"}?:"Индекса пока нет. Импортируй базу позже или переключись онлайн на главной."}");content.note("Источники: ${if(config.allSources)"все доступные" else config.trackers.joinToString()}.\nМожно искать онлайн и передавать раздачи в плеер или торрент-клиент. Адрес для ввода названия через браузер появится на главной.")}
  }
  val nav=LinearLayout(this);nav.addView(button("Назад"){previousStep()},LinearLayout.LayoutParams(0,-2,1f).apply{rightMargin=dp(8)})
  nav.addView(button(if(step==6)"Готово" else if(step==5&&index.info()==null)"Пока без базы" else "Далее",true){
   runCatching{beforeNext?.invoke();if(step==4&&!config.allSources)require(config.trackers.isNotEmpty()){ "Выбери источники или включи все" }
    if(step==6){config.done=true;screen="home";render()}else{config.step=wizardSteps().first{it>step};render()}
   }.onFailure{message(it.message?:"Проверь настройки")}
  },LinearLayout.LayoutParams(0,-2,1f));page.addView(nav)
 }
 private fun previousStep(){
  val previous=wizardSteps().lastOrNull{it<config.step}
  if(previous!=null){config.step=previous;render()}else if(config.done){screen="settings";render()}else AlertDialog.Builder(this).setTitle("Выйти из настройки?").setMessage("Пройденные шаги сохранятся.").setPositiveButton("Выйти"){_,_->finish()}.setNegativeButton("Продолжить",null).show()
 }
 private fun back(){when(screen){"wizard"->previousStep();"home"->AlertDialog.Builder(this).setTitle("Выйти из JacRed?").setPositiveButton("Выйти"){_,_->finish()}.setNegativeButton("Остаться",null).show();"form"->{screen=formParent;render()};"data"->{screen=dataParent;render()};"browser"->{screen=browserParent;render()};else->{screen="home";render()}}}
 private fun serverFields(parent:LinearLayout){
  parent.addView(text("Сервер поиска",22,bold=true));parent.space();parent.note("Адрес можно заменить своим JacRed или Jackett. Ключ нужен только если его требует сервер.")
  val url=edit(parent,"https://jac.red",config.server)
  val key=edit(parent,"API-ключ · если нужен",runCatching{secrets.get(config.server)}.getOrDefault(""),true)
  var kind=config.jackett
  choices(parent,listOf("JacRed Native API","Jackett API"),if(kind)1 else 0){kind=it==1}
  val save=check(parent,"Сохранить ключ на устройстве",secrets.saved(config.server)){}
  watch(url){key.setText("");save.isChecked=false}
  parent.space()
  parent.note("Резервный Jackett для Native. Без адреса попробуем Jackett API на том же сервере без ключа Native.")
  val fallback=edit(parent,"Адрес резервного Jackett",config.fallbackJackett)
  val fallbackSlot="jackett-fallback:"+config.fallbackJackett
  val fallbackKey=edit(parent,"Отдельный ключ резервного Jackett",runCatching{secrets.get(fallbackSlot)}.getOrDefault(""),true)
  val fallbackSave=check(parent,"Сохранить ключ резервного Jackett",secrets.saved(fallbackSlot)){}
  watch(fallback){fallbackKey.setText("");fallbackSave.isChecked=false}
  val persist={
   val base=Query.base(url.text.toString())
   val backup=fallback.text.toString().trim().takeIf{it.isNotEmpty()}?.let{Query.base(it)}.orEmpty()
   secrets.put(base,key.text.toString(),save.isChecked)
   if(backup.isNotEmpty())secrets.put("jackett-fallback:"+backup,fallbackKey.text.toString(),fallbackSave.isChecked)
   config.server=base;config.jackett=kind;config.fallbackJackett=backup
  }
  beforeNext=persist
  addButton(parent,"Проверить подключение"){runCatching{persist();probe()}.onFailure{message(it.message?:"Проверь адрес")}}
  if(screen!="wizard")addButton(parent,"Сохранить",true){runCatching{persist();screen=if(formParent=="settings")"settings"else "home";render()}.onFailure{message(it.message?:"Проверь адрес")}}
 }
 private fun sourcesFields(parent:LinearLayout){
  parent.addView(text("Источники",22,bold=true));parent.space()
  parent.note(if(config.mode=="online")"Это фильтр результатов сервера. Он не включает и не перенастраивает парсеры чужого JacRed." else "В локальном режиме это фильтр поиска по индексу. Ни один Android-парсер пока не перенесён; используем готовые данные.")
  val all=check(parent,"Все доступные источники",config.allSources){config.allSources=it}
  val summary=text(if(config.allSources)"Все источники" else config.trackers.joinToString(),14,true);parent.addView(summary)
  addButton(parent,"Выбрать трекеры"){chooseSources(common){all.isChecked=config.allSources;summary.text=if(config.allSources)"Все источники" else config.trackers.joinToString()}}
  if(!config.jackett)addButton(parent,"Прочитать каталог с сервера"){task("Каталог источников",{Api.trackers(config.server,secrets.get(config.server),it)}){names->if(names.isEmpty())message("Сервер вернул пустой каталог")else chooseSources(names){all.isChecked=config.allSources;summary.text=if(config.allSources)"Все источники" else config.trackers.joinToString()}}}
 }
 private fun chooseSources(names:List<String>,done:()->Unit){val selected=if(config.allSources)names.toMutableSet()else config.trackers.toMutableSet();AlertDialog.Builder(this).setTitle("Фильтр трекеров").setMultiChoiceItems(names.toTypedArray(),names.map{it in selected}.toBooleanArray()){_,i,on->if(on)selected+=names[i]else selected-=names[i]}.setPositiveButton("Применить"){_,_->if(selected.isEmpty())message("Выбери хотя бы один источник или нажми «Все»")else{config.trackers=selected;config.allSources=selected.containsAll(names);done()}}.setNeutralButton("Все"){_,_->config.allSources=true;done()}.setNegativeButton("Отмена",null).show()}
 private fun importText(value:ImportStatus):String=value.message+(if(value.bytes>0)"\n${bytes(value.bytes)}${if(value.total>0)" / ${bytes(value.total)}" else ""}" else "")+(if(value.rows>0&&value.busy)" · ${value.rows} записей" else "")
 private fun databaseFields(parent:LinearLayout){
  parent.addView(text("Локальная база · экспериментально",22,bold=true));parent.space();parent.note("Для основного поиска используй онлайн. Этот раздел сохранён для работы с уже имеющимися данными; развитие синхронизации отложено.")
  parent.note(index.info()?.let{"Готово: ${it.count} записей · ${bytes(it.bytes)}\nИмпорт: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.imported))}. Дата импорта не означает свежесть раздач."}?:"База не загружена. Выбери файл FileDB на устройстве или укажи прямую ссылку и нажми «Загрузить / продолжить и подготовить». Автоматическая загрузка не выполняется.")
  parent.note("Поддерживаются JSON, gzip-JSON, TAR / tar.zst и ZIP с шардами или tar.zst. JSON-шард до 32 МиБ, отдельный файл TAR до 256 МиБ, окно Zstandard до 128 МиБ. Профиль задаёт предел обработки, а не гарантированный размер готового индекса. Для полного снимка может потребоваться много места и времени. Отмена сохраняет прежний индекс. После обрыва можно продолжить загрузку, если сервер подтверждает прежнюю версию снимка. Если версия изменилась или сервер не поддерживает безопасную докачку, загрузка начнётся заново. Скачанный полностью снимок после ошибки подготовки сохраняется: повторная подготовка не требует сети.")
  addButton(parent,"Лимиты: ${ImportLimits.labels[config.importProfile]}"){AlertDialog.Builder(this).setTitle("Размер локальной базы").setSingleChoiceItems(ImportLimits.labels,config.importProfile){dialog,which->config.importProfile=which;dialog.dismiss();render()}.setNegativeButton("Назад",null).show()}
  importLabel=text(importText(ImportProgress.state.value),14,true).also{parent.addView(it)};parent.space()
  addButton(parent,"Выбрать файл базы · ZIP / tar.zst / JSON",true){if(ImportProgress.state.value.busy)message("Дождись или отмени текущий импорт")else picker.launch(arrayOf("*/*"))}
  val url=edit(parent,"Адрес совместимого снимка",config.snapshot);watch(url){config.snapshot=it}
  val snapshot=SnapshotCache(this);val saved=snapshot.state(config.snapshot)
  if(saved!=null)parent.note(when{saved.bytes==0L->"Снимок ещё не скачан. Повтори загрузку после восстановления соединения.";saved.complete->"Снимок уже скачан: ${bytes(saved.bytes)}. Следующее нажатие повторит только подготовку индекса. Чтобы проверить новую версию на сервере, сначала удали сохранённую загрузку.";saved.resumable->"Сохранено ${bytes(saved.bytes)}${if(saved.total>0)" из ${bytes(saved.total)}" else ""}. При продолжении проверим версию на сервере.";else->"Сохранено ${bytes(saved.bytes)}, но сервер не предоставил надёжного признака версии. При повторе файл будет скачан заново."})
  else if(snapshot.file.exists())parent.note("На устройстве есть сохранённая загрузка (${bytes(snapshot.file.length())}) для другой ссылки или без сведений о версии. Она не будет приклеена к новому снимку.")
  check(parent,"Загрузка только по Wi-Fi",config.wifiOnly){config.wifiOnly=it}
  addButton(parent,"Сведения о загрузке"){snapshotInfo()}
  addButton(parent,"Загрузить / продолжить и подготовить"){if(config.snapshot.isBlank())message("Укажи прямую ссылку на снимок. Адрес из установщика при проверке 25.11.2026 ответил 404")else AlertDialog.Builder(this).setTitle("Загрузить снимок?").setMessage("Лимит загрузки: ${bytes(ImportLimits.profile(config.importProfile).download)}. Загрузка продолжится с сохранённого места, если сервер подтвердит версию; иначе начнётся заново. Уже скачанный снимок будет подготовлен повторно без сети. Для индекса нужно дополнительное место. При ошибке прежняя база сохранится.").setPositiveButton("Начать / продолжить"){_,_->launchImport(Intent(this,ImportService::class.java).setAction("download").putExtra("url",config.snapshot))}.setNegativeButton("Отмена",null).show()}
  addButton(parent,"Удалить сохранённую загрузку / начать заново"){
   if(ImportProgress.state.value.busy)message("Сначала останови текущую операцию")else AlertDialog.Builder(this).setTitle("Удалить скачанную часть?").setMessage("Удалится только снимок для подготовки. Рабочая база, настройки и избранное сохранятся. Следующая загрузка начнётся с нуля.").setPositiveButton("Удалить"){_,_->runCatching{snapshot.clear()}.onSuccess{render()}.onFailure{message(it.message?:"Не удалось удалить загрузку")}}.setNegativeButton("Отмена",null).show()
  }
  addButton(parent,"Остановить текущую операцию"){if(ImportProgress.state.value.busy)startService(Intent(this,ImportService::class.java).setAction("stop"))else message("Сейчас ничего не загружается")}
  addButton(parent,"Обновить сведения"){render()}
  addButton(parent,"Удалить только локальный индекс"){if(ImportProgress.state.value.busy)message("Сначала останови импорт")else AlertDialog.Builder(this).setTitle("Удалить индекс?").setMessage("Исходная FileDB, избранное и настройки останутся.").setPositiveButton("Удалить"){_,_->index.clear();ImportProgress.state.value=ImportStatus();config.prefs.edit().remove("lastImport").apply();render()}.setNegativeButton("Отмена",null).show()}
 }
 private fun dataPage(){header("Локальная база");databaseFields(body())}
 private fun launchImport(intent:Intent){
  if(ImportProgress.state.value.busy){message("Уже выполняется подготовка базы");return}
  if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){pendingImport=intent;notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)}else startForegroundService(intent)
 }
 private fun home(){
  header("JacRed",false){screen="settings";render()}
  val content=body();val host=runCatching{Uri.parse(config.server).host}.getOrNull().orEmpty()
  content.note("ОНЛАЙН · $host · ${if(config.jackett)"Jackett" else "JacRed"}")
  val wide=tvMode()&&resources.displayMetrics.widthPixels/resources.displayMetrics.density>=760
  val columns=LinearLayout(this).apply{orientation=if(wide)LinearLayout.HORIZONTAL else LinearLayout.VERTICAL}
  val searchBox=column();val controls=column()
  if(wide){searchBox.setPadding(0,0,dp(28),0);columns.addView(searchBox,LinearLayout.LayoutParams(0,-2,3f));columns.addView(controls,LinearLayout.LayoutParams(0,-2,2f))}else{columns.addView(searchBox);columns.addView(controls)}
  content.addView(columns)
  searchBox.addView(text("Что будем искать?",if(tvMode())28 else 24,bold=true))
  val query=edit(searchBox,"Название, код KP/IMDb или ссылка",incoming.ifBlank{queryDraft?:config.lastQuery});queryDraft=query.text.toString();incoming="";watch(query){queryDraft=it};query.imeOptions=EditorInfo.IME_ACTION_SEARCH
  val run={search(query.text.toString())};query.setOnEditorActionListener{_,action,_->if(action==EditorInfo.IME_ACTION_SEARCH){run();true}else false}
  val searchButton=button("Найти торренты",true,run);searchBox.addView(searchButton,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)})
  addButton(searchBox,"Сервер поиска"){formPage("Сервер поиска"){serverFields(it)}}
  searchBox.note("Выбери раздачу в результатах: можно смотреть через плеер или передать торрент-клиенту для скачивания.")
  controls.addView(text("Ввод с телефона",18,bold=true));browserLabel=text(browser.state.value.summary(),if(tvMode())18 else 14,true).also{controls.addView(it)}
  addButton(controls,"Подключить телефон / компьютер"){openBrowserPage()}
  addButton(controls,"Открыть magnet или .torrent"){openTorrentMenu()}
  addButton(controls,"Избранное · ${config.favorites().size}"){lastResultKey=null;batch=Batch(config.favorites());resultTitle="Избранное";resultOrigin="Сохранённые раздачи";screen="results";render()}
  val history=config.history();if(history.isNotEmpty()){content.space();content.addView(text("Последние запросы",18,bold=true));history.take(if(tvMode())5 else 8).forEach{q->addButton(content,q){search(q)}}}
  content.space();content.note("JacRed ${BuildConfig.VERSION_NAME} · ${if(tvMode())"Android TV · OK — выбрать, Назад — вернуться"else "Телефон / планшет"}")
  searchButton.tag="tv-default"
 }
 private fun search(raw:String){runCatching{val q=Query.normalize(raw);queryDraft=q;config.lastQuery=q;config.remember(q)
  val primary=config.server;val manuallyJackett=config.jackett
  val configuredBackup=config.fallbackJackett;val backup=configuredBackup.ifBlank{primary}
  task("Поиск на сервере",{token->
   val retry:jacred.core.SearchFailover.Attempt<Pair<Batch,String>>?=if(manuallyJackett)null else jacred.core.SearchFailover.Attempt{
    val key=if(configuredBackup.isBlank())"" else secrets.get("jackett-fallback:"+configuredBackup)
    Api.search(backup,key,q,true,token) to (Uri.parse(backup).host.orEmpty()+" · Jackett")
   }
   jacred.core.SearchFailover.search(
    {Api.search(primary,secrets.get(primary),q,manuallyJackett,token) to Uri.parse(primary).host.orEmpty()},
    retry,{token.check()}
   )
  },{error->
   AlertDialog.Builder(this).setTitle("Не удалось выполнить поиск").setMessage(error.message?:"Проверь сеть и сервер").setPositiveButton("Повторить"){_,_->search(q)}.setNeutralButton("Сервер"){_,_->formPage("Сервер поиска"){serverFields(it)}}.setNegativeButton("Закрыть",null).show()
  }){result->if(screen!="results")lastResultKey=null;batch=result.first;resultTitle="Результаты";resultOrigin="$q · ${result.second}";screen="results";render()}
 }.onFailure{message(it.message?:"Проверь запрос")}}
 private fun results(){
  header(resultTitle)
  page.addView(text(resultOrigin,13,true));page.space()
  val navigation=LinearLayout(this);navigation.addView(button("Изменить запрос"){screen="home";render()},LinearLayout.LayoutParams(0,-2,1f));if(resultTitle=="Результаты")navigation.addView(button("Повторить поиск"){search(config.lastQuery)},LinearLayout.LayoutParams(0,-2,1f));page.addView(navigation);page.space()
  val controls=LinearLayout(this)
  listOf("Сортировка" to {chooseChecked("Порядок",listOf("По сидам","По размеру","По названию","По дате"),listOf("seeds","size","name","date").indexOf(config.sort)){config.sort=listOf("seeds","size","name","date")[it];updateResults()}},"Качество" to {chooseChecked("Качество",listOf("Любое","480p","720p","1080p","2160p"),listOf(0,480,720,1080,2160).indexOf(config.quality)){config.quality=listOf(0,480,720,1080,2160)[it];updateResults()}},"Трекеры" to {chooseSources(batch.items.map{it.tracker}.distinct().sorted().ifEmpty{common}){updateResults()}}).forEach{(label,action)->controls.addView(button(label,false,action).also{when(label){"Сортировка"->sortButton=it;"Качество"->qualityButton=it;"Трекеры"->trackersButton=it}},LinearLayout.LayoutParams(0,-2,1f).apply{rightMargin=dp(5)})};page.addView(controls)
  countView=text("",13,true).also{page.addView(it)}
  rowsView=ListView(this).apply{divider=null;dividerHeight=0;itemsCanFocus=false;isFocusable=true;setDrawSelectorOnTop(true);selector=android.graphics.drawable.GradientDrawable().apply{setColor(android.graphics.Color.TRANSPARENT);cornerRadius=dp(14).toFloat();setStroke(dp(3),ACCENT)}
   setOnKeyListener{_,key,event->if(key in listOf(KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER)){if(event.action==KeyEvent.ACTION_UP&&!event.isCanceled&&selectedItemPosition>=0)performItemClick(selectedView,selectedItemPosition,selectedItemId);true}else false}
    tag="tv-default"
  };page.addView(rowsView,LinearLayout.LayoutParams(-1,0,1f));updateResults()
 }
 private fun updateResults(){
  val list=rowsView
  val selected=list?.selectedItemPosition?:0
  val previous=(list?.selectedItem as? Hit)?.key ?: lastResultKey
  if(resultTitle=="Избранное")batch=Batch(config.favorites())
  sortButton?.text=mapOf("seeds" to "Сиды ↓","size" to "Размер ↓","name" to "Название","date" to "Дата ↓")[config.sort]?:"Сиды ↓"
  qualityButton?.text=if(config.quality==0)"Любое качество"else "${config.quality}p"
  trackersButton?.text=if(config.allSources)"Все трекеры"else "Трекеры (${config.trackers.size})"
  val shown=ordered(batch.items,config.sort,config.selected,config.quality);countView?.text="${shown.size} результатов${if(batch.limited)" · сервер/индекс ограничен первыми 2000" else ""}${if(shown.isEmpty())" · попробуй другое название или убери фильтры" else ""}"
  rowsView?.adapter=HitRows(this,shown,config.favorites().map{it.key}.toSet())
  rowsView?.setOnItemClickListener{_,_,i,_->actions(shown[i])};rowsView?.setOnItemLongClickListener{_,_,i,_->config.favorite(shown[i]);updateResults();true}
  list?.isFocusable=shown.isNotEmpty()
  if(tvMode()&&shown.isNotEmpty()&&list!=null)list.post{
   if(rowsView===list)list.setSelection(shown.indexOfFirst{it.key==previous}.takeIf{it>=0}?:selected.coerceIn(0,shown.lastIndex))
  }
  if(tvMode()&&shown.isEmpty()&&list?.hasFocus()==true)sortButton?.requestFocus()
 }
 private fun actions(hit:Hit){
  val entries=mutableListOf<Pair<String,()->Unit>>()
  if(TransferPolicy.magnet(hit.link)){
   entries+="Выбрать приложение · magnet" to {chooser(Intent(Intent.ACTION_VIEW,Uri.parse(hit.link)),"Плеер или торрент-клиент")}
   entries+="Открыть в Neon Player" to {send(hit,true)}
   entries+="Поделиться magnet" to {send(hit,false)}
  }
  val torrent=hit.torrent.ifBlank{hit.link.takeIf{it.startsWith("http://")||it.startsWith("https://")}.orEmpty()}
  if(torrent.isNotEmpty()){
   entries+="Скачать .torrent и выбрать приложение" to {fetchTorrent(torrent,hit.title){file->chooser(transfer.fileIntent(file,hit.title),"Открыть файл .torrent")}}
   entries+="Сохранить файл .torrent…" to {fetchTorrent(torrent,hit.title){file->saveTorrent(file,hit.title)}}
   entries+="Поделиться файлом .torrent" to {fetchTorrent(torrent,hit.title){file->chooser(transfer.fileIntent(file,hit.title,true),"Передать файл .torrent")}}
  }
  if(Query.transferable(hit.link))entries+="Добавить в TorrServer" to {task("Добавляем в TorrServer",{TorrServer.add(config.torr,hit,config.torrUser,secrets.get("torr:"+config.torr+":"+config.torrUser),it)}){message("Раздача добавлена в TorrServer")}}
  if(Query.transferable(hit.page))entries+="Страница источника" to {chooser(Intent(Intent.ACTION_VIEW,Uri.parse(hit.page)),"Открыть страницу источника")}
  entries+=(if(config.favorites().any{it.key==hit.key})"Убрать из избранного" else "В избранное") to {config.favorite(hit);updateResults()}
  choose(hit.title,entries.map{it.first}){entries[it].second()}
 }
 private fun chooser(intent:Intent,title:String){runCatching{startActivity(Intent.createChooser(intent,title).apply{if(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION!=0)addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)})}.onFailure{message("Нет подходящего приложения. Установи торрент-клиент или плеер, принимающий этот тип раздачи")}}
 private fun send(hit:Hit,neon:Boolean){val intent=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,hit.link);if(neon)intent.setPackage("app.neon.player");runCatching{if(neon)startActivity(intent)else chooser(intent,"Поделиться magnet")}.onFailure{message("Neon Player не установлен или не поддерживает эту передачу")}}
 private fun fetchTorrent(url:String,title:String,done:(File)->Unit){task("Получаем файл .torrent",{token->transfer.fetch(url,config.server,secrets.get(config.server),token)},done=done)}
 private fun saveTorrent(file:File,title:String){pendingTorrent=file;pendingTitle=title;runCatching{saveTorrent.launch(TransferPolicy.displayName(title))}.onFailure{pendingTorrent=null;message("Системное окно сохранения недоступно. Используй «Выбрать приложение» или «Поделиться файлом»")}}
 private fun fileActions(file:File,title:String){choose(title,listOf("Выбрать приложение","Поделиться файлом .torrent","Сохранить файл .torrent…")){when(it){0->chooser(transfer.fileIntent(file,title),"Открыть файл .torrent");1->chooser(transfer.fileIntent(file,title,true),"Передать файл .torrent");else->saveTorrent(file,title)}}}
 private fun importTorrent(uri:Uri){task("Открываем .torrent",{transfer.import(uri,it)}){file->fileActions(file,"Раздача")}}
 private fun openTorrentMenu(){choose("Открыть раздачу",listOf("Выбрать файл .torrent","Вставить magnet")){if(it==0)runCatching{torrentPicker.launch(arrayOf("application/x-bittorrent","application/octet-stream"))}.onFailure{message("На устройстве нет системного выбора файлов")}
  else{val field=EditText(this).apply{hint="magnet:?xt=…";isSingleLine=true};AlertDialog.Builder(this).setTitle("Magnet-ссылка").setView(field).setPositiveButton("Открыть"){_,_->val value=field.text.toString().trim();if(TransferPolicy.magnet(value))actions(Hit("Раздача",value,"Внешняя ссылка"))else message("Нужна корректная magnet-ссылка BitTorrent")}.setNegativeButton("Назад",null).show()}}
 }
 private fun handleIncoming(value:Intent){
  handledIntent=true
  if(value.action==Intent.ACTION_MAIN)return
  cancel?.stop();request?.cancel()
  val data=value.data;val text=value.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
  @Suppress("DEPRECATION") val stream=if(Build.VERSION.SDK_INT>=33)value.getParcelableExtra(Intent.EXTRA_STREAM,Uri::class.java)else value.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
  val magnet=data?.toString()?.takeIf{it.startsWith("magnet:")}?:text.takeIf{it.startsWith("magnet:")}
  if(magnet!=null){if(TransferPolicy.magnet(magnet))actions(Hit("Внешняя раздача",magnet,"Передано в JacRed"))else message("Некорректная magnet-ссылка");return}
  val file=stream?:data
  if(file?.scheme=="content"&&(value.type=="application/x-bittorrent"||file.path.orEmpty().endsWith(".torrent",true))){importTorrent(file);return}
  if(file!=null&&file.scheme in listOf("http","https")&&value.type=="application/x-bittorrent"){fetchTorrent(file.toString(),"Раздача"){fileActions(it,"Раздача")};return}
  if(file?.scheme=="file"&&value.type=="application/x-bittorrent"){message("Выбери .torrent через кнопку «Открыть magnet или .torrent», чтобы Android дал доступ к файлу");return}
  if(text.isNotEmpty()){incoming=text;screen=if(config.done)"home"else "wizard";render()}
 }
 private fun settings(){
  header("Настройки");val content=body()
  content.note("Онлайн-поиск · ${Uri.parse(config.server).host}")
  addButton(content,"Интерфейс: ${when(config.interfaceMode){"tv"->"Android TV";"phone"->"Телефон / планшет";else->"Автоматически"}}"){chooseChecked("Интерфейс",listOf("Автоматически","Android TV · пульт","Телефон / планшет"),listOf("auto","tv","phone").indexOf(config.interfaceMode)){config.interfaceMode=listOf("auto","tv","phone")[it];render()}}
  addButton(content,"Сервер поиска и API-ключ"){formPage("Сервер"){serverFields(it)}}
  addButton(content,"Трекеры и фильтры"){formPage("Источники"){sourcesFields(it)}}
  addButton(content,"Подключение TorrServer"){torrSettings()}
  addButton(content,"Ввод через браузер"){openBrowserPage()}
  addButton(content,"Пройти мастер заново"){config.step=0;screen="wizard";render()}
  addButton(content,"Очистить сохранённые ключи и пароли"){AlertDialog.Builder(this).setTitle("Удалить сохранённые входы?").setPositiveButton("Удалить"){_,_->secrets.clear();message("Ключи и пароли удалены")}.setNegativeButton("Отмена",null).show()}
  addButton(content,"Очистить временные .torrent · ${bytes(transfer.bytes())}"){runCatching{transfer.clear()}.onSuccess{render()}.onFailure{message("Не удалось очистить папку передачи")}}
  addButton(content,"Дополнительно · локальная база"){dataParent="settings";screen="data";render()}
  addButton(content,"О приложении"){message("JacRed Android ${BuildConfig.VERSION_NAME}\nСамостоятельный Android-клиент и совместимый локальный индекс, без .NET-сервера и mpv. Не является официальным приложением upstream JacRed.\n\nFileDB/API изучены на commit 5680a312546f. Источник: github.com/jacred-fdb/jacred (AGPL-3.0). Чтение tar.zst — с 0.1.1, безопасная докачка снимка — с 0.1.2. Онлайн-поиск, передача magnet и файлов .torrent, интерфейс для пульта. Развитие локальной базы и парсеров отложено. Данные и избранное хранятся локально, сохранённые секреты — в Android Keystore.")}
 }
 private fun openBrowserPage(){browserParent=if(screen=="settings")"settings"else "home";screen="browser";render()}
 private fun browserPage(){
  header("Ввод через браузер");val content=body()
  content.note("Чтобы не набирать название пультом, открой адрес ниже в браузере телефона или компьютера. Оба устройства должны быть в одной домашней сети. JacRed оставь открытым.")
  check(content,"Включать при запуске JacRed",config.browserInput){config.browserInput=it;syncBrowser();browserLabel?.text=browser.state.value.summary()}
  browserLabel=text(browser.state.value.summary(),22,bold=true).apply{typeface=android.graphics.Typeface.MONOSPACE}.also{content.addView(it)}
  content.space();content.note("1. Открой адрес в браузере другого устройства.\n2. Введи шестизначный код с этого экрана.\n3. Напиши название и нажми «Найти на устройстве» либо «Только вставить название». Результаты появятся в JacRed.")
  addButton(content,"Обновить подключение и код"){if(config.browserInput&&visible)browser.restart()else message("Сначала включи ввод через браузер")}
  addButton(content,"Скопировать адрес"){val url=browser.state.value.url;if(url.isBlank())message("Адрес появится после подключения к домашней сети")else{getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("JacRed",url));android.widget.Toast.makeText(this,"Адрес скопирован",android.widget.Toast.LENGTH_SHORT).show()}}
  content.note("Страница передаёт только поисковый запрос. Работает, пока JacRed открыт; при сворачивании подключение закрывается. Код меняется при новом подключении. Если связь не устанавливается, проверь, что Wi-Fi не гостевой и в роутере не включена изоляция устройств.")
 }
 private fun formPage(title:String,build:(LinearLayout)->Unit){saveTvFocus();formParent=if(screen in setOf("settings","results","data","browser"))screen else "home";screen="form";root.removeAllViews();page=column().apply{setPadding(dp(if(tvMode())32 else 18),dp(if(tvMode())22 else 12),dp(if(tvMode())32 else 18),dp(12))};root.addView(page,FrameLayout.LayoutParams(minOf(resources.displayMetrics.widthPixels,dp(if(tvMode())1100 else 860)),-1,Gravity.CENTER_HORIZONTAL));header(title);build(body());restoreTvFocus("form:"+title)}
 private fun torrSettings(){formPage("TorrServer"){content->
  val url=edit(content,"http://сервер:8090",config.torr);val user=edit(content,"Логин, если нужен",config.torrUser);val secretKey="torr:"+config.torr+":"+config.torrUser
  val pass=edit(content,"Пароль",runCatching{secrets.get(secretKey)}.getOrDefault(""),true);val save=check(content,"Сохранить пароль",secrets.saved(secretKey)){}
  watch(url){pass.setText("");save.isChecked=false};watch(user){pass.setText("");save.isChecked=false}
  addButton(content,"Сохранить",true){runCatching{val base=Query.base(url.text.toString());config.torr=base;config.torrUser=user.text.toString();secrets.put("torr:$base:${config.torrUser}",pass.text.toString(),save.isChecked);screen="settings";render()}.onFailure{message(it.message?:"Проверь адрес")}}
 }}
 private fun snapshotInfo(){if(config.snapshot.isBlank())message("Официальный URL из установщика: https://sync.jacred.stream/latest.tar.zst.zip — при проверке 25.11.2026 ответил 404. Укажи свой ZIP / tar.zst / JSON / gzip или импортируй файл. Размер неизвестен до ответа сервера.")else task("Сведения о снимке",{Api.snapshotSize(config.snapshot,it)}){size->message("Размер загрузки: ${bytes(size)}\nСвободно: ${bytes(filesDir.usableSpace)}\nЛимит загрузки: ${bytes(ImportLimits.profile(config.importProfile).download)}; после подготовки индекс занимает дополнительное место, его размер заранее неизвестен. При обрыве сохранится скачанная часть; докачка зависит от поддержки Range и подтверждения версии сервером. Поддерживаются raw tar.zst и ZIP с tar.zst; окно распаковки до 128 МиБ.")}}
 private fun probe(){task("Проверяем доступ",{Api.probe(config.server,secrets.get(config.server),config.jackett,it)}){message(it)}}
 private fun <T> task(title:String,block:(Cancel)->T,failed:((Exception)->Unit)?=null,done:(T)->Unit){
  cancel?.stop();request?.cancel();val token=Cancel();cancel=token
  val dialog=AlertDialog.Builder(this).setTitle(title).setMessage("Подождите…").setNegativeButton("Отмена",null).create()
  val job=lifecycleScope.launch(start=CoroutineStart.LAZY){try{val value=withContext(Dispatchers.IO){block(token)};if(!isFinishing&&!token.stopped)done(value)}catch(e:CancellationException){throw e}catch(e:Exception){if(!token.stopped){if(failed!=null)failed(e)else message(e.message?:"Не удалось выполнить запрос")}}finally{dialog.dismiss();if(cancel===token)cancel=null}}
  dialog.setOnCancelListener{token.stop();job.cancel()};dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener{token.stop();job.cancel();dialog.dismiss()}};request=job;dialog.show();job.start()
 }
 private fun chooseChecked(title:String,items:List<String>,selected:Int,pick:(Int)->Unit){AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(items.toTypedArray(),selected){dialog,i->dialog.dismiss();pick(i)}.setNegativeButton("Назад",null).show()}
 private fun choose(title:String,items:List<String>,pick:(Int)->Unit){AlertDialog.Builder(this).setTitle(title).setItems(items.toTypedArray()){_,i->pick(i)}.setNegativeButton("Закрыть",null).show()}
 private fun message(value:String){if(!isFinishing)AlertDialog.Builder(this).setTitle("JacRed").setMessage(value).setPositiveButton("Понятно",null).show()}
}
