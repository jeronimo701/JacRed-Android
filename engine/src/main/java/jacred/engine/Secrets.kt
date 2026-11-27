package jacred.engine

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Adapted from Neon's own Keystore storage. Each server has a separate credential. */
class Secrets(context:Context){
    private val prefs=context.getSharedPreferences("secrets",Context.MODE_PRIVATE)
    companion object{private val memory=java.util.concurrent.ConcurrentHashMap<String,String>()}
    private fun id(server:String)=MessageDigest.getInstance("SHA-256").digest(server.toByteArray()).joinToString(""){"%02x".format(it)}
    private fun key():SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey("jacred-api-v1",null)as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{init(KeyGenParameterSpec.Builder("jacred-api-v1",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())}.generateKey()
    }
    fun saved(server:String)=prefs.contains(id(server))
    fun put(server:String,value:String,save:Boolean){
        val id=id(server);memory[id]=value
        if(!save||value.isBlank()){prefs.edit().remove(id).apply();return}
        val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key())
        prefs.edit().putString(id,Base64.encodeToString(cipher.iv+cipher.doFinal(value.toByteArray()),Base64.NO_WRAP)).apply()
    }
    fun get(server:String):String{
        val id=id(server);memory[id]?.let{return it}
        val raw=prefs.getString(id,null)?:return ""
        return runCatching{val bytes=Base64.decode(raw,Base64.NO_WRAP);require(bytes.size>=28);val cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes.copyOfRange(0,12)));String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),Charsets.UTF_8)}.getOrElse{throw IllegalStateException("Ключ недоступен после смены защиты устройства. Введи его заново")}
    }
    fun clear(){memory.clear();prefs.edit().clear().apply()}
}
