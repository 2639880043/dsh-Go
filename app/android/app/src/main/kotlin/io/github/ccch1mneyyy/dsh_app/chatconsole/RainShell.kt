package io.github.ccch1mneyyy.dsh_app.chatconsole

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * A local Linux sandbox for the floating console, built the same way RainShell
 * (dev.rain.shell, base.apk) does it: an Alpine rootfs unpacked from the APK's
 * assets, entered through a statically packed PRoot (`libproot.so`) so the
 * sandbox runs unprivileged, with `--link2symlink` so hardlinks survive on
 * Android's filesystem.
 *
 * Everything here is deliberately dependency free (android.jar + java.io) so
 * the chatconsole package keeps compiling without the Flutter engine.
 */
object RainShell {
    private const val ROOT = "rain"
    private const val OUT_LIMIT = 512 * 1024
    private const val DEFAULT_TIMEOUT_MS = 120_000L

    private fun rootDir(ctx: Context) = File(ctx.filesDir, ROOT)
    private fun binDir(ctx: Context) = File(rootDir(ctx), "bin")
    private fun rootfs(ctx: Context) = File(rootDir(ctx), "rootfs")
    private fun workspace(ctx: Context) = File(rootDir(ctx), "workspace")
    private fun tmpDir(ctx: Context) = File(rootDir(ctx), "tmp")
    private fun proot(ctx: Context) = File(binDir(ctx), "libproot.so")

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences("dsh_chat_console", Context.MODE_PRIVATE)

    /* ------------------------------ config ------------------------------ */

    fun config(ctx: Context): Map<String, Any?> {
        val p = prefs(ctx)
        return mapOf(
            "endpoint" to (p.getString("rain_endpoint", "") ?: ""),
            "model" to (p.getString("rain_model", "") ?: ""),
            "key" to (p.getString("rain_key", "") ?: ""),
            "hasKey" to ((p.getString("rain_key", "") ?: "").isNotEmpty()),
            "installed" to (proot(ctx).exists() && File(rootfs(ctx), "bin/sh").exists()),
            "busy" to busy,
            "root" to (File("/system/bin/su").exists() || File("/system/xbin/su").exists()),
        )
    }

    fun saveConfig(ctx: Context, args: Map<*, *>) {
        val p = prefs(ctx).edit()
        (args["endpoint"] as? String)?.let { p.putString("rain_endpoint", it.trim()) }
        (args["model"] as? String)?.let { p.putString("rain_model", it.trim()) }
        (args["key"] as? String)?.let { if (it.isNotBlank()) p.putString("rain_key", it.trim()) }
        p.apply()
    }

    /* ------------------------------ install ----------------------------- */

    @Volatile
    private var busy = false

    /** Unpacks Alpine + the PRoot binaries out of the APK. Idempotent. */
    @Synchronized
    fun install(ctx: Context): Map<String, Any?> {
        val assets = ctx.assets
        val bin = binDir(ctx).also { it.mkdirs() }
        val rootfs = rootfs(ctx).also { it.mkdirs() }
        workspace(ctx).mkdirs()
        tmpDir(ctx).mkdirs()

        for (name in listOf("libproot.so", "libproot-loader.so")) {
            val out = File(bin, name)
            if (!out.exists() || out.length() == 0L) {
                assets.open("rain/$name").use { input ->
                    FileOutputStream(out).use { output -> input.copyTo(output) }
                }
            }
            out.setExecutable(true, false)
        }

        val marker = File(rootfs, "bin/sh")
        if (!marker.exists()) {
            val tar = File(rootDir(ctx), "alpine.tar.gz")
            if (!tar.exists() || tar.length() == 0L) {
                assets.open("rain/alpine.tar.gz").use { input ->
                    FileOutputStream(tar).use { output -> input.copyTo(output) }
                }
            }
            val proc = ProcessBuilder(
                "/system/bin/tar", "-xzf", tar.absolutePath, "-C", rootfs.absolutePath,
            ).redirectErrorStream(true).start()
            val log = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            if (code != 0 || !marker.exists()) {
                return mapOf("ok" to false, "error" to "tar exit=$code ${log.take(200)}")
            }
        }

        File(rootfs, "etc").mkdirs()
        File(rootfs, "etc/resolv.conf").writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
        File(rootfs, "root").mkdirs()
        File(rootfs, "workspace").mkdirs()
        return mapOf("ok" to true, "installed" to true)
    }

    /* ------------------------------- exec ------------------------------- */

    /** Runs [command] inside the Alpine rootfs; returns exit code and merged output. */
    fun exec(ctx: Context, command: String, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Map<String, Any?> {
        if (command.isBlank()) return mapOf("exit" to -1, "output" to "空命令")
        if (command.length > 8192) return mapOf("exit" to -1, "output" to "命令过长")
        if (!proot(ctx).exists() || !File(rootfs(ctx), "bin/sh").exists()) {
            return mapOf("exit" to -1, "output" to "先安装 Linux 环境（设置里点安装）")
        }
        if (busy) return mapOf("exit" to -1, "output" to "命令运行中")
        busy = true
        try {
            val bin = binDir(ctx)
            val argv = listOf(
                proot(ctx).absolutePath,
                "--link2symlink",
                "-0",
                "-r", rootfs(ctx).absolutePath,
                "-b", "/dev",
                "-b", "/proc",
                "-b", "/sys",
                "-b", "${workspace(ctx).absolutePath}:/workspace",
                "-w", "/root",
                "/usr/bin/env", "-i",
                "HOME=/root",
                "TERM=xterm",
                "LANG=C.UTF-8",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "/bin/sh", "-lc", command,
            )
            val pb = ProcessBuilder(argv)
            pb.redirectErrorStream(true)
            pb.environment().apply {
                put("LD_LIBRARY_PATH", bin.absolutePath)
                put("PROOT_TMP_DIR", tmpDir(ctx).absolutePath)
                put("PROOT_NO_SECCOMP", "1")
            }
            val proc = pb.start()
            val buf = StringBuilder()
            val reader = Thread {
                try {
                    proc.inputStream.bufferedReader().use { r ->
                        val chunk = CharArray(4096)
                        while (true) {
                            val n = r.read(chunk)
                            if (n <= 0) break
                            synchronized(buf) {
                                if (buf.length < OUT_LIMIT) buf.append(chunk, 0, n)
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
            reader.isDaemon = true
            reader.start()
            val done = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!done) {
                proc.destroy()
                proc.waitFor(2, TimeUnit.SECONDS)
                proc.destroyForcibly()
                reader.join(500)
                return mapOf("exit" to -2, "output" to (synchronized(buf) { buf.toString() } + "\n[超时]"))
            }
            reader.join(1000)
            val out = synchronized(buf) { buf.toString() }
            val clipped = if (out.length > OUT_LIMIT) out.take(OUT_LIMIT) + "\n[输出截断]" else out
            return mapOf("exit" to proc.exitValue(), "output" to clipped)
        } catch (e: Exception) {
            return mapOf("exit" to -1, "output" to "启动失败: ${e.message}")
        } finally {
            busy = false
        }
    }

    /* --------------------------- workspace files ------------------------ */

    private fun safe(ctx: Context, rel: String): File? {
        val ws = workspace(ctx)
        val target = if (rel.startsWith("/")) File(rel) else File(ws, rel)
        return try {
            val canon = target.canonicalFile
            val rootCanon = ws.canonicalFile
            if (canon.path == rootCanon.path || canon.path.startsWith(rootCanon.path + File.separator)) canon else null
        } catch (_: Exception) {
            null
        }
    }

    fun listFiles(ctx: Context, rel: String): Map<String, Any?> {
        workspace(ctx).mkdirs()
        val dir = safe(ctx, rel.ifBlank { "" }) ?: return mapOf("error" to "不是可读目录")
        if (!dir.isDirectory) return mapOf("error" to "不是可读目录")
        val names = dir.listFiles()?.sortedBy { it.name }?.map {
            (if (it.isDirectory) "[目录] " else "${it.length()} ") + it.name
        } ?: emptyList()
        return mapOf("output" to if (names.isEmpty()) "(空)" else names.joinToString("\n"))
    }

    fun readFile(ctx: Context, rel: String): Map<String, Any?> {
        val f = safe(ctx, rel) ?: return mapOf("error" to "路径越界")
        if (!f.isFile) return mapOf("error" to "文件不存在")
        if (f.length() > 1_000_000L) return mapOf("error" to "文件过大")
        return mapOf("output" to f.readText())
    }

    fun writeFile(ctx: Context, rel: String, text: String): Map<String, Any?> {
        if (text.length > 65536) return mapOf("error" to "单次写入上限 64 Ki 字符")
        val f = safe(ctx, rel) ?: return mapOf("error" to "路径越界")
        return try {
            f.parentFile?.mkdirs()
            f.writeText(text)
            mapOf("output" to "已写入 ${f.absolutePath} (${text.length} 字符)")
        } catch (e: Exception) {
            mapOf("error" to "保存失败: ${e.message}")
        }
    }

    /* ------------------------------ channel ----------------------------- */

    /** Dart → here, mirroring [ChatConsoleNative]'s dispatch style. */
    fun dispatch(ctx: Context, method: String, args: Any?, reply: (Any?) -> Unit) {
        val map = args as? Map<*, *> ?: emptyMap<String, Any?>()
        when (method) {
            "status" -> reply(config(ctx))
            "config" -> {
                saveConfig(ctx, map)
                reply(config(ctx))
            }
            "install" -> reply(install(ctx))
            "exec" -> reply(
                exec(ctx, map["cmd"] as? String ?: "", (map["timeout"] as? Number)?.toLong() ?: DEFAULT_TIMEOUT_MS),
            )
            "list" -> reply(listFiles(ctx, map["path"] as? String ?: ""))
            "read" -> reply(readFile(ctx, map["path"] as? String ?: ""))
            "write" -> reply(writeFile(ctx, map["path"] as? String ?: "", map["text"] as? String ?: ""))
            else -> reply(null)
        }
    }
}
