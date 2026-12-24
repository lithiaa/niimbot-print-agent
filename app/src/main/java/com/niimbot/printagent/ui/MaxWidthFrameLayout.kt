package com.niimbot.printagent.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout
import com.niimbot.printagent.R

/**
 * FrameLayout that never grows wider than `maxContentWidth`. On landscape tablets this keeps
 * screens at a readable width instead of stretching cards and buttons across the whole display;
 * on narrower screens it behaves like a normal FrameLayout. Center it with layout_gravity.
 */
class MaxWidthFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val maxContentWidth: Int

    init {
        val values = context.obtainStyledAttributes(attrs, R.styleable.MaxWidthFrameLayout, defStyleAttr, 0)
        maxContentWidth = values.getDimensionPixelSize(
            R.styleable.MaxWidthFrameLayout_maxContentWidth,
            resources.getDimensionPixelSize(R.dimen.content_max_width)
        )
        values.recycle()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(widthMeasureSpec)
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val capped = if (mode != MeasureSpec.UNSPECIFIED && available > maxContentWidth) {
            MeasureSpec.makeMeasureSpec(maxContentWidth, MeasureSpec.EXACTLY)
        } else {
            widthMeasureSpec
        }
        super.onMeasure(capped, heightMeasureSpec)
    }
}
