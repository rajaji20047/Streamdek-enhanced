package net.streamdek.mobile.nativeapp

import android.net.Uri
import androidx.annotation.StringRes
import java.io.IOException

/** How many bytes the container sniffer reads: enough for the EBML DocType and the TS sync check. */
internal const val DOWNLOAD_EXPORT_SNIFF_BYTES = 4096

/**
 * One exportable container: the file extension the exported file gets and the mime type the
 * save picker is told. Phase A only covers progressive downloads; segmented (HLS/DASH) media
 * is stored as many small segments, not one container file, and needs the Transformer (Phase B).
 */
internal data class DownloadFileFormat(val extension: String, val mimeType: String)

/**
 * What the export row shows: a format when the download can be exported, else the string
 * resource explaining why not. One of the two is always set, never both, never neither.
 */
internal data class DownloadExportCapability(val format: DownloadFileFormat?, @StringRes val reason: Int?)

/** A finished export: the temp file in the cache dir and the format it was sniffed as. */
internal data class ExportedDownload(val file: java.io.File, val format: DownloadFileFormat)

/** Thrown when an export cannot run or fails part-way; [reason] is the string the toast shows,
 * or null when the generic "could not export" string should be used instead. */
internal class ExportFailedException(@StringRes val reason: Int?, message: String? = null, cause: Throwable? = null) :
  IOException(message ?: "Download export failed", cause)

/**
 * Sniffs the real container from the first bytes of the cached file (official's `r90.a`).
 *
 * Divergence from official: official labels every progressive file mp4 regardless of what it
 * actually is (a progressive .mkv would be exported as .mp4). The fork sniffs the real
 * container instead, so the exported file keeps the format the bytes say it is.
 */
internal fun sniffDownloadFormat(header: ByteArray, length: Int): DownloadFileFormat? {
  // EBML (Matroska/WebM): 1A 45 DF A3, with the DocType ("webm") a little further in.
  if (length >= 4 && header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
    header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()
  ) {
    val head = String(header, 0, minOf(length, DOWNLOAD_EXPORT_SNIFF_BYTES), Charsets.US_ASCII)
    return if (head.contains("webm")) DownloadFileFormat("webm", "video/webm")
    else DownloadFileFormat("mkv", "video/x-matroska")
  }
  // ftyp box at offset 4; a brand starting "qt" is QuickTime, anything else is MP4.
  if (length >= 12 && asciiAt(header, 4, 4) == "ftyp") {
    return if (asciiAt(header, 8, 4).startsWith("qt")) DownloadFileFormat("mov", "video/quicktime")
    else DownloadFileFormat("mp4", "video/mp4")
  }
  // RIFF .... AVI
  if (length >= 12 && asciiAt(header, 0, 4) == "RIFF" && asciiAt(header, 8, 4) == "AVI ") {
    return DownloadFileFormat("avi", "video/x-msvideo")
  }
  if (length >= 3 && asciiAt(header, 0, 3) == "FLV") {
    return DownloadFileFormat("flv", "video/x-flv")
  }
  // MPEG program stream pack header: 00 00 01 BA.
  if (length >= 4 && header[0] == 0.toByte() && header[1] == 0.toByte() &&
    header[2] == 1.toByte() && header[3] == 0xBA.toByte()
  ) {
    return DownloadFileFormat("mpg", "video/mpeg")
  }
  // MPEG-TS sync byte 0x47 at the start of three consecutive 188-byte packets.
  if (length >= 377 && header[0] == 0x47.toByte() && header[188] == 0x47.toByte() && header[376] == 0x47.toByte()) {
    return DownloadFileFormat("ts", "video/mp2t")
  }
  return null
}

private fun asciiAt(bytes: ByteArray, offset: Int, length: Int): String =
  String(bytes, offset, length, Charsets.US_ASCII)

private val DOWNLOAD_FORMAT_BY_EXTENSION = mapOf(
  "mp4" to DownloadFileFormat("mp4", "video/mp4"),
  "mov" to DownloadFileFormat("mov", "video/quicktime"),
  "mkv" to DownloadFileFormat("mkv", "video/x-matroska"),
  "webm" to DownloadFileFormat("webm", "video/webm"),
  "avi" to DownloadFileFormat("avi", "video/x-msvideo"),
  "flv" to DownloadFileFormat("flv", "video/x-flv"),
  "mpg" to DownloadFileFormat("mpg", "video/mpeg"),
  "mpeg" to DownloadFileFormat("mpg", "video/mpeg"),
  "ts" to DownloadFileFormat("ts", "video/mp2t"),
  "m2ts" to DownloadFileFormat("ts", "video/mp2t"),
)

private val DOWNLOAD_FORMAT_BY_MIME_TYPE = mapOf(
  "video/mp4" to DownloadFileFormat("mp4", "video/mp4"),
  "video/quicktime" to DownloadFileFormat("mov", "video/quicktime"),
  "video/x-matroska" to DownloadFileFormat("mkv", "video/x-matroska"),
  "video/webm" to DownloadFileFormat("webm", "video/webm"),
  "video/x-msvideo" to DownloadFileFormat("avi", "video/x-msvideo"),
  "video/x-flv" to DownloadFileFormat("flv", "video/x-flv"),
  "video/mpeg" to DownloadFileFormat("mpg", "video/mpeg"),
  "video/mp2t" to DownloadFileFormat("ts", "video/mp2t"),
)

/**
 * Fallback when the magic bytes match nothing (a container the sniffer does not know, or a
 * truncated header): the download's mime type first, then the URL's file extension.
 */
internal fun formatFromExtensionOrMime(uri: Uri?, mimeType: String?): DownloadFileFormat? {
  val byMime = mimeType?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { DOWNLOAD_FORMAT_BY_MIME_TYPE[it] }
  if (byMime != null) return byMime
  val extension = uri?.lastPathSegment
    ?.substringAfterLast('.', "")
    ?.lowercase()
    ?.takeIf { it.isNotEmpty() }
  return extension?.let { DOWNLOAD_FORMAT_BY_EXTENSION[it] }
}

/**
 * The name the save picker starts with (official's `q90.a`): the title with anything that is
 * not a letter, digit, space, dot, underscore or hyphen replaced by `_`, at most 100 chars,
 * falling back to "video" when nothing is left, then the container extension.
 */
internal fun downloadExportFileName(title: String, extension: String): String {
  val base = title.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().take(100).ifBlank { "video" }
  return "$base.$extension"
}
