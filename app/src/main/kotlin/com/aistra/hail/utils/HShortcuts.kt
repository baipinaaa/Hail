package com.aistra.hail.utils

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.getSystemService
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.aistra.hail.HailApp.Companion.app
import com.aistra.hail.R
import com.aistra.hail.app.AppInfo
import com.aistra.hail.app.HailApi
import com.aistra.hail.app.HailData
import me.zhanghai.android.appiconloader.AppIconLoader
import kotlin.math.roundToInt

object HShortcuts {
    // Adaptive icons are designed on a 108dp canvas, and the launcher displays shortcut icons at
    // this size too. Generating smaller bitmaps makes them upscaled and blurred on the home screen.
    private const val ICON_SIZE = 108

    private var iconLoader: AppIconLoader? = null
    private var iconLoaderSynthesizeAdaptiveIcons = false

    private fun getIconLoader(): AppIconLoader {
        val synthesizeAdaptiveIcons = HailData.synthesizeAdaptiveIcons
        var loader = iconLoader
        if (loader == null || iconLoaderSynthesizeAdaptiveIcons != synthesizeAdaptiveIcons) {
            loader = AppIconLoader(getIconSize(), synthesizeAdaptiveIcons, app)
            iconLoader = loader
            iconLoaderSynthesizeAdaptiveIcons = synthesizeAdaptiveIcons
        }
        return loader
    }

    private fun getIconSize(): Int {
        val size = (ICON_SIZE * app.resources.displayMetrics.density).roundToInt()
        if (!HTarget.Q) return size
        val shortcutManager = app.getSystemService<ShortcutManager>() ?: return size
        val maxSize = minOf(shortcutManager.iconMaxWidth, shortcutManager.iconMaxHeight)
        return if (maxSize > 0) minOf(size, maxSize) else size
    }

    /**
     * Shortcut icons are handed over as adaptive icon bitmaps, so the launcher only applies its
     * shape mask to them instead of wrapping them in a white plate and shrinking them like legacy
     * icons.
     *
     * The bitmap is used as the foreground layer of an adaptive icon, and only its central 72dp
     * (out of 108dp) survives the mask: the outer 18dp on each side is cropped. So the bitmap must
     * contain foreground content only: an adaptive icon drawn without its own mask, or a legacy
     * icon shrunk into the safe zone. A finished, masked 108dp icon would lose its edges here.
     */
    private fun createIcon(bitmap: Bitmap): IconCompat =
        if (HTarget.O) IconCompat.createWithAdaptiveBitmap(bitmap)
        else IconCompat.createWithBitmap(bitmap)

    private fun createIcon(drawable: Drawable): IconCompat = createIcon(renderIcon(drawable))

    private fun loadAppIcon(applicationInfo: ApplicationInfo): IconCompat {
        IconPack.loadIcon(applicationInfo.packageName)?.let {
            return createIcon(BitmapDrawable(app.resources, it))
        }
        // Prefer the system icon, it is the exact icon the launcher itself draws. Adaptive icons
        // keep their own safe zone, legacy icons are shrunk into it by renderIcon.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { applicationInfo.loadIcon(app.packageManager) }
                .getOrNull()
                ?.let { return createIcon(it) }
        }
        // AppIconLoader returns an icon that already fills the whole bitmap, so treat it as a
        // legacy icon and let renderIcon confine it to the safe zone.
        return createIcon(
            BitmapDrawable(app.resources, getIconLoader().loadIcon(applicationInfo))
        )
    }

    private fun renderIcon(drawable: Drawable, size: Int = getIconSize()): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && drawable is AdaptiveIconDrawable) {
            // Draw both layers unmasked at full canvas: the layer content already respects the
            // 72dp safe zone, so the launcher can crop and mask it exactly like the app icon.
            drawFull(drawable.background, canvas, size)
            drawFull(drawable.foreground, canvas, size)
        } else {
            // Legacy icon, its content fills its own bounds, so shrink it into the safe zone.
            val inset = (size / 6f).roundToInt()
            drawable.setBounds(inset, inset, size - inset, size - inset)
            drawable.draw(canvas)
        }
        return bitmap
    }

    private fun drawFull(drawable: Drawable?, canvas: Canvas, size: Int) {
        if (drawable == null) return
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
    }

    fun addPinShortcut(icon: Drawable, id: String, label: CharSequence, intent: Intent) {
        addPinShortcut(createIcon(icon), id, label, intent)
    }

    fun addPinShortcut(appInfo: AppInfo, id: String, label: CharSequence, intent: Intent) {
        val icon = appInfo.applicationInfo?.let { loadAppIcon(it) }
            ?: createIcon(app.packageManager.defaultActivityIcon)
        addPinShortcut(icon, id, label, intent)
    }

    private fun addPinShortcut(icon: IconCompat, id: String, label: CharSequence, intent: Intent) {
        if (ShortcutManagerCompat.isRequestPinShortcutSupported(app)) {
            val shortcut =
                ShortcutInfoCompat.Builder(app, id).setIcon(icon).setShortLabel(label)
                    .setIntent(intent).build()
            ShortcutManagerCompat.requestPinShortcut(app, shortcut, null)
        } else HUI.showToast(
            R.string.operation_failed, app.getString(R.string.action_add_pin_shortcut)
        )
    }

    fun addDynamicShortcut(packageName: String) {
        if (HailData.biometricLogin) return
        val applicationInfo = HPackages.getApplicationInfoOrNull(packageName)
        val shortcut =
            ShortcutInfoCompat.Builder(app, packageName.hashCode().toString()) // Make id different from pin
                .setIcon(
                    applicationInfo?.let { loadAppIcon(it) }
                        ?: createIcon(app.packageManager.defaultActivityIcon)
                ).setShortLabel(
                    applicationInfo?.loadLabel(app.packageManager) ?: packageName
                ).setIntent(HailApi.getIntentForPackage(HailApi.ACTION_LAUNCH, packageName)).build()
        ShortcutManagerCompat.pushDynamicShortcut(app, shortcut)
        addDynamicShortcutAction(HailData.dynamicShortcutAction)
    }

    fun addDynamicShortcutAction(action: String) {
        if (action == HailData.ACTION_NONE) return
        val id = when (action) {
            HailData.ACTION_FREEZE_ALL -> HailApi.ACTION_FREEZE_ALL
            HailData.ACTION_FREEZE_NON_WHITELISTED -> HailApi.ACTION_FREEZE_NON_WHITELISTED
            HailData.ACTION_LOCK -> HailApi.ACTION_LOCK
            HailData.ACTION_LOCK_FREEZE -> HailApi.ACTION_LOCK_FREEZE
            else -> HailApi.ACTION_UNFREEZE_ALL
        }
        val icon = when (action) {
            HailData.ACTION_FREEZE_ALL, HailData.ACTION_FREEZE_NON_WHITELISTED -> R.drawable.ic_round_frozen_shortcut
            HailData.ACTION_LOCK, HailData.ACTION_LOCK_FREEZE -> R.drawable.ic_outline_lock_shortcut
            else -> R.drawable.ic_round_unfrozen_shortcut
        }
        val label = when (action) {
            HailData.ACTION_FREEZE_ALL -> R.string.action_freeze_all
            HailData.ACTION_FREEZE_NON_WHITELISTED -> R.string.action_freeze_non_whitelisted
            HailData.ACTION_LOCK -> R.string.action_lock
            HailData.ACTION_LOCK_FREEZE -> R.string.action_lock_freeze
            else -> R.string.action_unfreeze_all
        }
        val shortcut = ShortcutInfoCompat.Builder(app, id).setIcon(
            createIcon(
                AppCompatResources.getDrawable(
                    app, icon
                )!!
            )
        ).setShortLabel(app.getString(label)).setIntent(Intent(id)).build()
        ShortcutManagerCompat.pushDynamicShortcut(app, shortcut)
    }

    fun removeAllDynamicShortcuts() {
        ShortcutManagerCompat.removeAllDynamicShortcuts(app)
    }
}
