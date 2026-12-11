package de.example.smbplayer

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import jcifs.smb.SmbFile
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream

/** Media3-DataSource, der smb://-URIs über jcifs-ng streamt (mit Seek-Unterstützung). */
@UnstableApi
class SmbDataSource : BaseDataSource(/* isNetwork = */ true) {

    private var stream: InputStream? = null
    private var currentUri: Uri? = null
    private var remaining = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        try {
            currentUri = dataSpec.uri
            transferInitializing(dataSpec)
            val url = dataSpec.uri.toString()
            val file = SmbFile(url, Smb.ctxFor(url))
            val total = file.length()
            val s = BufferedInputStream(file.openInputStream(), 256 * 1024)
            stream = s
            var toSkip = dataSpec.position
            while (toSkip > 0) {
                val n = s.skip(toSkip)
                if (n <= 0) throw IOException("Seek fehlgeschlagen")
                toSkip -= n
            }
            remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                dataSpec.length
            } else {
                total - dataSpec.position
            }
            if (remaining < 0) {
                throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            }
            opened = true
            transferStarted(dataSpec)
            return remaining
        } catch (e: IOException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val toRead = if (remaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(remaining, length.toLong()).toInt()
        }
        val n = try {
            stream!!.read(buffer, offset, toRead)
        } catch (e: IOException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        }
        if (n == -1) return C.RESULT_END_OF_INPUT
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        try {
            stream?.close()
        } catch (_: IOException) {
        } finally {
            stream = null
            currentUri = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}
