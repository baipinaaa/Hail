package com.aistra.hail.utils

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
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
    private var iconLoaderShrinkNonAdaptiveIcons = false

    private fun getIconLoader(): AppIconLoader {
        val shrinkNonAdaptiveIcons = HailData.synthesizeAdaptiveIcons
        var loader = iconLoader
        if (loader == null || iconLoaderShrinkNonAdaptiveIcons != shrinkNonAdaptiveIcons) {
            loader = AppIconLoader(getIconSize(), shrinkNonAdaptiveIcons, app)
            iconLoader = loader
            iconLoaderShrinkNonAdaptiveIcons = shrinkNonAdaptiveIcons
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
     * Shortcut icons are passed to the launcher as adaptive icon bitmaps, so the launcher only
     * applies its shape mask to them instead of wrapping them in a white plate and shrinking them
     * again, which is the legacy icon treatment.
     */
    private fun createIcon(bitmap: Bitmap): IconCompat =
        if (HTarget.O) IconCompat.createWithAdaptiveBitmap(bitmap)
        else IconCompat.createWithBitmap(bitmap)

    private fun createIcon(drawable: Drawable): IconCompat = createIcon(renderDrawable(drawable))

    private fun loadAppIcon(applicationInfo: ApplicationInfo): IconCompat {
        val bitmap = IconPack.loadIcon(applicationInfo.packageName)
            ?: return createIcon(getIconLoader().loadIcon(applicationInfo))
        return createIcon(fitBitmap(bitmap))
    }

    private fun fitBitmap(source: Bitmap, size: Int = getIconSize()): Bitmap {
        if (source.width == size && source.height == size) return source
        val bounds = fitBounds(source.width, source.height, size)
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
            Canvas(it).drawBitmap(
                source, null, bounds, Paint(Paint.FILTER_BITMAP_FLAG)
            )
        }
    }

    private fun renderDrawable(drawable: Drawable, size: Int = getIconSize()): Bitmap {
        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: size
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: size
        val bounds = fitBounds(width, height, size)
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
            drawable.setBounds(
                bounds.left.roundToInt(),
                bounds.top.roundToInt(),
                bounds.right.roundToInt(),
                bounds.bottom.roundToInt()
            )
            drawable.draw(Canvas(it))
        }
    }

    private fun fitBounds(width: Int, height: Int, size: Int): RectF {
        val scale = size.toFloat() / maxOf(width, height)
        val fittedWidth = width * scale
        val fittedHeight = height * scale
        val left = (size - fittedWidth) / 2f
        val top = (size - fittedHeight) / 2f
        return RectF(left, top, left + fittedWidth, top + fittedHeight)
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
