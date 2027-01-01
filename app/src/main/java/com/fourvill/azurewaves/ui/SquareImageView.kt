package com.fourvill.azurewaves.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.ImageView
import kotlin.math.min

/**
 * ImageView that keeps a 1:1 shape: the height follows the measured width inside a scrolling
 * column, and it shrinks to fit when the parent gives a smaller height.
 */
class SquareImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ImageView(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val s = if (hMode == MeasureSpec.UNSPECIFIED || h == 0) w else min(w, h)
        setMeasuredDimension(s, s)
    }
}
