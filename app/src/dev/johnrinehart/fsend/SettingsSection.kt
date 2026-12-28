package dev.johnrinehart.fsend

import android.app.Activity
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

internal class SettingsSection(
    private val activity: Activity,
    private val palette: ThemePalette,
    private val dispatch: (UiAction) -> Unit,
) {
    lateinit var authStatusBadge: TextView
    lateinit var serverInput: EditText
    lateinit var serverPasswordInput: EditText
    lateinit var revealPasswordBtn: Button
    lateinit var autoAcceptSwitch: Switch
    lateinit var localOnlySwitch: Switch
    private var passwordVisible = false

    fun build(versionLabel: String): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(buildRelayAuthCard(), UiComponents.cardMarginParams(activity))
            addView(buildDefaultsCard(), UiComponents.cardMarginParams(activity))
            addView(buildAboutCard(versionLabel), UiComponents.cardMarginParams(activity))
        }

    fun syncFromStore() {
        val savedPw = ServerAuthStore.hasSavedPassword(activity)
        val savedSrv = AppPrefs.loadServer(activity)
        if (serverInput.text.isNullOrEmpty() && savedSrv.isNotEmpty()) {
            serverInput.setText(savedSrv)
        }
        autoAcceptSwitch.isChecked = AppPrefs.loadAutoAccept(activity)
        localOnlySwitch.isChecked = AppPrefs.loadLocalOnly(activity)

        authStatusBadge.text =
            activity.getString(
                if (savedPw) R.string.auth_badge_saved else R.string.auth_badge_unset
            )
        authStatusBadge.setTextColor(if (savedPw) palette.okFg else palette.warnFg)
        authStatusBadge.background =
            UiComponents.roundedBg(
                activity,
                if (savedPw) palette.okBg else palette.warnBg,
                BADGE_RADIUS_DP,
            )
        val hpad = UiComponents.dp(activity, BADGE_HPAD_DP)
        val vpad = UiComponents.dp(activity, BADGE_VPAD_DP)
        authStatusBadge.setPadding(hpad, vpad, hpad, vpad)
        serverPasswordInput.hint =
            activity.getString(
                if (savedPw) R.string.server_password_saved_hint else R.string.server_password_hint
            )
    }

    private fun buildRelayAuthCard(): LinearLayout =
        UiComponents.surfaceCard(activity, palette).apply {
            val headerRow =
                LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(VectorIconView(activity, Glyph.SHIELD, palette.primary))
                    addView(
                        UiComponents.boldLabel(
                                activity,
                                palette,
                                activity.getString(R.string.settings_relay_title),
                                SECTION_TITLE_SP,
                            )
                            .apply { setPadding(UiComponents.dp(activity, GAP_DP), 0, 0, 0) }
                    )
                }
            addView(headerRow)
            addView(
                UiComponents.bodyLabel(
                        activity,
                        palette,
                        activity.getString(R.string.settings_relay_desc),
                        BODY_SP,
                        muted = true,
                    )
                    .apply { layoutParams = UiComponents.topGapParams(activity, SMALL_GAP_DP) }
            )
            authStatusBadge =
                UiComponents.boldLabel(activity, palette, "", CAPTION_SP).apply {
                    layoutParams = UiComponents.topGapParams(activity)
                }
            addView(authStatusBadge)
            serverInput =
                UiComponents.filledInput(
                        activity,
                        palette,
                        activity.getString(R.string.server_hint),
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
                    )
                    .apply { layoutParams = UiComponents.topGapParams(activity) }
            addView(serverInput)
            addView(buildPasswordInputRow())
            addView(buildAuthButtonsRow())
        }

    private fun buildPasswordInputRow(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = UiComponents.topGapParams(activity)
            serverPasswordInput =
                UiComponents.filledInput(
                    activity,
                    palette,
                    activity.getString(R.string.server_password_hint),
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                )
            addView(serverPasswordInput, UiComponents.weightedRowParams(activity, endGap = true))
            revealPasswordBtn =
                UiButtons.outlined(activity, palette, activity.getString(R.string.show_action)) {
                    togglePasswordVisibility()
                }
            addView(revealPasswordBtn)
        }

    private fun buildAuthButtonsRow(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = UiComponents.topGapParams(activity)
            addView(
                UiButtons.primary(
                    activity,
                    palette,
                    activity.getString(R.string.save_server_settings),
                ) {
                    val srv = serverInput.text?.toString().orEmpty().trim()
                    val pw = serverPasswordInput.text?.toString().orEmpty()
                    serverPasswordInput.setText("")
                    dispatch(UiAction.SaveServerConfig(srv, pw))
                },
                UiComponents.weightedRowParams(activity, endGap = true),
            )
            addView(
                UiButtons.outlined(
                    activity,
                    palette,
                    activity.getString(R.string.clear_password_action),
                ) {
                    serverPasswordInput.setText("")
                    dispatch(UiAction.ClearServerPassword)
                }
            )
        }

    private fun buildDefaultsCard(): LinearLayout =
        UiComponents.surfaceCard(activity, palette).apply {
            addView(
                UiComponents.boldLabel(
                    activity,
                    palette,
                    activity.getString(R.string.settings_defaults_title),
                    SECTION_TITLE_SP,
                )
            )
            autoAcceptSwitch =
                Switch(activity).apply {
                    text = activity.getString(R.string.auto_accept)
                    setTextColor(palette.textPrimary)
                    textSize = SWITCH_SP
                    layoutParams = UiComponents.topGapParams(activity)
                    setOnCheckedChangeListener { _, checked ->
                        AppPrefs.saveAutoAccept(activity, checked)
                    }
                }
            addView(autoAcceptSwitch)

            localOnlySwitch =
                Switch(activity).apply {
                    text = activity.getString(R.string.local_only)
                    setTextColor(palette.textPrimary)
                    textSize = SWITCH_SP
                    layoutParams = UiComponents.topGapParams(activity)
                    setOnCheckedChangeListener { _, checked ->
                        AppPrefs.saveLocalOnly(activity, checked)
                        dispatch(UiAction.PreferencesChanged)
                    }
                }
            addView(localOnlySwitch)
        }

    private fun buildAboutCard(versionLabel: String): LinearLayout =
        UiComponents.surfaceCard(activity, palette).apply {
            addView(
                UiComponents.boldLabel(
                    activity,
                    palette,
                    activity.getString(R.string.settings_about_title),
                    SECTION_TITLE_SP,
                )
            )
            addView(
                UiComponents.bodyLabel(
                        activity,
                        palette,
                        "$versionLabel · CPaceOQUAKE + ML-KEM · BLAKE3",
                        CAPTION_SP,
                        muted = true,
                    )
                    .apply { layoutParams = UiComponents.topGapParams(activity, SMALL_GAP_DP) }
            )
        }

    private fun togglePasswordVisibility() {
        passwordVisible = !passwordVisible
        val variation =
            if (passwordVisible) {
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
        serverPasswordInput.inputType = InputType.TYPE_CLASS_TEXT or variation
        serverPasswordInput.typeface = Typeface.SANS_SERIF
        serverPasswordInput.setSelection(serverPasswordInput.text?.length ?: 0)
        revealPasswordBtn.text =
            activity.getString(if (passwordVisible) R.string.hide_action else R.string.show_action)
    }

    companion object {
        private const val SECTION_TITLE_SP = 17f
        private const val SWITCH_SP = 14.5f
        private const val BODY_SP = 13.5f
        private const val CAPTION_SP = 12.5f
        private const val BADGE_RADIUS_DP = 12f
        private const val BADGE_HPAD_DP = 12
        private const val BADGE_VPAD_DP = 6
        private const val GAP_DP = 10
        private const val SMALL_GAP_DP = 6
    }
}
