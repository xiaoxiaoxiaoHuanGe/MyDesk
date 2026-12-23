package app.mydesk.android

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.util.AtomicFile
import android.util.Base64
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom

private const val VOICE_PROOF="app.mydesk.android.extra.VOICE_LAUNCH"
private const val VOICE_ID="assistant_voice"

// MainActivity is exported. Only the immutable widget action or launcher shortcut receives this per-install capability.
// Do not put it in shortcut metadata, the intent URI, saved settings, logs or account backups.
@Synchronized private fun voiceKey(context:Context,create:Boolean):ByteArray? {
    val store=AtomicFile(context.noBackupFilesDir.resolve("voice-launch-key"))
    val existing=try {
        store.readFully()
    } catch(_:FileNotFoundException) {
        null
    }
    if(existing?.size==32) return existing
    if(!create) return null
    val key=ByteArray(32).also {SecureRandom().nextBytes(it)}
    val output=store.startWrite()
    try {
        output.write(key)
        store.finishWrite(output)
    } catch(failure:IOException) {
        store.failWrite(output)
        throw failure
    }
    return key
}

internal fun attachVoiceProof(context:Context,intent:Intent) {
    runCatching {voiceKey(context,create=true)}.getOrNull()?.let {
        intent.putExtra(VOICE_PROOF,Base64.encodeToString(it,Base64.NO_WRAP))
    }
}

internal fun isTrustedVoiceShortcut(context:Context,intent:Intent):Boolean {
    if(desktopAction(intent)!="voice" || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY!=0) return false
    return try {
        val submitted=intent.getStringExtra(VOICE_PROOF)?.takeIf {it.length==44} ?: return false
        val expected=voiceKey(context,create=false) ?: return false
        MessageDigest.isEqual(expected,Base64.decode(submitted,Base64.NO_WRAP))
    } catch(_:IOException) {
        false
    } catch(_:RuntimeException) {
        // Intent extras supplied by another app can be malformed.
        false
    }
}

internal fun installVoiceShortcut(context:Context) {
    try {
        val manager=context.getSystemService(ShortcutManager::class.java) ?: return
        val existing=manager.dynamicShortcuts.firstOrNull {it.id==VOICE_ID}
        if(existing?.isEnabled==true && existing.intent?.let {isTrustedVoiceShortcut(context,it)}==true) return
        val key=voiceKey(context,create=true) ?: return
        val activity=ComponentName(context,MainActivity::class.java)
        val intent=Intent("app.mydesk.android.desktop.voice").apply {
            component=activity
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(VOICE_PROOF,Base64.encodeToString(key,Base64.NO_WRAP))
        }
        val shortcut=ShortcutInfo.Builder(context,VOICE_ID)
            .setActivity(activity)
            .setIcon(Icon.createWithResource(context,R.drawable.shortcut_voice))
            .setShortLabel(context.getString(R.string.shortcut_voice))
            .setRank(0)
            .setIntent(intent)
            .build()
        manager.addDynamicShortcuts(listOf(shortcut))
    } catch(_:IOException) {
        // No automatic recording without a durable key. The next process start retries.
    } catch(_:RuntimeException) {
        // Launchers can decline dynamic shortcuts or be unavailable before user unlock.
    }
}
