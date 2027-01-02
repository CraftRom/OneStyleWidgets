package ua.onestyle.widgets.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.SizeF
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import ua.onestyle.widgets.data.Kind
import ua.onestyle.widgets.data.Theme
import ua.onestyle.widgets.data.WidgetConfig
import ua.onestyle.widgets.widget.Wallpaper
import ua.onestyle.widgets.widget.WidgetRenderer
import ua.onestyle.widgets.widget.WidgetUpdater
import kotlin.math.roundToInt

/**
 * Живе прев'ю: той самий віджет, що й на головному екрані, на умовних шпалерах. Малюється у звичайному розмірі й
 * зменшується під відведену ширину, тож пропорції такі самі й у великій картці, і в мініатюрі.
 */
@SuppressLint("ViewConstructor")
class WidgetPreview(context: Context, private val kind: Kind, private val heightDp: Int = HEIGHT) : FrameLayout(context) {
    private val fullWidth = context.dp(WIDTH)
    private val fullHeight = context.dp(heightDp)

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS; clipToOutline = true }

    /** [renderer] варто ділити між кількома прев'ю: вимірювання шрифту в ньому робиться один раз. */
    fun show(chosen: WidgetConfig, widgetId: Int = 0, renderer: WidgetRenderer = WidgetUpdater.renderer(context, isPreview = true)) {
        val config = Wallpaper.resolve(context, chosen)
        // З автокольором тло — зі справжніх кольорів шпалер: видно, чому текст саме такий
        val real = if (config.autoColor && config.theme.transparent) Wallpaper.colors(context)?.run { intArrayOf(primaryColor.toArgb(), (secondaryColor ?: primaryColor).toArgb()) } else null
        val colors = real ?: if (config.theme == Theme.WALLPAPER_DARK) intArrayOf(0xFFF3E9DC.toInt(), 0xFFD5DDEA.toInt()) else intArrayOf(0xFF2C4163.toInt(), 0xFF5B6E92.toInt())
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply { cornerRadius = context.dp(20).toFloat() }
        removeAllViews()
        val stage = FrameLayout(context).apply { context.dp(EDGE).let { setPadding(it, it, it, it) } }
        val size = SizeF(WIDTH - 2f * EDGE, heightDp - 2f * EDGE)
        stage.addView(renderer.render(kind, widgetId, config, size).apply(context.applicationContext, stage))
        addView(stage)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val width = MeasureSpec.getSize(widthSpec)
        setMeasuredDimension(width, (width.toFloat() * fullHeight / fullWidth).roundToInt())
        for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(fullWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(fullHeight, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) getChildAt(i).run {
            layout(0, 0, fullWidth, fullHeight)
            pivotX = 0f; pivotY = 0f; scaleX = (r - l).toFloat() / fullWidth; scaleY = scaleX
        }
    }

    /** Дотики в прев'ю нічого не відкривають: вони належать картці, у якій воно стоїть. */
    override fun onInterceptTouchEvent(ev: MotionEvent) = true

    private companion object { const val WIDTH = 340; const val HEIGHT = 190; const val EDGE = 14 }
}
