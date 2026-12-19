package dev.ondt.zulix.ui.settings

import android.content.res.AssetManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.ondt.zulix.R
import dev.ondt.zulix.core.licenses.LicensedComponent
import dev.ondt.zulix.core.licenses.parseLicenseIndex
import dev.ondt.zulix.ui.components.AppIconButton
import dev.ondt.zulix.ui.theme.ZulixTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The repository's licenses/ folder, which the build puts in the app's assets (app/build.gradle.kts). */
private const val FOLDER = "licenses"

private suspend fun AssetManager.licenseIndex(): List<LicensedComponent> = withContext(Dispatchers.IO) {
    parseLicenseIndex(open("$FOLDER/index.txt").bufferedReader().use { it.readText() })
}

/** The parts of the app that others made, with their licenses; a tap shows the full text. */
@Composable
fun LicensesScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    val assets = LocalContext.current.assets
    val components by produceState(emptyList<LicensedComponent>()) { value = assets.licenseIndex() }
    LicensePage(stringResource(R.string.licenses), onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            items(components, key = { it.name }) { component ->
                Column(
                    Modifier.fillMaxWidth().clickable { onOpen(component.name) }.heightIn(min = 64.dp)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(component.name, style = MaterialTheme.typography.bodyLarge)
                    Text(component.license, style = MaterialTheme.typography.bodyMedium, color = ZulixTheme.colors.textMuted)
                }
            }
        }
    }
}

/**
 * The texts of one component, as plain text with its line breaks: its note, then each file. Paragraphs are
 * separate items, so that the longest texts (the Play services notices are about 300 KB) scroll smoothly.
 */
@Composable
fun LicenseTextScreen(name: String, onBack: () -> Unit) {
    val assets = LocalContext.current.assets
    val paragraphs by produceState(emptyList<String>(), name) {
        value = withContext(Dispatchers.IO) {
            val component = assets.licenseIndex().firstOrNull { it.name == name } ?: return@withContext emptyList()
            val texts = component.files.map { file -> assets.open("$FOLDER/$file").bufferedReader().use { it.readText() } }
            (listOfNotNull(component.note) + texts).flatMap { it.split(Regex("\n\\s*\n")) }
                .map { it.trimEnd() }.filter { it.isNotBlank() }
        }
    }
    LicensePage(name, onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
            items(paragraphs) { paragraph ->
                Text(paragraph, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** A top bar with a back arrow, like Settings' pages, over a list that scrolls by itself. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LicensePage(title: String, onBack: () -> Unit, content: @Composable (PaddingValues) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(title) },
                navigationIcon = { AppIconButton(R.drawable.ic_arrow_left, stringResource(R.string.back), onBack) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = ZulixTheme.colors.navigation))
        },
        containerColor = ZulixTheme.colors.background,
    ) { padding ->
        content(PaddingValues(top = padding.calculateTopPadding() + 4.dp, bottom = padding.calculateBottomPadding() + 4.dp))
    }
}
