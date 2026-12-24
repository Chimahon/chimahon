package androidx.preference

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonSkippableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import eu.kanade.presentation.more.settings.widget.PreferenceGroupHeader
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.presentation.more.settings.widget.TrailingWidgetBuffer
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.components.RadioItem
import tachiyomi.presentation.core.components.ScrollbarLazyColumn
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Desktop leaf for AndroidX's preference screen. The Preference model classes are
 * the real ones, so clicks, change listeners, dependencies and persistence behave
 * as on Android; only the XML/RecyclerView/dialog UI is drawn with the app's own
 * settings widgets instead.
 */
abstract class PreferenceFragmentCompat : Fragment() {

    lateinit var preferenceManager: PreferenceManager
        private set

    var preferenceScreen: PreferenceScreen?
        get() = preferenceManager.preferenceScreen
        set(value) {
            if (value != null && preferenceManager.setPreferences(value)) observe(value)
        }

    private var revision by mutableIntStateOf(0)
    private var dialogPreference by mutableStateOf<Preference?>(null)

    private val changeListener = object : Preference.OnPreferenceChangeInternalListener {
        override fun onPreferenceChange(preference: Preference) {
            revision++
        }

        override fun onPreferenceHierarchyChange(preference: Preference) {
            preferenceScreen?.let(::observe)
        }

        override fun onPreferenceVisibilityChange(preference: Preference) {
            revision++
        }
    }

    abstract fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferenceManager = PreferenceManager(requireContext())
        preferenceManager.setOnDisplayPreferenceDialogListener { dialogPreference = it }
        onCreatePreferences(savedInstanceState, null)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return ComposeView(requireContext()).apply { setContent { PreferenceScreenContent() } }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        preferenceScreen?.onAttached()
    }

    private fun observe(group: PreferenceGroup) {
        group.setOnPreferenceChangeInternalListener(changeListener)
        for (i in 0 until group.preferenceCount) {
            val preference = group.getPreference(i)
            preference.setOnPreferenceChangeInternalListener(changeListener)
            if (preference is PreferenceGroup) observe(preference)
        }
        revision++
    }

    private fun PreferenceGroup.visiblePreferences(): List<Preference> =
        (0 until preferenceCount).map(::getPreference).filter { it.isVisible }.flatMap {
            if (it is PreferenceGroup && it !is PreferenceScreen) listOf(it) + it.visiblePreferences() else listOf(it)
        }

    @Composable
    private fun PreferenceScreenContent() {
        val preferences = remember(revision) { preferenceScreen?.visiblePreferences().orEmpty() }
        ScrollbarLazyColumn(modifier = Modifier.fillMaxSize()) {
            items(preferences) {
                // Preferences are plain mutable objects: reading the revision redraws the row on any change.
                @Suppress("UNUSED_EXPRESSION")
                revision
                PreferenceRow(it)
            }
        }

        val dismiss = { dialogPreference = null }
        when (val preference = dialogPreference) {
            is EditTextPreference -> EditTextDialog(preference, dismiss)
            is ListPreference -> ListDialog(preference, dismiss)
            is MultiSelectListPreference -> MultiSelectDialog(preference, dismiss)
        }
    }
}

@NonSkippableComposable
@Composable
private fun PreferenceRow(preference: Preference) {
    if (preference is PreferenceCategory) {
        preference.title?.let { PreferenceGroupHeader(it.toString()) }
        return
    }
    val enabled = preference.isEnabled
    val summary = when {
        preference !is TwoStatePreference -> preference.summary
        preference.isChecked -> preference.summaryOn ?: preference.summary
        else -> preference.summaryOff ?: preference.summary
    }
    val widgetModifier = Modifier.padding(start = TrailingWidgetBuffer)
    TextPreferenceWidget(
        modifier = Modifier.alpha(if (enabled) 1f else DISABLED_ALPHA),
        title = preference.title?.toString(),
        subtitle = summary?.toString(),
        widget = when (preference) {
            is CheckBoxPreference -> {
                { Checkbox(preference.isChecked, onCheckedChange = null, modifier = widgetModifier) }
            }
            is TwoStatePreference -> {
                { Switch(preference.isChecked, onCheckedChange = null, modifier = widgetModifier) }
            }
            else -> null
        },
        onPreferenceClick = { preference.performClick() }.takeIf { enabled && preference.isSelectable },
    )
}

@Composable
private fun PreferenceDialog(
    preference: DialogPreference,
    onDismiss: () -> Unit,
    onConfirm: (() -> Unit)?,
    canConfirm: Boolean = true,
    content: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text((preference.dialogTitle ?: preference.title)?.toString().orEmpty()) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                preference.dialogMessage?.let { Text(it.toString()) }
                content()
            }
        },
        confirmButton = {
            if (onConfirm != null) {
                TextButton(
                    enabled = canConfirm,
                    onClick = {
                        onConfirm()
                        onDismiss()
                    },
                ) {
                    Text(stringResource(MR.strings.action_ok))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(MR.strings.action_cancel))
            }
        },
    )
}

/**
 * Extensions configure and validate through the real dialog's views (input type,
 * hint, text watchers, setError, disabling button1), so an EditText and button
 * back the Compose field.
 */
@Composable
private fun EditTextDialog(preference: EditTextPreference, onDismiss: () -> Unit) {
    val (editText, okButton) = remember(preference) {
        val context = preference.context
        val editText = EditText(context).apply { id = android.R.id.edit }
        val okButton = Button(context).apply { id = android.R.id.button1 }
        FrameLayout(context).apply {
            addView(editText)
            addView(okButton)
        }
        editText.setText(preference.text)
        preference.onBindEditTextListener?.onBindEditText(editText)
        editText to okButton
    }
    var value by remember(preference) {
        val text = editText.text.toString()
        mutableStateOf(TextFieldValue(text, TextRange(text.length)))
    }
    var error by remember(preference) { mutableStateOf(editText.error) }
    var canConfirm by remember(preference) { mutableStateOf(okButton.isEnabled) }
    val focusRequester = remember { FocusRequester() }

    PreferenceDialog(
        preference = preference,
        onDismiss = onDismiss,
        onConfirm = {
            val text = editText.text.toString()
            if (preference.callChangeListener(text)) preference.text = text
        },
        canConfirm = canConfirm,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = {
                val textChanged = it.text != value.text
                value = it
                if (textChanged) {
                    editText.setText(it.text)
                    error = editText.error
                    canConfirm = okButton.isEnabled
                }
            },
            placeholder = editText.hint?.let { { Text(it.toString()) } },
            supportingText = error?.let { { Text(it.toString()) } },
            isError = error != null,
            singleLine = editText.isSingleLineInput,
            visualTransformation = if (editText.isPasswordInput) {
                PasswordVisualTransformation()
            } else {
                VisualTransformation.None
            },
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
        )
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
    }
}

private val EditText.isSingleLineInput: Boolean
    get() = inputType != 0 && inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE == 0

private val EditText.isPasswordInput: Boolean
    get() = when (inputType and 0xfff) {
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        -> true
        else -> false
    }

@Composable
private fun ListDialog(preference: ListPreference, onDismiss: () -> Unit) {
    PreferenceDialog(preference, onDismiss, onConfirm = null) {
        val entryValues = preference.entryValues.orEmpty()
        LazyColumn {
            items(preference.entries.orEmpty().zip(entryValues)) { (entry, entryValue) ->
                val value = entryValue.toString()
                RadioItem(label = entry.toString(), selected = value == preference.value) {
                    if (value != preference.value && preference.callChangeListener(value)) preference.value = value
                    onDismiss()
                }
            }
        }
    }
}

@Composable
private fun MultiSelectDialog(preference: MultiSelectListPreference, onDismiss: () -> Unit) {
    var selected by remember(preference) { mutableStateOf(preference.values.toSet()) }
    PreferenceDialog(
        preference = preference,
        onDismiss = onDismiss,
        onConfirm = {
            if (selected != preference.values && preference.callChangeListener(selected)) preference.values = selected
        },
    ) {
        LazyColumn {
            items(preference.entries.orEmpty().zip(preference.entryValues.orEmpty())) { (entry, entryValue) ->
                val value = entryValue.toString()
                LabeledCheckbox(
                    label = entry.toString(),
                    checked = value in selected,
                    onCheckedChange = { selected = if (it) selected + value else selected - value },
                )
            }
        }
    }
}
