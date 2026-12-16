package com.skeler.scanely.ui.components

import android.text.Annotation
import android.text.Spanned
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.skeler.scanely.R
import com.skeler.scanely.settings.presentation.LegalLinks

/**
 * "By continuing, you agree to…": the action next to it is the acceptance, and the caller records it
 * with the server. The links open the site's live terms, which are the version the server records.
 */
@Composable
fun TermsNotice(
    modifier: Modifier = Modifier,
    @StringRes text: Int = R.string.set_auth_terms_agree,
    textAlign: TextAlign = TextAlign.Center
) {
    // Quiet on purpose: fine print under the buttons, not a call to action.
    val base = MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text = termsText(text, linkColor = base),
        style = MaterialTheme.typography.bodySmall,
        color = base.copy(alpha = 0.72f),
        textAlign = textAlign,
        modifier = modifier.fillMaxWidth()
    )
}

/**
 * The sentence with its document names as links. Each locale marks the names with
 * `<annotation link="terms|privacy">`, so translations keep their own grammar around them.
 */
@Composable
private fun termsText(@StringRes id: Int, linkColor: Color): AnnotatedString {
    val resources = LocalResources.current
    return remember(resources, id, linkColor) {
        val styles = TextLinkStyles(
            style = SpanStyle(
                color = linkColor,
                fontWeight = FontWeight.Medium,
                textDecoration = TextDecoration.Underline
            ),
            pressedStyle = SpanStyle(color = linkColor.copy(alpha = 0.6f))
        )
        val source = resources.getText(id)
        buildAnnotatedString {
            append(source.toString())
            val spanned = source as? Spanned ?: return@buildAnnotatedString
            for (span in spanned.getSpans(0, spanned.length, Annotation::class.java)) {
                val url = when (span.takeIf { it.key == "link" }?.value) {
                    "terms" -> LegalLinks.TERMS
                    "privacy" -> LegalLinks.PRIVACY_POLICY
                    else -> continue
                }
                addLink(LinkAnnotation.Url(url, styles), spanned.getSpanStart(span), spanned.getSpanEnd(span))
            }
        }
    }
}

/** Asks a paid account to accept terms it has not accepted yet: new terms, or a sign-in from before the notice. */
@Composable
fun TermsUpdateDialog(onAccept: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.set_terms_title)) },
        text = {
            Column {
                Text(stringResource(R.string.set_terms_update_body))
                Spacer(Modifier.height(12.dp))
                TermsNotice(text = R.string.set_terms_update_agree, textAlign = TextAlign.Start)
            }
        },
        confirmButton = {
            TextButton(onClick = onAccept) {
                Text(stringResource(R.string.set_terms_accept))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.set_terms_later))
            }
        }
    )
}
