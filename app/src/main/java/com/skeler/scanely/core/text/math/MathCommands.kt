package com.skeler.scanely.core.text.math

private typealias Read = (MathParser) -> MathNode
private typealias Change = (MathParser, MutableList<MathNode>) -> Unit

/** What each LaTeX command makes of what follows it. */
internal object MathCommands {
    const val WORD_SPACE = 0.25f
    const val UNIT_SPACE = 3f / 18
    val UNIT_COMMANDS = setOf("text", "mathrm", "textrm")
    private const val LENGTH = 18f

    private val BRACKET_SIZES = mapOf("big" to 1.2f, "Big" to 1.8f, "bigg" to 2.4f, "Bigg" to 3f)

    private val ALPHABETS = mapOf(
        "mathbf" to MathAlphabet.BOLD, "bold" to MathAlphabet.BOLD, "symbf" to MathAlphabet.BOLD,
        "boldsymbol" to MathAlphabet.BOLD_ITALIC, "bm" to MathAlphabet.BOLD_ITALIC, "pmb" to MathAlphabet.BOLD_ITALIC,
        "mathrm" to MathAlphabet.UPRIGHT, "mathup" to MathAlphabet.UPRIGHT, "mathnormal" to MathAlphabet.ITALIC,
        "mathit" to MathAlphabet.ITALIC, "mathbb" to MathAlphabet.DOUBLE, "Bbb" to MathAlphabet.DOUBLE,
        "mathcal" to MathAlphabet.SCRIPT, "mathscr" to MathAlphabet.SCRIPT, "mathfrak" to MathAlphabet.FRAKTUR,
        "mathsf" to MathAlphabet.SANS, "mathtt" to MathAlphabet.MONO
    )

    private val SWITCHES = mapOf(
        "bf" to MathAlphabet.BOLD,
        "bfseries" to MathAlphabet.BOLD,
        "rm" to MathAlphabet.UPRIGHT,
        "it" to MathAlphabet.ITALIC,
        "cal" to MathAlphabet.SCRIPT,
        "sf" to MathAlphabet.SANS,
        "tt" to MathAlphabet.MONO
    )

    private val WRITING = mapOf(
        "textbf" to MathAlphabet.BOLD,
        "textit" to MathAlphabet.ITALIC,
        "emph" to MathAlphabet.ITALIC,
        "textsf" to MathAlphabet.SANS,
        "texttt" to MathAlphabet.MONO
    ) + listOf(
        "text",
        "textrm",
        "textnormal",
        "textup",
        "mbox",
        "hbox",
        "texttt"
    ).associateWith { MathAlphabet.UPRIGHT }

    private val SPACES = mapOf(
        "," to 3f, "thinspace" to 3f, ":" to 4f, ">" to 4f, "medspace" to 4f, ";" to 5f, "thickspace" to 5f,
        "!" to -3f, "negthinspace" to -3f, "negmedspace" to -4f, "negthickspace" to -5f,
        " " to 4.5f, "space" to 4.5f, "nobreakspace" to 4.5f, "enspace" to 9f,
        "quad" to 18f, "qquad" to 36f
    )

    private val ACCENTS = mapOf(
        "hat" to "\u0302", "tilde" to "\u0303", "bar" to "\u0304", "breve" to "\u0306", "dot" to "\u0307",
        "ddot" to "\u0308", "dddot" to "\u20DB", "ddddot" to "\u20DC", "acute" to "\u0301", "grave" to "\u0300",
        "check" to "\u030C", "mathring" to "\u030A", "vec" to "\u20D7"
    )

    private val WIDE_ACCENTS = mapOf(
        "widehat" to "\u0302", "widetilde" to "\u0303", "widecheck" to "\u030C", "overrightarrow" to "→",
        "overleftarrow" to "←", "overleftrightarrow" to "↔", "overbrace" to "\u23DE", "overbracket" to "\u23B4",
        "overparen" to "\u23DC"
    )

    private val WIDE_BELOW = mapOf(
        "underbrace" to "\u23DF",
        "underbracket" to "\u23B5",
        "underparen" to "\u23DD",
        "underrightarrow" to "→",
        "underleftarrow" to "←",
        "underleftrightarrow" to "↔"
    )

    private val ARROWS = mapOf(
        "xrightarrow" to "→", "xleftarrow" to "←", "xleftrightarrow" to "↔", "xRightarrow" to "⇒",
        "xLeftarrow" to "⇐", "xLeftrightarrow" to "⇔", "xmapsto" to "↦", "xhookrightarrow" to "↪",
        "xhookleftarrow" to "↩", "xrightharpoonup" to "⇀", "xrightharpoondown" to "⇁"
    )

    private val CLASSES = mapOf(
        "mathop" to MathKind.OPERATOR,
        "mathbin" to MathKind.BINARY,
        "mathrel" to MathKind.RELATION,
        "mathord" to MathKind.ORDINARY,
        "mathopen" to MathKind.OPENING,
        "mathclose" to MathKind.CLOSING,
        "mathpunct" to MathKind.PUNCTUATION,
        "mathinner" to MathKind.INNER
    )

    /** Characters LaTeX needs a backslash for. */
    private val ESCAPED = mapOf(
        "{" to MathNode.Symbol("{", MathKind.OPENING),
        "}" to MathNode.Symbol("}", MathKind.CLOSING),
        "|" to MathNode.Symbol("‖"),
        "%" to MathNode.Symbol("%"),
        "$" to MathNode.Symbol("$"),
        "&" to MathNode.Symbol("&"),
        "#" to MathNode.Symbol("#"),
        "_" to MathNode.Symbol("_")
    )

    private val STRUCTURES: Map<String, Read> = buildMap {
        put("frac") { fraction(it) }
        put("cfrac") { MathNode.Leveled(fraction(it), 0) }
        put("dfrac") { MathNode.Leveled(fraction(it), 0) }
        put("tfrac") { MathNode.Leveled(fraction(it), 1) }
        put("binom") { binomial(it) }
        put("dbinom") { MathNode.Leveled(binomial(it), 0) }
        put("tbinom") { MathNode.Leveled(binomial(it), 1) }
        put("sqrt") { parser ->
            val degree = parser.reader.optional()?.let { parser.nested(it).parse() }
            MathNode.Root(parser.argument(), degree)
        }
        put("overline") { MathNode.Lined(it.argument(), isUnder = false) }
        put("underline") { MathNode.Lined(it.argument(), isUnder = true) }
        put("overset") { over(it.argument(), it.argument()) }
        put("stackrel") { MathNode.Classed(over(it.argument(), it.argument()), MathKind.RELATION) }
        put("underset") { parser -> parser.argument().let { MathNode.Stack(parser.argument(), it, null) } }
        put("substack") { MathNode.Grid(it.nested(it.reader.raw()).lines(), GridForm(GridKind.SMALL, "c")) }
        put("left") { fenced(it) }
        put("begin") { MathGrids.read(it) }
        put("not") { negated(it.argument()) }
        put("operatorname") { MathNode.Operator(names(it), limits = false, isSign = false) }
        put("bmod") { MathNode.Classed(MathNode.Words("mod"), MathKind.BINARY) }
        put("pmod") { MathNode.Row(listOf(MathNode.Space(1f), *remainder(it))) }
        put("mod") { MathNode.Row(listOf(MathNode.Space(1f), MathNode.Words("mod "), it.argument())) }
        put("tag") { MathNode.Row(listOf(MathNode.Space(2f), MathNode.Words("(${it.reader.raw()})"))) }
        listOf("iff" to "⟺", "implies" to "⟹", "impliedby" to "⟸").forEach { (name, arrow) ->
            val apart = MathNode.Space(5f / LENGTH)
            put(
                name
            ) { MathNode.Classed(MathNode.Row(listOf(apart, MathNode.Symbol(arrow), apart)), MathKind.RELATION) }
        }
        put("ce") { it.nested(MathChemistry.latex(it.reader.raw())).parse() }
    }

    private val FRAMES: Map<String, Read> = buildMap {
        listOf("boxed", "fbox", "framebox").forEach { put(it) { p -> MathNode.Framed(p.argument(), MathFrame.BOX) } }
        listOf("cancel", "bcancel", "xcancel", "sout").forEach {
            put(it) { p -> MathNode.Framed(p.argument(), MathFrame.STRIKE) }
        }
        listOf("phantom", "hphantom", "vphantom").forEach {
            put(it) { p -> MathNode.Framed(p.argument(), MathFrame.HIDDEN) }
        }
        listOf("hspace", "mspace", "hskip", "kern", "mkern", "mskip").forEach { put(it) { p -> length(p) } }
        // A colour, a name or a reference is not part of what the equation says.
        listOf("label", "color", "vspace").forEach { put(it) { p -> skipped(p, 1) { EMPTY_MATH } } }
        listOf("textcolor", "colorbox", "href", "htmlClass").forEach { put(it) { p -> skipped(p, 1, p::argument) } }
        listOf("notag", "nonumber", "relax", "strut", "mathstrut", "allowbreak", "nobreak", "hfill", "hline")
            .forEach { put(it) { EMPTY_MATH } }
        listOf("right", "middle", "end").forEach { put(it) { EMPTY_MATH } }
    }

    private val WITH_NAMES: Map<String, Read> = buildMap {
        ALPHABETS.forEach { (name, letters) -> put(name) { it.argumentIn(letters) } }
        WRITING.forEach { (name, letters) -> put(name) { MathWriting.read(it, letters) } }
        SPACES.forEach { (name, size) -> put(name) { MathNode.Space(size / LENGTH) } }
        ACCENTS.forEach { (name, mark) -> put(name) { MathNode.Accent(mark, it.argument(), false, isUnder = false) } }
        WIDE_ACCENTS.forEach { (name, mark) ->
            put(
                name
            ) { MathNode.Accent(mark, it.argument(), true, isUnder = false) }
        }
        WIDE_BELOW.forEach { (name, mark) -> put(name) { MathNode.Accent(mark, it.argument(), true, isUnder = true) } }
        ARROWS.forEach { (name, arrow) -> put(name) { longArrow(it, arrow) } }
        CLASSES.forEach { (name, kind) -> put(name) { MathNode.Classed(it.argument(), kind) } }
        BRACKET_SIZES.forEach { (name, size) ->
            put(name) { MathNode.Bracket(bracket(it), size, MathKind.ORDINARY) }
            put("${name}l") { MathNode.Bracket(bracket(it), size, MathKind.OPENING) }
            put("${name}r") { MathNode.Bracket(bracket(it), size, MathKind.CLOSING) }
            put("${name}m") { MathNode.Bracket(bracket(it), size, MathKind.RELATION) }
        }
    }

    /** Commands that change what stands before them, or all that comes after them in their group. */
    val ROW_CHANGES: Map<String, Change> = buildMap {
        listOf("displaystyle", "textstyle", "scriptstyle", "scriptscriptstyle").forEachIndexed { level, name ->
            put(name) { parser, items -> items += MathNode.Leveled(parser.row(), level) }
        }
        SWITCHES.forEach { (name, letters) -> put(name) { parser, _ -> parser.alphabet = letters } }
        put("over") { parser, items -> replaceAll(items) { MathNode.Fraction(it, parser.row()) } }
        put("atop") { parser, items -> replaceAll(items) { MathNode.Fraction(it, parser.row(), hasRule = false) } }
        put(
            "choose"
        ) { parser, items -> replaceAll(items) { inParentheses(MathNode.Fraction(it, parser.row(), false)) } }
        put("limits") { _, items -> setLimits(items, true) }
        put("nolimits") { _, items -> setLimits(items, false) }
    }

    fun node(parser: MathParser, name: String): MathNode =
        STRUCTURES[name]?.invoke(parser) ?: FRAMES[name]?.invoke(parser) ?: WITH_NAMES[name]?.invoke(parser)
            ?: ESCAPED[name] ?: named(parser, name)

    private fun named(parser: MathParser, name: String): MathNode {
        val sign = MathSymbols.sign(name)
        val letter = MathSymbols.letter(name)
        return when {
            sign != null -> MathNode.Symbol(greek(sign.text, parser.alphabet), sign.kind)
            letter != null -> parser.letter(letter)
            // An unknown command reads as its own name.
            else -> MathSymbols.operator(name) ?: MathNode.Words(name)
        }
    }

    /** `\mathbf{\Omega}` is bold like the letters around it. */
    private fun greek(text: String, alphabet: MathAlphabet?): String =
        if (alphabet != null && text.single() in 'Α'..'Ω') alphabet.of(text.single()) else text

    /** The bracket after `\left` or `\big`, as its character; "" for the `.` that stands for none. */
    @Suppress("CyclomaticComplexMethod")
    fun bracket(parser: MathParser): String {
        parser.reader.skipSpaces()
        val name = parser.reader.command()
        if (parser.reader.atEnd) return ""
        val key = name?.also { parser.reader.skipCommand() } ?: parser.reader.symbol()
        return when (key) {
            "." -> ""
            "<" -> "⟨"
            ">" -> "⟩"
            "|" -> if (name == null) "|" else "‖"
            else -> (if (name == null) MathSymbols.typed(key) else MathSymbols.sign(key))?.text ?: key
        }
    }

    private fun fenced(parser: MathParser): MathNode {
        val marks = mutableListOf(bracket(parser))
        val parts = mutableListOf(parser.row())
        while (parser.reader.command() == "middle") {
            parser.reader.skipCommand()
            marks += bracket(parser)
            parts += parser.row()
        }
        if (parser.reader.command() == "right") {
            parser.reader.skipCommand()
            marks += bracket(parser)
        } else {
            marks += ""
        }
        return MathNode.Fenced(marks, parts)
    }

    private fun setLimits(items: MutableList<MathNode>, limits: Boolean) {
        val last = items.lastOrNull() ?: return
        items[items.lastIndex] = when (last) {
            is MathNode.Operator -> last.copy(limits = limits)
            else -> if (limits) MathNode.Classed(last, MathKind.OPERATOR) else last
        }
    }

    private fun replaceAll(items: MutableList<MathNode>, whole: (MathNode) -> MathNode) {
        val before = MathNode.Row(items.toList())
        items.clear()
        items += whole(before)
    }
}

private fun MathParser.lines(): List<List<MathNode>> = MathGrids.rows(this) { reader.atEnd }

private fun fraction(parser: MathParser): MathNode = MathNode.Fraction(parser.argument(), parser.argument())

private fun binomial(parser: MathParser): MathNode =
    inParentheses(MathNode.Fraction(parser.argument(), parser.argument(), hasRule = false))

private fun inParentheses(node: MathNode): MathNode = MathNode.Fenced(listOf("(", ")"), listOf(node))

private fun over(above: MathNode, base: MathNode): MathNode = MathNode.Stack(base, null, above)

private fun longArrow(parser: MathParser, arrow: String): MathNode {
    val below = parser.reader.optional()?.let { parser.nested(it).parse() }
    return MathNode.LongArrow(arrow, below, parser.argument())
}

/** `\operatorname*{arg\,max}` as the name it spells. */
private fun names(parser: MathParser): String {
    parser.reader.take('*')
    return MathPlain.write(parser.nested("\\mathrm{${parser.reader.raw()}}").parse())
}

private fun remainder(parser: MathParser): Array<MathNode> = arrayOf(
    MathNode.Symbol("(", MathKind.OPENING),
    MathNode.Words("mod "),
    parser.argument(),
    MathNode.Symbol(")", MathKind.CLOSING)
)

private fun skipped(parser: MathParser, count: Int, then: () -> MathNode): MathNode {
    repeat(count) { parser.reader.raw() }
    return then()
}

private val LENGTHS = mapOf("em" to 1f, "ex" to 0.45f, "mu" to 1f / 18, "pt" to 0.1f, "mm" to 0.285f, "cm" to 2.85f)
private val LENGTH = Regex("\\s*(-?[0-9]*\\.?[0-9]+)\\s*(em|ex|mu|pt|mm|cm)")

/** `\hspace{1em}` or `\kern 3pt`. */
private fun length(parser: MathParser): MathNode {
    parser.reader.take('*')
    parser.reader.skipSpaces()
    val written = if (parser.reader.peek() == '{') parser.reader.raw() else parser.reader.taken(LENGTH)
    val (size, unit) = LENGTH.matchEntire(written.trim())?.destructured ?: return EMPTY_MATH
    return MathNode.Space((size.toFloat() * LENGTHS.getValue(unit)).coerceIn(-MAX_SPACE, MAX_SPACE))
}

private const val MAX_SPACE = 10f

private val NEGATED = mapOf(
    "=" to "≠", "∈" to "∉", "∋" to "∌", "⊂" to "⊄", "⊃" to "⊅", "⊆" to "⊈", "⊇" to "⊉", "≡" to "≢", "∼" to "≁",
    "≈" to "≉", "≅" to "≇", "<" to "≮", ">" to "≯", "≤" to "≰", "≥" to "≱", "∃" to "∄", "∣" to "∤", "∥" to "∦",
    "→" to "↛", "⇒" to "⇏", "⊢" to "⊬", "⊨" to "⊭"
)
private const val SLASH = "\u0338"

private fun negated(node: MathNode): MathNode {
    val symbol = node as? MathNode.Symbol ?: return node
    val kind = MathSymbols.typed(symbol.text)?.kind ?: symbol.kind
    return MathNode.Symbol(NEGATED[symbol.text] ?: (symbol.text + SLASH), kind)
}
