package androidx.preference

/**
 * Desktop leaf for the preference AAR's R class. The Preference constructors
 * read every field below; TypedArray returns defaults, so the values are unused.
 */
object R {
    object attr {
        const val checkBoxPreferenceStyle: Int = 0
        const val dialogPreferenceStyle: Int = 0
        const val dropdownPreferenceStyle: Int = 0
        const val editTextPreferenceStyle: Int = 0
        const val preferenceCategoryStyle: Int = 0
        const val preferenceScreenStyle: Int = 0
        const val preferenceStyle: Int = 0
        const val seekBarPreferenceStyle: Int = 0
        const val switchPreferenceCompatStyle: Int = 0
        const val switchPreferenceStyle: Int = 0
    }

    object layout {
        const val preference: Int = 0
        const val preference_list_fragment: Int = 0
    }

    object string {
        const val copy: Int = 0
        const val not_set: Int = 0
        const val preference_copied: Int = 0
    }

    object styleable {
        @JvmField val CheckBoxPreference: IntArray = intArrayOf()
        const val CheckBoxPreference_android_disableDependentsState: Int = 0
        const val CheckBoxPreference_android_summaryOff: Int = 0
        const val CheckBoxPreference_android_summaryOn: Int = 0
        const val CheckBoxPreference_disableDependentsState: Int = 0
        const val CheckBoxPreference_summaryOff: Int = 0
        const val CheckBoxPreference_summaryOn: Int = 0
        @JvmField val DialogPreference: IntArray = intArrayOf()
        const val DialogPreference_android_dialogIcon: Int = 0
        const val DialogPreference_android_dialogLayout: Int = 0
        const val DialogPreference_android_dialogMessage: Int = 0
        const val DialogPreference_android_dialogTitle: Int = 0
        const val DialogPreference_android_negativeButtonText: Int = 0
        const val DialogPreference_android_positiveButtonText: Int = 0
        const val DialogPreference_dialogIcon: Int = 0
        const val DialogPreference_dialogLayout: Int = 0
        const val DialogPreference_dialogMessage: Int = 0
        const val DialogPreference_dialogTitle: Int = 0
        const val DialogPreference_negativeButtonText: Int = 0
        const val DialogPreference_positiveButtonText: Int = 0
        @JvmField val EditTextPreference: IntArray = intArrayOf()
        const val EditTextPreference_useSimpleSummaryProvider: Int = 0
        @JvmField val ListPreference: IntArray = intArrayOf()
        const val ListPreference_android_entries: Int = 0
        const val ListPreference_android_entryValues: Int = 0
        const val ListPreference_entries: Int = 0
        const val ListPreference_entryValues: Int = 0
        const val ListPreference_useSimpleSummaryProvider: Int = 0
        @JvmField val MultiSelectListPreference: IntArray = intArrayOf()
        const val MultiSelectListPreference_android_entries: Int = 0
        const val MultiSelectListPreference_android_entryValues: Int = 0
        const val MultiSelectListPreference_entries: Int = 0
        const val MultiSelectListPreference_entryValues: Int = 0
        @JvmField val Preference: IntArray = intArrayOf()
        const val Preference_allowDividerAbove: Int = 0
        const val Preference_allowDividerBelow: Int = 0
        const val Preference_android_defaultValue: Int = 0
        const val Preference_android_dependency: Int = 0
        const val Preference_android_enabled: Int = 0
        const val Preference_android_fragment: Int = 0
        const val Preference_android_icon: Int = 0
        const val Preference_android_iconSpaceReserved: Int = 0
        const val Preference_android_key: Int = 0
        const val Preference_android_layout: Int = 0
        const val Preference_android_order: Int = 0
        const val Preference_android_persistent: Int = 0
        const val Preference_android_selectable: Int = 0
        const val Preference_android_shouldDisableView: Int = 0
        const val Preference_android_singleLineTitle: Int = 0
        const val Preference_android_summary: Int = 0
        const val Preference_android_title: Int = 0
        const val Preference_android_widgetLayout: Int = 0
        const val Preference_defaultValue: Int = 0
        const val Preference_dependency: Int = 0
        const val Preference_enableCopying: Int = 0
        const val Preference_enabled: Int = 0
        const val Preference_fragment: Int = 0
        const val Preference_icon: Int = 0
        const val Preference_iconSpaceReserved: Int = 0
        const val Preference_isPreferenceVisible: Int = 0
        const val Preference_key: Int = 0
        const val Preference_layout: Int = 0
        const val Preference_order: Int = 0
        const val Preference_persistent: Int = 0
        const val Preference_selectable: Int = 0
        const val Preference_shouldDisableView: Int = 0
        const val Preference_singleLineTitle: Int = 0
        const val Preference_summary: Int = 0
        const val Preference_title: Int = 0
        const val Preference_widgetLayout: Int = 0
        @JvmField val PreferenceGroup: IntArray = intArrayOf()
        const val PreferenceGroup_initialExpandedChildrenCount: Int = 0
        const val PreferenceGroup_orderingFromXml: Int = 0
        @JvmField val SeekBarPreference: IntArray = intArrayOf()
        const val SeekBarPreference_adjustable: Int = 0
        const val SeekBarPreference_android_max: Int = 0
        const val SeekBarPreference_min: Int = 0
        const val SeekBarPreference_seekBarIncrement: Int = 0
        const val SeekBarPreference_showSeekBarValue: Int = 0
        const val SeekBarPreference_updatesContinuously: Int = 0
        @JvmField val SwitchPreference: IntArray = intArrayOf()
        const val SwitchPreference_android_disableDependentsState: Int = 0
        const val SwitchPreference_android_summaryOff: Int = 0
        const val SwitchPreference_android_summaryOn: Int = 0
        const val SwitchPreference_android_switchTextOff: Int = 0
        const val SwitchPreference_android_switchTextOn: Int = 0
        const val SwitchPreference_disableDependentsState: Int = 0
        const val SwitchPreference_summaryOff: Int = 0
        const val SwitchPreference_summaryOn: Int = 0
        const val SwitchPreference_switchTextOff: Int = 0
        const val SwitchPreference_switchTextOn: Int = 0
        @JvmField val SwitchPreferenceCompat: IntArray = intArrayOf()
        const val SwitchPreferenceCompat_android_disableDependentsState: Int = 0
        const val SwitchPreferenceCompat_android_summaryOff: Int = 0
        const val SwitchPreferenceCompat_android_summaryOn: Int = 0
        const val SwitchPreferenceCompat_android_switchTextOff: Int = 0
        const val SwitchPreferenceCompat_android_switchTextOn: Int = 0
        const val SwitchPreferenceCompat_disableDependentsState: Int = 0
        const val SwitchPreferenceCompat_summaryOff: Int = 0
        const val SwitchPreferenceCompat_summaryOn: Int = 0
        const val SwitchPreferenceCompat_switchTextOff: Int = 0
        const val SwitchPreferenceCompat_switchTextOn: Int = 0
    }
}
