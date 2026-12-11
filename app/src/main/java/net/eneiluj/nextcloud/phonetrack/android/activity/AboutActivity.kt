package net.eneiluj.nextcloud.phonetrack.android.activity

import android.content.Intent
import androidx.core.net.toUri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.launch
import net.eneiluj.nextcloud.phonetrack.R
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.HtmlText
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackScaffold
import net.eneiluj.nextcloud.phonetrack.android.ui.compose.PhoneTrackTheme
import net.eneiluj.nextcloud.phonetrack.util.SupportUtil

/** About: credits, how to contribute, and the licence, as three tabs. */
class AboutActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            PhoneTrackTheme {
                AboutScreen(onBack = ::finish)
            }
        }
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val tabs = listOf(
        R.string.about_credits_tab_title,
        R.string.about_contribution_tab_title,
        R.string.about_license_tab_title,
    )
    val pager = rememberPagerState { tabs.size }
    val scope = rememberCoroutineScope()
    PhoneTrackScaffold(title = stringResource(R.string.simple_about), onBack = onBack) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            // tabs as wide as their labels (scrolling if need be), so large text isn't cut off
            PrimaryScrollableTabRow(selectedTabIndex = pager.currentPage, edgePadding = 0.dp) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = pager.currentPage == index,
                        onClick = { scope.launch { pager.animateScrollToPage(index) } },
                        text = { Text(stringResource(title), maxLines = 1) },
                    )
                }
            }
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                when (page) {
                    0 -> CreditsTab()
                    1 -> ContributionTab()
                    else -> LicenseTab()
                }
            }
        }
    }
}

@Composable
private fun TabPage(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun Section(title: Int, content: @Composable () -> Unit) {
    Column(Modifier.padding(top = 8.dp)) {
        Text(
            stringResource(title).uppercase(),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) { content() }
    }
}

@Composable
private fun CreditsTab() {
    val context = LocalContext.current
    // the launcher icon is an adaptive icon, which painterResource can't draw
    val icon = remember(context) {
        ContextCompat.getDrawable(context, R.mipmap.ic_launcher)?.toBitmap()?.asImageBitmap()
    }
    val version = remember(context) { SupportUtil.getAppVersionName(context) }
    TabPage {
        Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(72.dp)) }
            Text(
                stringResource(R.string.app_name),
                fontSize = 26.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Section(R.string.about_version_title) { HtmlText(stringResource(R.string.about_version, "v$version")) }
        Section(R.string.about_original_title) {
            HtmlText(stringResource(R.string.about_original, stringResource(R.string.url_original)))
        }
        Section(R.string.about_maintainer_title) { HtmlText(stringResource(R.string.about_maintainer)) }
        Section(R.string.about_developers_title) { HtmlText(stringResource(R.string.about_developers)) }
        Section(R.string.about_translators_title) {
            HtmlText(stringResource(R.string.about_translators_crowdin, stringResource(R.string.url_translations)))
        }
        Section(R.string.about_testers_title) { HtmlText(stringResource(R.string.about_testers)) }
    }
}

@Composable
private fun ContributionTab() {
    TabPage {
        Section(R.string.about_source_title) {
            HtmlText(stringResource(R.string.about_source, stringResource(R.string.url_source)))
        }
        Section(R.string.about_issues_title) {
            HtmlText(stringResource(R.string.about_issues, stringResource(R.string.url_issues)))
        }
        Section(R.string.about_translate_title) {
            HtmlText(stringResource(R.string.about_translate, stringResource(R.string.url_translations)))
        }
    }
}

@Composable
private fun LicenseTab() {
    val context = LocalContext.current
    val licenseUrl = stringResource(R.string.url_license)
    TabPage {
        Section(R.string.about_app_license_title) {
            Text(stringResource(R.string.about_app_license), style = MaterialTheme.typography.bodyLarge)
            Button(
                onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, licenseUrl.toUri())) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text(stringResource(R.string.about_app_license_button)) }
        }
        Section(R.string.about_icons_disclaimer_title) {
            HtmlText(stringResource(R.string.about_icons_disclaimer, stringResource(R.string.about_app_icon_author)))
        }
    }
}
