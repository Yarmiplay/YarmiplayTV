package com.yarmiplaytv.ui.shared

import com.yarmiplaytv.AppContainer

/** A page Settings > About links to: opened in the browser on phones and desktop, shown as a QR code on TV. */
data class AboutLink(val title: String, val subtitle: String, val url: String, val tag: String)

const val SITE_URL = "https://tv.yarmiplay.com/"
const val MANUAL_URL = "https://tv.yarmiplay.com/manual/"
const val CHANGELOG_URL = "https://tv.yarmiplay.com/changelog/"
const val ISSUES_URL = "$SOURCE_URL/issues"
const val SERVER_PROJECT_URL = "https://github.com/Yarmiplay/YarmiplayServerTV#readme"

/** What can name a server, a file or a person: quoted text, addresses, IPs, paths (to the end, for their spaces), and names with a dot. */
private val PRIVATE_IN_ERRORS = Regex(
    """"[^"]+"|(?<!\w)'[^']+'(?!\w)|[a-z][a-z0-9+.-]*://\S+|([\w.-]+/)?\b\d{1,3}(\.\d{1,3}){3}(:\d+)?|\b[a-z]:\\.*|(?<!\S)/\S+/.*|\b([\w-]+\.)+[a-z][a-z0-9]+\b""",
    RegexOption.IGNORE_CASE,
)

/**
 * A new issue on GitHub that already says which version and device it's about, and why a file last failed to open
 * ([lastError], without the addresses, paths and file names in it: they can name someone's server or hold a
 * sign-in). The person sees all of it in the form before anything is posted.
 */
fun problemReportUrl(version: String, device: String, lastError: String?): String {
    val error = lastError?.replace(PRIVATE_IN_ERRORS, "(removed)")?.replace(Regex("\\s+"), " ")?.trim()?.take(200)
    val body = listOfNotNull(
        "**What happened, and what did you expect?**\n\n",
        "**Version:** YarmiplayTV $version",
        "**Device:** $device",
        error?.takeIf { it.isNotEmpty() }?.let { "**Last playback error:** $it" },
    ).joinToString("\n")
    return "$ISSUES_URL/new?body=" + java.net.URLEncoder.encode(body, "UTF-8").replace("+", "%20")
}

/** [aboutLinks] with "Report a problem" filled in for this device. */
fun aboutLinks(container: AppContainer): List<AboutLink> = aboutLinks.map { link ->
    if (link.url != ISSUES_URL) return@map link
    val device = "${container.systemName} (${container.deviceKind.name.lowercase()})"
    link.copy(url = problemReportUrl(container.appVersion, device, container.playlist.lastError))
}

val aboutLinks = listOf(
    AboutLink("User manual", "How everything works, step by step", MANUAL_URL, "about_manual"),
    AboutLink("All patch notes", "What changed in every version", CHANGELOG_URL, "about_changelog"),
    AboutLink("Website and downloads", "tv.yarmiplay.com: every device's download", SITE_URL, "about_site"),
    AboutLink("Privacy policy", "The app collects no data", PRIVACY_POLICY_URL, "about_privacy"),
    AboutLink("Community rules", "What's not allowed in rooms, and how to block names or hide chat", ROOM_RULES_URL, "about_rules"),
    AboutLink("Source code", "YarmiplayTV on GitHub", SOURCE_URL, "about_source"),
    AboutLink("Report a problem", "Opens an issue on GitHub with this version and device filled in", ISSUES_URL, "about_issues"),
    AboutLink("YarmiplayServerTV", "The Syncplay server with managed rooms, file sharing and shared media servers", SERVER_PROJECT_URL, "about_server"),
)

/** "tv.yarmiplay.com/manual/": a link as people would type it, under a QR code. */
fun shortUrl(url: String): String = url.substringBefore('?').removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('#')
