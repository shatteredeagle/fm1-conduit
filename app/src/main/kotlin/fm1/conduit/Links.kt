package fm1.conduit

/** Where Conduit lives. The update feed is the `latest.json` the Release workflow publishes with every version. */
object Links {
    const val REPO = "https://github.com/shatteredeagle/fm1-conduit"
    const val FEED = "$REPO/releases/latest/download/latest.json"
}
