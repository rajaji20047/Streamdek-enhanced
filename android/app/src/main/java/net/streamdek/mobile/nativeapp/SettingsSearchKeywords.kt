package net.streamdek.mobile.nativeapp

/**
 * The English search terms behind each settings page, beside its translated title and summary.
 *
 * Its own file: every string here is a constant in the class of whichever file declares it, and
 * StreamDekNativeApp.kt's is at the JVM's class-size limit.
 */
internal fun settingsRouteKeywords(route: SettingsRoute): String = when (route) {
  SettingsRoute.MediaServersHub -> "media server servers plex jellyfin emby personal library connect link"
  SettingsRoute.MediaServers -> "media server servers plex jellyfin emby personal library connect link"
  SettingsRoute.Emby -> "emby media server library connect link server"
  SettingsRoute.Silo -> "silo media server library connect link server quick connect"
  SettingsRoute.Jellyfin -> "jellyfin media server library connect link server"
  SettingsRoute.Player -> "player engine mpv media3 exoplayer pip picture in picture floating " +
    "gesture gestures hold speed swipe seek scrub brightness volume level dim loudness " +
    "controls labels layout status bar title"
  SettingsRoute.VideoDecoding -> "decoding decoder hardware software compatibility codec hevc h265 " +
    "dolby vision dv7 profile 7 hdr tunneled tunnelling display surface render black screen buffer buffering cache ahead " +
    "green screen stutter video will not play won't play playback engine mpv"
  SettingsRoute.SkipAndAutoplay -> "autoplay auto play skip intro recap ending credits next episode binge threshold introdb intro db api key"
  SettingsRoute.Subtitles -> "subtitle subtitles caption captions language languages preferred secondary forced show only addon loading source position style " +
    "appearance size colour color outline bold timing delay sync synchronisation synchronization offset early late"
  SettingsRoute.Audio -> "audio sound language languages spoken dub dubbed preferred secondary delay sync synchronisation synchronization " +
    "lip sync lag latency bluetooth headphones soundbar speakers offset early late dialogue dialog equaliser equalizer enhancement boost voice"
  SettingsRoute.Streams -> "streams stream results source quality resolution 4k 1080p size limit filter badges labels " +
    "formatting remember last source list"
  SettingsRoute.StreamFiltering -> "stream filtering filter limits bitrate mbps file size resolution allowed 4320 2160 1440 1080 720 576 480 360 " +
    "hevc av1 dolby vision hdr remux atmos truehd dts format prefer auto selection skip short rate limit reset"
  SettingsRoute.Trailers -> "trailers trailer autoplay hero spotlight home title page quality delay wifi mute sound brightness source order tmdb kinocheck continue cache"
  SettingsRoute.Downloads -> "download downloads offline saved save storage remove delete watch offline"
  SettingsRoute.Appearance -> "appearance language theme colour color dark light mode header navigation labels collapse scroll scrolling behaviour behavior font motion animation animations speed transitions reduce reduced cinematic visual effects glass blur transparency performance battery"
  SettingsRoute.HomeScreen -> "streamdek fuse media hub unified live vod home screen rows spotlight hero hard edge synopsis continue watching streaming networks network cards branded logo ambient glow background trailer trailers quality " +
    "layout density relaxed compact spacing card size smaller bigger tighter fit more new episodes row hide show wide cards notifications reminders upcoming before release"
  SettingsRoute.HomeLayout -> "layout rows reorder drag order arrange home catalog sections which rows mode by source mixed group interleave"
  SettingsRoute.TitlePages -> "title detail page style layout trailer autoplay season tabs episode artwork blur spoiler ratings trailer cache clear schedule stale"
  SettingsRoute.Ratings -> "rating ratings imdb tmdb rotten tomatoes metacritic mdblist badge score"
  SettingsRoute.LiveTv -> "live tv channel channels iptv category categories group landscape cards favourite favorite drawer progress bar"
  SettingsRoute.Fleeks -> "fleeks streamdek fleeks trailers swipe discover discovery reels vertical full screen poster mode autoplay mute wifi framing hide navigation bottom bar immersive classic search"
  SettingsRoute.Addons -> "addon add-on catalog channel provider install configure source manifest stremio"
  SettingsRoute.Plugins -> "plugin source provider repository javascript cloudstream cs3 extension collection scraper"
  SettingsRoute.M3uPlaylists -> "m3u m3u8 iptv playlist url link xtream provider channels live vod refresh import"
  SettingsRoute.Debrid -> "debrid premium services real-debrid real debrid alldebrid premiumize torbox debrid-link deepbrid torrent cache cloud manager only"
  SettingsRoute.Collections -> "collections folders groups import export share home rows"
  SettingsRoute.CloudManager -> "cloud manager browse files real-debrid torbox alldebrid premiumize download play cloud"
  SettingsRoute.ContentServices -> "content services tmdb mdblist introdb theintrodb api key keys metadata artwork posters ratings timing intro recap credits outro enrichment own key personal key device only save to streamdek account credential"
  SettingsRoute.PeerToPeer -> "peer to peer p2p torrent magnet seed cache storage engine background service"
  SettingsRoute.SyncServices -> "sync services tracking tracker trakt simkl mdblist scrobble watchlist history connect cellular mobile data"
  SettingsRoute.Trakt -> "trakt scrobble watchlist history sync"
  SettingsRoute.Simkl -> "simkl tracking scrobble watchlist sync connect"
  SettingsRoute.Punchplay -> "punchplay tracking scrobble watchlist sync connect continue watching"
  SettingsRoute.Mdblist -> "mdblist list ratings access key tracking sync connect"
  SettingsRoute.ConnectTv -> "tv television pair pairing code connect cast handoff"
  SettingsRoute.Network -> "network dns doh dns over https privacy resolver cloudflare google adguard quad9 custom"
  SettingsRoute.Account -> "account sign in sign out email sync services subscription"
  SettingsRoute.Profiles -> "profile switch kids pin default avatar family"
  SettingsRoute.BackupRestore -> "backup back up restore export import save file transfer move new phone device reinstall migrate recovery undo"
  SettingsRoute.DebugLogs -> "debug logs diagnostics logging logcat copy clear buffer in memory"
  SettingsRoute.About -> "about version app info build"
}
