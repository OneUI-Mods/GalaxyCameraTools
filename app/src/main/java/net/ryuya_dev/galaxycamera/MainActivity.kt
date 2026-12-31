package net.ryuya_dev.galaxycamera

import android.content.Intent
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.View.OnClickListener
import android.widget.CompoundButton
import android.widget.CompoundButton.OnCheckedChangeListener
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.OnApplyWindowInsetsListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textview.MaterialTextView
import java.util.HashMap
import kotlin.math.round

class MainActivity : AppCompatActivity() {
    private var tabs: SettingsTabs? = null
    private val switches: MutableMap<String?, MaterialSwitch?> = HashMap<String?, MaterialSwitch?>()
    private val startupOnly = Build.VERSION.SDK_INT in 35..36
    private var status: MaterialTextView? = null
    private var companionStatus: MaterialTextView? = null
    private lateinit var companionAction: MaterialButton
    private var binding: Boolean = false
    private val observer: ContentObserver =
        object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(self: Boolean) {
                refresh()
            }
        }

    public override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false)
        val root = LinearLayout(this)
        root.setOrientation(LinearLayout.VERTICAL)
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(
            root,
            OnApplyWindowInsetsListener { v: View?, insets: WindowInsetsCompat? ->
                val bars = insets!!.getInsets(Type.systemBars() or Type.displayCutout())
                v!!.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets!!
            },
        )
        val toolbar = MaterialToolbar(this)
        toolbar.setTitle(R.string.app_name)
        root.addView(toolbar, LayoutParams(-1, dp(64)))
        tabs = SettingsTabs(this, root, saved)
        if (startupOnly) {
            val camera = tabs!!.page(R.string.tab_camera)
            addShutterSoundSetting(camera)
        } else addCameraSettings()
        val info = tabs!!.page(R.string.tab_info)
        val requirements = card(info)
        text(
            requirements,
            R.string.setup_title,
            com.google.android.material.R.style.TextAppearance_Material3_TitleMedium,
        )
        text(
            requirements,
            if (startupOnly) R.string.setup_camera_startup else R.string.setup_summary,
            com.google.android.material.R.style.TextAppearance_Material3_BodyMedium,
        )
        text(
            requirements,
            if (startupOnly) R.string.support_camera_startup else R.string.support_summary,
            com.google.android.material.R.style.TextAppearance_Material3_BodyMedium,
        )
        val state = card(info)
        text(
            state,
            R.string.status_title,
            com.google.android.material.R.style.TextAppearance_Material3_TitleMedium,
        )
        status =
            text(state, 0, com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
        status!!.setTextIsSelectable(true)
        status!!.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE)
        val reset =
            MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            )
        reset.setText(R.string.reset_guard)
        reset.setMinHeight(dp(48))
        state.addView(reset, LayoutParams(-1, -2))
        reset.setOnClickListener(
            OnClickListener { v: View? ->
                getContentResolver().call(ConfigProvider.URI!!, "reset", null, null)
                refresh()
            }
        )
        text(
            state,
            R.string.guard_summary,
            com.google.android.material.R.style.TextAppearance_Material3_BodySmall,
        )
        addMaterialYouCard(info)
        val licenses =
            MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle,
            )
        licenses.setText(R.string.legal_title)
        licenses.setMinHeight(dp(48))
        info.addView(licenses, LayoutParams(-1, -2))
        licenses.setOnClickListener(
            OnClickListener { v: View? ->
                startActivity(Intent(this, LicensesActivity::class.java))
            }
        )
        text(
            info,
            getString(R.string.version, BuildConfig.VERSION_NAME),
            com.google.android.material.R.style.TextAppearance_Material3_BodySmall,
        )
        tabs!!.restore()
        refresh()
        ViewCompat.requestApplyInsets(root)
    }

    private fun addShutterSoundSetting(camera: LinearLayout) {
        toggle(camera, ConfigProvider.SHUTTER_MENU, R.string.shutter_menu_title, R.string.shutter_menu_summary)
    }

    private fun addCameraSettings() {
        val camera = tabs!!.page(R.string.tab_camera)
        val support = UltraTeleDeviceSupport.detect(this)
        if (support.skipTele) {
            addCompanionCard(camera)
        }
        addShutterSoundSetting(camera)
        section(camera, R.string.photo_section)
        toggle(camera, ConfigProvider.FPS, R.string.photo_title, R.string.photo_summary)
        toggle(
            camera,
            ConfigProvider.LIGHT_PREVIEW,
            R.string.light_preview_title,
            R.string.light_preview_summary,
        )
        toggle(
            camera,
            ConfigProvider.LENS_INDICATOR,
            R.string.lens_indicator_title,
            R.string.lens_indicator_summary,
        )
        section(camera, R.string.lens_motion_section)
        toggle(
            camera,
            ConfigProvider.LENS_MOTION,
            R.string.lens_motion_title,
            R.string.lens_motion_summary,
        )
        if (support.skipTele) {
            toggle(
                camera,
                ConfigProvider.SKIP_TELE_3X,
                R.string.skip_tele_3x_title,
                R.string.skip_tele_3x_summary,
            )
        }
        if (support.macro) {
            toggle(camera, ConfigProvider.MACRO_MODE, R.string.macro_mode_title, R.string.macro_mode_summary)
        }
        section(camera, R.string.video_section)
        toggle(camera, ConfigProvider.VIDEO, R.string.video_title, R.string.video_summary)
        text(
            camera,
            R.string.video_limits,
            com.google.android.material.R.style.TextAppearance_Material3_BodyMedium,
        )
        section(camera, R.string.light_section)
        toggle(camera, ConfigProvider.LIGHT, R.string.light_title, R.string.light_summary)
        toggle(camera, ConfigProvider.FOCUS, R.string.focus_title, R.string.focus_summary)
        toggle(
            camera,
            ConfigProvider.PANEL_LIGHT,
            R.string.panel_light_title,
            R.string.panel_light_summary,
        )
        text(
            camera,
            R.string.apply_hint,
            com.google.android.material.R.style.TextAppearance_Material3_BodyMedium,
        )
        val raw = tabs!!.page(R.string.tab_raw)
        section(raw, R.string.raw_section)
        toggle(raw, ConfigProvider.ANIMATION, R.string.raw_title, R.string.raw_summary)
        text(
            raw,
            R.string.raw_hint,
            com.google.android.material.R.style.TextAppearance_Material3_BodyMedium,
        )
        val camera2 = tabs!!.page(R.string.tab_camera2)
        toggle(camera2, ConfigProvider.CAMERA2, R.string.camera2_title, R.string.camera2_summary)
    }

    private fun addCompanionCard(camera: LinearLayout) {
        val body = card(camera)
        text(body, R.string.companion_title, com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
        companionStatus = text(body, 0, com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            .apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        companionAction = MaterialButton(this).apply { minHeight = dp(48) }
        body.addView(companionAction, LayoutParams(-1, -2))
        CompanionSession.updates.observe(this) { refreshCompanion() }
    }

    private fun refreshCompanion(checkUpdate: Boolean = false) {
        val label = companionStatus ?: return
        if (isFinishing || isDestroyed) return
        val stage = CompanionModuleInstaller.pendingStage(this)
        val props = CompanionStatus.keys.associateWith(SystemPropertyReader::get)
        val bundled = BuildConfig.COMPANION_VERSION_CODE
        val installed = CompanionStatus.installedVersion(props)
        val state = CompanionStatus.state(props, bundled, stage != null)
        val progress = CompanionSession.updates.value
        val bundledVersion = CompanionStatus.formatVersion(BuildConfig.COMPANION_VERSION_NAME)
        val message = when (state) {
            CompanionState.ACTIVE -> getString(
                R.string.companion_active,
                if (installed == bundled) bundledVersion else getString(R.string.companion_version_code, installed),
            )
            CompanionState.UPDATE_AVAILABLE -> getString(R.string.companion_update_available, bundledVersion)
            CompanionState.PENDING_REBOOT -> getString(R.string.companion_pending)
            CompanionState.NO_METAMODULE -> getString(R.string.companion_metamodule_warning)
            CompanionState.MOUNT_FAILED -> getString(R.string.companion_mount_failed)
            CompanionState.PATCH_FAILED -> getString(R.string.companion_patch_failed)
            CompanionState.REGISTRATION_FAILED -> getString(R.string.companion_registration_failed)
            CompanionState.BOOT_TIMEOUT -> getString(R.string.companion_boot_timeout)
            CompanionState.PENDING_MOUNT -> getString(R.string.companion_pending_mount)
            CompanionState.STOCK_ACTIVE -> getString(R.string.companion_stock_active)
            CompanionState.NOT_INSTALLED -> getString(
                if (installed == 0) R.string.companion_missing else R.string.companion_inactive,
            )
        }
        label.text = buildString {
            append(message)
            if (state == CompanionState.PENDING_REBOOT && stage?.noMetamoduleWarning == true) {
                append("\n").append(getString(R.string.companion_metamodule_warning))
            }
            progress?.errorRes?.let { append("\n").append(getString(it)) }
        }
        val action = when (progress?.operation) {
            CompanionOperation.INSTALL -> R.string.companion_installing
            CompanionOperation.UPDATE -> R.string.companion_updating
            CompanionOperation.REBOOT -> R.string.companion_rebooting
            null -> when {
                state == CompanionState.PENDING_REBOOT -> R.string.companion_reboot_now
                state == CompanionState.UPDATE_AVAILABLE -> R.string.companion_update
                state == CompanionState.NOT_INSTALLED && installed == 0 -> R.string.companion_install
                else -> R.string.companion_reinstall
            }
        }
        companionAction.setText(action)
        companionAction.isEnabled = !CompanionSession.busy
        companionAction.setOnClickListener {
            if (state == CompanionState.PENDING_REBOOT) confirmReboot()
            else CompanionSession.install(this, update = state == CompanionState.UPDATE_AVAILABLE)
        }
        if (checkUpdate && CompanionStatus.shouldAutoUpdate(props, bundled, stage != null)) {
            CompanionSession.install(this, update = true, automatic = true)
        }
    }

    private fun offerCompanion() {
        if (companionStatus == null || CompanionSession.busy || isFinishing || isDestroyed) return
        val props = CompanionStatus.keys.associateWith(SystemPropertyReader::get)
        if (CompanionModuleInstaller.pendingStage(this) != null || CompanionStatus.installedVersion(props) != 0 ||
            CompanionStatus.state(props, BuildConfig.COMPANION_VERSION_CODE, false) != CompanionState.NOT_INSTALLED
        ) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.companion_title)
            .setMessage(R.string.companion_install_prompt)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.companion_install) { _, _ -> CompanionSession.install(this, update = false) }
            .show()
    }

    private fun confirmReboot() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.companion_confirm_reboot)
            .setMessage(R.string.companion_save_work)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.companion_reboot_now) { _, _ ->
                CompanionSession.rebootAfterConfirmation(this)
            }
            .show()
    }

    override fun onResume() {
        super.onResume()
        getContentResolver().registerContentObserver(ConfigProvider.URI!!, true, observer)
        refresh()
        refreshCompanion(checkUpdate = true)
    }

    override fun onPause() {
        getContentResolver().unregisterContentObserver(observer)
        super.onPause()
    }

    override fun onSaveInstanceState(out: Bundle) {
        tabs!!.save(out!!)
        super.onSaveInstanceState(out!!)
    }

    private fun refresh() {
        if (status == null) return
        val b = getContentResolver().call(ConfigProvider.URI!!, "get", null, null)
        if (b == null) return
        binding = true
        for (entry in switches.entries) entry.value!!.setChecked(b.getBoolean(entry.key, false))
        binding = false
        val s = StringBuilder()
        val hosts = statusHosts(startupOnly)
        for (host in hosts) {
            val label: String =
                when (host) {
                    ConfigProvider.CAMERA -> getString(R.string.tab_camera)
                    ConfigProvider.SMART_CAPTURE -> "Samsung Capture"
                    ConfigProvider.ASSISTANT -> "Camera Assistant"
                    ConfigProvider.EXPERT -> "Expert RAW"
                    ConfigProvider.SYSTEM_UI -> "System UI"
                    else -> host
                }
            s.append(label).append("\n")
            val value = b.getString(host, "")
            s.append(if (value.isEmpty()) getString(R.string.not_loaded) else value).append("\n\n")
        }
        status!!.setText(s.toString().trim { it <= ' ' })
    }

    private fun toggle(page: LinearLayout, key: String?, title: Int, summary: Int) {
        val body = card(page)
        val row = LinearLayout(this)
        row.setGravity(Gravity.CENTER_VERTICAL)
        row.setMinimumHeight(dp(48))
        val heading = MaterialTextView(this)
        heading.setTextAppearance(
            com.google.android.material.R.style.TextAppearance_Material3_TitleMedium
        )
        heading.setText(title)
        row.addView(heading, LayoutParams(0, -2, 1f))
        heading.setPadding(0, 0, dp(12), 0)
        val toggle = MaterialSwitch(this)
        toggle.setContentDescription(getText(title))
        row.addView(toggle)
        body.addView(row)
        text(body, summary, com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
        switches.put(key, toggle)
        toggle.setOnCheckedChangeListener(
            OnCheckedChangeListener { v: CompoundButton?, on: Boolean ->
                if (binding) return@OnCheckedChangeListener
                val update = Bundle()
                update.putBoolean(key, on)
                getContentResolver().call(ConfigProvider.URI!!, "set", null, update)
                if (on && (key == ConfigProvider.SKIP_TELE_3X || key == ConfigProvider.MACRO_MODE)) offerCompanion()
            }
        )
        body.setOnClickListener(
            OnClickListener { v: View? -> toggle.setChecked(!toggle.isChecked()) }
        )
    }

    private fun section(page: LinearLayout?, title: Int) {
        val heading =
            text(page!!, title, com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
        heading.setTextColor(
            MaterialColors.getColor(heading, androidx.appcompat.R.attr.colorPrimary)
        )
        ViewCompat.setAccessibilityHeading(heading, true)
        val lp = heading.getLayoutParams() as LayoutParams
        lp.topMargin = dp(20)
        lp.bottomMargin = dp(8)
        heading.setPadding(dp(8), 0, dp(8), 0)
    }

    private fun card(page: LinearLayout): LinearLayout {
        val card = MaterialCardView(this)
        card.setCardElevation(0f)
        card.setRadius(dp(24).toFloat())
        card.setStrokeWidth(0)
        card.setCardBackgroundColor(
            MaterialColors.getColor(
                this,
                com.google.android.material.R.attr.colorSurfaceContainerLow,
                0,
            )
        )
        val lp = LayoutParams(-1, -2)
        lp.bottomMargin = dp(16)
        page.addView(card, lp)
        val body = LinearLayout(this)
        body.setOrientation(LinearLayout.VERTICAL)
        body.setPadding(dp(20), dp(16), dp(20), dp(16))
        card.addView(body)
        return body
    }

    private fun text(parent: LinearLayout, id: Int, style: Int): MaterialTextView {
        return text(parent, if (id == 0) "" else getString(id), style)
    }

    private fun text(parent: LinearLayout, value: String?, style: Int): MaterialTextView {
        val view = MaterialTextView(this)
        view.setTextAppearance(style)
        view.setText(value)
        view.setLineSpacing(dp(2).toFloat(), 1f)
        val lp = LayoutParams(-1, -2)
        lp.topMargin = dp(4)
        lp.bottomMargin = dp(8)
        parent.addView(view, lp)
        return view
    }

    private fun dp(value: Int): Int {
        return Math.round(value * getResources().getDisplayMetrics().density)
    }

    companion object {
        /** ステータス画面に表示する対象ホスト一覧を返す。SystemUI の保護状態もユーザーが確認・解除可能にする。 */
        internal fun statusHosts(startupOnly: Boolean): List<String> =
            if (startupOnly) {
                listOf(ConfigProvider.CAMERA, ConfigProvider.SMART_CAPTURE)
            } else {
                listOf(
                    ConfigProvider.CAMERA,
                    ConfigProvider.SMART_CAPTURE,
                    ConfigProvider.ASSISTANT,
                    ConfigProvider.EXPERT,
                    ConfigProvider.SYSTEM_UI,
                )
            }
    }
}
