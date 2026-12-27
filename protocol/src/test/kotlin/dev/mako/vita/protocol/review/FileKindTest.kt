package dev.mako.vita.protocol.review

import org.junit.Assert.assertEquals
import org.junit.Test

class FileKindTest {
    private fun all(kind: FileKind, paths: String) = paths.trim().lines().forEach { assertEquals(it, kind, fileKind(it.trim())) }

    @Test
    fun `tests are told by their name or their folder`() = all(FileKind.Tests, """
        src/foo.spec.js
        src/format.test-d.ts
        src/Button.stories.svelte
        src/Button.story.ts
        src/Button.cy.tsx
        src/agent.eval.ts
        packages/parser/test.js
        src/Spec.TSX
        polls/Tests.py
        core/src/session/tests.rs
        pkg/server_test.go
        spec/models/user_spec.rb
        Sources/URLTests.swift
        src/main/java/RequestTest.java
        ios/ParserTests.mm
        scripts/install.bats
        modules/network/main.tftest.hcl
        modules/network/main.tftest.json
        build/Deploy.Tests.ps1
        src/androidTest/kotlin/dev/Screen.kt
        lib/src/integrationTest/resources/data.csv
        src/host/ut_host/SearchTests.cpp
        base/files/path_unittest.cc
        clang/unittests/Format/FormatTestComments.cpp
        clang/unittests/Format/Helpers.h
        tests/README.md
    """)

    @Test
    fun `what tests need is kept apart from them`() = all(FileKind.Mocks, """
        test/fixtures/pr.json
        src/MockTransport.ts
        src/Foo.Mock.ts
        __mocks__/Button.stories.tsx
        src/__snapshots__/view.test.ts.snap
        lib/src/testFixtures/kotlin/Users.kt
        Api/OrderTests.Prints.verified.txt
        Api/OrderTests.Prints.approved.json
        __fixtures__/README
    """)

    @Test
    fun `written by a tool`() = all(FileKind.Generated, """
        go.work.sum
        MODULE.bazel.lock
        proto/user_pb2_grpc.pyi
        proto/user.pb-c.c
        proto/user.pb-c.h
        api/v1/zz_generated.deepcopy.go
        Forms/MainForm.Designer.cs
        dist/app.MIN.JS
        src/Button.stories.generated.ts
    """)

    @Test
    fun `words for people`() = all(FileKind.Docs, """
        README
        LICENCE
        LICENSE-MIT
        crates/ecs/LICENSE-APACHE
        LICENSE-APACHE-2.0
        docs/python_unittest.md
        unittests/README.md
        docs/api.spec-d.md
    """)

    @Test
    fun `names that only look like it are code`() = all(FileKind.Code, """
        bin/license-check
        src/License.ts
        Orders/Order.Approved.cs
        src/latest.ts
        src/contest.py
        src/Mockup.ts
        Source/svg/SVGTests.cpp
        lldb/source/Utility/FileSpec.cpp
        ios/NativeCameraSpec.mm
        src/speedTest/index.ts
        config/locales/devise.cy.yml
        scripts/test.json
        requirements/base.txt
        CMakeLists.txt
    """)

    private fun order(vararg paths: String) =
        reviewOrder(parsePatch(paths.joinToString("") { "diff --git a/$it b/$it\n--- a/$it\n+++ b/$it\n@@ -1,1 +1,1 @@\n-a\n+import \"./z\"\n" }).files).map { it.path }

    @Test
    fun `source, then tests, then what tools wrote, and every folder together`() {
        assertEquals(
            listOf("package.json", "server/device/Host.ts", "server/device/Host.test.ts", "server/ws.ts", "web/settings.ts", "web/settings.test.ts", "pnpm-lock.yaml"),
            order("pnpm-lock.yaml", "web/settings.test.ts", "server/ws.ts", "package.json", "server/device/Host.test.ts", "web/settings.ts", "server/device/Host.ts"),
        )
        assertEquals("what a file imports moves nothing", listOf("src/a.ts", "src/b.ts", "src/z.ts"), order("src/z.ts", "src/b.ts", "src/a.ts"))
    }
}
