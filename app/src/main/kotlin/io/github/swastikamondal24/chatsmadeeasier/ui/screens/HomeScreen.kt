package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.ui.components.AppCard
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.OnDeviceBadge
import io.github.swastikamondal24.chatsmadeeasier.ui.components.PrimaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.ScreenTitle
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SectionLabel
import io.github.swastikamondal24.chatsmadeeasier.ui.components.TopBar
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing

/** Start screen: one main action (open an export) and a short export guide. */
@Composable
fun HomeScreen(onOpenExport: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        TopBar(kicker = stringResource(R.string.app_name), onBack = null) { OnDeviceBadge() }
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screen),
            verticalArrangement = Arrangement.spacedBy(Spacing.l)
        ) {
            Spacer(Modifier.height(Spacing.s))
            SectionLabel(stringResource(R.string.home_kicker))
            Text(
                stringResource(R.string.home_title),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Muted(stringResource(R.string.home_body))
            AppCard(accent = LocalAppColors.current.checked) {
                Text(stringResource(R.string.home_privacy_title), style = MaterialTheme.typography.titleMedium)
                Muted(stringResource(R.string.home_privacy_body))
            }
            PrimaryButton(stringResource(R.string.open_export), onOpenExport, Modifier.testTag("open_export"))
            AppCard {
                ScreenTitleSmall(stringResource(R.string.home_how_title))
                Step(1, stringResource(R.string.home_how_1))
                Step(2, stringResource(R.string.home_how_2))
                Step(3, stringResource(R.string.home_how_3))
            }
            Muted(stringResource(R.string.home_formats))
            Spacer(Modifier.height(Spacing.section))
        }
    }
}

@Composable
private fun ScreenTitleSmall(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Step(number: Int, text: String) {
    Row {
        Text(
            number.toString(),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(Spacing.xxl)
        )
        Muted(text)
    }
}

/** Used by screens that only need a big title under the top bar. */
@Composable
fun TitleBlock(kicker: String?, title: String, body: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        if (kicker != null) SectionLabel(kicker)
        ScreenTitle(title)
        if (body != null) Muted(body)
    }
}
