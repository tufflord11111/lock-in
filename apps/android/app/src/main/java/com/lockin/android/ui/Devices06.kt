package com.lockin.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.lockin.android.cloud.DeviceLinks
import com.lockin.android.domain.HomeCopy06
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText

/**
 * 0.6: the connected system in one row, "● This phone  ○ Laptop · not connected". Shown only with the device status
 * flag on (DeviceWatch); the laptop pill opens the connect step when [onLaptop] is given.
 */
@Composable
fun DeviceRow(laptop: DeviceLinks.Laptop, modifier: Modifier = Modifier, locked: Boolean = false, onLaptop: (() -> Unit)? = null) {
    FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DevicePill(if (locked) HomeCopy06.PHONE_LOCKED else HomeCopy06.THIS_PHONE, on = true)
        // A session locks an online laptop too; offline or not connected, the line never claims it is locked.
        val text = if (locked && laptop is DeviceLinks.Laptop.Online) HomeCopy06.LAPTOP_LOCKED else DeviceLinks.label(laptop)
        DevicePill(text, on = laptop !is DeviceLinks.Laptop.NotConnected, onClick = onLaptop)
    }
}

@Composable
private fun DevicePill(text: String, on: Boolean, onClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .heightIn(min = 40.dp)
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .border(2.dp, if (on) Ink.ink else Ink.line, shape)
            .background(Ink.card, shape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).background(if (on) Ink.primary else Ink.line, CircleShape))
        Spacer(Modifier.width(7.dp))
        Text(text, style = NotebookText.secondary.copy(color = if (on) Ink.ink else Ink.secondary))
    }
}
