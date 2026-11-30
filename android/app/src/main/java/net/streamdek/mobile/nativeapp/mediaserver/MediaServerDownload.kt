package net.streamdek.mobile.nativeapp.mediaserver

/**
 * A media-server title's original file, ready to download — the official 2.2.10 model.
 *
 * The URL is the file itself, never a transcode or HLS playlist: Jellyfin's
 * `/Videos/{id}/Download`, Plex's direct-play part URL. The headers carry the server's
 * credentials (a token never goes in the URL), and they travel twice — in the download
 * request's data, which Media3 persists, and in the vault, for a later re-resolve.
 */
data class MediaServerDownload(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val mimeType: String? = null,
    val contentLength: Long? = null,
)

/** Why a server download could not start; mapped to the `download_server_*` strings. */
enum class MediaServerDownloadIssue {
    Unavailable,
    PermissionDenied,
    Unsupported,
    MissingFile,
}

class MediaServerDownloadException(val issue: MediaServerDownloadIssue) : Exception(issue.name)
