package io.github.ccch1mneyyy.dsh_app.chatconsole

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns

/** One file the person picked for the message. */
class PickedFile(val name: String, val mime: String, val bytes: ByteArray)

/**
 * Photo, video and file picking from an overlay window. An overlay service cannot call
 * startActivityForResult, so a transparent [ChatConsolePickActivity] owns the request and
 * hands the bytes back through [ChatConsoleAttach.listener].
 */
object ChatConsoleAttach {
    const val MODE_PHOTO = "photo"
    const val MODE_VIDEO = "video"
    const val MODE_FILE = "file"
    const val MAX_BYTES = 24 * 1024 * 1024

    @Volatile
    var listener: ((PickedFile) -> Unit)? = null

    fun launch(context: Context, mode: String) {
        val i = Intent(context, ChatConsolePickActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(ChatConsolePickActivity.EXTRA_MODE, mode)
        try {
            context.startActivity(i)
        } catch (_: Exception) {
            listener = null
        }
    }

    internal fun pickerIntent(mode: String): Intent = when (mode) {
        MODE_PHOTO ->
            if (Build.VERSION.SDK_INT >= 33) {
                Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
            } else {
                Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
            }
        MODE_VIDEO -> Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("video/*")
        else -> Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
    }
}

/**
 * Invisible request owner: no UI, no history entry, finishes as soon as the result is read.
 * `android:theme="@android:style/Theme.Translucent.NoTitleBar"` in the manifest.
 */
class ChatConsolePickActivity : Activity() {
    private val io = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            finish()
            return
        }
        val mode = intent?.getStringExtra(EXTRA_MODE) ?: ChatConsoleAttach.MODE_FILE
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(ChatConsoleAttach.pickerIntent(mode), REQ)
        } catch (_: Exception) {
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ || resultCode != RESULT_OK) {
            finish()
            return
        }
        val uri: Uri = data?.data ?: (data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri) ?: run {
            finish()
            return
        }
        val resolver = applicationContext.contentResolver
        Thread {
            var name = "attachment"
            var mime = resolver.getType(uri) ?: "application/octet-stream"
            var bytes: ByteArray? = null
            try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0)?.let { name = it }
                }
                val size = resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
                }
                if (size == null || size <= ChatConsoleAttach.MAX_BYTES) {
                    bytes = resolver.openInputStream(uri)?.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(64 * 1024)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > ChatConsoleAttach.MAX_BYTES) {
                                out.reset()
                                break
                            }
                            out.write(buf, 0, n)
                        }
                        if (total == 0 || total > ChatConsoleAttach.MAX_BYTES) null else out.toByteArray()
                    }
                }
            } catch (_: Exception) {
                bytes = null
            }
            val picked = bytes?.let { PickedFile(name, mime, it) }
            io.post {
                if (picked != null) ChatConsoleAttach.listener?.invoke(picked)
                finish()
            }
        }.start()
    }

    companion object {
        const val EXTRA_MODE = "mode"
        private const val REQ = 4711
    }
}
