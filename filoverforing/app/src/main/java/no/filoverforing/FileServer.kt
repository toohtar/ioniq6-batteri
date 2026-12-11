package no.filoverforing

import android.content.ContentResolver
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * En liten nettserver på telefonen. Macen åpner adressen i Safari og laster ned filene.
 * Alle adresser starter med en firesifret kode, så andre på samme Wi-Fi ikke kan gjette seg inn.
 */
class FileServer(private val resolver: ContentResolver, val code: String) {
    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    val port: Int get() = serverSocket?.localPort ?: 0

    fun start() {
        val socket = try {
            ServerSocket(PREFERRED_PORT)
        } catch (e: Exception) {
            ServerSocket(0)
        }
        serverSocket = socket
        Thread {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: Exception) {
                    break
                }
                pool.execute { handle(client) }
            }
        }.apply { isDaemon = true }.start()
    }

    fun stop() {
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        pool.shutdownNow()
    }

    private fun handle(client: Socket) {
        client.use { s ->
            try {
                s.soTimeout = 30_000
                val input = s.getInputStream()
                val requestLine = readLine(input) ?: return
                while (true) {
                    val header = readLine(input) ?: break
                    if (header.isEmpty()) break
                }
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0]
                val path = parts[1].substringBefore('?')
                val out = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
                route(method, path, out)
                out.flush()
            } catch (_: Exception) {
                // Macen avbrøt nedlastingen eller nettet falt ut. Ingenting å gjøre.
            }
        }
    }

    private fun route(method: String, path: String, out: OutputStream) {
        if (method != "GET" && method != "HEAD") {
            sendText(out, 405, "Ikke støttet")
            return
        }
        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty() || segments[0] != code) {
            sendHtml(out, 403, page("Feil kode", "<p>Skriv inn hele adressen som står i appen på telefonen, med koden til slutt.</p>"))
            return
        }
        when {
            segments.size == 1 -> sendHtml(out, 200, indexPage())
            segments.size == 2 && segments[1] == "alle.zip" -> sendZip(out)
            segments.size >= 3 && segments[1] == "f" -> {
                val file = segments[2].toIntOrNull()?.let { SharedFiles.get(it) }
                if (file == null) sendText(out, 404, "Fant ikke filen. Last siden på nytt.")
                else sendFile(out, file, method == "HEAD")
            }
            else -> sendText(out, 404, "Fant ikke siden.")
        }
    }

    private fun indexPage(): String {
        val files = SharedFiles.all()
        if (files.isEmpty()) {
            return page(
                "Ingen filer ennå",
                "<p>Velg filer i appen på telefonen, og trykk så <b>Oppdater</b> her.</p>" +
                    "<p><a class=btn href=\"/$code/\">Oppdater</a></p>",
            )
        }
        val total = files.sumOf { maxOf(it.size, 0L) }
        val rows = StringBuilder()
        files.forEachIndexed { i, f ->
            val href = "/$code/f/$i/" + urlEncode(f.path.substringAfterLast('/'))
            rows.append("<li><a href=\"").append(href).append("\" download>")
                .append(escape(f.path)).append("</a><span>")
                .append(formatSize(f.size)).append("</span></li>")
        }
        val body = """
            <p>${files.size} filer, ${formatSize(total)} til sammen.</p>
            <p><a class=btn href="/$code/alle.zip">Last ned alle (zip)</a>
               <a class="btn lys" href="/$code/">Oppdater</a></p>
            <p class=hint>Klikk på en fil for å laste ned bare den. Filene havner i mappen Nedlastinger på Macen.</p>
            <ul>$rows</ul>
        """.trimIndent()
        return page("Filer fra telefonen", body)
    }

    private fun page(title: String, body: String) = """
        <!DOCTYPE html><html lang="no"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <title>${escape(title)}</title>
        <style>
          body{font-family:-apple-system,Helvetica,sans-serif;max-width:760px;margin:40px auto;padding:0 20px;color:#1d1d1f}
          h1{font-size:28px}
          .btn{display:inline-block;background:#0071e3;color:#fff;padding:12px 20px;border-radius:10px;text-decoration:none;font-weight:600;margin-right:8px}
          .btn.lys{background:#e8e8ed;color:#1d1d1f}
          .hint{color:#6e6e73}
          ul{list-style:none;padding:0}
          li{display:flex;justify-content:space-between;gap:16px;padding:10px 0;border-bottom:1px solid #e5e5ea}
          li a{color:#0071e3;text-decoration:none;word-break:break-all}
          li span{color:#6e6e73;white-space:nowrap}
        </style></head><body><h1>${escape(title)}</h1>$body</body></html>
    """.trimIndent()

    private fun sendFile(out: OutputStream, file: SharedFile, headOnly: Boolean) {
        val stream = openOrNull(file)
        if (stream == null) {
            sendText(out, 404, "Telefonen fikk ikke åpnet filen.")
            return
        }
        stream.use { input ->
            val name = file.path.substringAfterLast('/')
            val headers = StringBuilder()
                .append("HTTP/1.1 200 OK\r\n")
                .append("Content-Type: application/octet-stream\r\n")
                .append("Content-Disposition: ").append(disposition(name)).append("\r\n")
                .append("Connection: close\r\n")
            if (file.size >= 0) headers.append("Content-Length: ").append(file.size).append("\r\n")
            headers.append("\r\n")
            out.write(headers.toString().toByteArray(Charsets.UTF_8))
            if (!headOnly) input.copyTo(out, 64 * 1024)
        }
    }

    private fun sendZip(out: OutputStream) {
        val files = SharedFiles.all()
        val headers = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: application/zip\r\n" +
            "Content-Disposition: attachment; filename=\"Filer fra telefonen.zip\"\r\n" +
            "Connection: close\r\n\r\n"
        out.write(headers.toByteArray(Charsets.UTF_8))
        val zip = ZipOutputStream(out)
        // Bilder og video er allerede komprimert, så rask komprimering holder.
        zip.setLevel(Deflater.BEST_SPEED)
        for (f in files) {
            val input = openOrNull(f) ?: continue
            input.use {
                zip.putNextEntry(ZipEntry(f.path))
                it.copyTo(zip, 64 * 1024)
                zip.closeEntry()
            }
        }
        zip.finish()
    }

    private fun openOrNull(file: SharedFile): InputStream? =
        try {
            resolver.openInputStream(file.uri)
        } catch (e: Exception) {
            null
        }

    private fun sendHtml(out: OutputStream, status: Int, html: String) =
        send(out, status, "text/html; charset=utf-8", html)

    private fun sendText(out: OutputStream, status: Int, text: String) =
        send(out, status, "text/plain; charset=utf-8", text)

    private fun send(out: OutputStream, status: Int, type: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (status) {
            200 -> "OK"; 403 -> "Forbidden"; 404 -> "Not Found"; 405 -> "Method Not Allowed"; else -> "Error"
        }
        val headers = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: $type\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        out.write(headers.toByteArray(Charsets.UTF_8))
        out.write(bytes)
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) return null
            sb.append(b.toChar())
        }
    }

    companion object {
        const val PREFERRED_PORT = 8080

        fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace("\"", "&quot;")

        fun urlEncode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        private fun disposition(name: String): String {
            val ascii = name.map { if (it.code in 32..126 && it != '"' && it != '\\') it else '_' }.joinToString("")
            return "attachment; filename=\"$ascii\"; filename*=UTF-8''${urlEncode(name)}"
        }

        fun formatSize(bytes: Long): String = when {
            bytes < 0 -> "ukjent størrelse"
            bytes < 1024 -> "$bytes B"
            bytes < 1024L * 1024 -> String.format("%.0f kB", bytes / 1024.0)
            bytes < 1024L * 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024))
            else -> String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024))
        }

        /** Finner telefonens adresse på Wi-Fi (eller eget hotspot). */
        fun localIpAddress(): String? {
            val candidates = mutableListOf<Pair<String, InetAddress>>()
            try {
                for (nif in NetworkInterface.getNetworkInterfaces()) {
                    if (!nif.isUp || nif.isLoopback) continue
                    for (addr in nif.inetAddresses) {
                        if (addr is java.net.Inet4Address && addr.isSiteLocalAddress) {
                            candidates.add(nif.name to addr)
                        }
                    }
                }
            } catch (_: Exception) {
            }
            val best = candidates.firstOrNull { it.first.startsWith("wlan") }
                ?: candidates.firstOrNull { it.first.startsWith("ap") || it.first.startsWith("swlan") }
                ?: candidates.firstOrNull()
            return best?.second?.hostAddress
        }
    }
}
