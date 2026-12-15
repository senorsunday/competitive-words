package com.competitivewords.core.util

/**
 * Selects which URL scheme is emitted when sharing turn transfers, game invites,
 * replays, or custom rulesets:
 * - [DIRECT_URI]: Compact custom-scheme URI (`competitivewords://<route>?data=...`).
 *   Shortest possible link for SMS segments, QR codes, and NFC tags.
 * - [GITHUB_PAGES_HTTPS]: Standard HTTPS redirect URL
 *   (`https://senorsunday.github.io/competitive-words/<route>/?data=...`).
 *   Auto-linkified as a clickable hyperlink in all messaging apps (SMS, RCS, WhatsApp,
 *   iMessage, Discord, email) and redirects straight into the app.
 */
enum class ShareLinkFormat {
    DIRECT_URI,
    GITHUB_PAGES_HTTPS;

    companion object {
        const val DIRECT_SCHEME = "competitivewords"
        const val GITHUB_PAGES_HOST = "senorsunday.github.io"
        const val GITHUB_PAGES_BASE_PATH = "/competitive-words"
        const val GITHUB_PAGES_BASE_URL = "https://$GITHUB_PAGES_HOST$GITHUB_PAGES_BASE_PATH"

        fun fromUseWebRedirect(useWebRedirect: Boolean): ShareLinkFormat =
            if (useWebRedirect) GITHUB_PAGES_HTTPS else DIRECT_URI

        fun buildLink(route: String, code: String, format: ShareLinkFormat = DIRECT_URI): String {
            val cleanRoute = route.trim().trim('/')
            val cleanCode = code.trim()
            return when (format) {
                DIRECT_URI -> "$DIRECT_SCHEME://$cleanRoute?data=$cleanCode"
                // Fragment, not query: browsers never send it to the Pages host, so player data stays client-side.
                GITHUB_PAGES_HTTPS -> "$GITHUB_PAGES_BASE_URL/$cleanRoute/#data=$cleanCode"
            }
        }
    }
}
