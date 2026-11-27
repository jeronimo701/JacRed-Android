package jacred.app

import android.net.Uri
import androidx.core.content.FileProvider

class TorrentProvider:FileProvider(){
 override fun getType(uri:Uri):String="application/x-bittorrent"
}
