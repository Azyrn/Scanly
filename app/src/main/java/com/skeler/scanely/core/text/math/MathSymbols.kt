package com.skeler.scanely.core.text.math

/** What a command that stands for one character is. */
internal class MathSign(val text: String, val kind: MathKind)

/** `name character` pairs: LaTeX's own names, those of amsmath and amssymb, and the usual other spellings. */
internal object MathSymbols {

    private const val LETTERS = """
        alpha α beta β gamma γ delta δ epsilon ϵ varepsilon ε zeta ζ eta η theta θ vartheta ϑ iota ι kappa κ
        varkappa ϰ lambda λ mu μ nu ν xi ξ omicron ο pi π varpi ϖ rho ρ varrho ϱ sigma σ varsigma ς tau τ upsilon υ
        phi ϕ varphi φ chi χ psi ψ omega ω digamma ϝ partial ∂
        varGamma Γ varDelta Δ varTheta Θ varLambda Λ varXi Ξ varPi Π varSigma Σ varUpsilon Υ varPhi Φ varPsi Ψ
        varOmega Ω"""

    private const val ORDINARY = """
        Gamma Γ Delta Δ Theta Θ Lambda Λ Xi Ξ Pi Π Sigma Σ Upsilon Υ Phi Φ Psi Ψ Omega Ω
        infty ∞ nabla ∇ forall ∀ exists ∃ nexists ∄ emptyset ∅ varnothing ∅ hbar ℏ hslash ℏ ell ℓ Re ℜ Im ℑ wp ℘
        aleph ℵ beth ℶ gimel ℷ daleth ℸ imath 𝚤 jmath 𝚥 neg ¬ lnot ¬ top ⊤ bot ⊥ angle ∠ measuredangle ∡
        sphericalangle ∢ triangle △ backslash \ prime ′ backprime ‵ flat ♭ natural ♮ sharp ♯ surd √ clubsuit ♣
        diamondsuit ♢ heartsuit ♡ spadesuit ♠ vdots ⋮
        degree ° checkmark ✓ maltese ✠ circledR ® S § P ¶ copyright © pounds £
        euro € yen ¥ mho ℧ Finv Ⅎ eth ð complement ∁ square □ Box □ blacksquare ■ lozenge ◊ blacklozenge ⧫
        bigstar ★ triangledown ▽ blacktriangle ▲ blacktriangledown ▼ Diamond ◊ AA Å Vert ‖ vert |
        ss ß ae æ AE Æ oe œ OE Œ o ø O Ø aa å
        varvdots ⋮ circledS Ⓢ Game ⅁ diagup ╱ diagdown ╲ mathsterling £ lq ‘ rq ’ textcopyright © textregistered ®
        textdegree ° Bbbk 𝕜 R ℝ N ℕ Z ℤ Q ℚ C ℂ reals ℝ Reals ℝ natnums ℕ cnums ℂ Complex ℂ alef ℵ alefsym ℵ clubs ♣
        diamonds ♢ hearts ♡ spades ♠ empty ∅ exist ∃ infin ∞ image ℑ real ℜ sect § weierp ℘ Alpha Α Beta Β
        Epsilon Ε Zeta Ζ Eta Η Iota Ι Kappa Κ Mu Μ Nu Ν Omicron Ο Rho Ρ Tau Τ Chi Χ"""

    private const val INNER = """
        cdots ⋯ dotsb ⋯ dotsm ⋯ dotsi ⋯ ddots ⋱ ldots … dots … dotsc … dotso … dotsx … textellipsis …
        mathellipsis …"""

    private const val BINARY = """
        pm ± mp ∓ times × div ÷ cdot ⋅ ast ∗ star ⋆ circ ∘ bullet ∙ cap ∩ cup ∪ uplus ⊎ sqcap ⊓ sqcup ⊔
        vee ∨ lor ∨ wedge ∧ land ∧ setminus ∖ smallsetminus ∖ wr ≀ diamond ⋄ bigtriangleup △ bigtriangledown ▽
        triangleleft ◃ triangleright ▹ oplus ⊕ ominus ⊖ otimes ⊗ oslash ⊘ odot ⊙ bigcirc ◯ dagger † dag † ddagger ‡
        ddag ‡ amalg ⨿ boxplus ⊞ boxminus ⊟ boxtimes ⊠ boxdot ⊡ ltimes ⋉ rtimes ⋊ curlyvee ⋎ curlywedge ⋏
        circledast ⊛ circledcirc ⊚ circleddash ⊝ dotplus ∔ divideontimes ⋇ intercal ⊺ barwedge ⊼ veebar ⊻
        Cap ⋒ Cup ⋓ leftthreetimes ⋋ rightthreetimes ⋌ centerdot ⋅ lhd ⊲ rhd ⊳ unlhd ⊴ unrhd ⊵ doublebarwedge ⩞
        doublecap ⋒ doublecup ⋓ lessdot ⋖ gtrdot ⋗ minuso ⦵ bull ∙ Dagger ‡ plusmn ± sdot ⋅"""

    private const val RELATIONS = """
        leq ≤ le ≤ geq ≥ ge ≥ neq ≠ ne ≠ equiv ≡ approx ≈ sim ∼ simeq ≃ cong ≅ propto ∝ varpropto ∝ in ∈ ni ∋ owns ∋
        notin ∉ subset ⊂ supset ⊃ subseteq ⊆ supseteq ⊇ subsetneq ⊊ supsetneq ⊋ nsubseteq ⊈ nsupseteq ⊉ sqsubset ⊏
        sqsupset ⊐ sqsubseteq ⊑ sqsupseteq ⊒ perp ⊥ parallel ∥ nparallel ∦ mid ∣ nmid ∤ vdash ⊢ dashv ⊣ models ⊨
        vDash ⊨ Vdash ⊩ Vvdash ⊪ nvdash ⊬ nvDash ⊭ ll ≪ gg ≫ lll ⋘ ggg ⋙ prec ≺ succ ≻ preceq ⪯ succeq ⪰ asymp ≍
        doteq ≐ doteqdot ≑ Doteq ≑ triangleq ≜ circeq ≗ eqcirc ≖ bumpeq ≏ Bumpeq ≎ leqslant ⩽ geqslant ⩾ lesssim ≲
        gtrsim ≳ lessapprox ⪅ gtrapprox ⪆ lessgtr ≶ gtrless ≷ leqq ≦ geqq ≧ nless ≮ ngtr ≯ nleq ≰ ngeq ≱ lneq ⪇
        gneq ⪈ lneqq ≨ gneqq ≩ approxeq ≊ backsim ∽ ncong ≇ nsim ≁ smile ⌣ frown ⌢ bowtie ⋈ Join ⋈ pitchfork ⋔
        between ≬ therefore ∴ because ∵ vartriangle △ vartriangleleft ⊲ vartriangleright ⊳ trianglelefteq ⊴ trianglerighteq ⊵
        ntriangleleft ⋪ ntriangleright ⋫ subseteqq ⫅ supseteqq ⫆ Subset ⋐ Supset ⋑ coloneqq ≔
        preccurlyeq ≼ succcurlyeq ≽ precsim ≾ succsim ≿ nprec ⊀ nsucc ⊁ eqsim ≂ fallingdotseq ≒ risingdotseq ≓
        to → rightarrow → gets ← leftarrow ← leftrightarrow ↔ Rightarrow ⇒ Leftarrow ⇐ Leftrightarrow ⇔ implies ⟹
        impliedby ⟸ iff ⟺ longrightarrow ⟶ longleftarrow ⟵ longleftrightarrow ⟷ Longrightarrow ⟹ Longleftarrow ⟸
        Longleftrightarrow ⟺ mapsto ↦ longmapsto ⟼ hookrightarrow ↪ hookleftarrow ↩ uparrow ↑ downarrow ↓
        updownarrow ↕ Uparrow ⇑ Downarrow ⇓ Updownarrow ⇕ nearrow ↗ searrow ↘ swarrow ↙ nwarrow ↖ rightharpoonup ⇀
        rightharpoondown ⇁ leftharpoonup ↼ leftharpoondown ↽ rightleftharpoons ⇌ leftrightharpoons ⇋ upharpoonright ↾
        leftleftarrows ⇇ rightrightarrows ⇉ leftrightarrows ⇆ rightleftarrows ⇄ upuparrows ⇈ downdownarrows ⇊
        nrightarrow ↛ nleftarrow ↚ nRightarrow ⇏ nLeftarrow ⇍ nLeftrightarrow ⇎ nleftrightarrow ↮ twoheadrightarrow ↠
        rightarrowtail ↣ looparrowright ↬ curvearrowright ↷ circlearrowright ↻ circlearrowleft ↺ curvearrowleft ↶
        rightsquigarrow ⇝ leadsto ⇝ leftrightsquigarrow ↭ dashrightarrow ⇢ dashleftarrow ⇠ restriction ↾ Rrightarrow ⇛
        Lleftarrow ⇚ multimap ⊸ lArr ⇐ rArr ⇒ hArr ⇔ larr ← rarr → harr ↔
        lnsim ⋦ gnsim ⋧ lnapprox ⪉ gnapprox ⪊ npreceq ⋠ nsucceq ⋡ precnsim ⋨ succnsim ⋩ precnapprox ⪹ succnapprox ⪺
        precneqq ⪵ succneqq ⪶ precapprox ⪷ succapprox ⪸ ntrianglelefteq ⋬ ntrianglerighteq ⋭ subsetneqq ⫋
        supsetneqq ⫌ varsubsetneq ⊊ varsupsetneq ⊋ varsubsetneqq ⫋ varsupsetneqq ⫌ nsubseteqq ⊈ nsupseteqq ⊉
        nVdash ⊮ nVDash ⊯ eqslantless ⪕ eqslantgtr ⪖ lesseqgtr ⋚ gtreqless ⋛ lesseqqgtr ⪋ gtreqqless ⪌ backsimeq ⋍
        curlyeqprec ⋞ curlyeqsucc ⋟ smallsmile ⌣ smallfrown ⌢ thicksim ∼ thickapprox ≈ shortmid ∣ shortparallel ∥
        nshortmid ∤ nshortparallel ∦ blacktriangleleft ◀ blacktriangleright ▶ backepsilon ∍ llless ⋘ gggtr ⋙
        gvertneqq ≩ lvertneqq ≨ ngeqq ≱ ngeqslant ≱ nleqq ≰ nleqslant ≰ twoheadleftarrow ↞ leftarrowtail ↢
        looparrowleft ↫ Lsh ↰ Rsh ↱ upharpoonleft ↿ downharpoonleft ⇃ downharpoonright ⇂ origof ⊶ imageof ⊷ gt >
        lt < notni ∌ mapsfrom ↤ ordinarycolon : vcentcolon : ratio : dblcolon ∷ coloncolon ∷ eqqcolon ≕ eqcolon ∹
        colonequals ≔ equalscolon ≕ minuscolon ∹ darr ↓ dArr ⇓ Darr ⇓ uarr ↑ uArr ⇑ Uarr ⇑ Harr ⇔ Larr ⇐ Rarr ⇒
        lrarr ↔ lrArr ⇔ Lrarr ⇔ isin ∈ sub ⊂ sube ⊆ supe ⊇"""

    private const val OPENING = """
        langle ⟨ lfloor ⌊ lceil ⌈ lvert | lVert ‖ llbracket ⟦ lgroup ⟮ ulcorner ⌜
        llcorner ⌞ lbrace { lbrack [ lparen ( lang ⟨ lBrace ⦃ lmoustache ⎰"""
    private const val CLOSING = """
        rangle ⟩ rfloor ⌋ rceil ⌉ rvert | rVert ‖ rrbracket ⟧ rgroup ⟯ urcorner ⌝
        lrcorner ⌟ rbrace } rbrack ] rparen ) rang ⟩ rBrace ⦄ rmoustache ⎱"""

    /** What a key of the keyboard is in an equation. */
    private val KEYS = mapOf(
        MathKind.BINARY to "+ + - − − − ∗ ∗ * ∗ ± ± × × ÷ ÷ · ⋅ ⋅ ⋅ • ∙",
        MathKind.RELATION to "= = < < > > : : ≤ ≤ ≥ ≥ ≠ ≠ ≈ ≈ ≡ ≡ → → ← ← ⇒ ⇒ ∈ ∈",
        MathKind.OPENING to "( ( [ [ ⟨ ⟨",
        MathKind.CLOSING to ") ) ] ] ⟩ ⟩ ! ! ? ?",
        MathKind.PUNCTUATION to ", , ; ;",
        MathKind.ORDINARY to ". . | | ‖ ‖ ∥ ∥ / /"
    )

    private const val SIGNS = """
        sum ∑ prod ∏ coprod ∐ bigcup ⋃ bigcap ⋂ bigvee ⋁ bigwedge ⋀ bigoplus ⨁ bigotimes ⨂ bigodot ⨀ biguplus ⨄
        bigsqcup ⨆"""
    private const val INTEGRALS = "int ∫ iint ∬ iiint ∭ oint ∮ oiint ∯ oiiint ∰ smallint ∫ intop ∫ iiiint ⨌"

    private val NAMES = (
        "arccos arcsin arctan arctg arcctg arg ch cos cosec cosh cot cotg coth csc ctg cth deg dim exp hom ker lg ln " +
            "log sec sin sinh sh tan tanh tg th sgn rank tr"
        ).split(" ")
    private val LIMIT_NAMES = "det gcd inf lim max min Pr sup lcm plim".split(" ")

    private val signs: Map<String, MathSign> = buildMap {
        pairs(ORDINARY).forEach { (name, text) -> put(name, MathSign(text, MathKind.ORDINARY)) }
        pairs(INNER).forEach { (name, text) -> put(name, MathSign(text, MathKind.INNER)) }
        pairs(BINARY).forEach { (name, text) -> put(name, MathSign(text, MathKind.BINARY)) }
        pairs(RELATIONS).forEach { (name, text) -> put(name, MathSign(text, MathKind.RELATION)) }
        pairs(OPENING).forEach { (name, text) -> put(name, MathSign(text, MathKind.OPENING)) }
        listOf("colon" to ":", "ldotp" to ".", "cdotp" to "⋅").forEach { (name, text) ->
            put(name, MathSign(text, MathKind.PUNCTUATION))
        }
        pairs(CLOSING).forEach { (name, text) -> put(name, MathSign(text, MathKind.CLOSING)) }
    }

    private val letters: Map<String, Char> = pairs(LETTERS).associate { (name, text) -> name to text.single() }

    private val operators: Map<String, MathNode.Operator> = buildMap {
        pairs(SIGNS).forEach { (name, text) -> put(name, MathNode.Operator(text, limits = true, isSign = true)) }
        pairs(INTEGRALS).forEach { (name, text) -> put(name, MathNode.Operator(text, limits = false, isSign = true)) }
        NAMES.forEach { put(it, MathNode.Operator(it, limits = false, isSign = false)) }
        LIMIT_NAMES.forEach { put(it, MathNode.Operator(it, limits = true, isSign = false)) }
        put("argmin", MathNode.Operator("arg min", limits = true, isSign = false))
        put("argmax", MathNode.Operator("arg max", limits = true, isSign = false))
        listOf("injlim" to "inj lim", "projlim" to "proj lim", "varlimsup" to "lim sup", "varliminf" to "lim inf")
            .forEach { (name, text) -> put(name, MathNode.Operator(text, limits = true, isSign = false)) }
        put("limsup", MathNode.Operator("lim sup", limits = true, isSign = false))
        put("liminf", MathNode.Operator("lim inf", limits = true, isSign = false))
    }

    /** The operator that a character somebody typed, not named, stands for. */
    private val typedOperators = operators.values.filter { it.isSign }.associateBy { it.text }

    /** Signs by their own characters: the keys', and those of a page that has ⊆ where LaTeX has a name. */
    private val typed: Map<String, MathSign> = buildMap {
        signs.values.forEach { sign -> if (!sign.text[0].isLetterOrDigit()) put(sign.text, sign) }
        KEYS.forEach { (kind, keys) -> pairs(keys).forEach { (key, text) -> put(key, MathSign(text, kind)) } }
    }

    /** A command's sign. */
    fun sign(name: String): MathSign? = signs[name]

    /** What a character is in an equation. */
    fun typed(character: String): MathSign? = typed[character]

    /** The Greek letter of a command, which takes the alphabet around it. */
    fun letter(name: String): Char? = letters[name]

    fun operator(name: String): MathNode.Operator? = operators[name]

    fun typedOperator(character: String): MathNode.Operator? = typedOperators[character]

    private fun pairs(table: String): List<Pair<String, String>> =
        table.trim().split(SPACES).chunked(2) { (name, text) -> name to text }
}

private val SPACES = Regex("\\s+")
