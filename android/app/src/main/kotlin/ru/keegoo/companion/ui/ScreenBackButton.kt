package ru.keegoo.companion.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.keegoo.companion.ui.theme.AppShapes

@Composable
internal fun ScreenBackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(40.dp)
            .clip(AppShapes.circle)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Назад" },
        contentAlignment = Alignment.Center,
    ) {
        Text("←", fontSize = 22.sp, color = MaterialTheme.colorScheme.onBackground)
    }
}
