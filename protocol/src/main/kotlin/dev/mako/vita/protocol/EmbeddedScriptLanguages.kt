package dev.mako.vita.protocol

// Each line is a highlighter language and the file names and extensions written in it. Case matters.
private const val LANGUAGE_FILES = """
    1c: 1c
    abap: abap
    actionscript-3: as
    ada: ada adb ads
    angular-html: component.html
    angular-ts: component.ts
    apache: htaccess
    apex: trigger
    apl: apl
    applescript: applescript scpt
    ara: ara
    asciidoc: adoc asciidoc
    asm: asm
    astro: astro
    awk: awk
    ballerina: bal
    beancount: beancount
    berry: be
    bibtex: bib
    bicep: bicep
    blade: blade.php
    bsl: bsl
    c: c
    cairo: cairo
    cdc: cdc
    clarity: clar
    clojure: clj cljs cljc
    cmake: cmake CMakeLists.txt
    cmd: bat cmd
    cobol: cob cbl cobol
    codeowners: CODEOWNERS
    coffeescript: coffee
    cpp: cpp hpp cc cxx hh
    cql: cql
    crystal: cr
    csharp: cs
    css: css
    csv: csv
    cue: cue
    cypher: cypher cyp
    d: d
    dart: dart
    dax: dax
    desktop: desktop
    diff: diff patch
    dockerfile: Dockerfile dockerfile
    dotenv: env
    dream-maker: dm
    edge: edge
    elixir: ex exs
    elm: elm
    emacs-lisp: el
    erb: erb
    erlang: erl hrl
    f03: f03
    f08: f08
    f18: f18
    f77: f77
    fennel: fnl
    fish: fish
    fortran-fixed-form: f for
    fortran-free-form: f90 f95
    fsharp: fs fsi fsx
    ftl: ftl
    gdresource: tres res
    gdscript: gd
    gdshader: gdshader
    genie: gs
    gherkin: feature
    git-commit: COMMIT_EDITMSG
    git-rebase: git-rebase-todo
    gleam: gleam
    glimmer-js: gjs
    glimmer-ts: gts
    glsl: glsl vert frag
    gnuplot: gp plt gnuplot
    go: go
    graphql: graphql gql
    groovy: groovy gvy
    hack: hack
    haml: haml
    handlebars: hbs handlebars
    haskell: hs lhs
    haxe: hx
    hcl: hcl
    hjson: hjson
    hlsl: hlsl fx
    html: html htm
    http: http rest
    hxml: hxml
    hy: hy
    imba: imba
    ini: ini cfg
    java: java
    javascript: js mjs cjs
    jinja: jinja jinja2 j2
    jison: jison
    json: json
    json5: json5
    jsonc: jsonc
    jsonl: jsonl
    jsonnet: jsonnet libsonnet
    jssm: jssm
    jsx: jsx
    julia: jl
    kotlin: kt
    kts: kts
    kusto: kql
    lean4: lean
    less: less
    liquid: liquid
    lisp: lisp cl lsp
    lit: lit
    llvm: ll
    log: log
    logo: logo
    lua: lua
    luau: luau
    makefile: Makefile mk makefile
    markdown: md markdown
    marko: marko
    matlab: mat
    mdc: mdc
    mdx: mdx
    mermaid: mmd mermaid
    mipsasm: mips
    mojo: mojo 🔥
    move: move
    narrat: nar
    nextflow: nf
    nginx: conf
    nim: nim nims nimble
    nix: nix
    nushell: nu
    objective-cpp: h mm
    ocaml: ml mli mll mly
    odin: odin
    pascal: pas p
    perl: pm t
    php: php phtml
    plsql: pls
    po: po
    polar: polar
    postcss: pcss
    pot: pot
    potx: potx
    powerquery: pq pqm
    powershell: ps1 psm1 psd1
    prisma: prisma
    prolog: pl pro P
    properties: properties
    protobuf: proto
    pug: jade pug
    puppet: pp
    purescript: purs
    python: py pyw pyi BUCK BUILD PACKAGE WORKSPACE Tiltfile bazel bxl bzl bzlmod star sky
    ql: ql
    qml: qml
    qmldir: qmldir
    qss: qss
    r: r R
    racket: rkt rktl
    raku: raku p6 pl6
    razor: razor cshtml
    reg: reg
    regexp: regex
    rel: rel
    riscv: s
    rst: rst
    ruby: rb rbw rake gemspec jbuilder builder rabl arb ru podspec Gemfile Rakefile Guardfile Capfile Berksfile Brewfile Vagrantfile Thorfile Appraisals Dangerfile
    rust: rs
    sas: sas
    sass: sass
    scala: scala sc
    scheme: scm ss sld
    scss: scss
    sdbl: sdbl
    shader: shadergraph
    shaderlab: shader
    smalltalk: st
    solidity: sol
    soy: soy
    sparql: sparql rq
    splunk: spl
    sql: sql
    ssh-config: config
    stata: do ado dta
    stylus: styl stylus
    svelte: svelte
    swift: swift
    system-verilog: sv svh
    systemd: service socket device timer
    talonscript: talon
    tasl: tasl
    tcl: tcl
    templ: templ
    tex: cls tex ltx sty
    tf: tf
    tfvars: tfvars
    toml: toml
    tsv: tsv
    tsx: tsx
    turtle: ttl
    twig: twig
    typescript: ts mts cts
    typespec: tsp
    typst: typ
    v: vv
    vala: vala vapi
    vb: vb vbs bas
    verilog: v vh
    vhdl: vhd vhdl
    vimscript: vim
    vue: vue
    vue-vine: vine.ts
    vyper: vy
    wasm: wasm wat
    wgsl: wgsl
    wikitext: wiki mediawiki
    wit: wit
    wolfram: m wl nb
    xml: xml
    xsl: xsl xslt
    yaml: yaml
    yml: yml
    zenscript: zs
    zig: zig
    zsh: sh bash zsh
    文言: wy
"""

private val languageByFile: Map<String, String> by lazy {
    buildMap {
        for (line in LANGUAGE_FILES.trim().lines()) {
            val language = line.substringBefore(':').trim()
            for (file in line.substringAfter(':').trim().split(' ')) put(file, language)
        }
    }
}

private fun languageOfName(name: String): String? {
    languageByFile[name]?.let { return it }
    // A two-part extension such as `blade.php`: the longest ending of the last path segment that holds a dot.
    val segment = name.indexOfLast { it == '/' || it == '\\' } + 1
    var dot = name.indexOf('.', segment)
    while (dot >= 0) {
        val second = name.indexOf('.', dot + 2)
        if (second in 0 until name.length - 1) {
            languageByFile[name.substring(dot + 1)]?.let { return it }
            break
        }
        dot = name.indexOf('.', dot + 1)
    }
    return languageByFile[name.substringAfterLast('.', "")]
}

/** The highlighter language for the file at [path], or null when it is plain text. */
internal fun embeddedScriptFileLanguage(path: String): String? =
    languageOfName(path) ?: languageOfName(path.commandBaseName())

private val languageByDelimiter = mapOf(
    "py" to "python",
    "python" to "python",
    "js" to "javascript",
    "javascript" to "javascript",
    "ts" to "typescript",
    "typescript" to "typescript",
    "sql" to "sql",
    "json" to "json",
    "yaml" to "yaml",
    "yml" to "yaml",
    "toml" to "toml",
    "sh" to "shellscript",
    "bash" to "shellscript",
    "shell" to "shellscript",
    "rb" to "ruby",
    "ruby" to "ruby",
    "html" to "html",
    "css" to "css",
    "md" to "markdown",
    "markdown" to "markdown",
    "xml" to "xml",
    "diff" to "diff",
    "patch" to "diff",
)

/** The language a heredoc delimiter such as `PY` or `YAML` announces. */
internal fun embeddedScriptDelimiterLanguage(delimiter: String): String? = languageByDelimiter[delimiter.lowercase()]
