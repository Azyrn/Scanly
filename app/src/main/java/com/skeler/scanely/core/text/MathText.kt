package com.skeler.scanely.core.text

import com.skeler.scanely.core.text.math.MathEquation

/** LaTeX as a line of text, and what tells it from prices and brackets. */
object MathText {

    /** Marks that no price is written with. */
    fun isSurelyMath(content: String): Boolean = content.any { it in "\\^_{}" }

    /** Whether text between math marks can be math: `$5 and 10$` is money, `$x^2$` and `$n$` are not. */
    fun looksLikeMath(content: String): Boolean =
        content.any { it in "\\^_={}+<>" } || (content.isNotBlank() && content.none { it.isWhitespace() })

    /** `\frac{a}{b}` -> a/b, `x^{2}` -> x², `\alpha` -> α. Unknown commands keep their name. */
    fun prettify(latex: String): String = MathEquation.read(latex).text.ifEmpty { latex.trim() }
}
