package dev.mako.vita.protocol

// The kinds of files by name and extension, under the names the reference gives their icons.

private fun table(vararg rows: Pair<String, String>): Map<String, String> =
    rows.flatMap { (icon, keys) -> keys.split(' ').map { it to icon } }.toMap()

private val byName: Map<String, String> = table(
    "agents" to "agents.md",
    "babel" to ".babelrc .babelrc.json babel.config.js babel.config.cjs babel.config.json babel.config.mjs",
    "bash" to ".bash_profile .bashrc .zprofile .zshenv .zshrc",
    "biome" to "biome.json biome.jsonc",
    "browserslist" to ".browserslistrc",
    "bun" to "bun.lock bun.lockb bunfig.toml",
    "claude" to "claude.md",
    "docker" to ".dockerignore compose.yaml compose.yml docker-compose.yaml docker-compose.yml docker-compose.override.yml dockerfile",
    "elixir" to "mix.lock",
    "eslint" to ".eslintignore .eslintrc .eslintrc.cjs .eslintrc.js .eslintrc.json .eslintrc.yaml .eslintrc.yml eslint.config.js eslint.config.cjs eslint.config.mjs eslint.config.mts eslint.config.ts",
    "git" to ".gitattributes .gitignore .gitkeep .gitmodules",
    "markdown" to "readme.md",
    "nextjs" to "next.config.js next.config.mjs next.config.mts next.config.ts",
    "npm" to "package.json",
    "oxc" to ".oxlintrc.json .oxlintrc.jsonc oxlint.config.ts oxlint.config.mts .oxfmtrc.json .oxfmtrc.jsonc oxfmt.config.ts oxfmt.config.mts",
    "pnpm" to "pnpm-lock.yaml pnpm-workspace.yaml pnpm-lock.yml pnpm-workspace.yml pnpmfile.js pnpmfile.cjs",
    "postcss" to ".postcssrc .postcssrc.json .postcssrc.yaml .postcssrc.yml postcss.config.js postcss.config.cjs postcss.config.mjs postcss.config.ts",
    "prettier" to ".prettierignore .prettierrc .prettierrc.json .prettierrc.cjs .prettierrc.js .prettierrc.mjs .prettierrc.toml .prettierrc.yaml .prettierrc.yml prettier.config.js prettier.config.cjs prettier.config.mjs",
    "rolldown" to "rolldown.config.js rolldown.config.ts rolldown.config.mjs rolldown.config.mts rolldown.config.cjs rolldown.config.cts",
    "ruby" to "gemfile rakefile",
    "stylelint" to ".stylelintignore .stylelintrc .stylelintrc.cjs .stylelintrc.js .stylelintrc.json .stylelintrc.mjs .stylelintrc.yaml .stylelintrc.yml stylelint.config.js stylelint.config.cjs stylelint.config.mjs",
    "svgo" to "svgo.config.js svgo.config.cjs svgo.config.mjs svgo.config.ts",
    "tailwind" to "tailwind.config.js tailwind.config.cjs tailwind.config.mjs tailwind.config.ts",
    "terraform" to ".terraform.lock.hcl",
    "typescript" to "tsconfig.json",
    "vite" to "vite.config.js vite.config.mjs vite.config.mts vite.config.ts",
    "vitest" to "vitest.config.js vitest.config.ts vitest.config.mjs vitest.config.mts vitest.config.cjs vitest.config.cts vitest.workspace.js vitest.workspace.ts vitest.workspace.mjs vitest.workspace.mts",
    "webpack" to "webpack.config.js webpack.config.babel.js webpack.config.cjs webpack.config.mjs webpack.config.ts",
)

private val byExtension: Map<String, String> = table(
    "astro" to "astro",
    "bash" to "bash fish sh zsh",
    "c" to "c h",
    "cpp" to "cc cpp cxx hh hpp hxx inl",
    "csharp" to "cs csx",
    "css" to "css less postcss",
    "database" to "db sql sqlite sqlite3",
    "elixir" to "ex exs",
    "font" to "eot woff woff2",
    "go" to "go",
    "graphql" to "gql graphql",
    "html" to "htm html",
    "image" to "avif bmp gif ico icns jpeg jpg png webp",
    "javascript" to "cjs js mjs",
    "javascript_test" to "test.js spec.js test.jsx spec.jsx",
    "json" to "json jsonc",
    "kotlin" to "kt kts",
    "markdown" to "md mdx mdx.tsx",
    "objc" to "m mm",
    "python" to "py pyi pyw pyx",
    "react" to "jsx tsx",
    "ruby" to "erb rake rb",
    "rust" to "rs",
    "sass" to "sass scss",
    "svelte" to "svelte",
    "svg" to "svg",
    "swift" to "swift",
    "table" to "csv tsv",
    "terraform" to "tf tfstate tfvars",
    "text" to "env env.development env.local env.production ini txt",
    "typescript" to "cts mts ts",
    "typescript_test" to "test.ts spec.ts test.tsx spec.tsx",
    "vscode" to "code-workspace",
    "vue" to "vue",
    "wasm" to "wasm",
    "yml" to "yml yaml",
    "zig" to "zig",
    "zip" to "7z bz2 gz jar rar tar tgz zip",
)

private val linePlace = Regex(":\\d+(?::\\d+)?$")

/** The kind of the file at [path], such as "kotlin", or "default". */
fun fileIcon(path: String): String {
    val name = pathName(path).replace(linePlace, "").lowercase()
    if (markdownMediaKind(name) == MdMediaKind.Video) return "video"
    byName[name]?.let { return it }
    if (name.startsWith("tsconfig.") && name.endsWith(".json")) return "typescript"
    var dot = name.indexOf('.')
    while (dot != -1) {
        byExtension[name.substring(dot + 1)]?.let { return it }
        dot = name.indexOf('.', dot + 1)
    }
    return "default"
}
