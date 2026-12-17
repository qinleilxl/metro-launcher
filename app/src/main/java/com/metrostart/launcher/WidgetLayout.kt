package com.metrostart.launcher

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.os.Build
import android.os.Bundle
import android.util.SizeF

/** Bind and configure with the same usable dimensions as the eventual host view. */
internal class WidgetLayout(private val home: HomeActivity, info: AppWidgetProviderInfo) {
    private val display = home.resources.displayMetrics
    private val grid = GridMetrics(home.board.width.takeIf { it > 0 } ?: display.widthPixels)
    private val padding = AppWidgetHostView.getDefaultPaddingForWidget(home, info.provider, null)
    private val padX = padding.left + padding.right
    private val padY = padding.top + padding.bottom
    private val modern = Build.VERSION.SDK_INT >= 31
    val size = grid.widgetSize(info.minWidth, info.minHeight, padX, padY,
        if (Build.VERSION.SDK_INT >= 31) info.targetCellWidth else 0,
        if (Build.VERSION.SDK_INT >= 31) info.targetCellHeight else 0)

    fun initial(id: Int): Bundle {
        val tile = Tile("widget:$id", size)
        val spot = TileGrid.normalize(home.board.tiles + tile).first { it.id == tile.id }
        return options(grid.extent(spot.x, spot.cols), grid.extent(spot.y, spot.rows))
    }

    // Padding is removed here exactly once. updateAppWidgetOptions expects the
    // inner dp size, whereas AppWidgetHostView.updateAppWidgetSize takes the outer size.
    fun options(width: Int, height: Int): Bundle {
        val w = (width - padX).coerceAtLeast(0) / display.density
        val h = (height - padY).coerceAtLeast(0) / display.density
        return Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, w.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, w.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, h.toInt())
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, h.toInt())
            if (modern) putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(w,h)))
        }
    }

    fun publish(manager: AppWidgetManager, id: Int, options: Bundle) {
        val old = manager.getAppWidgetOptions(id)
        // Do not re-trigger a refresh on every reattachment or launcher restart.
        @Suppress("DEPRECATION")
        if (options.keySet().any { old.get(it) != options.get(it) }) {
            manager.updateAppWidgetOptions(id, options)
        }
    }
}
