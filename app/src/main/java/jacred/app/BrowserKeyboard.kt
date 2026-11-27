package jacred.app

import android.content.Context
import android.net.*
import android.os.Handler
import android.os.Looper
import jacred.core.RemoteInputServer
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.Inet4Address
import java.io.IOException

class BrowserKeyboard(context:Context,private val receive:(String,Boolean)->Unit){
 data class State(val url:String="",val code:String="",val message:String="Ввод через браузер выключен"){
  fun summary()=if(url.isEmpty())message else "$url\nКод подключения: $code"
 }
 val state=MutableStateFlow(State())
 private val manager=context.getSystemService(ConnectivityManager::class.java)
 private val handler=Handler(Looper.getMainLooper())
 private var server:RemoteInputServer?=null
 @Volatile private var active=false
 private var registered=false
 private var bound=""
 private val callback=object:ConnectivityManager.NetworkCallback(){
  override fun onAvailable(network:Network){update()}
  override fun onLost(network:Network){update()}
  override fun onLinkPropertiesChanged(network:Network,properties:LinkProperties){update()}
 }
 private fun update(){handler.post{if(active)refresh()}}
 fun start(){
  if(active)return;active=true
  if(!registered)runCatching{manager.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build(),callback);registered=true}
  refresh()
 }
 fun stop(){
  active=false;closeServer()
  if(registered){runCatching{manager.unregisterNetworkCallback(callback)};registered=false}
  state.value=State()
 }
 fun restart(){stop();start()}
 private fun closeServer(){runCatching{server?.close()};server=null;bound=""}
 private fun refresh(){
  if(!active)return
  val selected=runCatching{
   manager.allNetworks.sortedBy{if(it==manager.activeNetwork)0 else 1}.firstNotNullOfOrNull{network->
    val capabilities=manager.getNetworkCapabilities(network)
    if(capabilities==null||(!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)&&!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)))null
    else manager.getLinkProperties(network)?.linkAddresses?.firstOrNull{it.address is Inet4Address&&it.address.isSiteLocalAddress}?.address?.let{network.networkHandle.toString() to it}
   }
  }.getOrNull()
  if(selected==null){closeServer();state.value=State(message="Подключи устройство к домашнему Wi-Fi или Ethernet. Нужен локальный IPv4-адрес.");return}
  val key=selected.first+":"+selected.second.hostAddress
  if(bound==key&&server?.isOpen==true)return
  closeServer()
  try{
   val created=RemoteInputServer(selected.second,9118){query,search->
    if(!active)throw IOException("Application is not visible")
    receive(query,search)
   }
   server=created;bound=key;state.value=State(created.url(),created.code())
  }catch(error:Exception){state.value=State(message="Не удалось открыть ввод через браузер. Проверь локальную сеть и разрешения, затем обнови подключение.")}
 }
}
