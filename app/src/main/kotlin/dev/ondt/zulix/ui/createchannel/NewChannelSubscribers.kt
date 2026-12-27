package dev.ondt.zulix.ui.createchannel

import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ondt.zulix.R
import dev.ondt.zulix.ui.components.PageTopBar
import dev.ondt.zulix.ui.members.AddPeopleList

/** The page of the form for a new channel with its subscribers. */
@Composable
fun NewChannelSubscribersScreen(onBack: () -> Unit, viewModel: NewChannelSubscribersViewModel = hiltViewModel()) {
    val realm = viewModel.realm.collectAsStateWithLifecycle().value ?: return
    val choices by viewModel.choices.collectAsStateWithLifecycle()
    Scaffold(topBar = { PageTopBar(stringResource(R.string.new_channel_subscribers), onBack) }) { padding ->
        AddPeopleList(
            viewModel.form.subscribers,
            realm,
            choices,
            stringResource(R.string.new_channel_add),
            { pluralStringResource(R.plurals.channel_subscribers, it, it) },
            viewModel::add,
            viewModel::retry,
            Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().imePadding(),
        )
    }
}
