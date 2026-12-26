package com.skeler.scanely.core.text.code

/** How a language is read. */
internal sealed interface CodeStyle {
    /** Words, strings and comments: most programming languages. */
    class Words(
        keywords: String,
        types: String = "",
        val lineComments: List<String> = listOf("//"),
        val blockComments: List<Pair<String, String>> = listOf("/*" to "*/"),
        /** The marks a string can begin with, longest first. */
        val strings: List<String> = listOf("\"", "'"),
        /** Those of [strings] that go on over lines. */
        val longStrings: Set<String> = emptySet(),
        val marks: Set<CodeMark> = emptySet()
    ) : CodeStyle {
        val keywords: Set<String> = keywords.split(' ').toSet()
        val types: Set<String> = types.split(' ').toSet()
    }

    data object Markup : CodeStyle
    data object Sheet : CodeStyle
    data object Settings : CodeStyle
    data object Changes : CodeStyle
}

/** What sets a language apart from the others. */
internal enum class CodeMark {
    /** A word with a capital is a type. */
    CAPITAL_TYPES,
    IGNORES_CASE,

    /** `#include` at the start of a line. */
    HASH_LINES,

    /** `@Test`, `@decorator`. */
    AT_NAMES,

    /** `$name`. */
    DOLLAR_NAMES,

    /** `/a+/g`. */
    SLASH_PATTERNS,

    /** `'a`, a lifetime or a type's name, is no string. */
    QUOTED_NAMES,

    /** A string before a colon is a name. */
    STRING_KEYS,

    /** Words may have a dash in them. */
    DASHED_WORDS,

    /** `"${name}"`: a string with program text in it. */
    BRACE_TEMPLATES,

    /** `'${name}'` too. */
    SINGLE_QUOTE_TEMPLATES,

    /** `"$(command)"`. */
    PARENTHESIS_TEMPLATES,

    /** `"#{name}"`. */
    HASH_TEMPLATES,

    /** A backslash is a character like others in single quotes. */
    RAW_SINGLE_QUOTES
}

internal object CodeLanguages {

    private const val C_WORDS =
        "auto break case const continue default do else enum extern for goto if inline register restrict " +
            "return sizeof " +
            "static struct switch typedef union volatile while NULL true false"
    private const val C_TYPES =
        "void char short int long float double signed unsigned bool size_t ssize_t int8_t int16_t int32_t int64_t " +
            "uint8_t uint16_t uint32_t uint64_t FILE"

    private val c = CodeStyle.Words(C_WORDS, C_TYPES, marks = setOf(CodeMark.HASH_LINES))

    private val cpp = CodeStyle.Words(
        "$C_WORDS alignas alignof and asm catch class co_await co_return co_yield concept const_cast consteval " +
            "constexpr constinit decltype delete dynamic_cast explicit export final friend mutable namespace new " +
            "noexcept not nullptr operator or override private protected public reinterpret_cast requires " +
            "static_assert static_cast template this thread_local throw try typeid typename using virtual",
        "$C_TYPES wchar_t char8_t char16_t char32_t string string_view vector map set unordered_map unordered_set " +
            "pair tuple array deque list queue stack optional variant unique_ptr shared_ptr weak_ptr function",
        marks = setOf(CodeMark.HASH_LINES)
    )

    private val java = CodeStyle.Words(
        "abstract assert break case catch class const continue default do else enum extends final finally " +
            "for goto if " +
            "implements import instanceof interface native new non-sealed package permits private protected public " +
            "record return sealed static strictfp super switch synchronized this throw throws transient try var " +
            "volatile while yield true false null",
        "boolean byte char double float int long short void",
        strings = listOf("\"\"\"", "\"", "'"),
        longStrings = setOf("\"\"\""),
        marks = setOf(CodeMark.CAPITAL_TYPES, CodeMark.AT_NAMES)
    )

    private val kotlin = CodeStyle.Words(
        "abstract actual annotation as break by catch class companion const constructor continue crossinline data do " +
            "else enum expect external final finally for fun get if import in infix init inline inner interface " +
            "internal is lateinit noinline null object open operator out override package private protected public " +
            "reified return sealed set super suspend tailrec this throw true false try typealias typeof " +
            "val value var " +
            "vararg when where while",
        strings = listOf("\"\"\"", "\"", "'"),
        longStrings = setOf("\"\"\""),
        marks = setOf(CodeMark.BRACE_TEMPLATES, CodeMark.CAPITAL_TYPES, CodeMark.AT_NAMES)
    )

    private val csharp = CodeStyle.Words(
        "abstract as async await base break case catch checked class const continue default delegate do else enum " +
            "event explicit extern finally fixed for foreach get goto if implicit in init interface internal is lock " +
            "namespace new null operator out override params partial private protected public readonly record ref " +
            "return sealed set sizeof stackalloc static struct switch this throw true false try typeof unchecked " +
            "unsafe using var virtual volatile when where while yield",
        "bool byte char decimal double dynamic float int long nint nuint object sbyte short string uint " +
            "ulong ushort void",
        strings = listOf("\"\"\"", "\"", "'"),
        longStrings = setOf("\"\"\""),
        marks = setOf(CodeMark.CAPITAL_TYPES, CodeMark.HASH_LINES)
    )

    private const val JS_WORDS =
        "as async await break case catch class const continue debugger default delete do else export extends finally " +
            "for from function get if import in instanceof let new null of return set static super switch this throw " +
            "true false try typeof undefined var void while with yield NaN Infinity"

    private val javascript = CodeStyle.Words(
        JS_WORDS,
        strings = listOf("`", "\"", "'"),
        longStrings = setOf("`"),
        marks = setOf(CodeMark.BRACE_TEMPLATES, CodeMark.CAPITAL_TYPES, CodeMark.AT_NAMES, CodeMark.SLASH_PATTERNS)
    )

    private val typescript = CodeStyle.Words(
        "$JS_WORDS abstract asserts declare enum implements infer interface is keyof module namespace override " +
            "private protected public readonly satisfies type unique",
        "any bigint boolean never number object string symbol unknown",
        strings = listOf("`", "\"", "'"),
        longStrings = setOf("`"),
        marks = setOf(CodeMark.BRACE_TEMPLATES, CodeMark.CAPITAL_TYPES, CodeMark.AT_NAMES, CodeMark.SLASH_PATTERNS)
    )

    private val python = CodeStyle.Words(
        "and as assert async await break case class continue def del elif else except finally for from global if " +
            "import in is lambda match nonlocal not or pass raise return try while with yield True False None",
        "bool bytearray bytes complex dict float frozenset int list object set str tuple type",
        lineComments = listOf("#"),
        blockComments = emptyList(),
        strings = listOf("\"\"\"", "'''", "\"", "'"),
        longStrings = setOf("\"\"\"", "'''"),
        marks = setOf(CodeMark.AT_NAMES, CodeMark.CAPITAL_TYPES)
    )

    private val go = CodeStyle.Words(
        "break case chan const continue default defer else fallthrough for func go goto if import interface map " +
            "package range return select struct switch type var true false nil iota",
        "any bool byte comparable complex64 complex128 error float32 float64 int int8 int16 int32 int64 rune string " +
            "uint uint8 uint16 uint32 uint64 uintptr",
        strings = listOf("`", "\"", "'"),
        longStrings = setOf("`")
    )

    private val rust = CodeStyle.Words(
        "as async await break const continue crate dyn else enum extern fn for if impl in let loop match " +
            "mod move mut " +
            "pub ref return self static struct super trait type union unsafe use where while true false",
        "bool char f32 f64 i8 i16 i32 i64 i128 isize str u8 u16 u32 u64 u128 usize",
        longStrings = setOf("\""),
        marks = setOf(CodeMark.CAPITAL_TYPES, CodeMark.QUOTED_NAMES, CodeMark.HASH_LINES)
    )

    private val swift = CodeStyle.Words(
        "actor any as associatedtype async await break case catch class continue convenience default defer deinit " +
            "didSet do dynamic else enum extension fallthrough false fileprivate final for func get guard " +
            "if import in " +
            "indirect infix init inout internal is lazy let mutating nil nonisolated nonmutating open operator " +
            "optional override postfix prefix private protocol public repeat required rethrows return self set some " +
            "static struct subscript super switch throw throws true try typealias unowned var weak where while willSet",
        strings = listOf("\"\"\"", "\""),
        longStrings = setOf("\"\"\""),
        marks = setOf(CodeMark.CAPITAL_TYPES, CodeMark.AT_NAMES, CodeMark.HASH_LINES)
    )

    private val dart = CodeStyle.Words(
        "abstract as assert async await break case catch class const continue covariant default deferred do dynamic " +
            "else enum export extends extension external factory false final finally for get hide if implements " +
            "import in interface is late library mixin new null of on operator part required rethrow return sealed " +
            "set show static super switch sync this throw true try typedef var when while with yield",
        "bool double int num void",
        strings = listOf("\"\"\"", "'''", "\"", "'"),
        longStrings = setOf("\"\"\"", "'''"),
        marks = setOf(
            CodeMark.SINGLE_QUOTE_TEMPLATES,
            CodeMark.BRACE_TEMPLATES,
            CodeMark.CAPITAL_TYPES,
            CodeMark.AT_NAMES
        )
    )

    private val scala = CodeStyle.Words(
        "abstract case catch class def do else enum export extends extension final finally for forSome given if " +
            "implicit import lazy match new null object override package private protected return sealed super then " +
            "this throw trait true false try type using val var while with yield",
        strings = listOf("\"\"\"", "\"", "'"),
        longStrings = setOf("\"\"\""),
        marks = setOf(CodeMark.BRACE_TEMPLATES, CodeMark.CAPITAL_TYPES, CodeMark.AT_NAMES)
    )

    private val php = CodeStyle.Words(
        "abstract and array as break callable case catch class clone const continue declare default do echo else " +
            "elseif empty enddeclare endfor endforeach endif endswitch endwhile enum extends final finally fn for " +
            "foreach function global goto if implements include include_once instanceof insteadof " +
            "interface isset list " +
            "match namespace new or print private protected public readonly require require_once return static " +
            "switch throw trait try unset use var while xor yield true false null TRUE FALSE NULL",
        "bool float int iterable mixed never object string void",
        lineComments = listOf("//", "#"),
        longStrings = setOf("\"", "'"),
        marks = setOf(CodeMark.BRACE_TEMPLATES, CodeMark.CAPITAL_TYPES, CodeMark.DOLLAR_NAMES)
    )

    private val ruby = CodeStyle.Words(
        "BEGIN END alias and begin break case class def defined? do else elsif end ensure extend false for if in " +
            "include lambda loop module next nil not or prepend private proc protected public raise redo require " +
            "require_relative rescue retry return self super then true undef unless until when while yield " +
            "attr_accessor attr_reader attr_writer",
        lineComments = listOf("#"),
        blockComments = listOf("=begin" to "=end"),
        longStrings = setOf("\"", "'"),
        marks = setOf(CodeMark.HASH_TEMPLATES, CodeMark.SLASH_PATTERNS, CodeMark.CAPITAL_TYPES)
    )

    private val bash = CodeStyle.Words(
        "case do done elif else esac fi for function if in select then time until while break cd continue echo eval " +
            "exec exit export local printf pwd read readonly return set shift source test trap true false type unset " +
            "alias declare sudo",
        lineComments = listOf("#"),
        blockComments = emptyList(),
        longStrings = setOf("\"", "'"),
        marks = setOf(
            CodeMark.PARENTHESIS_TEMPLATES,
            CodeMark.BRACE_TEMPLATES,
            CodeMark.DOLLAR_NAMES,
            CodeMark.DASHED_WORDS,
            CodeMark.RAW_SINGLE_QUOTES
        )
    )

    private val powershell = CodeStyle.Words(
        "begin break catch class continue data do dynamicparam else elseif end enum exit filter finally for foreach " +
            "from function hidden if in param process return static switch throw trap try until using while",
        lineComments = listOf("#"),
        blockComments = listOf("<#" to "#>"),
        longStrings = setOf("\"", "'"),
        marks = setOf(
            CodeMark.PARENTHESIS_TEMPLATES,
            CodeMark.DOLLAR_NAMES,
            CodeMark.DASHED_WORDS,
            CodeMark.IGNORES_CASE,
            CodeMark.RAW_SINGLE_QUOTES
        )
    )

    private val sql = CodeStyle.Words(
        "add all alter and any as asc autoincrement before begin between by cascade case cast check column commit " +
            "conflict constraint create cross database default delete desc distinct do drop each else end escape " +
            "except exists explain foreign from full function grant group having if ignore in index inner insert " +
            "intersect into is join key left like limit natural not nothing null of offset on or order outer over " +
            "partition pragma primary procedure references replace returning revoke right rollback row rows schema " +
            "select set table temp temporary then to transaction trigger truncate union unique update using values " +
            "view when where window with without true false",
        "bigint binary blob boolean bytea char date datetime decimal double float int integer interval json jsonb " +
            "numeric real serial smallint text time timestamp timestamptz tinyint uuid varchar",
        lineComments = listOf("--", "#"),
        longStrings = setOf("'"),
        strings = listOf("'", "\"", "`"),
        marks = setOf(CodeMark.IGNORES_CASE, CodeMark.RAW_SINGLE_QUOTES)
    )

    private val json = CodeStyle.Words(
        "true false null",
        strings = listOf("\"", "'"),
        marks = setOf(CodeMark.STRING_KEYS)
    )

    private val lua = CodeStyle.Words(
        "and break do else elseif end false for function goto if in local nil not or repeat return then " +
            "true until while",
        lineComments = listOf("--"),
        blockComments = listOf("--[[" to "]]"),
        strings = listOf("[[", "\"", "'"),
        longStrings = setOf("[[")
    )

    private val r = CodeStyle.Words(
        "break else for function if in next repeat return while TRUE FALSE NULL NA NaN Inf library require",
        lineComments = listOf("#"),
        blockComments = emptyList(),
        longStrings = setOf("\"", "'")
    )

    private val matlab = CodeStyle.Words(
        "break case catch classdef continue else elseif end for function global if otherwise parfor persistent " +
            "return switch try while true false",
        lineComments = listOf("%", "#"),
        blockComments = listOf("%{" to "%}")
    )

    private val haskell = CodeStyle.Words(
        "as case class data default deriving do else forall foreign hiding if import in infix infixl infixr instance " +
            "let module newtype of qualified then type where",
        lineComments = listOf("--"),
        blockComments = listOf("{-" to "-}"),
        strings = listOf("\""),
        marks = setOf(CodeMark.CAPITAL_TYPES)
    )

    private val docker = CodeStyle.Words(
        "add arg as cmd copy entrypoint env expose from healthcheck label maintainer onbuild run shell stopsignal " +
            "user volume workdir",
        lineComments = listOf("#"),
        blockComments = emptyList(),
        marks = setOf(CodeMark.IGNORES_CASE, CodeMark.DOLLAR_NAMES)
    )

    private val byName: Map<String, CodeStyle> = buildMap {
        fun add(names: String, style: CodeStyle) = names.split(' ').forEach { put(it, style) }
        add("c h", c)
        add("cpp c++ cc cxx hpp hh objc objective-c objectivec arduino ino cuda glsl hlsl", cpp)
        add("java", java)
        add("kotlin kt kts groovy gradle", kotlin)
        add("csharp cs c#", csharp)
        add("javascript js jsx mjs cjs node", javascript)
        add("typescript ts tsx", typescript)
        add("python py python3 py3 ipython starlark", python)
        add("go golang", go)
        add("rust rs", rust)
        add("swift", swift)
        add("dart", dart)
        add("scala sc", scala)
        add("php", php)
        add("ruby rb", ruby)
        add("bash sh shell zsh console shell-session shellscript", bash)
        add("powershell ps1 pwsh ps", powershell)
        add("sql mysql postgresql postgres pgsql sqlite plsql tsql", sql)
        add("json jsonc json5 geojson", json)
        add("lua", lua)
        add("r", r)
        add("matlab octave", matlab)
        add("haskell hs", haskell)
        add("dockerfile docker", docker)
        add("html xml svg xhtml vue svelte xsl plist rss atom", CodeStyle.Markup)
        add("css scss sass less", CodeStyle.Sheet)
        add("yaml yml toml ini conf cfg properties env dotenv editorconfig", CodeStyle.Settings)
        add("diff patch", CodeStyle.Changes)
    }

    fun find(name: String): CodeStyle? = byName[name]
}
