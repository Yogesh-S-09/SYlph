package com.msy.sylph.about

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.msy.sylph.core.designsystem.icon.SylphIcons
import com.msy.sylph.core.designsystem.logo.SylphLogo
import kotlinx.coroutines.launch

/** About, like Mihon's: version, updates, what's new, licences, privacy policy. */
@Composable
fun AboutScreen(onOpenLicenses: () -> Unit, onOpenPrivacy: () -> Unit) {
    val context = LocalContext.current
    val version = remember { context.appVersion() }
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<UpdateResult?>(null) }
    var showWhatsNew by remember { mutableStateOf(false) }
    val open = { url: String -> openUrl(context, url) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SylphLogo(Modifier.size(96.dp), showBadge = true)
            Text("Sylph", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Read and listen to your books",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider()
        AboutRow(SylphIcons.Info, "Version", "${version.name} (${version.code})")
        AboutRow(
            SylphIcons.Refresh,
            "Check for updates",
            if (checking) "Checking…" else "Looks for a newer release on GitHub",
            trailing = if (checking) { { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) } } else null,
        ) {
            if (!checking) {
                checking = true
                scope.launch {
                    result = checkForUpdate(version.name)
                    checking = false
                }
            }
        }
        AboutRow(SylphIcons.Star, "What's new", "Changes in this version") { showWhatsNew = true }
        AboutRow(SylphIcons.Document, "Open source licenses", "Libraries and fonts Sylph is built with", onClick = onOpenLicenses)
        AboutRow(SylphIcons.Shield, "Privacy policy", "Sylph collects no personal data", onClick = onOpenPrivacy)
        AboutRow(SylphIcons.Code, "Source code", SylphLinks.REPOSITORY.removePrefix("https://")) { open(SylphLinks.REPOSITORY) }
        Spacer(Modifier.height(24.dp))
    }

    when (val r = result) {
        is UpdateResult.Available -> AlertDialog(
            onDismissRequest = { result = null },
            title = { Text("Update available: ${r.release.name}") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    item { Text(r.release.notes.ifBlank { "A newer version of Sylph is available." }) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    open(r.release.apkUrl ?: r.release.pageUrl)
                    result = null
                }) { Text(if (r.release.apkUrl != null) "Download" else "Open release") }
            },
            dismissButton = { TextButton(onClick = { result = null }) { Text("Later") } },
        )
        is UpdateResult.UpToDate -> AlertDialog(
            onDismissRequest = { result = null },
            title = { Text("You're up to date") },
            text = { Text("Sylph ${version.name} is the latest version" + (r.latest?.let { " (latest release: $it)" } ?: "") + ".") },
            confirmButton = { TextButton(onClick = { result = null }) { Text("OK") } },
        )
        is UpdateResult.Failed -> AlertDialog(
            onDismissRequest = { result = null },
            title = { Text("Couldn't check for updates") },
            text = { Text(r.message) },
            confirmButton = { TextButton(onClick = { result = null }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { open(SylphLinks.RELEASES); result = null }) { Text("Open releases") } },
        )
        null -> Unit
    }

    if (showWhatsNew) {
        AlertDialog(
            onDismissRequest = { showWhatsNew = false },
            title = { Text("What's new") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(Changelog) { entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(entry.version, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            entry.changes.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showWhatsNew = false }) { Text("Close") } },
            dismissButton = { TextButton(onClick = { open(SylphLinks.RELEASES) }) { Text("All releases") } },
        )
    }
}

@Composable
internal fun AboutRow(
    icon: ImageVector,
    title: String,
    summary: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    ListItem(
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        headlineContent = { Text(title) },
        supportingContent = summary?.let { { Text(it) } },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}

private data class ChangelogEntry(val version: String, val changes: List<String>)

private val Changelog = listOf(
    ChangelogEntry(
        "0.7.0",
        listOf(
            "Anime from Aniyomi extensions: add an Aniyomi repository in Browse › Extensions (Anime); Sources, Feed, search, Migrate and Updates work as for comics",
            "Episodes stream in Sylph's player; with several videos it asks which to play (the player's menu turns that off). Episode pictures and summaries show when the extension has them",
            "A new video player: subtitles, audio, video and speed buttons; separate dub files; hold for 2×; Sylph's own brightness and volume bars; +85 s skip; chapters on the seek bar with Skip opening; Fit, Crop, Stretch, 100 % and pinch zoom; lock and rotate",
            "FFmpeg in the player: E-AC-3, AC-3, DTS and TrueHD audio play, ASS subtitles are drawn by libass, and an MKV's own chapters show",
            "One APK per kind of phone (most take arm64-v8a); the APKs are now GPL-3.0 as a whole",
            "Episode lists sort by upload date or number too; a swipe marks read or unread only past 40 %",
            "Player: Custom picture size with a zoom slider, the resolution in the title, and watched episodes play from the start",
            "Source logos on library covers (Display › Source logo); runs of 100 count from the first episode",
            "Audiobooks and videos show in Android's media controls; audiobooks can have a home-screen listening shortcut",
            "A folded group of chapters that are all read is faded",
            "Refreshing keeps what you watched when a source changes its episodes' addresses (matched by number, then title)",
            "Download episodes: tap to download, pause or resume; long-press to choose the video, quality, audio and subtitles. Expired links are fetched again",
            "Foldable lists: seasons, runs of 100 and an EPUB's parts and volumes fold; set how deep in the list's Display sheet",
            "Aniyomi and Anikku backups restore their anime, also when the extension is missing (Library update errors: Source not found); exports carry the Anime library",
            "WebView uses the extension's own user agent, so checks passed there count (NetMirror)",
            "Updates: read chapters fade, and a series' other new chapters fold under it behind a +N button",
            "Library update errors: a series leaves the list as soon as it refreshes, by Retry or by pulling down its page",
        ),
    ),
    ChangelogEntry(
        "0.6.7",
        listOf(
            "Swipe chapters, as in TachiyomiSY: right to bookmark, left to mark read or unread (More › Settings › Chapter swipe)",
            "Updates: swipe actions too, and a series' other new chapters of the day fold under its newest",
        ),
    ),
    ChangelogEntry(
        "0.6.6",
        listOf(
            "Long strip reads on into the next and previous chapters without stopping, as in TachiyomiSY",
            "Tall webtoon pages (Asura and others) load in full resolution; smoother scrolling and page turns",
            "Scanlators shown under each chapter, with a scanlator filter that the reader follows",
            "Pulling down a series page gets its whole chapter list again from the source",
            "WebView on a source's Popular / Latest page, and when browsing fails",
            "Extensions: search at the top, updates in their own group, available ones by language (foldable)",
            "Update errors: a blocked source stops and its series wait, with WebView and Retry",
            "Tap Updates again for the download queue, History again to resume reading",
            "Cloudflare checks passed stay passed after Sylph restarts",
        ),
    ),
    ChangelogEntry(
        "0.6.5",
        listOf(
            "Library updates show their progress in a notification (with Cancel), and what is new when they end",
            "Sources are updated side by side; downloads from different sources run at the same time",
            "More › Library update errors: series that couldn't be checked, and series whose extension isn't installed (after a restore)",
            "More › Settings says when notifications are off, and turns them on",
        ),
    ),
    ChangelogEntry(
        "0.6.4",
        listOf(
            "Chapter transitions as in TachiyomiSY: swipe or scroll past either end of a chapter into the next or previous one",
            "More › Settings › Comic reader: default reading mode, rotation, tap zones and crop borders; each series can change them",
            "More › Settings › Start screen; Back from another tab returns to it, then leaves Sylph",
            "Pull down to check for new chapters (library, Updates, series page) instead of a refresh button",
            "History: the cover opens the series; a finished chapter opens the next one, or says there are no new chapters",
            "Reader: aligned menu, solid status bar, vertical navigator options only when it is on",
            "Series descriptions show their bold, lists and links; Resume hides once everything is read",
        ),
    ),
    ChangelogEntry(
        "0.6.3",
        listOf(
            "Fix: Comick (and other sources that list a series twice) closed the app while browsing",
            "Page reader menu as in TachiyomiSY: autoscroll with its interval, Retry all, Boost page, chapter list, WebView",
            "Reader settings sheet: Reading mode (per-series mode and rotation, tap zones, padding, crop borders, zoom), General and Custom filter",
            "Long strip with gaps; page number, fullscreen, flash on page change, vertical chapter navigator",
            "Long tap a page to set it as the cover, share or save it",
            "Comics .tachibk backups no longer list Paperback repositories",
        ),
    ),
    ChangelogEntry(
        "0.6.2",
        listOf(
            "Novels, Comics and Anime each keep their own database, categories and history",
            "Backups by library; restoring one replaces only the libraries it holds",
            "Comics backups for Mihon and TachiyomiSY (.tachibk), and their backups (also Aniyomi's and Anikku's) restored into Comics",
            "Paperback 0.8 sources: add a Paperback repository and its sources browse, search and read beside Mihon's",
            "Fix: local audiobooks, PDFs and videos were listed as missing when restoring a backup",
        ),
    ),
    ChangelogEntry(
        "0.6.1",
        listOf(
            "Extension settings (the gear) for configurable Mihon sources",
            "Extension logos in Sources, Feed, Migrate and search",
            "Extensions ⋮ menu: languages and repositories",
            "Read a series from Browse without adding it; the heart adds it",
            "Turn the Novels, Comics or Anime library on or off",
            "Asks for notification permission when a download or listening starts",
        ),
    ),
    ChangelogEntry(
        "0.6.0",
        listOf(
            "Updates tab, as in TachiyomiSY: new chapters by day, with a download button for each",
            "Comic chapter downloads, read offline (Downloaded only), with a Download queue in More " +
                "that keeps going in the background",
            "Comic sources: search filters, global search, migration between sources, and a Feed tab",
            "Series pages like TachiyomiSY's: In library, WebView, genres, chapter dates, Resume",
            "Page reader: page slider, and long strip by default for manhwa and webtoons",
            "Library count pills and joined badges, More laid out like TachiyomiSY, a Tachiyomi theme",
            "Fix: Mihon extensions load in the release APK (0.5.0's optimizer removed library code they need)",
        ),
    ),
    ChangelogEntry(
        "0.5.0",
        listOf(
            "Novels · Comics · Anime: press Library again to switch libraries; History and Browse follow",
            "Mihon extensions for comics: add a repository, install extensions (privately, no system install), " +
                "browse, search, add series and read them",
            "A page reader for comics and PDFs: right to left, left to right, vertical, or a long strip, with zoom",
            "Add CBZ, CBR and PDF files, audiobooks (M4B with chapters, MP3) and videos (MKV, MP4, WebM)",
            "Audiobooks play in the background with chapters, speed and a sleep timer; videos play with tracks, " +
                "subtitles, picture-in-picture, or in another player",
        ),
    ),
    ChangelogEntry(
        "0.4.0",
        listOf(
            "Web novels: add an LNReader plugin repository in Browse › Extensions, install sources, " +
                "then browse, search and filter them",
            "Add web novels to your library, then read and listen to them like EPUBs; the next chapters " +
                "load ahead",
            "Download chapters to read and listen offline; check one novel or the whole library for " +
                "new chapters",
            "Sources' own settings (such as hiding locked chapters), and a built-in web page for sites " +
                "that check for bots",
            "Library: filter, sort, display and group like TachiyomiSY (downloaded, unread, started, " +
                "bookmarked, completed; nine orders; grid or list; tabs by category, source, status or author), and search",
            "Browse: Sources, Extensions and Migrate tabs, pinned and last-used sources, Latest buttons and " +
                "a global search",
            "Migrate a book to another source, keeping read chapters, bookmarks, history and categories",
            "More: Incognito mode and Downloaded only",
            "Open EPUB files with Sylph, or share them to it, from other apps",
            "Choose the notification's extra buttons (sleep timer, speed, paragraph, chapter, bookmark, " +
                "stop); its progress bar can count down the sleep timer",
            "Calibre's default Digest sign-in now works",
            "Fixes: a restore asks before it replaces your library, a removed book stops being read " +
                "aloud, failed imports leave nothing behind, edited details survive a re-import, and more",
        ),
    ),
    ChangelogEntry(
        "0.3.0",
        listOf(
            "Browse: online catalogues (OPDS). Project Gutenberg is built in; add your own Calibre, " +
                "Calibre-Web, Kavita or Komga server, with sign-in",
            "Search catalogues, scroll endless lists, and download EPUBs straight into your library",
            "Headset, Bluetooth and car play buttons resume listening even after Android stopped Sylph",
            "A one-time prompt to keep listening with the screen off (battery optimisation)",
            "Signed with Sylph's permanent release key; installs over earlier versions",
        ),
    ),
    ChangelogEntry(
        "0.2.0",
        listOf(
            "Library categories, unread counts and a continue button on covers",
            "Select several books or chapters to mark read, mark until here, or move",
            "Cover viewer: share, save and change a book's cover; cover backdrop on the details page",
            "Chapter list: fast-scroll bar, optional chapter numbers",
            "History shows the latest chapter of each book",
            "Reader: more fonts, adjustable margins, uses the notch area in fullscreen, " +
                "icon menu (TTS, Text, Display, Navigation) and a floating listening window",
            "Justified text now works on every phone",
            "Statistics and About pages",
        ),
    ),
    ChangelogEntry(
        "0.1.1",
        listOf("Listening shortcut from the launcher icon", "Per-chapter progress", "Justified lines across page breaks"),
    ),
    ChangelogEntry(
        "0.1",
        listOf("Local EPUB library", "Paginated reader", "Listening with sentence and word highlight"),
    ),
)

private data class License(val name: String, val by: String, val license: String, val url: String)

/** The full licence texts of the JavaScript libraries given to sources (also inside the app). */
private val SOURCE_NOTICES = "${SylphLinks.REPOSITORY}/blob/main/source/lnreader/src/main/resources/lnreader/NOTICE.txt"

private val Licenses = listOf(
    License("AndroidX, Jetpack Compose, Room, Media3, Navigation 3", "Google / The Android Open Source Project", "Apache License 2.0", APACHE),
    License("Kotlin, kotlinx.coroutines, kotlinx.serialization", "JetBrains", "Apache License 2.0", APACHE),
    License("Mihon source API and network helpers (for Mihon extensions)", "The Mihon Open Source Project", "Apache License 2.0", "https://github.com/mihonapp/mihon/blob/main/LICENSE"),
    License("Injekt (Mihon's fork)", "Jayson Minard / Mihon", "MIT License", "https://github.com/mihonapp/injekt"),
    License("RxJava 1", "ReactiveX", "Apache License 2.0", APACHE),
    License("OkHttp Brotli and Zstandard", "Square, Inc.", "Apache License 2.0", APACHE),
    License("junrar (reading CBR comics)", "junrar contributors", "UnRAR License", "https://github.com/junrar/junrar/blob/master/LICENSE"),
    License("Guava (ListenableFuture)", "Google", "Apache License 2.0", APACHE),
    License("Readium Kotlin Toolkit", "Readium Foundation", "BSD 3-Clause License", "https://github.com/readium/kotlin-toolkit/blob/develop/LICENSE"),
    License("jsoup", "Jonathan Hedley", "MIT License", "https://jsoup.org/license"),
    License("OkHttp, Okio", "Square, Inc.", "Apache License 2.0", APACHE),
    License("Coil", "Coil Contributors", "Apache License 2.0", APACHE),
    License("QuickJS (runs web novel sources)", "Fabrice Bellard, Charlie Gordon", "MIT License", "https://bellard.org/quickjs/"),
    License("quickjs-kt", "dokar3", "Apache License 2.0", APACHE),
    License(
        "cheerio, htmlparser2, parse5, css-select, domutils, entities (for sources)",
        "Matt Mueller, Felix Böhm, Ivan Nikulin and contributors",
        "MIT, BSD 2-Clause and ISC licenses",
        SOURCE_NOTICES,
    ),
    License("Day.js (for sources)", "iamkun", "MIT License", SOURCE_NOTICES),
    License("core-js (for sources)", "Denis Pushkarev", "MIT License", SOURCE_NOTICES),
    License("noble-ciphers (for sources)", "Paul Miller", "MIT License", SOURCE_NOTICES),
    License(
        "NextLib Media3 extensions, with FFmpeg (the video player's audio and subtitle decoders)",
        "Anil Kumar Beesetti; the FFmpeg developers",
        "GNU General Public License 3.0",
        "https://github.com/anilbeesetti/nextlib/blob/main/LICENSE",
    ),
    License(
        "libass, FreeType, HarfBuzz, FriBidi, fontconfig, Expat, libunibreak (drawing styled subtitles)",
        "Their authors",
        "ISC, FreeType, MIT, LGPL 2.1 and zlib licenses",
        "https://github.com/libass/libass/blob/master/COPYING",
    ),
    License("Material Symbols (icons)", "Google", "Apache License 2.0", APACHE),
    License("Noto Serif (font)", "Google", "SIL Open Font License 1.1", OFL),
    License("Source Sans Pro (font)", "Adobe", "SIL Open Font License 1.1", OFL),
    License("Inter (font)", "Rasmus Andersson", "SIL Open Font License 1.1", OFL),
    License("Cutive Mono (font)", "Vernon Adams", "SIL Open Font License 1.1", OFL),
    License("Roboto, Droid Serif, Droid Sans (fonts)", "Google", "Apache License 2.0", APACHE),
    License("Coming Soon (font)", "Kimberly Geswein", "Apache License 2.0", APACHE),
    License("Sylph", "Sylph contributors", "Apache License 2.0", "${SylphLinks.REPOSITORY}/blob/main/LICENSE"),
)

private const val APACHE = "https://www.apache.org/licenses/LICENSE-2.0"
private const val OFL = "https://openfontlicense.org/open-font-license-official-text/"

@Composable
fun LicensesScreen() {
    val context = LocalContext.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        items(Licenses) { l ->
            ListItem(
                headlineContent = { Text(l.name) },
                supportingContent = { Text("${l.by} · ${l.license}") },
                trailingContent = { Icon(SylphIcons.OpenInNew, contentDescription = "Open licence") },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable { openUrl(context, l.url) },
            )
        }
    }
}

@Composable
fun PrivacyPolicyScreen() {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PolicySection(
            "Your data stays on your device",
            "Sylph has no account, no analytics, no ads and no tracking. Your books, web novels, covers, " +
                "reading progress, history, categories, statistics, catalogues and sources are stored only " +
                "in the app's private storage on this device, and are removed when you uninstall Sylph. " +
                "User names and passwords for catalogues are never included in backups.",
        )
        PolicySection(
            "Network",
            "Sylph connects to the internet only when you ask it to. In Browse it loads the " +
                "catalogues you open (Project Gutenberg, or servers you add) and downloads the books " +
                "you choose; a catalogue's user name and password are sent only to that catalogue's " +
                "server. \"Check for updates\" asks GitHub (api.github.com) for the latest release. " +
                "Web novel sources are plugins you install from repositories you add: when you browse, " +
                "search, read, download or check for new chapters, the source loads pages from its site, " +
                "which sees what you search for there, as it would in a browser. Sources run in a separate " +
                "JavaScript engine inside Sylph; they can reach the internet and keep their own settings, " +
                "but can't see your library or files. Sites opened in Sylph's web page share their " +
                "cookies with the sources, so passing a site's bot check works for both; these cookies " +
                "stay on this device. " +
                "Each site's own privacy policy applies to its requests. Links you open (releases, " +
                "licences, source code) open in your browser.",
        )
        PolicySection(
            "Text-to-speech",
            "Listening uses the text-to-speech engine installed on your phone (usually Speech " +
                "Services by Google). Sylph sends it the text being read; how that engine handles " +
                "text is covered by its own privacy policy. Most engines work offline once their " +
                "voices are downloaded.",
        )
        PolicySection(
            "Permissions",
            "Notifications: to show the playback controls while listening. Internet: for Browse, web " +
                "novels and the update check. Battery optimisation: Sylph can ask Android not to stop it in the " +
                "background, so listening isn't cut off; you decide in the system dialog. Files you " +
                "import, and images you pick as covers, are opened only through the system file " +
                "picker. Saving a cover writes it to Pictures/Sylph.",
        )
        PolicySection("Contact", "Questions or concerns: open an issue at ${SylphLinks.REPOSITORY}.")
    }
}

@Composable
private fun PolicySection(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal fun openUrl(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
