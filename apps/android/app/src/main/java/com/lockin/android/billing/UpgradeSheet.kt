package com.lockin.android.billing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lockin.android.domain.FreeCopy
import com.lockin.android.domain.ProFeature
import com.lockin.android.ui.PrimaryButton
import com.lockin.android.ui.TextLink
import com.lockin.android.ui.theme.Ink
import com.lockin.android.ui.theme.NotebookText

/** The small upgrade sheet: only when a free user taps a Pro feature ([feature]). Back, a swipe or "Not now" closes it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpgradeSheet(feature: ProFeature, onPlans: () -> Unit, onClose: () -> Unit) = ModalBottomSheet(
    onDismissRequest = onClose,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = Ink.card,
    // As on the break sheet: 8 dp each side makes the handle's tap target 48 × 48 dp.
    dragHandle = { BottomSheetDefaults.DragHandle(Modifier.padding(horizontal = 8.dp)) },
) { UpgradeSheetContent(feature, onPlans, onClose) }

@Composable
fun UpgradeSheetContent(feature: ProFeature, onPlans: () -> Unit, onClose: () -> Unit) = Column(
    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(feature.title, style = NotebookText.h1.copy(fontSize = 28.sp, lineHeight = 32.sp), modifier = Modifier.semantics { heading() })
    Text(feature.body, style = NotebookText.body)
    PrimaryButton(FreeCopy.SEE_PLANS, onClick = onPlans)
    TextLink(FreeCopy.NOT_NOW, Modifier.fillMaxWidth(), onClick = onClose)
}
