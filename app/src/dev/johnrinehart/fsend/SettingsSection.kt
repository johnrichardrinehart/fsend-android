package dev.johnrinehart.fsend

import android.app.Activity
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.text.method.SingleLineTransformationMethod
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch

internal class SettingsSection(
    private val activity: Activity,
    private val palette: ThemePalette,
    private val dispatch: (UiAction) -> Unit,
) {
    private lateinit var authBadgePill: DotStatusPill
    private lateinit var serverPasswordWell: InputWell
    lateinit var serverInput: EditText
    lateinit var serverPasswordInput: EditText
    lateinit var revealPasswordBtn: Button
    lateinit var autoAcceptSwitch: Switch
    lateinit var localOnlySwitch: Switch
    private var passwordVisible = false

    fun build(versionLabel: String): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(buildRelayAuthCard(), UiLayout.cardMarginParams(activity))
            addView(buildDefaultsCard(), UiLayout.cardMarginParams(activity))
            addView(buildAboutCard(versionLabel), UiLayout.cardMarginParams(activity))
        }

    fun syncFromStore() {
        val savedSecret = ServerAuthStore.load(activity)
        val savedPw = savedSecret.isNotEmpty()
        val savedSrv = AppPrefs.loadServer(activity)
        if (serverInput.text.isNullOrEmpty() && savedSrv.isNotEmpty()) {
            serverInput.setText(savedSrv)
        }
        autoAcceptSwitch.isChecked = AppPrefs.loadAutoAccept(activity)
        localOnlySwitch.isChecked = AppPrefs.loadLocalOnly(activity)

        val label =
            activity.getString(
                if (savedPw) R.string.auth_badge_saved else R.string.auth_badge_unset
            )
        authBadgePill.applyAppearance(
            activity,
            DotPillAppearance(
                text = label,
                textColor = if (savedPw) palette.okFg else palette.warnFg,
                bgColor = if (savedPw) palette.okBg else palette.warnBg,
                borderColor = if (savedPw) palette.okDot else palette.outlineStrong,
                dotColor = if (savedPw) palette.okDot else palette.warnDot,
            ),
        )
        passwordVisible = false
        serverPasswordInput.setText(savedSecret)
        applyPasswordTransformation()
        serverPasswordWell.setPlaceholder(activity.getString(R.string.server_password_hint))
    }

    private fun buildRelayAuthCard(): LinearLayout =
        UiComponents.surfaceCard(activity, palette).apply {
            val headerRow =
                LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(VectorIconView(activity, Glyph.SHIELD, palette.accentIcon))
                    addView(
                        UiLayout.boldLabel(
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
                UiLayout.bodyLabel(
                        activity,
                        palette,
                        activity.getString(R.string.settings_relay_desc),
                        BODY_SP,
                        muted = true,
                    )
                    .apply { layoutParams = UiLayout.topGapParams(activity, SMALL_GAP_DP) }
            )
            authBadgePill = UiButtons.dotStatusPill(activity, palette) {}
            authBadgePill.root.isClickable = false
            authBadgePill.root.isFocusable = false
            authBadgePill.root.layoutParams = UiLayout.topGapParams(activity)
            addView(authBadgePill.root)

            val serverWell =
                UiInputs.createWell(
                    activity,
                    palette,
                    InputSpec(
                        placeholder = activity.getString(R.string.server_hint),
                        inputBits = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
                    ),
                )
            serverInput = serverWell.editText
            serverWell.root.layoutParams = UiLayout.topGapParams(activity)
            addView(serverWell.root)
            addView(buildPasswordInputRow())
            addView(buildAuthButtonsRow())
        }

    private fun buildPasswordInputRow(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = UiLayout.topGapParams(activity)
            serverPasswordWell =
                UiInputs.createWell(
                    activity,
                    palette,
                    InputSpec(
                        placeholder = activity.getString(R.string.server_password_hint),
                        inputBits =
                            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                        leadingGlyph = Glyph.LOCK,
                    ),
                )
            serverPasswordInput = serverPasswordWell.editText
            addView(serverPasswordWell.root, UiLayout.weightedRowParams(activity, endGap = true))
            revealPasswordBtn =
                UiButtons.outlined(activity, palette, activity.getString(R.string.show_action)) {
                    togglePasswordVisibility()
                }
            addView(revealPasswordBtn)
        }

    private fun buildAuthButtonsRow(): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = UiLayout.topGapParams(activity)
            addView(
                UiButtons.primary(
                    activity,
                    palette,
                    activity.getString(R.string.save_server_settings),
                ) {
                    val srv = serverInput.text?.toString().orEmpty().trim()
                    val pw = serverPasswordInput.text?.toString().orEmpty()
                    dispatch(UiAction.SaveServerConfig(srv, pw))
                },
                UiLayout.weightedRowParams(activity, endGap = true),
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
                UiLayout.boldLabel(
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
                    layoutParams = UiLayout.topGapParams(activity)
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
                    layoutParams = UiLayout.topGapParams(activity)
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
                UiLayout.boldLabel(
                    activity,
                    palette,
                    activity.getString(R.string.settings_about_title),
                    SECTION_TITLE_SP,
                )
            )
            addView(
                UiLayout.bodyLabel(
                        activity,
                        palette,
                        "$versionLabel · CPaceOQUAKE + ML-KEM · BLAKE3",
                        CAPTION_SP,
                        muted = true,
                    )
                    .apply { layoutParams = UiLayout.topGapParams(activity, SMALL_GAP_DP) }
            )
        }

    private fun togglePasswordVisibility() {
        if (serverPasswordInput.text.isNullOrEmpty()) {
            val savedSecret = ServerAuthStore.load(activity)
            if (savedSecret.isNotEmpty()) {
                serverPasswordInput.setText(savedSecret)
            }
        }
        passwordVisible = !passwordVisible
        applyPasswordTransformation()
    }

    private fun applyPasswordTransformation() {
        val cursor = serverPasswordInput.selectionEnd.coerceAtLeast(0)
        serverPasswordInput.transformationMethod =
            if (passwordVisible) {
                SingleLineTransformationMethod.getInstance()
            } else {
                PasswordTransformationMethod.getInstance()
            }
        val len = serverPasswordInput.text?.length ?: 0
        serverPasswordInput.setSelection(cursor.coerceIn(0, len))
        revealPasswordBtn.text =
            activity.getString(if (passwordVisible) R.string.hide_action else R.string.show_action)
    }

    companion object {
        private const val SECTION_TITLE_SP = 17f
        private const val SWITCH_SP = 14f
        private const val BODY_SP = 13f
        private const val CAPTION_SP = 12.5f
        private const val GAP_DP = 10
        private const val SMALL_GAP_DP = 6
    }
}
