package dev.mako.vita.code.ui

import dev.mako.vita.protocol.MdLink
import dev.mako.vita.protocol.classifyLink
import dev.mako.vita.protocol.fileIcon

/** Line icons for kinds of files, in the style of [Icons]. */
object FileIcons {
    const val Code = Icons.Code
    const val Braces = Icons.Braces
    const val Text = Icons.Lines
    const val Brush = Icons.Brush
    const val Data = Icons.Data
    const val Table = Icons.Table
    const val Box = Icons.Package
    const val Film = Icons.Film
    const val Letter = Icons.Letter
    const val Agent = Icons.Agent
    const val Sound = Icons.Sound

    /** The icon for the file at [path], or for a folder when it ends in a separator. */
    fun of(path: String): String = if (path.endsWith("/") || path.endsWith("\\")) Icons.Folder else named(fileIcon(path))

    /** The icon for a kind from [fileIcon]. */
    fun named(kind: String): String = when (kind) {
        "agents", "claude", "mcp" -> Agent
        "bash" -> Icons.Terminal
        "css", "postcss", "sass", "tailwind", "bootstrap", "stylelint" -> Brush
        "database" -> Data
        "table" -> Table
        "docker", "npm", "pnpm", "bun", "zip", "wasm", "webpack", "vite", "rolldown" -> Box
        "font" -> Letter
        "git" -> Icons.Branch
        "image", "svg", "svgo" -> Icons.Image
        "json", "yml", "biome", "eslint", "prettier", "babel", "oxc", "browserslist", "vscode", "terraform", "graphql" -> Braces
        "markdown", "text" -> Text
        "video" -> Film
        "default" -> Icons.File
        else -> Code
    }
}

/** Marks of sites people link to often, on a 24-unit grid, to be filled. The drawings come from Simple Icons (CC0). */
internal object SiteIcons {
    private const val GitHub =
        "M12 .297c-6.63 0-12 5.373-12 12 0 5.303 3.438 9.8 8.205 11.385.6.113.82-.258.82-.577 0-.285-.01-1.04-.015-2.04-3.338.724-4.042-1.61-4.042-1.61C4.422 18.07 3.633 17.7 " +
            "3.633 17.7c-1.087-.744.084-.729.084-.729 1.205.084 1.838 1.236 1.838 1.236 1.07 1.835 2.809 1.305 3.495.998.108-.776.417-1.305.76-1.605-2.665-.3-5.466-1.332-5.466-5.93 " +
            "0-1.31.465-2.38 1.235-3.22-.135-.303-.54-1.523.105-3.176 0 0 1.005-.322 3.3 1.23.96-.267 1.98-.399 3-.405 1.02.006 2.04.138 3 .405 2.28-1.552 3.285-1.23 3.285-1.23.645 " +
            "1.653.24 2.873.12 3.176.765.84 1.23 1.91 1.23 3.22 0 4.61-2.805 5.625-5.475 5.92.42.36.81 1.096.81 2.22 0 1.606-.015 2.896-.015 3.286 0 .315.21.69.825.57C20.565 22.092 24 " +
            "17.592 24 12.297c0-6.627-5.373-12-12-12"
    private const val GitLab =
        "m23.6004 9.5927-.0337-.0862L20.3.9814a.851.851 0 0 0-.3362-.405.8748.8748 0 0 0-.9997.0539.8748.8748 0 0 0-.29.4399l-2.2055 6.748H7.5375l-2.2057-6.748a.8573.8573 0 0 " +
            "0-.29-.4412.8748.8748 0 0 0-.9997-.0537.8585.8585 0 0 0-.3362.4049L.4332 9.5015l-.0325.0862a6.0657 6.0657 0 0 0 2.0119 7.0105l.0113.0087.03.0213 4.976 3.7264 2.462 1.8633 " +
            "1.4995 1.1321a1.0085 1.0085 0 0 0 1.2197 0l1.4995-1.1321 2.4619-1.8633 5.006-3.7489.0125-.01a6.0682 6.0682 0 0 0 2.0094-7.003z"
    private const val Bitbucket =
        "M0.778 1.213a0.768 0.768 0 0 0 -0.768 0.892l3.263 19.81c0.084 0.5 0.515 0.868 1.022 0.873H19.95a0.772 0.772 0 0 0 0.77 -0.646l3.27 -20.03a0.768 0.768 0 0 0 -0.768 " +
            "-0.891zM14.52 15.53H9.522L8.17 8.466h7.561z"

    fun of(link: String): String? {
        val host = (classifyLink(link) as? MdLink.Web)?.host?.removePrefix("www.") ?: return null
        return when {
            host == "github.com" || host == "gist.github.com" -> GitHub
            host == "gitlab.com" -> GitLab
            host == "bitbucket.org" -> Bitbucket
            else -> null
        }
    }
}
