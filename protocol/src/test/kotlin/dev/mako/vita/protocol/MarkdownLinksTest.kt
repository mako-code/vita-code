package dev.mako.vita.protocol

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cases come from the reference's own tests for the same rules. */
class MarkdownLinksTest {
    @Test fun classifiesLinks() {
        assertEquals(
            MdLink.File(FileSpot("/Users/me/project/src/main.ts", 42, 7), "typescript", "main.ts · L42:C7"),
            classifyLink("file:///Users/me/project/src/main.ts#L42C7"),
        )
        assertEquals(MdLink.File(FileSpot("apps/mobile/src/index.ts", 10), "typescript", "index.ts · L10"), classifyLink("apps/mobile/src/index.ts:10"))
        assertEquals("agents", (classifyLink("AGENTS.md") as MdLink.File).icon)
        assertEquals("npm", (classifyLink("package.json") as MdLink.File).icon)
        assertEquals(MdLink.Web("https://x.dev/a", "x.dev"), classifyLink("//x.dev/a"))
        assertEquals(MdLink.Web("http://127.0.0.1:3000/", "127.0.0.1"), classifyLink("http://127.0.0.1:3000"))
        assertTrue((classifyLink("https://x.dev/a.PDF?x=1#p") as MdLink.Web).pdf)
        assertEquals(MdLink.Contact("mailto:a@b.c"), classifyLink("mailto:a@b.c"))
        assertEquals(MdLink.Other("javascript:alert(1)"), classifyLink("javascript:alert(1)"))
        assertEquals(MdLink.Other("#part"), classifyLink("#part"))
    }

    /** What a tap opens is what the loader reads, not what the words look like. */
    @Test fun aLinkIsLocalOnlyWhenItsLoaderSaysSo() {
        val deceptive = mapOf(
            "http://evil.com\\@localhost:3000/" to "evil.com", "http://evil.com\\\\@localhost:3000/" to "evil.com", "http://evil.com\\.localhost:3000/" to "evil.com",
            "http://evil.com/@localhost:3000/" to "evil.com", "http://localhost@evil.com/" to "evil.com", "http://localhost.evil.com:3000/" to "localhost.evil.com",
            "http://evil.com#@localhost:3000/" to "evil.com", "http://evil.com?@localhost/" to "evil.com",
            "http://127.0.0.1.evil.com/" to "127.0.0.1.evil.com", "HTTP://EVIL.COM\\@127.0.0.1/" to "evil.com",
        )
        for ((href, host) in deceptive) {
            val link = classifyLink(href)
            assertTrue("$href is $link", link is MdLink.Web)
            link as MdLink.Web
            assertEquals(href, host, link.host)
            val loaded = link.url.toHttpUrlOrNull()
            assertEquals(href, loaded?.host, link.host)
            assertEquals(href, loaded.toString(), link.url)
            assertNull(href, loopbackAddress(link.url))
        }
        val trick = classifyLink("http://evil.com\\@localhost:3000/") as MdLink.Web
        assertEquals("evil.com", trick.host)
        assertEquals("http://evil.com/@localhost:3000/", trick.url)
        for (href in listOf("http://localhost:3000/x", "http://user@localhost:3000/", "http://127.0.0.1:5173", "http://[::1]:8080/", "http://0.0.0.0:3000"))
            assertNotNull(href, loopbackAddress((classifyLink(href) as MdLink.Web).url))
    }

    @Test fun aLongHostKeepsTheEndThatSaysWhoseItIs() {
        assertEquals("example.com", shortHost("https://example.com/a?b=1"))
        assertEquals("localhost:3000", shortHost("http://localhost:3000/"))
        assertEquals("evil.example", shortHost("https://github.com@evil.example/login"))
        assertEquals("…on.continue.verify.evil.example", shortHost("https://accounts.google.com.signin.session.continue.verify.evil.example/x"))
        assertNull(shortHost("vitacode://threads/e/t"))
        assertNull(shortHost("https://a b/"))
    }

    @Test fun threadAndWorkflowLinks() {
        assertEquals(MdLink.Thread(null, "t-1", false), classifyLink("t3-thread://v1/t-1"))
        assertEquals(MdLink.Thread("env", "a/b", false), classifyLink("t3-thread://v2/env/a/b"))
        assertEquals(MdLink.Thread("en.v", "t 1", true), classifyLink("$HostedApp/threads/en%2Ev/t%201"))
        assertEquals(MdLink.Thread("env", "t1", true), classifyLink("https://my.host/env/t1", listOf("https://my.host")))
        assertTrue(classifyLink("https://my.host/settings/keys", listOf("https://my.host")) is MdLink.Web)
        assertTrue(classifyLink("https://my.host/env/t1") is MdLink.Web)
        assertNull(parseThreadLink("t3-thread://v2/env"))
        assertEquals(MdLink.WorkflowRun("env", "run 1"), classifyLink("/workflows?env=env&run=run%201"))
        assertNull(parseWorkflowRun("/workflows?env=env"))
    }

    @Test fun inlineCodeThatIsAFile() {
        val cases = mapOf(
            "src\\main.ts" to "src/main.ts", "allocator.cc:217" to "allocator.cc:217", "src/http.ts:42-64" to "src/http.ts:42-64", "docker/Dockerfile" to "docker/Dockerfile",
            "api/Pipfile" to "api/Pipfile", "/Users/me/Path Test/notes with spaces.md" to "/Users/me/Path Test/notes with spaces.md", "~\\@work\\notes.md" to "~/@work/notes.md",
            "/home/u/a.ts#L12" to "/home/u/a.ts#L12", "src/a.ts#L12C5-L14C2" to "src/a.ts#L12C5-L14C2", "routes/\$threadId.tsx" to "routes/\$threadId.tsx", "config/.café" to "config/.café",
        )
        for ((code, path) in cases) assertEquals(path, codeFilePath(code))
        for (code in listOf(
            "origin/main", "z-ai/glm-5.3", "!dist/index.js", "src/a.ts,src/b.ts", "make&&./run.sh", "docs/R&D/notes.md", "odd/C%23.md", "/tmp/claude-1000/...", "~/", "./", "../", "/",
            "cd /tmp && ls", "~\\$235/mo", "\\$0.50", "~/src/C#/Program.cs", "/Users/me/What?.md", "\$HOME/.zshrc", "\$XDG_CONFIG_HOME/app/config.toml", "/usr/bin/python3 -m venv .venv",
        )) assertNull(code, codeFilePath(code))
    }

    @Test fun inlineCodePattern() {
        for (code in listOf(
            "~\\@work\\notes.md", "routes/\$threadId.tsx", "/home/u/a.ts#L12", "src/routes/[id=integer]/+page.svelte", "src/routes/[[lang=locale]]/+page.server.ts:3:5", "src/routes/[...rest=path]/+page.ts",
            "src/routes/{-\$locale}/about.tsx", "src/routes/files/{$}.tsx", "posts.{-\$category}.tsx:3", "files.{$}.tsx#L10", "apps/web/.env", "config/.gitignore", ".gitignore:3", "Makefile:3", "Pipfile:3",
            "bin/python3.12", "src/數學.ts:2", "~/Library/Mobile Documents/notes.md", "C:\\repo\\a.ts", "C:\\Program Files\\app\\a.exe",
        )) assertTrue(code, isInlineCodeFileLink(code))
        for (code in listOf(
            "~\\$235/mo", "\$HOME/.zshrc", "~/src/C#/Program.cs", "/Users/me/What?.md", "\${dir}/file.ts", "\${dir}.ts:3", "a=b/c.ts", "127.0.0.1:4176", "10.0.0.5:22", "example.com:8080", "api.example.dev:443",
            "useMemo", "https://example.com/a.ts", "vp test run", "/tmp/claude-1000/...", "[[a=b]]".repeat(30) + "/x=",
        )) assertFalse(code, isInlineCodeFileLink(code))
        assertFalse(isInlineCodeFileLink("C:\\repo\\a.ts", false))
        assertFalse(isInlineCodeFileLink("C:\\Program Files\\app\\a.exe", false))
        assertTrue(isInlineCodeFileLink("/home/a/b.ts", false))
    }

    @Test fun fileLinks() {
        val cases = mapOf(
            "C:%5Crepo%5Cimage.png" to "C:\\repo\\image.png", "app/routes/posts.\$postId.tsx" to "app/routes/posts.\$postId.tsx", "app/(marketing)/page.tsx:12" to "app/(marketing)/page.tsx",
            "pages/posts/%5Bid%5D.tsx" to "pages/posts/[id].tsx", "~\\@work\\notes.md" to "~/@work/notes.md", "docs/R&D/notes.md" to "docs/R&D/notes.md", "it's.md" to "it's.md", "a,b.md" to "a,b.md",
            "hi!.md" to "hi!.md", "odd/C%23.md" to "odd/C#.md", ".gitignore:3" to ".gitignore", "Pipfile" to "Pipfile", "pastexam/線性代數/exam_易志偉.pdf" to "pastexam/線性代數/exam_易志偉.pdf",
            "Résumé%20final.pdf" to "Résumé final.pdf", "資料.備份" to "資料.備份", "%E2%80%8C/home/user/cases.zip" to "/home/user/cases.zip", "patches/" to "patches/",
        )
        for ((href, path) in cases) assertEquals(href, path, parseFileLink(href)?.path)
        for (href in listOf(
            "Q&A", "foo&bar", "?a=1&b=2", "https://example.com/docs", "TODO:12", "me@example.com", "sandbox://server/share/notes.txt", "sandbox:/%2Fserver/share/notes.txt", "~\\$235/mo", "a=b/c.ts", "\${dir}/file.ts",
            "[[a=b]]".repeat(30) + "/x=", "/api/users", "mailto:a@b.c",
        )) assertNull(href, parseFileLink(href))
        assertEquals(FileSpot("/repo/src/http.ts", 42, endLine = 64), parseFileLink("/repo/src/http.ts:42-64"))
        assertEquals(FileSpot("/repo/src/http.ts", 42, endLine = 64), parseFileLink("/repo/src/http.ts#L42-L64"))
        assertEquals(FileSpot("/Users/me/x/brief #final.txt", 3, 2), parseFileLink("Sandbox:/Users/me/x/brief%20%23final.txt#L3C2"))
    }

    @Test fun resolvesAgainstTheProject() {
        fun target(href: String, cwd: String? = null, folder: String? = cwd) = resolveFileLink(href, cwd, folder)?.toString()
        assertEquals("/workspace/project/docs/My File.md", target("docs/My%20File.md", "/workspace/project"))
        assertEquals("C:\\repo\\src\\Example.cs", target("src/Example.cs", "C:\\repo"))
        assertEquals("C:\\repo\\src\\Example.cs", target("src\\Example.cs", "C:\\repo"))
        assertEquals("/repo/docs/operations/a.md:12", target("../operations/a.md:12", "/repo", "/repo/docs/internals"))
        assertEquals("/tmp/artifacts/link/../only.txt", target("/tmp/artifacts/link/../only.txt", "/repo"))
        assertEquals("/Users/me/project/script.ts:10", target("script.ts:10", "/Users/me/project"))
        assertEquals("/Users/me/project/src/main.ts:42:7", target("/Users/me/project/src/main.ts#L42C7"))
        assertEquals("/Users/me/notes/a.md", target("~/notes/a.md", "/Users/me/project"))
        assertEquals("D:/Programme/t3code/a.tsx:69", target("/D:/Programme/t3code/a.tsx#L69"))
        assertEquals("C:\\Users\\report.md:7", target("sandbox:C:%5CUsers%5Creport.md#L7", "C:\\work"))
        assertEquals("\\\\server\\share\\workspace-image.svg", target("file://server/share/workspace-image.svg", "\\\\server\\share"))
        for (href in listOf("file://attacker.test/s/x.ts", "\\\\attacker.test\\s\\x.ts")) assertNull(target(href, "\\\\server\\share"))
    }

    @Test fun pathsInProse() {
        fun paths(text: String, drives: Boolean? = null) = absoluteFilePaths(text, drives).map { text.substring(it) }
        val single = mapOf(
            "see “/tmp/dir/file.ts” now" to "/tmp/dir/file.ts", "see «/tmp/dir/file.ts» now" to "/tmp/dir/file.ts", "see C:\\Users\\me\\clip.mp4 now" to "C:\\Users\\me\\clip.mp4",
            "see C:/Users/me/clip.mp4 now" to "C:/Users/me/clip.mp4", "See /repo/me/project/scripts/deploy:42 now" to "/repo/me/project/scripts/deploy:42",
            "See /repo/me/project/scripts/deploy#L42 now" to "/repo/me/project/scripts/deploy#L42", "see /tmp/dir/file.ts… and more" to "/tmp/dir/file.ts", "Did you read /home/u/a.ts?" to "/home/u/a.ts",
            "see /tmp/dir/file.ts—the handler" to "/tmp/dir/file.ts", "see /tmp/dir/file.ts:12–that one" to "/tmp/dir/file.ts:12", "see /tmp/draft—final.md now" to "/tmp/draft—final.md",
            "see /tmp/a—b/file.ts now" to "/tmp/a—b/file.ts", "see /tmp/a.md—b.md:12 now" to "/tmp/a.md—b.md:12", "see (/tmp/draft—final.md) now" to "/tmp/draft—final.md", "見 /tmp/plan（中文）.md。好" to "/tmp/plan（中文）.md",
        )
        for ((text, path) in single) assertEquals(text, listOf(path), paths(text))
        for (text in listOf("see /repo/src/http.ts now", "see /home/u/issue#12/log.txt now", "see /Users/me/What?.md now", "GET /api/users.json")) assertEquals(text, emptyList<String>(), paths(text))
        assertEquals(listOf("/tmp/c.md"), paths("see C:\\a\\b.md and /tmp/c.md", false))
        assertEquals(listOf("/tmp/a.md", "/tmp/b.md"), paths("/tmp/a.md,/tmp/b.md"))
    }

    @Test fun labelsThatNameTheirFile() {
        assertFalse(isFileLinkLabel("validates the input", "/repo/src/example.ts:12"))
        assertTrue(isFileLinkLabel("example.ts:12", "/repo/src/example.ts:12"))
        assertTrue(isFileLinkLabel("src/example.ts", "/repo/src/example.ts:12"))
        assertFalse(isFileLinkLabel("example.ts:13", "/repo/src/example.ts:12"))
    }

    @Test fun filesWithOneNameShowTheirFolders() {
        val parents = fileParents(listOf("/r/a/x/index.ts", "/r/b/x/index.ts", "/r/c/main.ts"))
        assertEquals(mapOf("/r/a/x/index.ts" to "a/x", "/r/b/x/index.ts" to "b/x"), parents)
        assertEquals("index.ts · a/x · L3–9", FileSpot("/r/a/x/index.ts", 3, endLine = 9).label("a/x"))
    }

    @Test fun images() {
        assertEquals(MdImageSource.Direct("https://x.dev/a.png"), classifyImage("//x.dev/a.png"))
        assertEquals(MdImageSource.HostFile("/repo/a b.png", true), classifyImage("a%20b.png", "/repo"))
        assertEquals(MdImageSource.HostFile("/tmp/a.png", false), classifyImage("file:///tmp/a.png"))
        assertEquals(MdImageSource.Blocked, classifyImage("a.png"))
        assertEquals(MdImageSource.Blocked, classifyImage("https://a b/x.png"))
        assertEquals(MdImageSource.Direct("data:image/png;base64,AA"), classifyImage("data:image/png;base64,AA"))
        assertEquals(MdImageSource.Blocked, classifyImage("\\\\evil\\s\\a.png", "/repo"))
        assertEquals("/repo/a b.png", imageSizeKey("</repo/a%20b.png>"))
        assertEquals("https://x.dev/a.png", imageSizeKey("https://x.dev/a.png?x=1"))
        assertEquals("typescript_test", fileIcon("src/a.test.ts"))
        assertEquals("default", fileIcon("src/thing"))
    }

    @Test fun whoGetsToKnowThatAPictureIsRead() {
        val own = listOf("tower.tail1234.ts.net")
        for (url in listOf(
            "data:image/png;base64,AA", "blob:x", "http://localhost:3000/a.png", "http://127.0.0.1:5173/a.png", "https://tower.tail1234.ts.net:3773/api/assets/a.png",
            "https://private-user-images.githubusercontent.com/1/2.png?jwt=x", "https://raw.githubusercontent.com/o/r/main/a.png", "https://github.com/user-attachments/assets/1b2c",
        )) assertNull(url, strangerHost(url, own))
        val strangers = mapOf(
            "https://pictures.example/p.png?d=secret" to "pictures.example", "http://10.0.0.7/a.png" to "10.0.0.7", "https://github.com/o/r/raw/main/a.png" to "github.com",
            "https://githubusercontent.com.evil.example/a.png" to "githubusercontent.com.evil.example", "https://evilgithubusercontent.com/a.png" to "evilgithubusercontent.com",
            "https://evil.example\\@raw.githubusercontent.com/a.png" to "evil.example", "https://github.com.evil.example/user-attachments/assets/1" to "github.com.evil.example",
            "https://evil.example/user-attachments/x.png" to "evil.example", "https://tower.tail1234.ts.net.evil.example/a.png" to "tower.tail1234.ts.net.evil.example",
        )
        for ((url, host) in strangers) assertEquals(url, host, strangerHost(url, own))
    }

    @Test fun mentionsInProse() {
        val skills = assertPattern(skillMentions(listOf("verify", "verify-pr")))
        assertEquals(listOf("\$verify-pr", "\$verify"), skills.findAll("Run \$verify-pr, a\$verify, \$verify. \$verifyx").map { it.value }.toList())
        val models = assertPattern(modelMentions(listOf("codex/gpt-6", "codex/gpt-6.1")))
        assertEquals(listOf("codex/gpt-6.1", "codex/gpt-6"), models.findAll("Use codex/gpt-6.1 or (codex/gpt-6). xcodex/gpt-6 codex/gpt-6-mini").map { it.value }.toList())
        assertNull(mentions(emptyList(), emptyList()))
    }

    private fun assertPattern(pattern: Regex?): Regex {
        assertNotNull(pattern)
        return pattern!!
    }

    @Test fun `a PDF preview uses only HTTPS documents and keeps the address and page intact`() {
        val link = "https://docs.example/notes%20v2.PDF?x=3#page=2"
        assertEquals(link, webPdfAddress(link)?.toString())
        for (page in listOf(
            "https://docs.example/notes.html?file=doc.pdf", "https://docs.example/list#notes.pdf",
            "http://docs.example/one.pdf", "https://dev.local/chart.pdf", "https://127.0.0.1/manual.pdf",
            "https://[::1]/private.pdf", "https://192.168.10.3/notes.pdf", "https://files.localhost/a.pdf",
            "https://intranet/a.pdf", "https://docs.example:2222/notes.pdf", "https://person@docs.example/info.pdf",
        )) assertNull(page, webPdfAddress(page))
    }
}
