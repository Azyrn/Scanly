package com.skeler.scanely.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.skeler.scanely.core.common.LocalSettings

@Composable
fun SettingsListSection(
    title: String,
    items: List<SettingsItem>,
    modifier: Modifier = Modifier,
    groupModifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SettingsSectionHeader(text = title)
            trailing?.invoke()
        }
        ConnectedGroup(modifier = groupModifier) {
            items.forEachIndexed { index, item ->
                SettingsRow(item = item, position = groupPositionOf(index, items.size))
            }
        }
    }
}

@Composable
private fun SettingsRow(item: SettingsItem, position: GroupPosition) {
    val scheme = MaterialTheme.colorScheme
    val fill = cardFill(
        LocalSettings.current.homeBackdrop,
        opaque = scheme.surfaceContainerHigh,
        over = scheme.surfaceContainerHighest
    )
    ConnectedTile(position = position, onClick = item.onClick, color = fill) {
        SettingsRowLeading(item)

        Spacer(modifier = Modifier.width(16.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!item.subtitle.isNullOrBlank()) {
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = item.subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        val trailingContent = item.trailingContent
        if (trailingContent != null) {
            Spacer(modifier = Modifier.width(4.dp))
            trailingContent()
        } else {
            item.trailingIcon?.let { trailing ->
                Spacer(modifier = Modifier.width(12.dp))
                Icon(
                    imageVector = trailing,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun SettingsRowLeading(item: SettingsItem) {
    var avatarFailed by remember(item.avatarUrl) { mutableStateOf(false) }

    if (item.avatarUrl != null && !avatarFailed) {
        AsyncImage(
            model = item.avatarUrl,
            contentDescription = null,
            onError = { avatarFailed = true },
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentScale = ContentScale.Crop
        )
        return
    }

    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = ICON_WASH_ALPHA)),
        contentAlignment = Alignment.Center
    ) {
        val tint = MaterialTheme.colorScheme.primary
        when {
            item.icon != null -> Icon(
                imageVector = item.icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
            item.iconRes != null -> Icon(
                painter = painterResource(id = item.iconRes),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
