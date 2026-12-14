package local.nestling

import android.content.Context
import android.security.keystore.*
import android.util.Base64
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import nestling.Mode

class Local(context:Context) {
    private val prefs=context.getSharedPreferences("nestling",Context.MODE_PRIVATE)
    private val alias="nestling-pair"
    private fun key():SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        return store.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun save(host:String,code:String){
        require(validHost(host)&&code.matches(Regex("[0-9]{16}")))
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        val bytes=cipher.iv+cipher.doFinal("$host $code".toByteArray())
        prefs.edit().putString("pair",Base64.encodeToString(bytes,Base64.NO_WRAP)).apply()
    }
    fun pair():List<String>? = runCatching {
        val bytes=Base64.decode(prefs.getString("pair",null)?:return null,Base64.NO_WRAP)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        String(cipher.doFinal(bytes,12,bytes.size-12)).split(" ")
    }.getOrNull()
    fun forget(){prefs.edit().remove("pair").apply()}
    fun read()=with(prefs){Options(getString("name","Nursery")!!,Mode.valueOf(getString("mode","ALWAYS")!!),
        getFloat("gain",.63f),getBoolean("bg",true),getBoolean("awake",false),getFloat("sense",.5f),
        getBoolean("loss",true),getBoolean("frozen",true),getFloat("alert",.63f))}
    fun update(o:Options){
        prefs.edit().putString("name",o.name).putString("mode",o.mode.name).putFloat("gain",o.gain)
            .putBoolean("bg",o.background).putBoolean("awake",o.awake).putFloat("sense",o.sensitivity)
            .putBoolean("loss",o.loss).putBoolean("frozen",o.frozen).putFloat("alert",o.alert).apply()
    }
}
